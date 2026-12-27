package pkqb.pojo.vo;

import pkqb.pojo.entity.QuestionEntity;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 试卷题目视图，显式维持对外字段，避免持久层新增列改变接口。
 * @param id 记录主键
 * @param rubricId 所属试卷主键
 * @param orderIndex 题目在卷内的顺序，从 1 开始
 * @param questionText 原始题干及数学表达式
 * @param questionType 题型编码，见 pkqb.enums.RubricQuestionTypeEnum
 * @param optionsJson 按选项顺序保存的 JSON 字符串，保留空选项
 * @param answer 标准答案
 * @param explanation 解析正文
 * @param calculationStepsJson 按顺序排列的计算步骤 JSON 字符串
 * @param createTime 创建时间，Asia/Shanghai 本地 ISO 日期时间
 * @param updateTime 修改时间，Asia/Shanghai 本地 ISO 日期时间
 * @param deleted 删除标记，0 有效、1 已删除
 * @param resources 按顺序排列的题目、选项及解答资源
 */
public record QuestionView(
        Long id,
        Long rubricId,
        Integer orderIndex,
        String questionText,
        String questionType,
        String optionsJson,
        String answer,
        String explanation,
        String calculationStepsJson,
        LocalDateTime createTime,
        LocalDateTime updateTime,
        Integer deleted,
        List<QuestionResourceView> resources) {
    /** 从已完成权限检查的试卷题目记录构建响应，保留空值和旧编码。 */
    public static QuestionView from(QuestionEntity row) {
        if (row == null) return null;
        return new QuestionView(
                row.getId(),
                row.getRubricId(),
                row.getOrderIndex(),
                row.getQuestionText(),
                row.getQuestionType(),
                row.getOptionsJson(),
                row.getAnswer(),
                row.getExplanation(),
                row.getCalculationStepsJson(),
                row.getCreateTime(),
                row.getUpdateTime(),
                row.getDeleted(),
                row.getResources() == null ? null : row.getResources().stream().map(QuestionResourceView::from).toList());
    }
}
