package pkqb.documents;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pkqb.common.Result;
import pkqb.enums.TaskKind;
import pkqb.enums.TaskState;
import pkqb.mapper.ProcessingTaskMapper;
import pkqb.mapper.UserMapper;
import pkqb.pojo.dto.AiRubric;
import pkqb.pojo.dto.RecentUpload;
import pkqb.pojo.dto.RubricParseTaskStatus;
import pkqb.pojo.entity.ProcessingTaskEntity;
import pkqb.service.NotificationService;
import pkqb.service.OssService;

import java.time.LocalDateTime;
import java.util.List;

/** 持久化任务状态机。领取、续期和提交均核对执行编号，只有持有有效租约的工作线程可以发布。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TaskLedger {
    /** 租约有效期，单位秒，执行器每 30 秒续约。 */
    private static final int LEASE_SECONDS = 180;
    /** 最多允许三次领取，仅在尚未发起外部调用时自动重试。 */
    private static final int MAX_ATTEMPTS = 3;
    /** 任务状态和执行权的持久化入口。 */
    private final ProcessingTaskMapper tasks;
    /** 延迟执行时重新检查上传账号，避免注销后继续执行。 */
    private final UserMapper users;
    private final TransactionTemplate transactions;
    private final FileLifecycle files;
    private final OssService storage;
    private final ObjectMapper json;
    private final NotificationService notifications;

    /** 从排队记录中领取一个到期任务。多实例可以竞争读取，只有条件更新成功者执行。 */
    public ProcessingTaskEntity claim() {
        LocalDateTime now = LocalDateTime.now();
        List<ProcessingTaskEntity> candidates = tasks.selectList(new LambdaQueryWrapper<ProcessingTaskEntity>()
                .eq(ProcessingTaskEntity::getStatus, TaskState.QUEUED)
                .le(ProcessingTaskEntity::getNextRunTime, now)
                .orderByAsc(ProcessingTaskEntity::getNextRunTime, ProcessingTaskEntity::getCreateTime).last("LIMIT 3"));
        for (var row : candidates) {
            int attempt = row.getAttempt() + 1;
            int updated = tasks.update(null, match(row).le(ProcessingTaskEntity::getNextRunTime, now)
                    .set(ProcessingTaskEntity::getAttempt, attempt)
                    .set(ProcessingTaskEntity::getStatus, TaskState.RUNNING)
                    .set(ProcessingTaskEntity::getLeaseUntil, now.plusSeconds(LEASE_SECONDS))
                    .set(ProcessingTaskEntity::getMessage, "正在读取原件"));
            if (updated == 1) {
                row.setAttempt(attempt);
                row.setStatus(TaskState.RUNNING);
                if (users.activeIdentity(row.getUserId()) == null) {
                    finish(active(row), false, "上传账号已失效，任务已终止", null);
                    continue;
                }
                log.info("上传任务开始 taskId={} kind={} attempt={} ageMs={}", row.getTaskId(), row.getKind(), attempt,
                        Math.max(0, java.time.Duration.between(row.getCreateTime(), now).toMillis()));
                return row;
            }
        }
        return null;
    }

    /** 绑定数据库中的原状态与本次执行编号，不允许过期工作线程覆盖新一轮结果。 */
    private LambdaUpdateWrapper<ProcessingTaskEntity> match(ProcessingTaskEntity row) {
        return new LambdaUpdateWrapper<ProcessingTaskEntity>()
                .eq(ProcessingTaskEntity::getTaskId, row.getTaskId())
                .eq(ProcessingTaskEntity::getStatus, row.getStatus())
                .eq(ProcessingTaskEntity::getAttempt, row.getAttempt())
                .set(ProcessingTaskEntity::getUpdateTime, LocalDateTime.now());
    }

    /** 过期租约不能通过迟到的心跳复活。 */
    private LambdaUpdateWrapper<ProcessingTaskEntity> active(ProcessingTaskEntity row) {
        if (row.getStatus() != TaskState.RUNNING) throw new IllegalStateException("任务尚未领取");
        return match(row).gt(ProcessingTaskEntity::getLeaseUntil, LocalDateTime.now());
    }

    /** 续期时保留原进度，仅在执行期间延长租约。 */
    public boolean renew(ProcessingTaskEntity row) {
        if (users.activeIdentity(row.getUserId()) == null) return false;
        return tasks.update(null, active(row).set(ProcessingTaskEntity::getLeaseUntil,
                LocalDateTime.now().plusSeconds(LEASE_SECONDS))) == 1;
    }

    /** 保存不含原文的阶段提示，进度写入故障不允许把任务误报为成功。 */
    public void progress(ProcessingTaskEntity row, String message) {
        try {
            if (tasks.update(null, active(row).set(ProcessingTaskEntity::getMessage, shortMessage(message))) != 1) {
                throw new IllegalStateException("任务执行权已过期");
            }
        } catch (org.springframework.dao.DataAccessException ex) {
            // 进度提示允许延后。丢弃已完成的分片会触发不必要的模型重试，最终发布仍须校验租约。
            log.warn("暂时无法记录解析进度，taskId={}", row.getTaskId());
        }
    }

    /** 外部调用前持久标记。即使进程此后中断，也不会重放结果未知的付费请求。 */
    public void markExternal(ProcessingTaskEntity row) {
        if (users.activeIdentity(row.getUserId()) == null) throw new IllegalStateException("上传账号已失效");
        if (tasks.update(null, active(row).set(ProcessingTaskEntity::getExternalStarted, true)) != 1) {
            throw new IllegalStateException("任务执行权已过期");
        }
        row.setExternalStarted(true);
    }

    /** 同一数据库短事务发布知识库文件和任务结果，任一条件失败则全部回滚。 */
    public void publishKnowledge(ProcessingTaskEntity row, Long fileId, String message) {
        transactions.executeWithoutResult(tx -> {
            if (row.getKind() != TaskKind.KNOWLEDGE || !finish(active(row), true, message, null)
                    || !files.publish(fileId)) throw new IllegalStateException("知识库任务已变化，文件未发布");
        });
        notifyResult(row, true, message);
    }

    /** 试卷草稿与成功状态使用同一条更新，旧执行者返回 false 且不发通知。 */
    public boolean publishPaper(ProcessingTaskEntity row, String message, List<AiRubric> questions) {
        if (row.getKind() != TaskKind.PAPER || questions == null || questions.isEmpty()) return false;
        try {
            String draft = json.writeValueAsString(questions);
            if (!finish(active(row), true, message, draft)) return false;
            notifyResult(row, true, message);
            return true;
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("解析结果保存失败", ex);
        }
    }

    /** 对当前执行者提交失败终态，任务不再重试。 */
    public void fail(ProcessingTaskEntity row, String message) {
        if (finish(active(row), false, message, null)) notifyResult(row, false, message);
    }

    /** 无论成败都沿用原接口的两小时结果保留期。 */
    private boolean finish(LambdaUpdateWrapper<ProcessingTaskEntity> condition, boolean success, String message, String draft) {
        return tasks.update(null, condition.set(ProcessingTaskEntity::getStatus, success ? TaskState.SUCCESS : TaskState.FAILED)
                .set(ProcessingTaskEntity::getMessage, shortMessage(message)).set(ProcessingTaskEntity::getResultJson, draft)
                .set(ProcessingTaskEntity::getLeaseUntil, null).set(ProcessingTaskEntity::getNextRunTime, null)
                .set(ProcessingTaskEntity::getExpireTime, LocalDateTime.now().plusHours(2))) == 1;
    }

    /** 原件读取失败或租约超时后，仅对明确尚未调用模型和索引的任务做有限退避。 */
    public void retryRead(ProcessingTaskEntity row) {
        retryOrFail(row, active(row));
    }

    /** 领取和外部调用标记均须保持不变，避免扫描与任务状态变更竞态。 */
    private void retryOrFail(ProcessingTaskEntity row, LambdaUpdateWrapper<ProcessingTaskEntity> condition) {
        condition.eq(ProcessingTaskEntity::getExternalStarted, row.getExternalStarted());
        if (!row.getExternalStarted() && row.getAttempt() < MAX_ATTEMPTS) {
            tasks.update(null, condition.set(ProcessingTaskEntity::getStatus, TaskState.QUEUED)
                    .set(ProcessingTaskEntity::getLeaseUntil, null)
                    .set(ProcessingTaskEntity::getMessage, "原件读取中断，稍后重试")
                    .set(ProcessingTaskEntity::getNextRunTime, LocalDateTime.now().plusSeconds(5L * row.getAttempt())));
            return;
        }
        String reason = row.getExternalStarted() ? "执行中断，外部调用结果未知，未自动重复调用" : "多次读取原件失败，请重新上传";
        if (finish(condition, false, reason, null)) notifyResult(row, false, reason);
    }

    /** 防止外部错误正文或私密文件内容成为任务提示。 */
    private String shortMessage(String message) {
        if (message == null || message.isBlank()) return "任务处理结束";
        return message.substring(0, Math.min(500, message.length()));
    }

    /** 通知是已提交任务的附加提示，投递异常不回滚任务、不重复发布。 */
    private void notifyResult(ProcessingTaskEntity row, boolean success, String message) {
        try {
            notifications.notifyUpload(row.getUserId(), row.getTaskId(), row.getKind(), success,
                    "「" + row.getFileName() + "」" + shortMessage(message));
        } catch (RuntimeException ex) {
            log.warn("任务通知失败，taskId={}", row.getTaskId());
        }
    }

    /** 回收未完成接收和失去心跳的任务，避免被对象存储清理阻塞。 */
    @Scheduled(fixedDelay = 60_000)
    public void recover() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime cutoff = now.minusMinutes(30);
        for (var row : tasks.selectList(new LambdaQueryWrapper<ProcessingTaskEntity>()
                .eq(ProcessingTaskEntity::getStatus, TaskState.RECEIVING).lt(ProcessingTaskEntity::getCreateTime, cutoff))) {
            if (finish(match(row), false, "文件接收超时，请重新上传", null)) notifyResult(row, false, "文件接收超时，请重新上传");
        }
        for (var row : tasks.selectList(new LambdaQueryWrapper<ProcessingTaskEntity>()
                .eq(ProcessingTaskEntity::getStatus, TaskState.RUNNING).le(ProcessingTaskEntity::getLeaseUntil, now))) {
            retryOrFail(row, match(row).le(ProcessingTaskEntity::getLeaseUntil, now));
        }
    }

    /** 独立清理终态原件和过期草稿，失败时保留对象键，供下一轮重试。 */
    @Scheduled(fixedDelay = 60_000)
    public void cleanup() {
        LocalDateTime now = LocalDateTime.now();
        var cleanup = new LambdaQueryWrapper<ProcessingTaskEntity>()
                .select(ProcessingTaskEntity::getTaskId, ProcessingTaskEntity::getSourceKey)
                .in(ProcessingTaskEntity::getStatus, TaskState.SUCCESS, TaskState.FAILED)
                .isNotNull(ProcessingTaskEntity::getSourceKey).orderByAsc(ProcessingTaskEntity::getUpdateTime).last("LIMIT 60");
        for (var row : tasks.selectList(cleanup)) {
            try {
                storage.deleteOrThrow(row.getSourceKey());
                tasks.update(null, new LambdaUpdateWrapper<ProcessingTaskEntity>()
                        .eq(ProcessingTaskEntity::getTaskId, row.getTaskId()).eq(ProcessingTaskEntity::getSourceKey, row.getSourceKey())
                        .set(ProcessingTaskEntity::getSourceKey, null));
            } catch (RuntimeException ex) {
                log.warn("暂存原件清理失败，稍后重试，taskId={}", row.getTaskId());
                tasks.update(null, new LambdaUpdateWrapper<ProcessingTaskEntity>()
                        .eq(ProcessingTaskEntity::getTaskId, row.getTaskId()).set(ProcessingTaskEntity::getUpdateTime, now));
            }
        }
        tasks.delete(new LambdaQueryWrapper<ProcessingTaskEntity>().le(ProcessingTaskEntity::getExpireTime, now)
                .isNull(ProcessingTaskEntity::getSourceKey));
        tasks.update(null, new LambdaUpdateWrapper<ProcessingTaskEntity>().le(ProcessingTaskEntity::getExpireTime, now)
                .isNotNull(ProcessingTaskEntity::getResultJson).set(ProcessingTaskEntity::getResultJson, null));
    }

    /** 不暴露其他用户或其他类型的任务是否存在。 */
    private LambdaQueryWrapper<ProcessingTaskEntity> visible(Long userId, TaskKind kind) {
        return new LambdaQueryWrapper<ProcessingTaskEntity>().eq(ProcessingTaskEntity::getUserId, userId)
                .eq(ProcessingTaskEntity::getKind, kind)
                .and(q -> q.isNull(ProcessingTaskEntity::getExpireTime).or().gt(ProcessingTaskEntity::getExpireTime, LocalDateTime.now()));
    }

    /** 兼容原任务接口的三种状态值。 */
    private String status(ProcessingTaskEntity row) {
        return row.getStatus().terminal() ? row.getStatus().name() : RubricParseTaskStatus.STATUS_RUNNING;
    }

    /** 获取当前用户最近十次上传，不读取大字段和原件路径。 */
    public List<RecentUpload> recent(Long userId, TaskKind kind) {
        return tasks.selectList(visible(userId, kind).select(ProcessingTaskEntity::getTaskId, ProcessingTaskEntity::getFileName,
                ProcessingTaskEntity::getStatus, ProcessingTaskEntity::getMessage, ProcessingTaskEntity::getCreateTime)
                .orderByDesc(ProcessingTaskEntity::getCreateTime, ProcessingTaskEntity::getTaskId).last("LIMIT 10"))
                .stream().map(row -> new RecentUpload(row.getTaskId(), row.getFileName(), status(row), row.getMessage(),
                        row.getCreateTime())).toList();
    }

    /** 按任务号恢复本人已提交的结果，查询不再依赖进度缓存。 */
    public Result<RubricParseTaskStatus> find(String taskId, Long userId, TaskKind kind) {
        var row = tasks.selectOne(visible(userId, kind).eq(ProcessingTaskEntity::getTaskId, taskId));
        if (row == null) return Result.error(404, "任务不存在或已过期");
        String stage = row.getStatus().terminal() ? "done" : row.getStatus() == TaskState.RUNNING ? "analyzing" : "received";
        var info = new RubricParseTaskStatus(taskId, userId, status(row), stage, row.getMessage());
        if (row.getResultJson() != null && kind == TaskKind.PAPER) {
            try {
                info.setResult(json.readValue(row.getResultJson(), json.getTypeFactory().constructCollectionType(List.class, AiRubric.class)));
            } catch (JsonProcessingException ex) {
                return Result.error("草稿读取失败，请稍后重试");
            }
        }
        return Result.success(info);
    }
}
