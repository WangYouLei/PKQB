package pkqb.chat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import pkqb.pojo.dto.ChatHistoryMessage;
import pkqb.pojo.dto.ChatHistoryPage;
import pkqb.pojo.dto.QueryRequest;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** 普通会话和知识库会话共用的历史记录管理，只有完整问答才会写入。 */
@Service
@Slf4j
@RequiredArgsConstructor
public class ChatHistoryStore {
    /** 历史记录与最近会话列表统一保存七天。 */
    private static final long TTL_SECONDS = TimeUnit.DAYS.toSeconds(7);
    /** 每个用户每类会话的最近记录数。 */
    private static final int MAX_SESSIONS = 20;
    /** 每页最多二十轮消息。新问题始终保留，历史还需满足字符预算。 */
    private static final int WINDOW = 40;
    /** 已完成问答上下文的 UTF-16 字符数上限，不截断单条历史或拆开问答。 */
    private static final int HISTORY_CHARS = 32_000;

    /** 在一次 Redis 操作内校验原记录并追加整轮问答或仅替换指定回复。 */
    private static final DefaultRedisScript<Long> COMMIT = new DefaultRedisScript<>("""
            local pos = tonumber(ARGV[1])
            if redis.call('LLEN', KEYS[1]) ~= tonumber(ARGV[2]) then return 0 end
            if pos >= 1 then
              if redis.call('LINDEX', KEYS[1], pos - 1) ~= ARGV[3]
                 or redis.call('LINDEX', KEYS[1], pos) ~= ARGV[4] then return 0 end
              redis.call('LSET', KEYS[1], pos, ARGV[6])
            else
              if tonumber(ARGV[2]) > 0 and redis.call('LINDEX', KEYS[1], -1) ~= ARGV[4] then return 0 end
              redis.call('RPUSH', KEYS[1], ARGV[5], ARGV[6])
            end
            redis.call('EXPIRE', KEYS[1], ARGV[7])
            redis.call('LREM', KEYS[2], 0, ARGV[8])
            redis.call('LPUSH', KEYS[2], ARGV[8])
            redis.call('LTRIM', KEYS[2], 0, tonumber(ARGV[9]) - 1)
            redis.call('EXPIRE', KEYS[2], ARGV[7])
            return 1
            """, Long.class);

    /** 先核对所有下标处的原记录，再原子移除，不与并发删除或重新生成相互覆盖。 */
    private static final DefaultRedisScript<Long> DELETE = new DefaultRedisScript<>("""
            for i = 2, #ARGV, 2 do
              if redis.call('LINDEX', KEYS[1], tonumber(ARGV[i])) ~= ARGV[i+1] then return 0 end
            end
            for i = 2, #ARGV, 2 do redis.call('LSET', KEYS[1], tonumber(ARGV[i]), ARGV[1]) end
            redis.call('LREM', KEYS[1], 0, ARGV[1])
            return 1
            """, Long.class);

    /** 会话索引和正文必须一起移除，避免删除途中留下孤立列表项。 */
    private static final DefaultRedisScript<Long> DELETE_SESSION = new DefaultRedisScript<>("""
            local removed = redis.call('LREM', KEYS[2], 0, ARGV[1])
            local deleted = redis.call('DEL', KEYS[1])
            return removed + deleted
            """, Long.class);

    /** 读写用户聊天历史的 Redis 客户端。 */
    private final StringRedisTemplate redis;
    /** 历史记录与流式回执使用同一个 JSON 编码器。 */
    private final ObjectMapper mapper;

    /**
     * 一次流式调用的不可变上下文。
     * @param key 会话记录键
     * @param listKey 最近会话列表键
     * @param sessionId 会话标识
     * @param size 读取时记录总数
     * @param position 原助手消息下标，-1 表示追加
     * @param previous 原提问 JSON
     * @param expected 原回复或列表尾部 JSON
     * @param user 当前提问
     * @param replyId 新建或复用的助手消息标识
     * @param context 截止当前提问的上下文，不含后续问答
     */
    record Turn(String key, String listKey, String sessionId, int size, int position, String previous,
                String expected, ChatHistoryMessage user, String replyId, List<Message> context) {
    }

    /** Redis 存储格式。时间为 UTC Unix 毫秒，messageType 沿用 USER、ASSISTANT。 */
    private record StoredMessage(String id, String messageType, String text, long timestamp) {
    }

    /** 写入完成回执，两个时间均为 UTC Unix 毫秒。 */
    private record Receipt(boolean committed, String userId, String replyId, long userTimestamp, long timestamp) {
    }

    /** 保留原有 Redis 键格式，不要求迁移旧对话。 */
    private String key(String type, String userId, String sessionId) {
        return "spring_ai_alibaba_chat_memory:history:" + type + ":" + userId + ":" + sessionId;
    }

