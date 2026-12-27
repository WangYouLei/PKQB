package pkqb.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import pkqb.ai.QuestionModelRouter;
import pkqb.config.ModelProvider;
import pkqb.config.ModelProviderFactory;
import pkqb.controller.UserApiKeyController;
import pkqb.enums.ModelChannel;
import pkqb.enums.ModelType;
import pkqb.mapper.ModelsMapper;
import pkqb.mapper.UserApiKeyMapper;
import pkqb.mapper.UserMapper;
import pkqb.pojo.dto.ModelValidationResult;
import pkqb.pojo.entity.ModelsEntity;
import pkqb.support.DatabaseFixture;
import pkqb.util.ApiKeyEncryptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 验证多渠道的角色、个人配置、接口返回结构和删除范围，模型和缓存均离线模拟。 */
class ModelChannelTest extends DatabaseFixture {

    /** 测试用的文本模型渠道。 */
    private final ModelProvider text = mock(ModelProvider.class);
    /** 测试用的视觉模型渠道。 */
    private final ModelProvider vision = mock(ModelProvider.class);
    /** 模拟缓存，用于检查事务提交时机。 */
    private final org.springframework.context.ApplicationEventPublisher events =
            mock(org.springframework.context.ApplicationEventPublisher.class);
    private final StringRedisTemplate cache = mock(StringRedisTemplate.class, RETURNS_DEEP_STUBS);
    /** 模拟已登录用户。 */
    private final MockHttpServletRequest request = new MockHttpServletRequest();
    /** 生产渠道路由。 */
    private ModelProviderFactory providers;
    /** 密钥与模型配置服务。 */
    private UserApiKeyServiceImpl service;
    /** 对外控制器。 */
    private UserApiKeyController controller;

    /** 注册支持能力不同的两个渠道，密钥只使用测试占位值。 */
    @BeforeEach
    void configureProviders() {
        request.setAttribute("userId", 1L);
        when(text.getChannel()).thenReturn("deepseek");
        when(vision.getChannel()).thenReturn("openai");
        when(vision.supportsFeature("vision")).thenReturn(true);
        providers = new ModelProviderFactory(List.of(text, vision), null, null);
        var cipher = mock(ApiKeyEncryptor.class);
        when(cipher.encrypt(anyString())).thenAnswer(call -> "test-" + call.getArgument(0));
        when(cipher.decrypt(anyString())).thenAnswer(call -> call.getArgument(0, String.class).substring(5));
        when(cache.opsForValue().get(anyString())).thenReturn(null);
        service = spy(new UserApiKeyServiceImpl(mapper(UserMapper.class), mapper(ModelsMapper.class),
                mapper(UserApiKeyMapper.class), cipher, providers, cache, new ObjectMapper().findAndRegisterModules(), transactions, events));
        controller = new UserApiKeyController(service);
        transactions.executeWithoutResult(status -> {
            service.saveApiKey(1L, ModelChannel.OPENAI, "vision-key");
            service.saveApiKey(1L, ModelChannel.DEEPSEEK, "text-key");
        });
    }

    /** 按控制器原始入参走一遍角色检查，只有外部模型的测试请求被替换。 */
    private ModelsEntity add(String name, ModelType type, ModelChannel channel) {
        doReturn(ModelValidationResult.success(type == ModelType.VISION, false)).when(service)
                .validateModel(anyString(), eq(name), eq(type.getCode()), eq(channel));
        var result = controller.addModel(request, name, type.getCode(), channel.getCode());
        assertEquals(200, result.getCode(), result.getMessage());
        return service.getUserModels(1L).stream().filter(m -> name.equals(m.getModelName())).findFirst().orElseThrow();
    }

    /** 第一项可以是视觉模型，切换主模型不得改变视觉角色。 */
    @Test
    void initialVisionRoleSurvivesSwitchAndParsingUsesItsOwnChannel() {
        var first = add("vision-demo", ModelType.VISION, ModelChannel.OPENAI);
        assertEquals(ModelType.VISION.getCode(), first.getModelType());
        assertNull(service.getMainModel(1L));
        var primary = add("text-main", ModelType.MAIN, ModelChannel.DEEPSEEK);
        var assistant = add("text-helper", ModelType.ASSISTANT, ModelChannel.DEEPSEEK);
        transactions.executeWithoutResult(status -> service.setMainModel(assistant.getId(), 1L));
        assertEquals(assistant.getId(), service.getMainModel(1L).getId());
        assertEquals(primary.getId(), service.getAssistantModels(1L).get(0).getId());
        assertEquals(first.getId(), service.getVisionModel(1L).getId());
        assertThrows(IllegalArgumentException.class, () -> service.setMainModel(first.getId(), 1L));
        var router = new QuestionModelRouter(service, providers);
        router.vision(1L);
        router.text(1L);
        verify(vision).createVisionChatModel("vision-key", "vision-demo");
        verify(text).createChatModel(eq("text-key"), argThat((ModelsEntity m) -> "text-helper".equals(m.getModelName())));
        assertThrows(IllegalArgumentException.class, () -> providers.getProvider("zhipu"));
        assertFalse(service.validateModel("demo", "model", ModelType.VISION.getCode(), ModelChannel.DEEPSEEK)
                .isSuccess());
    }

