package pkqb.chat;

import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.streaming.OutputType;
import com.alibaba.cloud.ai.graph.streaming.StreamingOutput;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.stereotype.Service;
import pkqb.ai.AiCommonSupport;
import pkqb.common.RateLimitConstants;
import pkqb.common.Result;
import pkqb.config.RagAgentHook;
import pkqb.config.ReactAgentFactory;
import pkqb.config.TtlMemorySaver;
import pkqb.pojo.dto.ChatHistoryMessage;
import pkqb.pojo.dto.ChatHistoryPage;
import pkqb.pojo.dto.QueryRequest;
import pkqb.service.RateLimitService;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 负责对话选路、流式应答及历史记录的一致性，普通聊天与知识库问答共用同一提交流程。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ChatSessions {
    /** 流式推理片段，thinking 表示推理过程，text 为增量文本。 */
    private record ThinkingChunk(boolean thinking, String text) {
    }

    private final ObjectMapper objectMapper;
    private final RateLimitService rateLimitService;
    private final ReactAgentFactory reactAgentFactory;
    private final ChatHistoryStore historyStore;
    private final TtlMemorySaver memorySaver;

    /** 在校验会话和平台额度后启动带资料检索的对话。 */
    public Flux<String> ragQuery(QueryRequest request, Long userId) {
        return streamChat(request, RateLimitConstants.FEATURE_RAG, userId);
    }

    /**
     * 以 Redis 已提交历史作为唯一上下文。独立线程避免重生成时读取后续消息或上次失败的检查点。
     * @param request 原始问题和可选的原位重生成目标
     * @param type 会话类型，chat 普通对话、rag 知识库问答
     * @param userId 登录用户主键
     * @return 流式正文及客户端明确请求的持久化回执
     */
    private Flux<String> streamChat(QueryRequest request, String type, Long userId) {
        boolean rag = RateLimitConstants.FEATURE_RAG.equals(type);
        String logTag = rag ? "知识库问答" : "AI对话";
        String threadId = type + ":" + userId + ":" + UUID.randomUUID();
        // 先校验历史消息是否仍可重生成，再决定实际使用的凭据。冲突请求不会扣减平台额度。
        ChatHistoryStore.Turn turn = historyStore.prepare(type, userId, request);
        var plan = reactAgentFactory.chatPlan(userId, rag);
        if (plan.platform()) {
            var denied = rateLimitService.checkPlatformLimit(userId, type,
                    rag ? RateLimitConstants.RAG_LIMIT : RateLimitConstants.CHAT_LIMIT);
            if (denied != null) return Flux.error(new IllegalArgumentException(denied.getMessage()));
        }
        StringBuilder aiResponse = new StringBuilder();
        try {
            RunnableConfig config = RunnableConfig.builder()
                    .threadId(threadId)
                    .addMetadata(RagAgentHook.USER_ID_METADATA_KEY, userId)
                    .build();

            return plan.agent().stream(turn.context(), config)
                    .filter(output -> output instanceof StreamingOutput<?>)
                    .map(output -> (StreamingOutput<?>) output)
                    .concatMap(output -> encodeChatChunk(output, aiResponse))
                    .concatWith(Mono.fromCallable(() -> historyStore.commit(turn, aiResponse.toString()))
                            .subscribeOn(Schedulers.boundedElastic())
                            .filter(receipt -> request.isIncludeReceipt()))
                    .doFinally(signal -> memorySaver.releaseThread(threadId))
                    .doOnError(e -> log.warn("[{}] 流式查询失败，异常类型={}", logTag, e.getClass().getSimpleName()))
                    .onErrorMap(AiCommonSupport::isApiKeyOrModelError,
                            error -> new IllegalArgumentException("API Key或模型名称有误，请核验", error));
        } catch (Exception e) {
            memorySaver.releaseThread(threadId);
            return Flux.error(e);
        }
    }

    /**
     * 一个流式片段可能同时带有思考和正文，须依次发送。仅将正文加入待提交的完整回答。
     * 序列化失败时终止本轮，避免向用户展示的内容与持久化结果不一致。
     */
    private Flux<String> encodeChatChunk(StreamingOutput<?> output, StringBuilder answer) {
        if (output.getOutputType() != OutputType.AGENT_MODEL_STREAMING
                || !(output.message() instanceof AssistantMessage message)) {
            return Flux.empty();
        }
        List<String> chunks = new ArrayList<>(2);
        try {
            Object thinking = message.getMetadata().get("reasoningContent");
            if (thinking != null && !thinking.toString().isEmpty()) {
                chunks.add(objectMapper.writeValueAsString(new ThinkingChunk(true, thinking.toString())));
            }
            String text = message.getText();
            if (text != null && !text.isEmpty()) {
                chunks.add(objectMapper.writeValueAsString(text));
                answer.append(text);
            }
            return Flux.fromIterable(chunks);
        } catch (JsonProcessingException e) {
            return Flux.error(e);
        }
    }

    /** 按最近活跃顺序读取当前用户的会话标识。 */
    public Result<List<String>> getHistory(String userId, String type) {
        if (userId == null || userId.isBlank() || !validType(type)) return Result.error(400, "会话参数无效");
        return Result.success(historyStore.sessions(type, userId));
    }

    /** 仅允许两种已有的会话命名空间。 */
    private boolean validType(String type) {
        return RateLimitConstants.FEATURE_CHAT.equals(type) || RateLimitConstants.FEATURE_RAG.equals(type);
    }

    /** 普通对话不加载知识库资料。 */
    public Flux<String> query(QueryRequest request, Long userId) {
        return streamChat(request, RateLimitConstants.FEATURE_CHAT, userId);
    }

    /** 按会话类型和当前用户隔离，游标失效时要求重新加载。 */
    public Result<ChatHistoryPage> historyPage(Long userId, String type, String sessionId, Integer before, String anchor) {
        if (userId == null || sessionId == null || sessionId.isBlank() || !validType(type)) {
            return Result.error(400, "会话参数无效");
        }
        try {
            return Result.success(historyStore.page(type, userId, sessionId, before, anchor));
        } catch (IllegalArgumentException e) {
            return Result.error(409, e.getMessage());
        }
    }

    /** 旧客户端请求完整会话的兼容入口。 */
    public Result<List<ChatHistoryMessage>> getHistoryBySessionId(String sessionId, String userId, String type) {
        if (sessionId == null || userId == null || !validType(type)) return Result.error(400, "会话参数无效");
        try {
            return Result.success(historyStore.history(type, userId, sessionId));
        } catch (Exception e) {
            log.error("[历史记录] 获取会话历史消息时发生错误", e);
            return Result.error("获取历史记录失败");
        }
    }

    /** 删除本人会话及其最近访问记录。 */
    public Result<Boolean> deleteHistory(String sessionId, Long userId, String type) {
        if (!validType(type)) {
            return Result.error("无效的会话类型");
        }

        if (sessionId == null || sessionId.isEmpty() || userId == null) {
            return Result.error("参数不能为空");
        }

        try {
            return Result.success(historyStore.deleteSession(type, userId, sessionId));
        } catch (Exception e) {
            log.error("[删除历史] 删除会话时发生错误: ", e);
            return Result.error("删除会话失败，请重试");
        }
    }

    /** 依据已显示消息的绝对下标和可选标识校验后原子删除。 */
    public Result<Boolean> deleteMessages(String sessionId, Long userId, String type, List<Integer> messageIndices, List<String> messageIds) {
        if (!validType(type)) {
            return Result.error("无效的会话类型");
        }

        if (sessionId == null || sessionId.isEmpty() || userId == null || messageIndices == null || messageIndices.isEmpty()) {
            return Result.error("参数不能为空");
        }

        try {
            return historyStore.delete(type, userId, sessionId, messageIndices, messageIds)
                    ? Result.success(true) : Result.error(409, "消息已变更，请刷新后再删除");
        } catch (Exception e) {
            log.error("[删除消息] 删除消息时发生错误: ", e);
            return Result.error("删除消息失败，请稍后重试");
        }
    }
}
