package pkqb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import pkqb.config.NotificationSseManager;
import pkqb.mapper.NotificationMapper;
import pkqb.pojo.entity.NotificationEntity;

import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {

    /**
     * 浏览器接收的实时通知，字段名兼容已有的 SSE 订阅端。
     *
     * @param id 通知主键，持久化失败时为空
     * @param type 通知业务类型，沿用各通知方法的类型编码
     * @param title 通知标题
     * @param message 通知正文
     * @param timestamp 发送时间，Asia/Shanghai，ISO 本地日期时间格式
     * @param read 新消息是否已读
     * @param taskId 上传或解析任务号，其他通知为空
     */
    private record NotificationEvent(Long id, String type, String title, String message,
                                     String timestamp, boolean read, String taskId) {
    }

    private final NotificationSseManager sseManager;
    private final NotificationMapper notificationMapper;
    private final ObjectMapper objectMapper;

    /** 支持不关联任务的普通提醒。 */
    public void notify(Long userId, String type, String title, String message) {
        notify(userId, type, title, message, null);
    }

    /** 先持久化通知，再向在线用户推送相同的任务号。 */
    private void notify(Long userId, String type, String title, String message, String taskId) {
        // 1. 保存到数据库
        NotificationEntity entity = new NotificationEntity();
        entity.setUserId(userId);
        entity.setType(type);
        entity.setTitle(title);
        entity.setMessage(message);
        entity.setTaskId(taskId);
        entity.setIsRead(false);
        entity.setCreateTime(LocalDateTime.now());
        try {
            notificationMapper.insert(entity);
        } catch (Exception e) {
            log.error("[通知] 保存到数据库失败, userId={}, type={}，异常类型={}", userId, type, e.getClass().getSimpleName());
        }

        // 2. SSE 实时推送
        try {
            NotificationEvent payload = new NotificationEvent(entity.getId(), type, title, message,
                    entity.getCreateTime().toString(), false, taskId);
            String json = objectMapper.writeValueAsString(payload);
            boolean sent = sseManager.sendToUser(userId, json);

            if (sent) {
                log.info("[通知推送] userId={}, type={}, title={}", userId, type, title);
            } else {
                log.info("[通知推送] 本次未推送到在线设备，userId={}, type={}", userId, type);
            }
        } catch (JsonProcessingException e) {
            log.error("[通知推送] JSON序列化失败, userId={}, type={}，异常类型={}", userId, type, e.getClass().getSimpleName());
        }
    }

    /** 仅在当前执行编号已提交终态后发送一次提醒。 */
    public void notifyUpload(Long userId, String taskId, pkqb.enums.TaskKind kind, boolean success, String message) {
        boolean paper = kind == pkqb.enums.TaskKind.PAPER;
        String type = (paper ? "RUBRIC_PARSE_" : "KNOWLEDGE_UPLOAD_") + (success ? "COMPLETE" : "FAILED");
        String title = (paper ? "题目解析" : "知识库上传") + (success ? "完成" : "失败");
        notify(userId, type, title, message, taskId);
    }

    /** 通知用户 HTML 导出件已完成。 */
    public void notifyHtmlGenerateComplete(Long userId, String rubricTitle) {
        notify(userId, "HTML_GENERATE_COMPLETE", "HTML生成完成",
                "试卷「" + rubricTitle + "」HTML 文件已生成，请在文件列表中查看");
    }

    /** 按用户查询最近的通知。 */
    public List<NotificationEntity> getNotifications(Long userId) {
        LambdaQueryWrapper<NotificationEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(NotificationEntity::getUserId, userId)
               .orderByDesc(NotificationEntity::getCreateTime, NotificationEntity::getId)
               .last("LIMIT 100");
        return notificationMapper.selectList(wrapper);
    }

    public void markAsRead(Long notificationId, Long userId) {
        NotificationEntity entity = notificationMapper.selectById(notificationId);
        if (entity == null) {
            throw new IllegalArgumentException("通知不存在");
        }
        if (!entity.getUserId().equals(userId)) {
            throw new IllegalArgumentException("无权操作");
        }
        entity.setIsRead(true);
        notificationMapper.updateById(entity);
    }

    public void markAllAsRead(Long userId) {
        LambdaUpdateWrapper<NotificationEntity> wrapper = new LambdaUpdateWrapper<>();
        wrapper.eq(NotificationEntity::getUserId, userId)
               .eq(NotificationEntity::getIsRead, false)
               .set(NotificationEntity::getIsRead, true);
        notificationMapper.update(null, wrapper);
    }

    public void deleteNotification(Long notificationId, Long userId) {
        NotificationEntity entity = notificationMapper.selectById(notificationId);
        if (entity == null) {
            throw new IllegalArgumentException("通知不存在");
        }
        if (!entity.getUserId().equals(userId)) {
            throw new IllegalArgumentException("无权操作");
        }
        notificationMapper.deleteById(notificationId);
    }

    public void clearAll(Long userId) {
        LambdaQueryWrapper<NotificationEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(NotificationEntity::getUserId, userId);
        notificationMapper.delete(wrapper);
    }
}
