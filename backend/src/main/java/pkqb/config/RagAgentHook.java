package pkqb.config;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.agent.hook.AgentHook;
import com.alibaba.cloud.ai.graph.agent.hook.HookPosition;
import com.alibaba.cloud.ai.graph.agent.hook.HookPositions;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import pkqb.knowledge.KnowledgeRetrieval;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

@HookPositions({HookPosition.BEFORE_AGENT})
@Slf4j
public class RagAgentHook extends AgentHook {

    /** 调用方通过 RunnableConfig metadata 携带当前用户ID，供检索过滤使用 */
    public static final String USER_ID_METADATA_KEY = "rag_user_id";

    /** 两种问答共用的证据检索器。 */
    private final KnowledgeRetrieval retrieval;
    /** 交给模型拦截器的会话级上下文键。 */
    static final String RAG_CONTEXT_KEY = "rag_context";

    /** 为当前智能体注入检索用例。 */
    public RagAgentHook(KnowledgeRetrieval retrieval) {
        this.retrieval = retrieval;
    }

    @Override
    public String getName() {
        return "rag_agent_hook";
    }

    @Override
    public CompletableFuture<Map<String, Object>> beforeAgent(OverAllState state, RunnableConfig config) {
        // 数据隔离：从调用方配置中取当前用户ID，缺失时直接跳过检索（fail-closed，宁可不引用知识库也不越权）
        Optional<Object> userIdOpt = config.metadata(USER_ID_METADATA_KEY);
        if (userIdOpt.isEmpty()) {
            log.warn("[RAG Hook] RunnableConfig 缺少用户身份({})，跳过检索以避免越权访问知识库", USER_ID_METADATA_KEY);
            return CompletableFuture.completedFuture(Map.of());
        }
        Long userId = (Long) userIdOpt.get();

        //从状态中提取用户问题
        Optional<Object> messagesOpt = state.value("messages");
        if (messagesOpt.isEmpty()) {
            return CompletableFuture.completedFuture(Map.of());
        }

        @SuppressWarnings("unchecked")
        List<Message> messages = (List<Message>) messagesOpt.get();

        // 提前最后一个用户消息作为查询
        String userQuery = messages.stream()
                .filter(msg -> msg instanceof UserMessage)
                .map(msg -> ((UserMessage) msg).getText())
                .reduce((first, second) -> second)
                .orElse("");

        if (userQuery.isEmpty()) {
            return CompletableFuture.completedFuture(Map.of());
        }

        String context = retrieval.context(userId, userQuery);
        if (!context.isBlank()) {
            config.metadata().ifPresent(meta -> meta.put(RAG_CONTEXT_KEY, context));
        }
        return CompletableFuture.completedFuture(Map.of());
    }
}
