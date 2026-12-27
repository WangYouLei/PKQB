package pkqb.pojo.dto;

/**
 * 当前用户错题本统计。
 * @param totalCount 错题总数
 * @param todayReviewCount 截至今天到期且尚未完全掌握的题数
 * @param masteredCount 已完全掌握的题数
 * @param learningCount 未完全掌握的题数
 */
public record WrongQuestionStats(long totalCount, long todayReviewCount, long masteredCount, long learningCount) {
}
