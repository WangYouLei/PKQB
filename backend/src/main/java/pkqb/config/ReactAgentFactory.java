package pkqb.config;

import com.alibaba.cloud.ai.graph.agent.Agent;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import pkqb.enums.ModelType;
import pkqb.pojo.entity.ModelsEntity;
import pkqb.service.UserApiKeyService;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 按当前账号的模型配置版本选择聊天、知识库或解题代理，并管理各自的缓存。 */
@Component
@Slf4j
public class ReactAgentFactory {

    private static final int MAX_CACHE_SIZE = 1000;

    private final ReactAgent chatReactAgent;
    private final ReactAgent ragReactAgent;
    private final ReactAgent simpleReactAgent;
    private final ReactAgentUserConfig reactAgentUserConfig;
    private final UserApiKeyService userApiKeyService;

    private final Map<Long, Cached<ChatPlan>> userChatAgentCache = new ConcurrentHashMap<>();
    private final Map<Long, Cached<ChatPlan>> userRagAgentCache = new ConcurrentHashMap<>();
    /** 主模型、辅助模型和回答署名共用的版本缓存。 */
    private final Map<Long, Cached<SolutionPlan>> primarySolutions = new ConcurrentHashMap<>();
    /** 显式独立复核使用的已配置协作模型组合。 */
    private final Map<Long, Cached<SolutionPlan>> solutions = new ConcurrentHashMap<>();

    /** 为同类型的各场景代理指定名称，避免注入依赖编译器保留的形参名。 */
    public ReactAgentFactory(
            @Qualifier("chatReactAgent") ReactAgent chatReactAgent,
            @Qualifier("ragReactAgent") ReactAgent ragReactAgent,
            @Qualifier("simpleReactAgent") ReactAgent simpleReactAgent,
            ReactAgentUserConfig reactAgentUserConfig,
            UserApiKeyService userApiKeyService) {
        this.chatReactAgent = chatReactAgent;
        this.ragReactAgent = ragReactAgent;
        this.simpleReactAgent = simpleReactAgent;
        this.reactAgentUserConfig = reactAgentUserConfig;
        this.userApiKeyService = userApiKeyService;
    }

    /**
     * 对话代理和计量方式作为同一缓存项失效，调用期间不再二次推断。
     * @param agent 已使用对应渠道配置创建的代理
     * @param platform 使用平台凭据时为 true
     */
    public record ChatPlan(ReactAgent agent, boolean platform) { }

    /** 分开缓存普通聊天与知识库代理。使用配置版本检查保障跨实例配置变更可见。 */
    public ChatPlan chatPlan(Long userId, boolean rag) {
        var cache = rag ? userRagAgentCache : userChatAgentCache;
        evictIfNeeded(cache);
        return cached(cache, userId, id -> {
            var selected = userApiKeyService.selectModel(id, ModelType.MAIN);
            if (selected.key() == null) return new ChatPlan(rag ? ragReactAgent : chatReactAgent, true);
            ReactAgent agent = rag ? reactAgentUserConfig.createUserRagReactAgent(selected.key(), selected.model())
                    : reactAgentUserConfig.createUserChatReactAgent(selected.key(), selected.model());
            return new ChatPlan(agent, false);
        });
    }

    /**
     * 解题期间固定的执行计划，缓存只持有构造完毕的代理和署名信息。
     * @param agent 各解题分支共用的代理，每个分支使用独立线程标识
     * @param main 主模型显示名
     * @param assistants 辅助模型显示名，顺序与代理输出一致
     * @param platform 是否由平台提供解题模型凭据
     */
    public record SolutionPlan(Agent agent, String main, List<String> assistants, boolean platform) {
        /** 防止调用期间修改署名顺序。 */
        public SolutionPlan {
            assistants = List.copyOf(assistants);
        }
    }