    /** 缺参、冲突参数或无效渠道都不能触发批量删除。 */
    @Test
    void deletionIsScopedAndStatusRetainsTheJsonContract() {
        add("vision-demo", ModelType.VISION, ModelChannel.OPENAI);
        add("text-main", ModelType.MAIN, ModelChannel.DEEPSEEK);
        assertEquals(400, controller.deleteApiKey(request, null, false).getCode());
        assertEquals(400, controller.deleteApiKey(request, "openai", true).getCode());
        assertEquals(400, controller.deleteApiKey(request, "unknown", false).getCode());
        var mapper = new ObjectMapper().findAndRegisterModules();
        var status = mapper.valueToTree(controller.getApiKeyStatus(request).getData());
        assertEquals(7, status.path("apiKeyStatus").size());
        assertTrue(status.at("/apiKeyStatus/openai").asBoolean());
        assertEquals(2, status.path("channels").size());
        assertEquals("text-main", status.path("mainModel").asText());
        assertFalse(status.toString().contains("-key"));
        assertEquals(200, inTransaction(() -> controller.deleteApiKey(request, "openai", false)).getCode());
        assertNull(service.getVisionModel(1L));
        assertFalse(service.hasUserOwnApiKey(1L, ModelChannel.OPENAI));
        assertEquals("text-key", service.getPlainApiKey(1L, ModelChannel.DEEPSEEK));
        assertEquals("text-main", service.getMainModel(1L).getModelName());
        assertEquals(200, inTransaction(() -> controller.deleteApiKey(request, null, true)).getCode());
        assertTrue(service.getUserModels(1L).isEmpty());
        assertFalse(service.hasUserOwnApiKey(1L));
    }

    /** 回滚不移除已提交的配置，提交成功以后才通知 Redis 清理旧值。 */
    @Test
    void cacheInvalidationRunsOnlyAfterCommit() {
        clearInvocations(cache);
        transactions.executeWithoutResult(status -> {
            service.deleteApiKey(1L, ModelChannel.OPENAI);
            verify(cache, never()).delete(anyCollection());
            status.setRollbackOnly();
        });
        verify(cache, never()).delete(anyCollection());
        assertTrue(service.hasUserOwnApiKey(1L, ModelChannel.OPENAI));
        transactions.executeWithoutResult(status -> {
            service.deleteApiKey(1L, ModelChannel.OPENAI);
            verify(cache, never()).delete(anyCollection());
        });
        verify(cache).delete(anyCollection());
        assertFalse(service.hasUserOwnApiKey(1L, ModelChannel.OPENAI));
    }

    /** 验证过程中另一次密钥更新会使旧结果失效，远程验证时不持有数据库事务。 */
    @Test
    void modelValidationIsOutsideTransactionAndStaleResultsAreRejected() {
        var model = add("before", ModelType.MAIN, ModelChannel.DEEPSEEK);
        long previous = service.configurationVersion(1L);
        doAnswer(invocation -> {
            assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
            transactions.executeWithoutResult(tx -> service.saveApiKey(1L, ModelChannel.DEEPSEEK, "changed"));
            return ModelValidationResult.success(false, false);
        }).when(service).validateModel(eq("text-key"), eq("after"), eq(ModelType.MAIN.getCode()), eq(ModelChannel.DEEPSEEK));
        var response = controller.updateModel(request, model.getId(), "after", null);
        assertEquals(409, response.getCode(), response.getMessage());
        assertEquals("before", service.getMainModel(1L).getModelName());
        assertEquals(previous + 1, service.configurationVersion(1L));
        doReturn(ModelValidationResult.success(false, false)).when(service)
                .validateModel(eq("changed"), eq("after"), eq(ModelType.MAIN.getCode()), eq(ModelChannel.DEEPSEEK));
        assertEquals(200, controller.updateModel(request, model.getId(), "after", null).getCode());
        assertEquals("after", service.getMainModel(1L).getModelName());
    }

    /** 本机失效事件只在提交后发送，回滚不提前驱逐可用配置。 */
    @Test
    void committedChangeAloneEvictsLocalAgent() {
        clearInvocations(events);
        long before = service.configurationVersion(1L);
        transactions.executeWithoutResult(tx -> {
            service.saveApiKey(1L, ModelChannel.DEEPSEEK, "rolled-back");
            verifyNoInteractions(events);
            tx.setRollbackOnly();
        });
        assertEquals(before, service.configurationVersion(1L));
        verifyNoInteractions(events);
        transactions.executeWithoutResult(tx -> service.saveApiKey(1L, ModelChannel.DEEPSEEK, "valid"));
        verify(events).publishEvent(new pkqb.config.ModelConfigurationChanged(1L));
        assertEquals(before + 1, service.configurationVersion(1L));
    }

