package pkqb.ai;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.agent.Agent;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import pkqb.config.ReactAgentFactory;
import pkqb.pojo.dto.SolutionRequest;
import pkqb.pojo.dto.SolutionResponse;
import pkqb.service.RateLimitService;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 验证解题时限、模型提示和并行会话隔离，无需真实模型。 */
class AiQuestionSolverTest {

    /** 离线生成受控的模型响应。 */
    private final ReactAgentFactory agents = mock(ReactAgentFactory.class);
    /** 校验解题返回的 JSON 字段。 */
    private final ObjectMapper json = new ObjectMapper();
    /** 使用真实的解题调度和结果编排。 */
    private final SolutionEvidence evidence = mock(SolutionEvidence.class);
    /** 使用隔离额度替身。 */
    private final RateLimitService limits = mock(RateLimitService.class);
    /** 隔离解答回执，验证拒绝、复核和重试的真实额度口径。 */
    private final pkqb.insights.SolutionMeasures measures = mock(pkqb.insights.SolutionMeasures.class);
    /** 通过固定的边界替身执行真实的编排与校验。 */
    private final AiQuestionSolver solver = new AiQuestionSolver(json, agents, evidence, limits, measures);

    /** 释放当前测试创建的解题工作线程。 */
    @AfterEach
    void close() {
        solver.shutdown();
    }

