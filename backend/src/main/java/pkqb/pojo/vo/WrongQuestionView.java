package pkqb.pojo.vo;

import pkqb.pojo.entity.WrongQuestionEntity;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 错题和复习卡视图，显式维持对外字段，避免持久层新增列改变接口。
 * @param id 记录主键
 * @param userId 所属用户主键
 * @param questionId 原题主键
 * @param rubricId 所属试卷主键
 * @param questionText 原始题干及数学表达式
 * @param questionType 题型编码，见 pkqb.enums.RubricQuestionTypeEnum
 * @param optionsJson 按选项顺序保存的 JSON 字符串，保留空选项
 * @param answer 标准答案
 * @param explanation 解析正文
 * @param calculationStepsJson 按顺序排列的计算步骤 JSON 字符串
 * @param sourceVersion 最近一次错答时的试卷版本，历史记录可能为空
 * @param userAnswer 最近一次作答内容
 * @param wrongCount 累计答错次数
 * @param correctCount 复习累计答对次数
 * @param consecutiveCorrect 最近一次出错后连续答对次数
 * @param easeFactor 复习易度因子，最低 1.3
 * @param intervalDays 复习间隔，单位天
 * @param nextReviewDate 下次复习日期，Asia/Shanghai，格式 yyyy-MM-dd
 * @param lastReviewTime 上次复习时间，Asia/Shanghai 本地 ISO 日期时间
 * @param masteryLevel 掌握程度，0 未掌握、1 初步掌握、2 基本掌握、3 完全掌握
 * @param createTime 创建时间，Asia/Shanghai 本地 ISO 日期时间
 * @param updateTime 修改时间，Asia/Shanghai 本地 ISO 日期时间
 * @param rubricTitle 试卷标题
 * @param resources 按顺序排列的题目、选项及解答资源
 */
public record WrongQuestionView(
        Long id,
        Long userId,
        Long questionId,
        Long rubricId,
        String questionText,
        String questionType,
        String optionsJson,
        String answer,
        String explanation,
        String calculationStepsJson,
        Long sourceVersion,
        String userAnswer,
        Integer wrongCount,
        Integer correctCount,
        Integer consecutiveCorrect,
        Double easeFactor,
        Integer intervalDays,
        LocalDate nextReviewDate,
        LocalDateTime lastReviewTime,
        Integer masteryLevel,
        LocalDateTime createTime,
        LocalDateTime updateTime,
        String rubricTitle,
        List<QuestionResourceView> resources) {
    /** 从已完成权限检查的错题和复习卡记录构建响应，保留空值和旧编码。 */
    public static WrongQuestionView from(WrongQuestionEntity row) {
        if (row == null) return null;
        return new WrongQuestionView(
                row.getId(),
                row.getUserId(),
                row.getQuestionId(),
                row.getRubricId(),
                row.getQuestionText(),
                row.getQuestionType(),
                row.getOptionsJson(),
                row.getAnswer(),
                row.getExplanation(),
                row.getCalculationStepsJson(),
                row.getSourceVersion(),
                row.getUserAnswer(),
                row.getWrongCount(),
                row.getCorrectCount(),
                row.getConsecutiveCorrect(),
                row.getEaseFactor(),
                row.getIntervalDays(),
                row.getNextReviewDate(),
                row.getLastReviewTime(),
                row.getMasteryLevel(),
                row.getCreateTime(),
                row.getUpdateTime(),
                row.getRubricTitle(),
                row.getResources() == null ? null : row.getResources().stream().map(QuestionResourceView::from).toList());
    }
}
