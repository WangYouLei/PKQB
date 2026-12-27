package pkqb.documents;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import pkqb.common.Result;
import pkqb.enums.TaskKind;
import pkqb.enums.TaskState;
import pkqb.mapper.ProcessingTaskMapper;
import pkqb.pojo.entity.ProcessingTaskEntity;
import pkqb.service.OssService;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.UUID;

/** 登记上传请求，私有原件和排队状态均确认后才返回任务号。 */
@Slf4j
@Service
public class UploadIntake {
    /** 三个执行名额加五十个等待名额，含尚在上传的任务。 */
    private static final int MAX_PENDING = 53;
    private final ProcessingTaskMapper tasks;
    private final OssService storage;
    private final TransactionTemplate transactions;
    /** 在途原件总量上限，单位字节。 */
    private final long maxBytes;

    /** 沿用上传队列原有的容量设置，默认共 512 MiB。 */
    public UploadIntake(ProcessingTaskMapper tasks, OssService storage, TransactionTemplate transactions,
                       @Value("${pkqb.ai.parse.max-staged-bytes:536870912}") long maxBytes) {
        if (maxBytes <= 0) throw new IllegalArgumentException("上传暂存容量必须大于零");
        this.tasks = tasks;
        this.storage = storage;
        this.transactions = transactions;
        this.maxBytes = maxBytes;
    }

    /**
     * 接收个人试卷或知识库上传。客户端重试时传回原请求标识，旧客户端省略时生成独立标识。
     * @param file 用户上传流
     * @param userId 认证用户
     * @param kind 业务类型
     * @param modelType 试卷解析方式，1 文本、2 视觉，空值自动选择
     * @param requestId 可选客户端请求号
     * @return 已持久化任务号或失败原因
     */
    public Result<String> submit(MultipartFile file, Long userId, TaskKind kind, Integer modelType, String requestId) {
        if (file == null || file.isEmpty() || userId == null || kind == null) return Result.error(400, "请上传非空文件");
        String filename = file.getOriginalFilename();
        if (!DocumentPolicy.accepts(filename)) {
            return Result.error(400, "文件名过长或格式不支持");
        }
        if (requestId != null && !requestId.matches("[A-Za-z0-9_-]{1,64}")) return Result.error(400, "请求标识格式错误");
        if (modelType != null && modelType != 1 && modelType != 2) return Result.error(400, "解析模型类型无效");
        if (file.getSize() > maxBytes) return Result.error(429, "上传文件超过暂存容量");
        ProcessingTaskEntity row = new ProcessingTaskEntity();
        row.setTaskId(UUID.randomUUID().toString());
        row.setRequestId(requestId == null ? row.getTaskId() : requestId);
        row.setKind(kind);
        row.setUserId(userId);
        row.setModelType(modelType);
        row.setFileName(filename);
        row.setFileSize(file.getSize());
        String type = file.getContentType();
        row.setMediaType(type != null && type.length() <= 128 ? type : "application/octet-stream");
        row.setSourceKey("private-tasks/" + row.getTaskId());
        row.setStatus(TaskState.RECEIVING);
        row.setMessage("正在接收文件");
        row.setCreateTime(LocalDateTime.now());
        row.setUpdateTime(row.getCreateTime());
        try {
            row.setRequestDigest(digest(file, modelType));
            Result<String> previous = transactions.execute(tx -> reserve(row));
            if (previous != null) return previous;
        } catch (Exception ex) {
            log.warn("任务登记失败，taskId={}，异常类型={}", row.getTaskId(), ex.getClass().getSimpleName());
            return Result.error(503, "任务登记失败，请稍后重试");
        }
        try {
            try (InputStream input = file.getInputStream()) {
                storage.stagePrivate(row.getSourceKey(), input, row.getFileSize());
            }
            // 与 DATETIME 的秒精度对齐，避免数据库舍入到未来，导致刚确认的任务无法立即领取。
            LocalDateTime now = LocalDateTime.now().withNano(0);
            int saved = tasks.update(null, receiving(row).set(ProcessingTaskEntity::getStatus, TaskState.QUEUED)
                    .set(ProcessingTaskEntity::getMessage, "任务已提交，等待处理")
                    .set(ProcessingTaskEntity::getNextRunTime, now).set(ProcessingTaskEntity::getUpdateTime, now));
            if (saved == 1) return Result.success(row.getTaskId());
            // 上传耗时超过接收时限时，清理迟到的原件，不重新开放已关闭的任务。
            storage.deleteOrThrow(row.getSourceKey());
        } catch (Exception ex) {
            log.warn("原件接收未确认，taskId={}，异常类型={}", row.getTaskId(), ex.getClass().getSimpleName());
            // 更新结果不明时禁止直接删除，可能已有工作线程领取。超时扫描负责最终收尾。
            tasks.update(null, receiving(row).set(ProcessingTaskEntity::getStatus, TaskState.FAILED)
                    .set(ProcessingTaskEntity::getMessage, "原件暂存失败，请重新上传")
                    .set(ProcessingTaskEntity::getExpireTime, LocalDateTime.now().plusHours(2)));
        }
        return Result.error(503, "文件接收未完成，请查看近期任务后重试");
    }

