package pkqb.pojo.vo;

import pkqb.pojo.entity.RubricEntity;
import pkqb.util.HtmlEscapeUtil;

import java.time.LocalDateTime;

/**
 * 试卷摘要视图，显式维持对外字段，避免持久层新增列改变接口。
 * @param id 记录主键
 * @param title 试卷标题
 * @param className 班级名称
 * @param classId 班级主键，未关联时为空
 * @param questionVersion 试卷题目修订号
 * @param createId 试卷作者主键
 * @param createStudentNo 作者创建试卷时的学号
 * @param isPrivate 是否仅作者可见，true 私有、false 班级公开
 * @param questionCount 试卷有效题目数
 * @param createTime 创建时间，Asia/Shanghai 本地 ISO 日期时间
 * @param updateTime 修改时间，Asia/Shanghai 本地 ISO 日期时间
 * @param deleted 删除标记，0 有效、1 已删除
 * @param creatorName 作者显示名称
 */
public record RubricView(
        Long id,
        String title,
        String className,
        Integer classId,
        Long questionVersion,
        Long createId,
        String createStudentNo,
        Boolean isPrivate,
        Integer questionCount,
        LocalDateTime createTime,
        LocalDateTime updateTime,
        Integer deleted,
        String creatorName) {
    /** 从已完成权限检查的试卷摘要记录构建响应，保留空值和旧编码。 */
    public static RubricView from(RubricEntity row) {
        if (row == null) return null;
        return new RubricView(
                row.getId(),
                HtmlEscapeUtil.unescape(row.getTitle()),
                HtmlEscapeUtil.unescape(row.getClassName()),
                row.getClassId(),
                row.getQuestionVersion(),
                row.getCreateId(),
                row.getCreateStudentNo(),
                row.getIsPrivate(),
                row.getQuestionCount(),
                row.getCreateTime(),
                row.getUpdateTime(),
                row.getDeleted(),
                row.getCreatorName());
    }
}
