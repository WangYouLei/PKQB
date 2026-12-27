package pkqb.pojo.dto;

import java.time.LocalDateTime;

/**
 * 用户近期上传任务，不包含原件路径和解析正文。
 * @param taskId 任务标识
 * @param fileName 上传文件名
 * @param status RUNNING 处理中、SUCCESS 成功、FAILED 失败
 * @param message 当前进度或结果提示
 * @param createTime 登记时间，Asia/Shanghai，格式 yyyy-MM-dd'T'HH:mm:ss
 */
public record RecentUpload(String taskId, String fileName, String status, String message, LocalDateTime createTime) { }