    /** 删除指定用户和类型的会话。历史重复列表项同时清理，无记录时返回 false。 */
    boolean deleteSession(String type, Long userId, String sessionId) {
        Long removed = redis.execute(DELETE_SESSION,
                List.of(key(type, userId.toString(), sessionId), "history:" + type + ":" + userId), sessionId);
        return removed != null && removed > 0;
    }

    /** 一次读取消息原始字符串，保证定位消息与条件写入使用同一份快照。 */
    private List<String> raw(String key) {
        List<String> values = redis.opsForList().range(key, 0, -1);
        return values == null ? List.of() : values;
    }

    /** 旧记录缺少主键时由原始内容确定稳定标识，保留不可解析历史的可读内容。 */
    ChatHistoryMessage parse(String raw) {
        try {
            JsonNode node = mapper.readTree(raw);
            String role = switch (node.path("messageType").asText()) {
                case "USER" -> "user";
                case "ASSISTANT" -> "assistant";
                default -> "unknown";
            };
            String id = node.path("id").asText("");
            return new ChatHistoryMessage(id.isBlank() ? legacyId(raw) : id, role,
                    node.path("text").asText(""), node.path("timestamp").asLong(0));
        } catch (JsonProcessingException e) {
            return new ChatHistoryMessage(legacyId(raw), "unknown", raw, 0);
        }
    }

    /** 与写入脚本使用相同的会话条数限制，兼容尚未被裁剪的历史列表。 */
    List<String> sessions(String type, String userId) {
        var ids = redis.opsForList().range("history:" + type + ":" + userId, 0, MAX_SESSIONS - 1L);
        return ids == null ? List.of() : ids;
    }

    /** 读取指定用户、会话类型和会话标识对应的显示记录。 */
    List<ChatHistoryMessage> history(String type, String userId, String sessionId) {
        return raw(key(type, userId, sessionId)).stream().map(this::parse).toList();
    }

    /** 只对没有稳定标识的旧消息计算确定性标识。 */
    private String legacyId(String raw) {
        return UUID.nameUUIDFromBytes(raw.getBytes(StandardCharsets.UTF_8)).toString();
    }

    /** 获取完整会话长度，提交时仍校验全长和尾项。 */
    private int size(String key) {
        Long length = redis.opsForList().size(key);
        if (length == null) throw new IllegalStateException("暂时无法读取会话长度");
        return Math.toIntExact(length);
    }

    /** 读取左闭右开区间。长度变短通常表示读取期间发生删除，不允许用错位的记录继续提交。 */
    private List<String> range(String key, int from, int to) {
        if (from == to) return List.of();
        List<String> result = redis.opsForList().range(key, from, to - 1L);
        if (result == null || result.size() != to - from) throw changed();
        return result;
    }

    /** 读取最后一页或游标之前的一页，并核验游标对应的消息仍在原位置。 */
    ChatHistoryPage page(String type, Long userId, String sessionId, Integer before, String anchor) {
        String key = key(type, userId.toString(), sessionId);
        int end = before == null ? size(key) : before;
        if (end < 0 || end == Integer.MAX_VALUE || before != null && (anchor == null || anchor.isBlank())) {
            throw new IllegalArgumentException("历史记录游标无效");
        }
        int start = Math.max(0, end - WINDOW);
        List<String> raw = range(key, start, before == null ? end : end + 1);
        if (before != null && !anchor.equals(parse(raw.get(end - start)).id())) throw changed();
        return new ChatHistoryPage(start, raw.subList(0, end - start).stream().map(this::parse).toList());
    }

    /** 返回统一的会话冲突提示。 */
    private IllegalArgumentException changed() {
        return new IllegalArgumentException("原问答已变化，请重新加载会话");
    }

    /** 旧客户端没有提供位置时，按稳定标识唯一定位要重生成的回复。 */
    private int locate(String key, int total, String id) {
        int found = -1;
        for (int end = total; end > 0; end -= WINDOW) {
            int start = Math.max(0, end - WINDOW);
            List<String> page = range(key, start, end);
            for (int i = 0; i < page.size(); i++) {
                if (!id.equals(parse(page.get(i)).id())) continue;
                if (found != -1) throw new IllegalArgumentException("历史消息无法唯一定位");
                found = start + i;
            }
        }
        if (found < 1) throw changed();
        return found;
    }

    /** 仅取当前问题之前的最近完整问答，不拼接已删除一方的孤立记录。 */
    private List<Message> context(List<String> history, ChatHistoryMessage user) {
        var messages = new java.util.ArrayDeque<Message>();
        int available = HISTORY_CHARS;
        for (int i = history.size() - 1; i > 0; i--) {
            ChatHistoryMessage reply = parse(history.get(i));
            if (!"assistant".equals(reply.role())) continue;
            ChatHistoryMessage question = parse(history.get(i - 1));
            if (!"user".equals(question.role())) continue;
            int chars = question.content().length() + reply.content().length();
            if (chars > available) break;
            available -= chars;
            messages.addFirst(new AssistantMessage(reply.content()));
            messages.addFirst(new UserMessage(question.content()));
            i--;
        }
        if (log.isDebugEnabled()) {
            int bytes = messages.stream().mapToInt(item -> item.getText().getBytes(StandardCharsets.UTF_8).length).sum();
            log.debug("模型历史窗口 messages={} chars={} utf8Bytes={}", messages.size(), HISTORY_CHARS - available, bytes);
        }
        messages.addLast(new UserMessage(user.content()));
        return List.copyOf(messages);
    }

