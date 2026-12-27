package pkqb.pojo.vo;

import pkqb.pojo.entity.NotificationEntity;

import java.time.LocalDateTime;

/**
 * 通知列表项视图，显式维持对外字段，避免持久层新增列改变接口。
 * @param id 记录主键
 * @param userId 所属用户主键
 * @param taskId 关联上传或解析任务标识，其他通知可为空
 * @param type 通知编码，RUBRIC_PARSE 或 KNOWLEDGE_UPLOAD 加 COMPLETE／FAILED 表示解析或录入结果，HTML_GENERATE_COMPLETE 表示导出完成
 * @param title 通知标题
 * @param message 通知正文
 * @param isRead 阅读状态，true 已读、false 未读
 * @param createTime 创建时间，Asia/Shanghai 本地 ISO 日期时间
 */
public record NotificationView(
        Long id,
        Long userId,
        String taskId,
        String type,
        String title,
        String message,
        Boolean isRead,
        LocalDateTime createTime) {
    /** 从已完成权限检查的通知列表项记录构建响应，保留空值和旧编码。 */
    public static NotificationView from(NotificationEntity row) {
        if (row == null) return null;
        return new NotificationView(
                row.getId(),
                row.getUserId(),
                row.getTaskId(),
                row.getType(),
                row.getTitle(),
                row.getMessage(),
                row.getIsRead(),
                row.getCreateTime());
    }
}
