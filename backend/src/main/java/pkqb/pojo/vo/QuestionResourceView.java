package pkqb.pojo.vo;

import pkqb.pojo.entity.QuestionResourceEntity;

import java.time.LocalDateTime;

/**
 * 试题资源视图，显式维持对外字段，避免持久层新增列改变接口。
 * @param id 记录主键
 * @param questionId 原题主键
 * @param type 资源类型，question_image 题图、option_image 选项图、answer_image 答案图、explanation_image 解析图
 * @param label 选项字母或资源标签
 * @param url 图片地址
 * @param mimeType 资源 MIME 类型
 * @param sortOrder 资源显示顺序
 * @param createTime 创建时间，Asia/Shanghai 本地 ISO 日期时间
 * @param updateTime 修改时间，Asia/Shanghai 本地 ISO 日期时间
 * @param deleted 删除标记，0 有效、1 已删除
 */
public record QuestionResourceView(
        Long id,
        Long questionId,
        String type,
        String label,
        String url,
        String mimeType,
        Integer sortOrder,
        LocalDateTime createTime,
        LocalDateTime updateTime,
        Integer deleted) {
    /** 从已完成权限检查的试题资源记录构建响应，保留空值和旧编码。 */
    public static QuestionResourceView from(QuestionResourceEntity row) {
        if (row == null) return null;
        return new QuestionResourceView(
                row.getId(),
                row.getQuestionId(),
                row.getType(),
                row.getLabel(),
                row.getUrl(),
                row.getMimeType(),
                row.getSortOrder(),
                row.getCreateTime(),
                row.getUpdateTime(),
                row.getDeleted());
    }
}