    /** 到达截止时间后等待结束，阻塞中的分支能够收到中断，过期的新任务不再执行。 */
    @Test
    void deadlineInterruptsOutstandingWork() throws Exception {
        var interrupted = new CountDownLatch(1);
        var blocked = new CountDownLatch(1);
        assertThrows(CancellationException.class, () -> solver.runWithin(
                System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500), List.of(() -> {
                    try {
                        blocked.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ex) {
                        interrupted.countDown();
                        throw ex;
                    }
                    return "迟到的解答";
                })));
        assertTrue(interrupted.await(2, TimeUnit.SECONDS));
        assertThrows(CancellationException.class, () -> solver.runWithin(System.nanoTime() - 1,
                List.of(() -> fail("过期任务不应执行"))));
    }

    /** 填空题不要求返回选项字母，复杂题各分支使用独立的线程标识。 */
    @Test
    void oneStructuredCallPerQuestionAndSeparateThreads() throws Exception {
        var agent = mock(Agent.class);
        var state = mock(OverAllState.class);
        when(agents.primarySolutionPlan(1L)).thenReturn(new ReactAgentFactory.SolutionPlan(agent, "主模型", List.of(), true));
        when(agent.invoke(anyString(), any(RunnableConfig.class))).thenReturn(Optional.of(state));
        doReturn(Optional.of("{\"answer\":\"4\",\"explanation\":\"相加得4\"}")).when(state).value("final_answer");
        var result = solver.aiSolveQuestion("2+2=___", "fill_in_the_blanks", null, "all", 1L);
        assertEquals(200, result.getCode());
        assertEquals("4", json.readTree(result.getData()).path("answer").asText());
        verify(agent).invoke(contains("按空格顺序填写答案"), any(RunnableConfig.class));
        doReturn(Optional.of("{\"answer\":\"3\",\"explanation\":\"相加\",\"steps\":[\"1+2=3\"]}")).when(state).value("final_answer");
        var full = solver.aiSolveQuestion("1+2", "calculation", null, "all", 1L);
        assertEquals(200, full.getCode());
        assertEquals("1+2=3", json.readTree(full.getData()).path("steps").asText());
        var configs = ArgumentCaptor.forClass(RunnableConfig.class);
        verify(agent, times(2)).invoke(anyString(), configs.capture());
        assertEquals(2, configs.getAllValues().stream().map(config -> config.threadId().orElseThrow()).distinct().count());
    }

    /** 使用真实单模型 Agent 验证最终消息的提取，只有模型调用使用本地响应。 */
    @Test
    void singleAgentReturnsItsLastAssistantMessage() throws Exception {
        var model = mock(ChatModel.class);
        var response = new ChatResponse(List.of(new Generation(new AssistantMessage(
                "{\"answer\":\"4\",\"explanation\":\"相加得4\"}"))));
        when(model.call(any(Prompt.class))).thenReturn(response);
        when(model.stream(any(Prompt.class))).thenReturn(Flux.just(response));
        var agent = ReactAgent.builder().name("local_model_test").model(model).build();
        when(agents.primarySolutionPlan(1L)).thenReturn(new ReactAgentFactory.SolutionPlan(agent, "主模型", List.of(), true));
        var result = solver.aiSolveQuestion("2+2=___", "fill_in_the_blanks", null, "all", 1L);
        assertEquals(200, result.getCode(), result.getMessage());
        assertEquals("4", json.readTree(result.getData()).path("answer").asText());
    }

    /** 新版结构化答案保留有序步骤，旧协议仍返回字符串。 */
    @Test
    void typedSolutionReturnsAnArrayAndValidatesTypes() throws Exception {
        var agent = mock(Agent.class);
        var state = mock(OverAllState.class);
        when(agents.primarySolutionPlan(1L)).thenReturn(new ReactAgentFactory.SolutionPlan(agent, "主模型", List.of(), true));
        when(agent.invoke(anyString(), any(RunnableConfig.class))).thenReturn(Optional.of(state));
        doReturn(Optional.of("{\"answer\":\"3\",\"explanation\":\"逐步计算\",\"steps\":\"第一步\\n第二步\"}")).when(state).value("final_answer");
        var request = new pkqb.pojo.dto.SolutionRequest("2 < 3", "calculation", List.of());
        var answer = solver.solve(request, 1L);
        assertEquals(200, answer.getCode());
        assertEquals(List.of("第一步", "第二步"), answer.getData().steps());
        assertEquals(400, solver.solve(new pkqb.pojo.dto.SolutionRequest("题目", "unknown", null), 1L).getCode());
        verify(agents).primarySolutionPlan(1L);
        verify(agent, times(1)).invoke(anyString(), any(RunnableConfig.class));
    }
    /** 即使用户在调用期间切换主模型，三条并行分支及回答署名都绑定原先的一份执行计划。 */
    @Test
    void solutionUsesOneConfigurationAndOriginalNames() throws Exception {
        var agent = mock(Agent.class);
        var state = mock(OverAllState.class);
        when(agents.primarySolutionPlan(1L)).thenReturn(new ReactAgentFactory.SolutionPlan(
                agent, "主模型甲", List.of("辅助甲", "辅助乙"), false)).thenThrow(new IllegalStateException("读取了新版本"));
        when(agent.invoke(anyString(), any(RunnableConfig.class))).thenReturn(Optional.of(state));
        when(agents.solutionPlan(1L)).thenReturn(new ReactAgentFactory.SolutionPlan(agent, "主模型甲", List.of("辅助甲","辅助乙"), false));
        doReturn(Optional.of("{\"answer\":\"5\",\"explanation\":\"汇总内容\",\"steps\":[\"2+3=5\"]}")).when(state).value("final_answer");
        doReturn(Optional.of("思路一")).when(state).value("assistant_1_response");
        doReturn(Optional.of("思路二")).when(state).value("assistant_2_response");
        var result = solver.solve(new pkqb.pojo.dto.SolutionRequest("2+3", "calculation", List.of(), false, true), 1L);
        assertEquals(200, result.getCode(), result.getMessage());
        String output = result.getData().verification().explanation();
        for (String label : List.of("主模型甲", "辅助甲", "辅助乙", "思路一", "思路二")) assertTrue(output.contains(label));
        verify(agents).primarySolutionPlan(1L);
        verify(agents).solutionPlan(1L);
        verify(agent, times(2)).invoke(anyString(), any(RunnableConfig.class));
        verify(measures).record(eq(1L), argThat(sample -> sample.rounds() == 2 && sample.units() == 0
                && sample.review() && !sample.material()));
    }

    /** 解析中出现不同的选项或计算步骤结论时，不能直接采纳。 */
    @Test
    void conflictDetectionUsesQuestionAndNumericEquivalence() {
        var choice = new SolutionRequest("单选", "single_choice", List.of("a","b"));
        var math = new SolutionRequest("数值", "calculation", List.of());
        for (String raw : List.of(
                "{\"answer\":\"D\",\"explanation\":\"推导\"}",
                "{\"answer\":\"A\",\"explanation\":\"故选B\"}")) {
            assertEquals(SolutionResponse.Status.CONFLICT, SolutionChecks.parse(json, raw, choice, null, List.of()).status());
        }
        String fraction = "{\"answer\":\"1/2\",\"explanation\":\"化简\",\"steps\":[\"最后=50%\"]}";
        assertEquals(SolutionResponse.Status.SUGGESTION, SolutionChecks.parse(json, fraction, math, "0.5", List.of()).status());
        assertEquals(SolutionResponse.Status.CONFLICT, SolutionChecks.parse(json, fraction, math, "0.4", List.of()).status());
        assertEquals(SolutionResponse.Status.CONFLICT, SolutionChecks.parse(json, fraction.replace("50%", "40%"),
                math, null, List.of()).status());
        assertEquals(SolutionResponse.Status.UNVERIFIED, SolutionChecks.parse(json, "只有文本", math, null, List.of()).status());
    }

    /** 模型不能自造来源，撤回权限后也不能返回摘要。 */
    @Test
    void citedSourcesAreBoundToTheRequest() throws Exception {
        var agent = mock(Agent.class);
        var state = mock(OverAllState.class);
        var q = new SolutionRequest("求和", "short_answer", List.of(), true, false);
        var source = new SolutionResponse.Reference(1, 9, "课件", "version", 3, 4, "定义");
        when(evidence.search(1L,"求和",true)).thenReturn(List.of(source));
        when(evidence.current(1L,List.of(source))).thenReturn(true, false);
        when(agents.primarySolutionPlan(1L)).thenReturn(new ReactAgentFactory.SolutionPlan(agent, "主模型", List.of(), true));
        when(agent.invoke(anyString(), any(RunnableConfig.class))).thenReturn(Optional.of(state));
        doReturn(Optional.of("{\"answer\":\"4\",\"explanation\":\"推导\",\"citations\":[1,1,9,-1,\"2\"]}")).when(state).value("final_answer");
        var response = solver.solve(q, 1L).getData();
        assertEquals(List.of(source), response.references());
        assertEquals(SolutionResponse.Status.UNVERIFIED, response.status());
        assertEquals(409, solver.solve(q, 1L).getCode());
        verify(limits, times(2)).checkPlatformLimit(eq(1L), eq("rag"), anyInt());
    }

    /** 平台模型无额度时，禁止检索和调用模型。 */
    @Test
    void quotaDenialBeforeRetrieval() throws Exception {
        var agent = mock(Agent.class);
        when(agents.primarySolutionPlan(1L)).thenReturn(new ReactAgentFactory.SolutionPlan(agent, "主模型", List.of(), true));
        doReturn(pkqb.common.Result.error(429,"额度不足")).when(limits).checkPlatformLimit(eq(1L), eq("chat"), anyInt());
        var reply = solver.solve(new SolutionRequest("求和", "short_answer", List.of(), false, false), 1L);
        assertEquals(429, reply.getCode());
        verifyNoInteractions(evidence, agent, measures);
    }

    /** 同类题必须是新题且选项可核对。候选答案保留来源，发布前仍要人工确认。 */
    @Test
    void validatesAndLabelsVariants() {
        var original = new SolutionRequest("一加一", "single_choice", List.of("一", "二"), false, false);
        String raw = """
                {"question":"三减一","options":["1","2"],"answer":"B","explanation":"三减一得二"}
                """;
        var generated = SolutionChecks.variant(json, raw, original, "加减法").getData();
        assertEquals("加减法", generated.getTopic());
        assertEquals("B", generated.getOrigin().suggestedAnswer());
        assertFalse(generated.getOrigin().confirmed());
        assertEquals(422, SolutionChecks.variant(json, raw.replace("三减一", "一加一"), original, "").getCode());
        assertEquals(422, SolutionChecks.variant(json, raw.replace("B", "C"), original, "").getCode());
        assertEquals(422, SolutionChecks.variant(json, "无结构", original, "").getCode());
    }

    /** 加载辅助模型配置失败时，保留已经消耗额度得到的首轮解答并明确复核状态。 */
    @Test
    void preservesFirstResultWhenVerificationSetupFails() throws Exception {
        var agent = mock(Agent.class);
        var state = mock(OverAllState.class);
        when(agents.primarySolutionPlan(1L)).thenReturn(new ReactAgentFactory.SolutionPlan(agent, "主模型", List.of(), true));
        when(agents.solutionPlan(1L)).thenThrow(new IllegalStateException("复核不可用"));
        when(agent.invoke(anyString(), any(RunnableConfig.class))).thenReturn(Optional.of(state));
        doReturn(Optional.of("{\"answer\":\"3\",\"explanation\":\"相加\"}")).when(state).value("final_answer");
        var reply = solver.solve(new SolutionRequest("1+2", "calculation", List.of(), false, true), 1L);
        assertEquals(200, reply.getCode());
        assertEquals("3", reply.getData().answer());
        assertEquals(SolutionResponse.Status.UNVERIFIED, reply.getData().status());
        assertTrue(reply.getData().checks().stream().anyMatch(s -> s.contains("复核未完成")));
        verify(limits).checkPlatformLimit(eq(1L), eq("chat"), anyInt());
        verify(measures).record(eq(1L), argThat(sample -> sample.rounds() == 1 && sample.units() == 1
                && sample.review() && sample.status() == SolutionResponse.Status.UNVERIFIED));
    }
}
