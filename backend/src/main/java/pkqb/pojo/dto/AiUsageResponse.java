package pkqb.pojo.dto;

/**
 * 当日 AI 使用额度。
 * @param hasOwnApiKey 是否使用个人密钥
 * @param used 当日已用次数，个人密钥模式返回 0
 * @param limit 每日上限，-1 不限次数
 * @param remaining 剩余次数，-1 不限次数
 */
public record AiUsageResponse(boolean hasOwnApiKey, long used, int limit, long remaining) {
}
