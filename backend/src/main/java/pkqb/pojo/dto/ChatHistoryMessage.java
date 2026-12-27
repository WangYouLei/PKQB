package pkqb.pojo.dto;

/**
 * 历史消息视图，保留原字段，额外返回可用于重新生成和删除的稳定标识。
 * @param id 消息标识，旧记录由原始存储内容确定
 * @param role user 用户、assistant 模型、unknown 无法识别的历史记录
 * @param content 消息正文
 * @param timestamp UTC Unix 时间戳，单位毫秒
 */
public record ChatHistoryMessage(String id, String role, String content, long timestamp) {
}
