package pkqb.documents.processing;

import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** 文本分段和视觉分片共享的有界线程池，生命周期与当前应用上下文一致。 */
@Component
final class ParserExecutor implements Executor {
    /** 最多同时运行六个工作线程。队列已满时由提交线程处理，关闭后明确拒绝，避免异步结果永久等待。 */
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(
            6, 6, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(100),
            command -> {
                var thread = new Thread(command, "ai-parser-" + System.nanoTime());
                thread.setDaemon(true);
                return thread;
            }, (command, executor) -> {
                if (executor.isShutdown()) throw new java.util.concurrent.RejectedExecutionException("解析线程池已关闭");
                command.run();
            });

    /** 提交一个分片或图片上传操作。 */
    @Override
    public void execute(Runnable command) {
        pool.execute(command);
    }

    /** 容器销毁时等待已提交操作完成，最多等待三十秒。 */
    @PreDestroy
    void shutdown() {
        pool.shutdown();
        try {
            if (!pool.awaitTermination(30, TimeUnit.SECONDS)) pool.shutdownNow();
        } catch (InterruptedException ex) {
            pool.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
