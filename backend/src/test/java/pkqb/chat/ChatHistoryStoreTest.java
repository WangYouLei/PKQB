package pkqb.chat;

import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import pkqb.config.ReactAgentFactory;
import pkqb.config.TtlMemorySaver;
import pkqb.pojo.dto.QueryRequest;
import pkqb.service.RateLimitService;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 验证聊天上下文、原位重新生成和条件删除，不连接 Redis 或真实模型。 */
class ChatHistoryStoreTest {

    /** 包含一轮无消息主键的历史数据和一轮新版消息。 */
    private static final List<String> HISTORY = List.of(
            "{\"messageType\":\"USER\",\"text\":\"第一问\",\"timestamp\":10}",
            "{\"messageType\":\"ASSISTANT\",\"text\":\"第一答\",\"timestamp\":11}",
            "{\"id\":\"q2\",\"messageType\":\"USER\",\"text\":\"第二问\",\"timestamp\":20}",
            "{\"id\":\"a2\",\"messageType\":\"ASSISTANT\",\"text\":\"第二答\",\"timestamp\":21}");
    /** 模拟 Redis 的原始列表和条件写入结果。 */
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class, RETURNS_DEEP_STUBS);
    /** 与生产存储格式一致的 JSON 序列化器。 */
    private final ObjectMapper json = new ObjectMapper();
    /** 待测试的历史消息仓库。 */
    private final ChatHistoryStore store = new ChatHistoryStore(redis, json);
    /** 本次会话的请求。 */
    private final QueryRequest request = new QueryRequest();

    /** 以同一会话的两轮对话作为初始快照。 */
    @BeforeEach
    void setUpConversation() {
        request.setQuery("第一问");
        request.setSessionId("session");
        when(redis.opsForList().range(endsWith(":ai:1:session"), eq(0L), eq(-1L))).thenReturn(HISTORY);
        stubList(HISTORY);
    }

    /** 让 Redis 测试替身遵循 LRANGE 的闭区间语义，包括列表缩短时的短读。 */
    private void stubList(List<String> rows) {
        var list = redis.opsForList();
        doReturn((long) rows.size()).when(list).size(endsWith(":ai:1:session"));
        doAnswer(call -> {
            int from = Math.min(rows.size(), Math.toIntExact((Long) call.getArgument(1)));
            int to = Math.min(rows.size(), Math.toIntExact((Long) call.getArgument(2)) + 1);
            return rows.subList(from, to);
        }).when(list).range(endsWith(":ai:1:session"), longThat(i -> i >= 0), longThat(i -> i >= 0));
    }

    /** 长对话只读最近完整问答，历史分页、替换位置和提交长度仍以完整列表为准。 */
    @Test
    void boundedFollowupAndRegenerationKeepAbsoluteCoordinates() {
        var rows = java.util.stream.IntStream.range(0, 400)
                .mapToObj(i -> "{\"id\":\"id" + i + "\",\"messageType\":\""
                        + (i % 2 == 0 ? "USER" : "ASSISTANT") + "\",\"text\":\"内容" + i + "\"}").toList();
        stubList(rows);
        request.setQuery("继续");
        var turn = store.prepare("ai", 1L, request);
        assertEquals(400, turn.size());
        assertEquals(41, turn.context().size());
        assertEquals("内容360", turn.context().get(0).getText());
        assertEquals("继续", turn.context().get(40).getText());
        assertEquals(rows.get(399), turn.expected());
        verify(redis.opsForList()).range(endsWith(":ai:1:session"), eq(360L), eq(399L));
        request.setReplaceMessageIndex(79);
        request.setReplaceMessageId("id79");
        request.setQuery("内容78");
        var replaced = store.prepare("ai", 1L, request);
        assertEquals(79, replaced.position());
        assertEquals(400, replaced.size());
        assertEquals("内容38", replaced.context().get(0).getText());
        assertEquals("内容78", replaced.context().get(40).getText());
        verify(redis.opsForList()).range(endsWith(":ai:1:session"), eq(38L), eq(79L));
        request.setReplaceMessageIndex(81);
        assertThrows(IllegalArgumentException.class, () -> store.prepare("ai", 1L, request));
        var first = store.page("ai", 1L, "session", null, null);
        assertEquals(360, first.offset());
        var second = store.page("ai", 1L, "session", first.offset(), first.messages().get(0).id());
        assertEquals(320, second.offset());
        assertEquals("id359", second.messages().get(39).id());
        assertThrows(IllegalArgumentException.class, () -> store.page("ai", 1L, "session", 360, "stale"));
        doReturn(1L).when(redis).execute(any(RedisScript.class), anyList(), any(Object[].class));
        assertTrue(store.delete("ai", 1L, "session", List.of(395, 12, 13), List.of("id395", "id12", "id13")));
        verify(redis.opsForList()).range(endsWith(":ai:1:session"), eq(12L), eq(13L));
        verify(redis.opsForList()).range(endsWith(":ai:1:session"), eq(395L), eq(395L));
        verify(redis.opsForList(), never()).range(anyString(), eq(0L), eq(-1L));
    }

    /** 历史过长、只剩一半或遭并发删除时，不把零散内容拼进模型输入。 */
    @Test
    void contextBudgetAndConcurrentShortRead() {
        stubList(List.of(HISTORY.get(0), HISTORY.get(1).replace("第一答", "长".repeat(32_000)),
                HISTORY.get(2), HISTORY.get(3), HISTORY.get(0)));
        request.setQuery("继续");
        assertEquals(List.of("第二问", "第二答", "继续"), store.prepare("ai", 1L, request)
                .context().stream().map(Message::getText).toList());
        when(redis.opsForList().size(endsWith(":ai:1:session"))).thenReturn(6L);
        assertThrows(IllegalArgumentException.class, () -> store.prepare("ai", 1L, request));
    }

    /** 旧消息通过原始串得到稳定标识，重试早期回答只发送截至当时的问题。 */
    @Test
    void replacesOnlyTheTargetAndIncludesNoFutureMessages() throws Exception {
        var original = store.history("ai", "1", "session");
        var reply = original.get(1);
        assertEquals(reply.id(), store.parse(HISTORY.get(1)).id());
        request.setReplaceMessageId(reply.id());
        request.setExpectedTimestamp(reply.timestamp());
        var turn = store.prepare("ai", 1L, request);
        assertEquals(1, turn.position());
        assertEquals(HISTORY.get(0), turn.previous());
        assertEquals(HISTORY.get(1), turn.expected());
        assertEquals(List.of("第一问"), turn.context().stream().map(Message::getText).toList());
        doReturn(1L).when(redis).execute(any(RedisScript.class), anyList(), any(Object[].class));
        var receipt = json.readTree(store.commit(turn, "重生成的回答"));
        assertTrue(receipt.path("committed").asBoolean());
        assertEquals(reply.id(), receipt.path("replyId").asText());
        assertEquals(original.get(0).id(), receipt.path("userId").asText());
        verify(redis).execute(any(RedisScript.class), eq(List.of(turn.key(), "history:ai:1")),
                eq("1"), eq("4"), eq(HISTORY.get(0)), eq(HISTORY.get(1)), anyString(),
                contains("重生成的回答"), anyString(), eq("session"), anyString());
    }

    /** 原问题、版本或列表状态改变后拒绝覆盖，不提交空白响应。 */
    @Test
    void rejectsChangedRoundsAndFailedCompletions() {
        request.setReplaceMessageId("a2");
        assertThrows(IllegalArgumentException.class, () -> store.prepare("ai", 1L, request));
        request.setQuery("第二问");
        request.setExpectedTimestamp(20L);
        assertThrows(IllegalArgumentException.class, () -> store.prepare("ai", 1L, request));
        request.setExpectedTimestamp(21L);
        var turn = store.prepare("ai", 1L, request);
        assertEquals(List.of("第一问", "第一答", "第二问"), turn.context().stream().map(Message::getText).toList());
        assertThrows(IllegalStateException.class, () -> store.commit(turn, "  "));
        doReturn(0L).when(redis).execute(any(RedisScript.class), anyList(), any(Object[].class));
        assertThrows(IllegalStateException.class, () -> store.commit(turn, "过时结果"));
    }

    /** 新提问携带此前问答，删除请求同时校验位置和稳定标识。 */
    @Test
    void appendsOnceAndChecksIdsBeforeDelete() {
        request.setQuery("第三问");
        var turn = store.prepare("ai", 1L, request);
        assertEquals(-1, turn.position());
        assertEquals(List.of("第一问", "第一答", "第二问", "第二答", "第三问"),
                turn.context().stream().map(Message::getText).toList());
        assertFalse(store.delete("ai", 1L, "session", List.of(2), List.of("a2")));
        assertFalse(store.delete("ai", 1L, "session", List.of(4), List.of("q2")));
        doReturn(1L).when(redis).execute(any(RedisScript.class), anyList(), any(Object[].class));
        assertTrue(store.delete("ai", 1L, "session", List.of(2, 3), List.of("q2", "a2")));
    }

    /** 真实 Agent 的流式片段只在正文完整且成功提交后收到持久化回执。 */
    @Test
    void realAgentStreamingCommitsTheTwoChunksAsOneAnswer() throws Exception {
        var model = mock(ChatModel.class);
        when(model.stream(any(Prompt.class))).thenReturn(Flux.just(
                new ChatResponse(List.of(new Generation(new AssistantMessage("第一段")))),
                new ChatResponse(List.of(new Generation(new AssistantMessage("第二段"))))));
        var memory = new TtlMemorySaver();
        var agent = ReactAgent.builder().name("stream_test").model(model).saver(memory).build();
        var agents = mock(ReactAgentFactory.class);
        when(agents.chatPlan(1L, false)).thenReturn(new ReactAgentFactory.ChatPlan(agent, false));
        when(redis.opsForList().size(endsWith(":chat:1:session"))).thenReturn(4L);
        when(redis.opsForList().range(endsWith(":chat:1:session"), eq(0L), eq(3L))).thenReturn(HISTORY);
        doReturn(1L).when(redis).execute(any(RedisScript.class), anyList(), any(Object[].class));
        var limiter = mock(RateLimitService.class);
        var service = new ChatSessions(json, limiter, agents, store, memory);
        request.setIncludeReceipt(true);
        request.setQuery("第二问");
        request.setReplaceMessageId("a2");
        request.setExpectedTimestamp(21L);
        var output = service.query(request, 1L).collectList().block(Duration.ofSeconds(10));
        assertNotNull(output);
        assertEquals(3, output.size());
        verifyNoInteractions(limiter);
        assertEquals("第一段", json.readTree(output.get(0)).asText());
        assertEquals("第二段", json.readTree(output.get(1)).asText());
        assertEquals("a2", json.readTree(output.get(2)).path("replyId").asText());
        verify(redis).execute(any(RedisScript.class), anyList(), eq("3"), eq("4"), eq(HISTORY.get(2)),
                eq(HISTORY.get(3)), anyString(), contains("第一段第二段"), anyString(), eq("session"), anyString());
    }

    /** 删除会话在一个 Redis 脚本中同时处理详情和当前用户的列表。 */
    @Test
    void deletesSessionAndItsListEntryInOneCommand() {
        doReturn(2L).when(redis).execute(any(RedisScript.class), anyList(), eq("session"));
        assertTrue(store.deleteSession("chat", 1L, "session"));
        verify(redis).execute(any(RedisScript.class),
                eq(List.of("spring_ai_alibaba_chat_memory:history:chat:1:session", "history:chat:1")), eq("session"));
    }

    /** 过期的重生成请求在选路计费前失败，真实平台调用按对话类型计一次。 */
    @Test
    void meterOnlyAfterCheckingTheTargetMessage() {
        var limiter = mock(RateLimitService.class);
        var agents = mock(ReactAgentFactory.class);
        var service = new ChatSessions(json, limiter, agents, store, new TtlMemorySaver());
        request.setReplaceMessageId("gone");
        request.setReplaceMessageIndex(30);
        assertThrows(IllegalArgumentException.class, () -> service.query(request, 1L));
        verifyNoInteractions(limiter, agents);
        request.setReplaceMessageIndex(null);
        request.setReplaceMessageId(null);
        var agent = mock(ReactAgent.class);
        when(agents.chatPlan(1L, true)).thenReturn(new ReactAgentFactory.ChatPlan(agent, true));
        doReturn(pkqb.common.Result.error(429, "次数不足")).when(limiter).checkPlatformLimit(1L, "rag", 10);
        var error = assertThrows(IllegalArgumentException.class, () -> service.ragQuery(request, 1L)
                .collectList().block(Duration.ofSeconds(2)));
        assertEquals("次数不足", error.getMessage());
        verify(limiter).checkPlatformLimit(1L, "rag", 10);
        verifyNoInteractions(agent);
    }
}
