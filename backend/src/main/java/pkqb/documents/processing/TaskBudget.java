package pkqb.documents.processing;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import pkqb.ai.QuestionModelRouter;
import pkqb.common.RateLimitConstants;
import pkqb.documents.DocumentPolicy;
import pkqb.documents.TaskLedger;
import pkqb.enums.TaskKind;
import pkqb.pojo.entity.ProcessingTaskEntity;
import pkqb.service.RateLimitService;

import java.util.concurrent.TimeUnit;

/** 单个已领取上传任务的实际调用预算，视觉降级、分片和重试共享一次业务额度。 */
@Slf4j
final class TaskBudget {
    /** 不包含排队时间的模型调用时限，单位分钟。 */
    private static final long MAX_MINUTES = 30;
    private final ProcessingTaskEntity task;
    private final TaskLedger ledger;
    private final RateLimitService limiter;
    /** 本次执行的单调时钟起点，纳秒。 */
    private final long started = System.nanoTime();
    /** 本次执行的截止时间，单位为单调时钟纳秒。 */
    private final long deadline = started + TimeUnit.MINUTES.toNanos(MAX_MINUTES);
    /** 已发生的平台调用，后续分段和降级不得重复计次。 */
    private volatile boolean charged;
    /** 模型请求和向量写入批次的累计次数，包含应用层重试。 */
    private volatile int calls;
    /** 已放行的平台调用次数，包括向量写入批次，区别于业务额度次数。 */
    private volatile int platformCalls;
    /** 首次拒绝后让其余分片直接退出，不重复请求额度。 */
    private volatile Rejected rejection;
    /** 任务已结束或租约已失效时，阻止仍在排队的分片继续调用模型。 */
    private volatile boolean stopped;

    /** 创建一个仅在本次领取期间使用的预算。 */
    TaskBudget(ProcessingTaskEntity task, TaskLedger ledger, RateLimitService limiter) {
        this.task = task;
        this.ledger = ledger;
        this.limiter = limiter;
    }

    /** 绑定本次实际选路，调用时才检查凭据来源并计次。 */
    ModelCall bind(QuestionModelRouter.Plan plan) {
        return new ModelCall(plan, this);
    }

    /** 向量索引使用平台服务，即使文档分类使用个人模型仍需检查一次平台额度。 */
    void beforeIndex() {
        check();
        if (!ledger.renew(task)) {
            stop();
            throw new Rejected("任务执行权已过期");
        }
        authorize(true);
    }

    /** 撤销后续外部调用权限，已经发出的请求不自动重放。 */
    void stop() {
        stopped = true;
    }

    /** 在工作线程退出时记录实际放行次数，不包含密钥、文件名和题目正文。 */
    void report() {
        log.info("上传执行结束 taskId={} kind={} attempt={} elapsedMs={} calls={} platformCalls={} quotaCharged={}",
                task.getTaskId(), task.getKind(), task.getAttempt(),
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), calls, platformCalls, charged);
    }

    /** 对已失效的进度写入立即停止后续分片，暂时的数据库错误由任务账本处理。 */
    void progress(String message) {
        check();
        try {
            ledger.progress(task, message);
        } catch (IllegalStateException ex) {
            stop();
            throw new Rejected("任务执行权已过期");
        }
    }

    /** 将分片线程遇到的配额错误传回编排层，禁止转为自动降级或普通解析失败。 */
    void check() {
        if (rejection != null) throw rejection;
        if (stopped) throw new Rejected("任务执行已结束或已失去租约");
    }

    /** 仅首个实际调用进入计量逻辑，外部调用前先把执行标记写入任务表。 */
    private synchronized void authorize(boolean platform) {
        check();
        if (System.nanoTime() >= deadline || calls >= DocumentPolicy.MAX_CALLS) {
            rejection = new Rejected("本次解析已达到调用或时间上限，请拆分文件");
            throw rejection;
        }
        try {
            if (!Boolean.TRUE.equals(task.getExternalStarted())) ledger.markExternal(task);
            if (platform && !charged) {
                boolean paper = task.getKind() == TaskKind.PAPER;
                var denied = limiter.checkPlatformLimit(task.getUserId(),
                        paper ? RateLimitConstants.FEATURE_RUBRIC : RateLimitConstants.FEATURE_KNOWLEDGE,
                        paper ? RateLimitConstants.RUBRIC_LIMIT : RateLimitConstants.KNOWLEDGE_LIMIT);
                if (denied != null) throw new Rejected(denied.getMessage());
                charged = true;
            }
            check();
            calls++;
            if (platform) platformCalls++;
        } catch (RuntimeException ex) {
            rejection = ex instanceof Rejected denied ? denied : new Rejected("无法确认任务执行权或额度，请稍后重试");
            throw rejection;
        }
    }

    /** @param plan 实际客户端和凭据来源 @param budget 本次领取共享的调用预算 */
    record ModelCall(QuestionModelRouter.Plan plan, TaskBudget budget) {
        /** 每个分片或重试调用一次，额度拒绝后禁止发送请求。 */
        ChatModel next() {
            budget.authorize(plan.platform());
            return plan.client();
        }
    }

    /** 不允许通过视觉转文本规避的终止原因。 */
    static final class Rejected extends RuntimeException {
        /** 接收可直接展示给用户的原因。 */
        Rejected(String message) {
            super(message);
        }
    }
}
