package pkqb.pojo.vo;

import pkqb.enums.ModelChannel;
import pkqb.pojo.entity.ModelsEntity;

import java.time.LocalDateTime;

/**
 * 模型配置视图，显式维持对外字段，避免持久层新增列改变接口。
 * @param id 记录主键
 * @param userId 所属用户主键
 * @param modelName 供应商的模型名称
 * @param modelType 角色编码，见 pkqb.enums.ModelType
 * @param modelChannel 渠道编码，见 pkqb.enums.ModelChannel
 * @param multiModel 是否启用多模态端点，true 启用、false 关闭
 * @param enableThinking 是否开启思考模式，true 开启、false 关闭，空值沿用供应商默认配置
 * @param createTime 创建时间，Asia/Shanghai 本地 ISO 日期时间
 * @param updateTime 修改时间，Asia/Shanghai 本地 ISO 日期时间
 * @param modelChannelEnum 与渠道编码对应的枚举名，兼容历史客户端
 */
public record ModelView(
        Long id,
        Long userId,
        String modelName,
        Integer modelType,
        String modelChannel,
        Boolean multiModel,
        Boolean enableThinking,
        LocalDateTime createTime,
        LocalDateTime updateTime,
        ModelChannel modelChannelEnum) {
    /** 从已完成权限检查的模型配置记录构建响应，保留空值和旧编码。 */
    public static ModelView from(ModelsEntity row) {
        if (row == null) return null;
        return new ModelView(
                row.getId(),
                row.getUserId(),
                row.getModelName(),
                row.getModelType(),
                row.getModelChannel(),
                row.getMultiModel(),
                row.getEnableThinking(),
                row.getCreateTime(),
                row.getUpdateTime(),
                row.getModelChannelEnum());
    }
}
