package pkqb.ai;

import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.stereotype.Service;
import pkqb.config.ModelProvider;
import pkqb.config.ModelProviderFactory;
import pkqb.enums.ModelType;
import pkqb.pojo.entity.ModelsEntity;
import pkqb.service.UserApiKeyService;

/** 题目解析按任务选择主模型或视觉模型，密钥和调用端点始终属于同一渠道。 */
@Service
@RequiredArgsConstructor
public class QuestionModelRouter {
    /** 个人模型与各渠道密钥。 */
    private final UserApiKeyService keys;
    /** 与设置页模型校验共用的服务商注册表。 */
    private final ModelProviderFactory providers;

    /**
     * 同一任务分片共用已选定客户端和凭据来源，计划不单独持有明文密钥。
     * @param client 本次使用的模型客户端
     * @param channel 实际模型渠道
     * @param platform true 表示使用平台凭据，false 表示使用个人凭据
     */
    public record Plan(ChatModel client, String channel, boolean platform) { }

    /** 创建文本解析模型。只有未配置主模型时才允许使用默认渠道。 */
    public Plan text(Long userId) {
        var selection = keys.selectModel(userId, ModelType.MAIN);
        ModelsEntity model = selection.model();
        ModelProvider provider = providers.getProvider(model);
        String key = selection.key();
        ChatModel client = key == null ? provider.createLocalChatModel() : provider.createChatModel(key, model);
        return new Plan(client, provider.getChannel(), key == null);
    }

    /** 视觉模型使用自己的渠道凭据，不能根据文本模型推断计费方式。 */
    public Plan vision(Long userId) {
        var selection = keys.selectModel(userId, ModelType.VISION);
        ModelsEntity model = selection.model();
        ModelProvider provider = providers.getProvider(model);
        if (!provider.supportsFeature("vision")) throw new IllegalArgumentException("当前渠道不支持视觉解析");
        String key = selection.key();
        ChatModel client = key == null ? provider.createVisionChatModel()
                : provider.createVisionChatModel(key, model == null ? provider.getDefaultVisionModel() : model.getModelName());
        return new Plan(client, provider.getChannel(), key == null);
    }
}
