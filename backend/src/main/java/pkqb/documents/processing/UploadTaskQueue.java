package pkqb.documents.processing;

import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import pkqb.documents.TaskLedger;
import pkqb.enums.TaskKind;
import pkqb.knowledge.KnowledgeUploadService;
import pkqb.pojo.entity.ProcessingTaskEntity;
import pkqb.service.OssService;
import pkqb.service.RateLimitService;

import java.io.IOException;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** 数据库负责排队，工作线程只持有当前领取的任务。进程退出后未领取的任务仍可恢复。 */
@Component
@Slf4j
@RequiredArgsConstructor
public class UploadTaskQueue {
    /** 本实例最多并行处理三份文档，拒绝时不在 HTTP 或调度线程执行解析。 */
    private static final int CONCURRENCY = 3;
    private final TaskLedger ledger;
    private final OssService storage;
    private final RateLimitService limiter;
    private final PaperParser papers;
    private final DocumentTextReader reader;
    private final KnowledgeUploadService uploads;
    /** 不在本机二次排队，避免等待的任务提前占用租约。 */
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(CONCURRENCY, CONCURRENCY, 0, TimeUnit.SECONDS,
            new SynchronousQueue<>(), task -> {
                Thread thread = new Thread(task, "document-parse-" + System.nanoTime());
                thread.setDaemon(true);
                return thread;
            }, new ThreadPoolExecutor.AbortPolicy());
    /** 心跳与文件清理、模型执行隔离，避免慢网络阻塞续期。 */
    private final ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "document-lease");
        thread.setDaemon(true);
        return thread;
    });

    /** 按空闲名额领取，进程启动后同样扫描数据库中遗留的可执行任务。 */
    @Scheduled(fixedDelay = 2_000)
    public void dispatch() {
        int available = CONCURRENCY - workers.getActiveCount();
        for (int i = 0; i < available && !workers.isShutdown(); i++) {
            ProcessingTaskEntity row = ledger.claim();
            if (row == null) return;
            try {
                workers.execute(() -> execute(row));
            } catch (RejectedExecutionException ex) {
                ledger.retryRead(row);
                return;
            }
        }
    }

    /** 本次执行只允许在未发起模型或索引调用前重试原件读取。 */
    void execute(ProcessingTaskEntity row) {
        var budget = new TaskBudget(row, ledger, limiter);
        var lease = new WorkerLease(row, budget);
        var timer = heartbeat.scheduleAtFixedRate(lease, 30, 30, TimeUnit.SECONDS);
        try {
            StagedDocument file;
            try {
                file = StagedDocument.copy(row, storage.openStream(row.getSourceKey()));
            } catch (Exception ex) {
                ledger.retryRead(row);
                return;
            }
            try (file) {
                budget.check();
                if (row.getKind() == TaskKind.PAPER) {
                    var result = papers.parse(file, row, budget, budget::progress);
                    budget.check();
                    if (result.getCode() != 200) ledger.fail(row, result.getMessage());
                    else if (result.getData() == null || result.getData().isEmpty()) ledger.fail(row, "未识别到题目，请检查文件内容");
                    else ledger.publishPaper(row, result.getMessage(), result.getData());
                } else {
                    index(file, row, budget);
                }
            } catch (IOException ex) {
                log.warn("本地原件副本清理失败，taskId={}", row.getTaskId());
            }
        } catch (TaskBudget.Rejected | DocumentTextReader.ReadFailure ex) {
            ledger.fail(row, ex.getMessage());
        } catch (RuntimeException ex) {
            log.warn("任务处理异常，taskId={}，异常类型={}", row.getTaskId(), ex.getClass().getSimpleName());
            ledger.fail(row, "处理文件失败，请检查文件内容或模型配置");
        } finally {
            lease.finish();
            timer.cancel(false);
            budget.report();
        }
    }

    /** 每次领取单独维护续租状态，防止较晚返回的心跳中断已复用的工作线程。 */
    private final class WorkerLease implements Runnable {
        /** 本次领取的任务和执行编号。 */
        private final ProcessingTaskEntity row;
        /** 失去租约时同步禁止分片线程继续发出新请求。 */
        private final TaskBudget budget;
        /** 仅在该领取尚未结束时允许中断所属线程。 */
        private final Thread worker = Thread.currentThread();
        /** 本机单调时钟纳秒数，不参与跨实例时间比较。 */
        private final long begin = System.nanoTime();
        /** 上一次成功续租的本机时间，单位纳秒。 */
        private long lastRenewal = begin;
        /** 与中断操作使用相同的锁，由工作线程离开前置为真。 */
        private boolean finished;

        /** 为当前执行线程绑定租约。 */
        WorkerLease(ProcessingTaskEntity row, TaskBudget budget) {
            this.row = row;
            this.budget = budget;
        }

        /** 每三十秒续租，长时间无法确认租约时提前停止付费请求。 */
        @Override
        public void run() {
            long now = System.nanoTime();
            if (now - begin < TimeUnit.MINUTES.toNanos(35)) {
                try {
                    if (ledger.renew(row)) {
                        lastRenewal = now;
                        return;
                    }
                } catch (RuntimeException ex) {
                    log.warn("任务续期失败，taskId={}", row.getTaskId());
                    if (now - lastRenewal < TimeUnit.MINUTES.toNanos(2)) return;
                }
            }
            synchronized (this) {
                if (!finished) {
                    budget.stop();
                    worker.interrupt();
                }
            }
        }

        /** 保证返回线程池之前撤销心跳的中断权限。 */
        synchronized void finish() {
            finished = true;
            budget.stop();
        }
    }

    /** 成功的知识库任务在发布事务中写入终态，外层不能再次发布或通知。 */
    private void index(StagedDocument file, ProcessingTaskEntity row, TaskBudget budget) {
        budget.progress("正在提取文档正文");
        var pages = reader.read(file);
        if (pages.stream().allMatch(String::isBlank)) {
            ledger.fail(row, "文件无可提取正文，请检查文档后重新上传");
            return;
        }
        // 是否用于答疑由上传者选择。含习题的讲义也允许独立建立索引。
        budget.progress("正在建立知识库索引");
        var result = uploads.publishPages(file, row.getUserId(), pages, budget::beforeIndex,
                (id, message) -> ledger.publishKnowledge(row, id, message));
        budget.check();
        if (result.getCode() != 200) ledger.fail(row, result.getMessage());
    }

    /** 容器关闭时先停止领取，等待工作线程退出，再释放心跳与解析线程池。 */
    @PreDestroy
    public void shutdown() {
        workers.shutdown();
        try {
            if (!workers.awaitTermination(30, TimeUnit.SECONDS)) workers.shutdownNow();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            workers.shutdownNow();
        } finally {
            heartbeat.shutdownNow();
        }
    }
}