    /** 个人主模型不替平台视觉模型免单，只有个人视觉密钥时同样按实际视觉选路。 */
    @Test
    void visionAndTextCredentialsAreIndependent() {
        var keys = mock(pkqb.service.UserApiKeyService.class);
        var routes = mock(ModelProviderFactory.class);
        var local = mock(ModelProvider.class);
        when(local.getChannel()).thenReturn("dashscope");
        when(local.supportsFeature("vision")).thenReturn(true);
        when(routes.getProvider((ModelsEntity) null)).thenReturn(local);
        var main = new ModelsEntity();
        main.setModelChannel("deepseek");
        when(keys.selectModel(1L, ModelType.MAIN)).thenReturn(new pkqb.service.UserApiKeyService.Selection(main, "personal"));
        when(keys.selectModel(1L, ModelType.VISION)).thenReturn(new pkqb.service.UserApiKeyService.Selection(null, null));
        when(routes.getProvider(main)).thenReturn(text);
        var router = new QuestionModelRouter(keys, routes);
        assertFalse(router.text(1L).platform());
        assertTrue(router.vision(1L).platform());
        var image = new ModelsEntity();
        image.setModelChannel("openai");
        when(keys.selectModel(2L, ModelType.VISION)).thenReturn(new pkqb.service.UserApiKeyService.Selection(image, "personal"));
        when(routes.getProvider(image)).thenReturn(vision);
        when(keys.selectModel(2L, ModelType.MAIN)).thenReturn(new pkqb.service.UserApiKeyService.Selection(null, null));
        assertFalse(router.vision(2L).platform());
        assertTrue(router.text(2L).platform());
    }

    /** 无须收到本机失效事件，另一实例更新的版本也会使代理及其计量方式一起更新。 */
    @Test
    void remoteConfigurationVersionInvalidatesAgentAndBillingTogether() {
        var localChat = mock(com.alibaba.cloud.ai.graph.agent.ReactAgent.class);
        var localRag = mock(com.alibaba.cloud.ai.graph.agent.ReactAgent.class);
        var personal = mock(com.alibaba.cloud.ai.graph.agent.ReactAgent.class);
        var factory = mock(pkqb.config.ReactAgentUserConfig.class);
        var agents = new pkqb.config.ReactAgentFactory(localChat, localRag, null, factory, service);
        assertTrue(agents.chatPlan(1L, false).platform());
        assertSame(localRag, agents.chatPlan(1L, true).agent());
        add("test-main", ModelType.MAIN, ModelChannel.DEEPSEEK);
        when(factory.createUserChatReactAgent(eq("text-key"), any(ModelsEntity.class))).thenReturn(personal);
        var plan = agents.chatPlan(1L, false);
        assertFalse(plan.platform());
        assertSame(personal, plan.agent());
        assertSame(plan, agents.chatPlan(1L, false));
        verify(factory).createUserChatReactAgent(eq("text-key"), any(ModelsEntity.class));
        var selected = service.selectModel(1L, ModelType.MAIN);
        assertFalse(selected.toString().contains("text-key"));
        assertFalse(new ObjectMapper().findAndRegisterModules().valueToTree(selected).toString().contains("text-key"));
        transactions.executeWithoutResult(tx -> service.deleteApiKey(1L, ModelChannel.DEEPSEEK));
        assertTrue(agents.chatPlan(1L, false).platform());
        assertSame(localChat, agents.chatPlan(1L, false).agent());
    }
    /** 主辅渠道只从同一版本中选取，配置变更后其他节点也能通过数据库版本重新构建代理。 */
    @Test
    void solutionAgentAndAttributionShareOneConfiguration() {
        add("main", ModelType.MAIN, ModelChannel.DEEPSEEK);
        var helper = add("helper", ModelType.ASSISTANT, ModelChannel.OPENAI);
        var factory = mock(pkqb.config.ReactAgentUserConfig.class);
        var agent = mock(com.alibaba.cloud.ai.graph.agent.Agent.class);
        var replacement = mock(com.alibaba.cloud.ai.graph.agent.ReactAgent.class);
        var agents = new pkqb.config.ReactAgentFactory(null, null, null, factory, service);
        when(factory.createMultiModelReactAgent(anyMap(), any(), anyList())).thenReturn(agent);
        when(factory.createUserSimpleReactAgent(eq("text-key"), any(ModelsEntity.class))).thenReturn(replacement);
        var first = agents.solutionPlan(1L);
        assertSame(agent, first.agent());
        assertFalse(first.platform());
        assertEquals("main", first.main());
        assertEquals(List.of("helper"), first.assistants());
        assertSame(first, agents.solutionPlan(1L));
        verify(factory).createMultiModelReactAgent(eq(java.util.Map.of("deepseek", "text-key", "openai", "vision-key")),
                any(), anyList());
        transactions.executeWithoutResult(tx -> service.deleteUserModel(helper.getId(), 1L));
        assertSame(replacement, agents.solutionPlan(1L).agent());
        assertEquals(List.of("helper"), first.assistants());
    }
}