    /** 每次解题只解析一次配置，版本变化只影响后续的新请求。 */
    public SolutionPlan primarySolutionPlan(Long userId) {
        evictIfNeeded(primarySolutions);
        return cached(primarySolutions, userId, id -> {
            var main = userApiKeyService.selectModel(id, ModelType.MAIN);
            if (main.key() == null) return new SolutionPlan(simpleReactAgent, "主模型", List.of(), true);
            String name = main.model() == null ? "主模型" : main.model().getModelName();
            return new SolutionPlan(reactAgentUserConfig.createUserSimpleReactAgent(main.key(), main.model()),
                    name, List.of(), false);
        });
    }

    /** 用户显式请求深入核对时才启用已配置的辅助模型。 */
    public SolutionPlan solutionPlan(Long userId) {
        evictIfNeeded(solutions);
        return cached(solutions, userId, this::createSolutionPlan);
    }

    /** 用一份渠道配置构造实际代理。已选择的个人模型缺少密钥时交由配置服务拒绝调用。 */
    private SolutionPlan createSolutionPlan(Long userId) {
        var selection = userApiKeyService.selectSolution(userId);
        var main = selection.main();
        if (main.key() == null) return new SolutionPlan(simpleReactAgent, "主模型", List.of(), true);
        String name = main.model() == null ? "主模型" : main.model().getModelName();
        if (selection.assistants().isEmpty()) {
            return new SolutionPlan(reactAgentUserConfig.createUserSimpleReactAgent(main.key(), main.model()),
                    name, List.of(), false);
        }
        Map<String, String> keys = new HashMap<>();
        keys.put(main.model().getModelChannelEnum().getCode(), main.key());
        for (var assistant : selection.assistants()) {
            keys.putIfAbsent(assistant.model().getModelChannelEnum().getCode(), assistant.key());
        }
        var helpers = selection.assistants().stream().map(UserApiKeyService.Selection::model).toList();
        Agent agent = reactAgentUserConfig.createMultiModelReactAgent(keys, main.model(), helpers);
        return new SolutionPlan(agent, name, helpers.stream().map(ModelsEntity::getModelName).toList(), false);
    }

    /** 配置版本与使用该版本创建的代理。 */
    private record Cached<T>(long version, T agent) { }

    /** 缓存命中必须与当前数据库配置版本一致，构建期间发生变更则丢弃过期实例。 */
    private <T> T cached(Map<Long, Cached<T>> cache, Long userId, java.util.function.Function<Long, T> create) {
        for (int attempt = 0; attempt < 2; attempt++) {
            long version = userApiKeyService.configurationVersion(userId);
            Cached<T> result = cache.compute(userId, (id, existing) -> {
                if (existing != null && existing.version() == version) return existing;
                T agent = create.apply(id);
                return userApiKeyService.configurationVersion(id) == version ? new Cached<>(version, agent) : null;
            });
            if (result != null) return result.agent();
        }
        throw new IllegalStateException("模型配置刚刚变更，请重试");
    }

    /** 配置事务提交后立即释放旧实例，其他节点在下次读取时按配置版本失效。 */
    @org.springframework.context.event.EventListener
    public void configurationChanged(ModelConfigurationChanged changed) {
        clearUserCache(changed.userId());
    }

    /** 清除该用户当前节点的所有角色缓存。 */
    public void clearUserCache(Long userId) {
        userChatAgentCache.remove(userId);
        userRagAgentCache.remove(userId);
        primarySolutions.remove(userId);
        solutions.remove(userId);
        log.info("[ReactAgent工厂] 清除用户 {} 的 ReactAgent 缓存", userId);
    }

    private void evictIfNeeded(Map<Long, ?> cache) {
        if (cache.size() >= MAX_CACHE_SIZE) {
            log.warn("[ReactAgent工厂] 缓存已达上限({})，清除一半", cache.size());
            Iterator<Long> it = cache.keySet().iterator();
            int toRemove = MAX_CACHE_SIZE / 2;
            int removed = 0;
            while (it.hasNext() && removed < toRemove) {
                it.next();
                it.remove();
                removed++;
            }
        }
    }

}
