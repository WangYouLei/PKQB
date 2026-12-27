package pkqb.pojo.dto;

import pkqb.pojo.vo.ModelView;

import java.util.List;

/**
 * 个人密钥与模型状态，仅返回配置状态，不暴露密钥原文或密文。
 * @param apiKeyStatus 各渠道是否已保存密钥，字段名沿用历史渠道编码
 * @param configuredChannels 已配置密钥的渠道编码列表
 * @param hasOwnApiKey 是否已有任意个人密钥
 * @param currentMode 文本模型使用模式，LOCAL 平台、PERSONAL 个人
 * @param hasRateLimit 当前文本模型是否使用平台限额
 * @param mainModel 主模型名称
 * @param assistantModels 辅助模型列表
 * @param visionModel 视觉模型
 * @param allModels 全部模型配置
 * @param modelCount 已配置模型数量
 * @param maxModelCount 可配置的模型总数上限
 * @param canAddModel 是否仍有可用名额
 * @param supportsMultiModel 是否可使用多模型协作
 * @param channels 服务端实际注册的渠道能力
 */
public record ApiKeyStatusResponse(ChannelStatus apiKeyStatus, List<String> configuredChannels,
                                   boolean hasOwnApiKey, String currentMode, boolean hasRateLimit,
                                   String mainModel, List<ModelView> assistantModels, ModelView visionModel,
                                   List<ModelView> allModels, int modelCount, int maxModelCount,
                                   boolean canAddModel, boolean supportsMultiModel, List<Channel> channels) {
    /**
     * 各渠道密钥是否已配置，保留未注册渠道的历史状态供清理。
     * @param dashscope 阿里云百炼
     * @param openai OpenAI 兼容接口
     * @param deepseek DeepSeek
     * @param zhipu 智谱 GLM
     * @param kimi 月之暗面
     * @param wenxin 百度文心
     * @param hunyuan 腾讯混元
     */
    public record ChannelStatus(boolean dashscope, boolean openai, boolean deepseek, boolean zhipu,
                                boolean kimi, boolean wenxin, boolean hunyuan) {
    }

    /**
     * 可用渠道及其能力。
     * @param value 渠道编码，见 pkqb.enums.ModelChannel
     * @param label 渠道中文名称
     * @param vision 是否支持视觉解析
     */
    public record Channel(String value, String label, boolean vision) {
    }
}
