package pkqb.documents;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import pkqb.enums.FileProcessingStatus;
import pkqb.mapper.FileMapper;
import pkqb.pojo.entity.FileEntity;
import pkqb.service.OssService;
import pkqb.service.RagDataIsolationService;

import java.time.LocalDateTime;
import java.util.List;

/** 知识库原件与 HTML 共用的发布、撤回和可重试清理流程。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class FileLifecycle {
    /** 文件主键与对象键在整个发布周期内不可复用。 */
    private final FileMapper files;
    /** 原件与导出件存储。 */
    private final OssService storage;
    /** 知识库向量清理接口。 */
    private final RagDataIsolationService isolation;

    /** 只允许当前尚未发布的文件完成发布，已撤回的写入不可复活。 */
    public boolean publish(Long id) {
        return transition(id, FileProcessingStatus.INDEXING, FileProcessingStatus.READY);
    }

    /** 物理对象和索引清理前，先原子撤回已发布文件并留下可重试的记录。 */
    public boolean withdraw(Long id) {
        return transition(id, FileProcessingStatus.READY, FileProcessingStatus.CLEANUP_PENDING);
    }

    /** 在原卷删除事务内撤回所有已发布副本。正在生成的副本会在发布校验中被拒绝。 */
    public void withdrawExports(List<Long> rubricIds) {
        if (rubricIds.isEmpty()) return;
        files.update(null, new LambdaUpdateWrapper<FileEntity>()
                .in(FileEntity::getRubricId, rubricIds)
                .eq(FileEntity::getProcessingStatus, FileProcessingStatus.READY.code())
                .set(FileEntity::getProcessingStatus, FileProcessingStatus.CLEANUP_PENDING.code())
                .set(FileEntity::getUpdateTime, LocalDateTime.now()));
    }

    /** 单个文件按预期状态推进，返回是否取得此次状态变更权。 */
    private boolean transition(Long id, FileProcessingStatus expected, FileProcessingStatus next) {
        return files.update(null, new LambdaUpdateWrapper<FileEntity>()
                .eq(FileEntity::getId, id).eq(FileEntity::getProcessingStatus, expected.code())
                .set(FileEntity::getProcessingStatus, next.code())
                .set(FileEntity::getUpdateTime, LocalDateTime.now())) == 1;
    }

    /** 在发布事务外补偿本次未发布的写入。不得清理已经成功发布的记录。 */
    public void abandon(FileEntity record) {
        if (transition(record.getId(), FileProcessingStatus.INDEXING, FileProcessingStatus.CLEANUP_PENDING)) {
            cleanup(record);
        }
    }

    /** 两个外部清理步骤均可重复调用。任一步失败都保留对象键，后续扫描继续处理。 */
    private void cleanup(FileEntity record) {
        boolean clean = true;
        if (record.getRubricId() == null) {
            try {
                isolation.purgeFragments(record.getId());
            } catch (RuntimeException e) {
                clean = false;
                log.warn("向量片段等待重试，fileId={}，异常类型={}", record.getId(), e.getClass().getSimpleName());
            }
        }
        try {
            storage.deleteOrThrow(record.getMinioKey());
        } catch (RuntimeException e) {
            clean = false;
            log.warn("存储对象等待重试，fileId={}，异常类型={}", record.getId(), e.getClass().getSimpleName());
        }
        if (clean) {
            files.delete(new LambdaQueryWrapper<FileEntity>().eq(FileEntity::getId, record.getId())
                    .eq(FileEntity::getProcessingStatus, FileProcessingStatus.CLEANUP_PENDING.code()));
        } else {
            files.update(null, new LambdaUpdateWrapper<FileEntity>().eq(FileEntity::getId, record.getId())
                    .eq(FileEntity::getProcessingStatus, FileProcessingStatus.CLEANUP_PENDING.code())
                    .set(FileEntity::getUpdateTime, LocalDateTime.now()));
        }
    }

    /** 按次序轮转清理，避免持续失败的对象阻塞后续任务。超一天未发布的文件视为中断。 */
    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void retryIncomplete() {
        List<FileEntity> records = files.selectList(new LambdaQueryWrapper<FileEntity>()
                .and(query -> query.eq(FileEntity::getProcessingStatus, FileProcessingStatus.CLEANUP_PENDING.code())
                        .or(stale -> stale.eq(FileEntity::getProcessingStatus, FileProcessingStatus.INDEXING.code())
                                .lt(FileEntity::getCreateTime, LocalDateTime.now().minusDays(1))))
                .orderByAsc(FileEntity::getUpdateTime, FileEntity::getId).last("LIMIT 50"));
        for (FileEntity file : records) {
            try {
                if (file.getProcessingStatus() == FileProcessingStatus.CLEANUP_PENDING.code()) {
                    cleanup(file);
                } else {
                    abandon(file);
                }
            } catch (RuntimeException e) {
                log.warn("文件清理未完成，fileId={}，异常类型={}", file.getId(), e.getClass().getSimpleName());
            }
        }
    }
}
