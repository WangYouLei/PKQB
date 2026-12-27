package pkqb.config;

import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import pkqb.knowledge.KnowledgeRetrieval;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 走真实智能体图和流式拦截器，外部检索和模型均使用离线替身。 */
class RagContextTest {
    /** 资料进入当前调用的系统提示，下一位用户不继承前一次的检索结果。 */
    @Test
    void evidenceReachesModelOnlyForAuthorizedTurn() throws Exception {
        ChatModel model = mock(ChatModel.class);
        when(model.stream(any(Prompt.class))).thenReturn(Flux.just(
                new ChatResponse(List.of(new Generation(new AssistantMessage("已作答"))))));
        KnowledgeRetrieval retrieval = mock(KnowledgeRetrieval.class);
        when(retrieval.context(1L, "最后一个问题")).thenReturn("物理讲义 第7段 浮力");
        when(retrieval.context(2L, "另一位同学")).thenReturn("");
        var agent = ReactAgent.builder().name("rag_context_test").model(model)
                .systemPrompt("保留原有教学要求").hooks(new RagAgentHook(retrieval))
                .interceptors(new RAGContextInterceptor()).build();
        var config = RunnableConfig.builder().threadId("first").addMetadata(RagAgentHook.USER_ID_METADATA_KEY, 1L).build();
        agent.stream(List.of(new UserMessage("上一个问题"), new AssistantMessage("旧回答"), new UserMessage("最后一个问题")),
                config).collectList().block(Duration.ofSeconds(10));
        agent.stream(List.of(new UserMessage("另一位同学")),
                RunnableConfig.builder().threadId("second").addMetadata(RagAgentHook.USER_ID_METADATA_KEY, 2L).build())
                .collectList().block(Duration.ofSeconds(10));
        verify(retrieval).context(1L, "最后一个问题");
        verify(retrieval).context(2L, "另一位同学");
        var prompts = ArgumentCaptor.forClass(Prompt.class);
        verify(model, times(2)).stream(prompts.capture());
        var first = prompts.getAllValues().get(0).getInstructions().stream()
                .filter(SystemMessage.class::isInstance).map(message -> message.getText()).toList();
        assertTrue(first.stream().anyMatch(text -> text.contains("保留原有教学要求")));
        assertTrue(first.stream().anyMatch(text -> text.contains("物理讲义 第7段 浮力")));
        assertFalse(prompts.getValue().getInstructions().stream().anyMatch(m -> m.getText().contains("浮力")));
    }
}