    /** 传输与摘要计算均在事务外完成，事务中仅做数据库检查和登记。 */
    private Result<String> reserve(ProcessingTaskEntity row) {
        if (tasks.lockAdmission() == null) throw new IllegalStateException("缺少上传容量记录");
        ProcessingTaskEntity existing = tasks.selectOne(new LambdaQueryWrapper<ProcessingTaskEntity>()
                .select(ProcessingTaskEntity::getTaskId, ProcessingTaskEntity::getRequestDigest, ProcessingTaskEntity::getStatus,
                        ProcessingTaskEntity::getAttempt, ProcessingTaskEntity::getExpireTime)
                .eq(ProcessingTaskEntity::getUserId, row.getUserId()).eq(ProcessingTaskEntity::getKind, row.getKind())
                .eq(ProcessingTaskEntity::getRequestId, row.getRequestId()));
        if (existing != null) {
            if (!existing.getRequestDigest().equals(row.getRequestDigest())) return Result.error(409, "请求标识对应的文件或解析方式已变化");
            if (existing.getStatus() == TaskState.RECEIVING) return Result.error(409, "同一文件正在接收，请稍后查看近期任务");
            // 尚未确认入队就失败的记录没有有效回执。不能将这类记录当作提交成功返回。
            if (existing.getStatus() == TaskState.FAILED && existing.getAttempt() == 0) {
                return Result.error(410, "原请求未完成接收，请重新提交");
            }
            if (existing.getExpireTime() != null && !existing.getExpireTime().isAfter(LocalDateTime.now())) {
                return Result.error(404, "原任务结果已过期，请确认后重新提交");
            }
            return Result.success(existing.getTaskId());
        }
        var used = tasks.capacity();
        if (used.slots() >= MAX_PENDING || row.getFileSize() > maxBytes - used.bytesUsed()) {
            return Result.error(429, "上传队列已满，请稍后重试");
        }
        if (tasks.insert(row) != 1) throw new IllegalStateException("任务未登记");
        return null;
    }

    /** 限定接收阶段，迟到的写入不能修改排队或已完成的任务。 */
    private LambdaUpdateWrapper<ProcessingTaskEntity> receiving(ProcessingTaskEntity row) {
        return new LambdaUpdateWrapper<ProcessingTaskEntity>().eq(ProcessingTaskEntity::getTaskId, row.getTaskId())
                .eq(ProcessingTaskEntity::getStatus, TaskState.RECEIVING);
    }

    /** 分块计算文件和参数摘要，兼顾同名文件与网络重试，内存占用不随文件大小增长。 */
    private String digest(MultipartFile file, Integer modelType) throws NoSuchAlgorithmException, IOException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        digest.update((modelType + "\n" + file.getOriginalFilename() + "\n").getBytes(StandardCharsets.UTF_8));
        try (InputStream in = file.getInputStream()) {
            byte[] buffer = new byte[32 * 1024];
            long total = 0;
            for (int read; (read = in.read(buffer)) != -1;) {
                total += read;
                if (total > file.getSize()) throw new IOException("原件长度不一致");
                digest.update(buffer, 0, read);
            }
            if (total != file.getSize()) throw new IOException("原件长度不一致");
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
