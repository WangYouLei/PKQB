package pkqb.config;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** 只加载线程池配置，不启动 Web 服务、数据库连接或真实后台作业。 */
class AsyncConfigTest {
    /** 模拟慢清理占用调度线程，验证领取仍能运行，并验证 HTTP 与审计隔离。 */
    @Test
    void downloadAuditAndCleanupDoNotShareWorkers() throws Exception {
        try (var context = new AnnotationConfigApplicationContext(AsyncConfig.class)) {
            var http = context.getBean("responseExecutor", ThreadPoolTaskExecutor.class);
            var audit = context.getBean("taskExecutor", ThreadPoolTaskExecutor.class);
            var scheduler = context.getBean(ThreadPoolTaskScheduler.class);
            assertNotSame(http, audit);
            assertTrue(http.getThreadPoolExecutor().getQueue().remainingCapacity() < Integer.MAX_VALUE);
            assertTrue(http.getMaxPoolSize() < Integer.MAX_VALUE);
            var started = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var claimed = new CountDownLatch(1);
            try {
                scheduler.execute(() -> {
                    started.countDown();
                    try {
                        release.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                });
                assertTrue(started.await(5, TimeUnit.SECONDS));
                scheduler.execute(claimed::countDown);
                assertTrue(claimed.await(5, TimeUnit.SECONDS));
            } finally {
                release.countDown();
            }
        }
    }
}