    /** 追问最多读取四十条旧消息，指定位置的重生成仅额外读取目标问答，提交仍使用完整列表坐标。 */
    Turn prepare(String type, Long userId, QueryRequest request) {
        String sessionId = request.getSessionId();
        String key = key(type, userId.toString(), sessionId);
        String id = request.getReplaceMessageId();
        Integer index = request.getReplaceMessageIndex();
        if (index != null && id == null) throw changed();
        int total = size(key);
        int position = -1;
        List<String> window;
        if (id != null) {
            position = index == null ? locate(key, total, id) : index;
            if (position < 1 || position >= total) throw changed();
            window = range(key, Math.max(0, position - 1 - WINDOW), position + 1);
        } else {
            window = range(key, Math.max(0, total - WINDOW), total);
        }
        int end = window.size();
        String expected = end == 0 ? "" : window.get(end - 1);
        String previous = "";
        ChatHistoryMessage user;
        if (position >= 1) {
            end -= 2;
            previous = window.get(end);
            user = parse(previous);
            ChatHistoryMessage reply = parse(expected);
            if (!id.equals(reply.id()) || !"assistant".equals(reply.role()) || !"user".equals(user.role())
                    || !Objects.equals(user.content(), request.getQuery())
                    || request.getExpectedTimestamp() != null && request.getExpectedTimestamp() != reply.timestamp()) {
                throw changed();
            }
        } else {
            user = new ChatHistoryMessage(UUID.randomUUID().toString(), "user", request.getQuery(), System.currentTimeMillis());
        }
        return new Turn(key, "history:" + type + ":" + userId, sessionId, total, position, previous, expected, user,
                id == null ? UUID.randomUUID().toString() : id, context(window.subList(0, end), user));
    }

    /** 保存完成后返回回执。生成失败、空回复或快照冲突均不覆盖旧消息。 */
    String commit(Turn turn, String answer) throws JsonProcessingException {
        if (answer.isBlank()) throw new IllegalStateException("模型未返回正文");
        long timestamp = System.currentTimeMillis();
        ChatHistoryMessage user = turn.user();
        String question = mapper.writeValueAsString(new StoredMessage(user.id(), "USER", user.content(), user.timestamp()));
        String reply = mapper.writeValueAsString(new StoredMessage(turn.replyId(), "ASSISTANT", answer, timestamp));
        Long saved = redis.execute(COMMIT, List.of(turn.key(), turn.listKey()), Integer.toString(turn.position()),
                Integer.toString(turn.size()), turn.previous(), turn.expected(), question, reply,
                Long.toString(TTL_SECONDS), turn.sessionId(), Integer.toString(MAX_SESSIONS));
        if (!Long.valueOf(1).equals(saved)) throw new IllegalStateException("会话内容已变更，请重新加载");
        return mapper.writeValueAsString(new Receipt(true, user.id(), turn.replyId(), user.timestamp(), timestamp));
    }

    /** 校验消息标识与下标是否仍对应，兼容原接口只传下标。 */
    boolean delete(String type, Long userId, String sessionId, List<Integer> indices, List<String> ids) {
        String key = key(type, userId.toString(), sessionId);
        if (indices.isEmpty() || ids != null && ids.size() != indices.size()) return false;
        int total = size(key);
        var positions = new java.util.TreeMap<Integer, Integer>();
        for (int i = 0; i < indices.size(); i++) {
            Integer pos = indices.get(i);
            if (pos == null || pos < 0 || pos >= total || positions.put(pos, i) != null) return false;
        }
        // 每次只读取本次选中的连续片段。删除前 Lua 再逐条校验内容，避免并发滚动后的下标错位。
        List<String> args = new ArrayList<>();
        args.add(UUID.randomUUID().toString());
        while (!positions.isEmpty()) {
            int start = positions.firstKey();
            int end = start + 1;
            while (end - start < WINDOW && positions.containsKey(end)) end++;
            List<String> selected;
            try {
                selected = range(key, start, end);
            } catch (IllegalArgumentException ex) {
                return false;
            }
            for (int i = start; i < end; i++) {
                String raw = selected.get(i - start);
                int requestIndex = positions.remove(i);
                if (ids != null && !parse(raw).id().equals(ids.get(requestIndex))) return false;
                args.add(Integer.toString(i));
                args.add(raw);
            }
        }
        return Long.valueOf(1).equals(redis.execute(DELETE, List.of(key), args.toArray()));
    }
}
