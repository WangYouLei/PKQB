package pkqb.config;

/**
 * 模型和渠道凭据变更成功后发布的本机缓存失效通知。
 * @param userId 需要释放旧智能体的用户主键
 */
public record ModelConfigurationChanged(Long userId) { }
