package pkqb.documents.processing;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.mock.web.MockMultipartFile;
import pkqb.ai.QuestionModelRouter;
import pkqb.common.Result;
import pkqb.documents.FileLifecycle;
import pkqb.documents.TaskLedger;
import pkqb.documents.UploadIntake;
import pkqb.enums.TaskKind;
import pkqb.enums.TaskState;
import pkqb.mapper.FileMapper;
import pkqb.mapper.ProcessingTaskMapper;
import pkqb.mapper.UserMapper;
import pkqb.pojo.dto.AiRubric;
import pkqb.pojo.entity.ProcessingTaskEntity;
import pkqb.service.NotificationService;
import pkqb.service.OssService;
import pkqb.service.RagDataIsolationService;
import pkqb.service.RateLimitService;
import pkqb.support.DatabaseFixture;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 使用真实任务表、条件更新与事务，存储和模型调用均由无网络替身处理。 */
class UploadRecoveryTest extends DatabaseFixture {
    private final OssService storage = mock(OssService.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final RateLimitService limiter = mock(RateLimitService.class);
    private final MockMultipartFile file = spy(new MockMultipartFile("file", "a.pdf", "application/pdf",
            new byte[]{1, 2, 3, 4}));
    private ProcessingTaskMapper tasks;
    private UploadIntake intake;
    private TaskLedger ledger;

    /** 限制为一个四字节原件，方便验证重复和并发登记。 */
    @BeforeEach
    void configure() {
        tasks = mapper(ProcessingTaskMapper.class);
        intake = new UploadIntake(tasks, storage, transactions, 4);
        ledger = ledger();
    }

    /** 创建新实例模拟原进程已经丢失全部内存状态。 */
    private TaskLedger ledger() {
        var lifecycle = new FileLifecycle(mapper(FileMapper.class), storage, mock(RagDataIsolationService.class));
        return new TaskLedger(tasks, mapper(UserMapper.class), transactions, lifecycle, storage, new ObjectMapper(), notifications);
    }

    /** 领取刚提交的任务并确认执行编号已写入。 */
    private ProcessingTaskEntity start(TaskKind kind) {
        var submitted = intake.submit(file, 1L, kind, null, "once");
        assertEquals(200, submitted.getCode(), submitted.getMessage());
        var task = ledger.claim();
        assertNotNull(task);
        assertEquals(submitted.getData(), task.getTaskId());
        assertEquals(1, task.getAttempt());
        return task;
    }

    /** 重试复用原件，参数变更冲突，超额不入队且不会发生计量或在请求线程执行 AI。 */
    @Test
    void idempotentReceiptIsDurableAndPrivate() throws IOException {
        var first = intake.submit(file, 1L, TaskKind.PAPER, null, "once");
        assertEquals(200, first.getCode(), first.getMessage());
        assertEquals(first.getData(), intake.submit(file, 1L, TaskKind.PAPER, null, "once").getData());
        assertEquals(409, intake.submit(file, 1L, TaskKind.PAPER, 1, "once").getCode());
        var changed = new MockMultipartFile("file", "a.pdf", "application/pdf", new byte[]{4, 3, 2, 1});
        assertEquals(409, intake.submit(changed, 1L, TaskKind.PAPER, null, "once").getCode());
        assertEquals(429, intake.submit(file, 2L, TaskKind.PAPER, null, "once").getCode());
        verify(storage).stagePrivate(startsWith("private-tasks/"), any(InputStream.class), eq(4L));
        verify(file, never()).getBytes();
        verifyNoInteractions(limiter);
        var fresh = ledger();
        String id = first.getData();
        assertEquals("RUNNING", fresh.find(id, 1L, TaskKind.PAPER).getData().getStatus());
        assertEquals(id, fresh.recent(1L, TaskKind.PAPER).get(0).taskId());
        assertEquals(404, fresh.find(id, 2L, TaskKind.PAPER).getCode());
        assertEquals(404, fresh.find(id, 1L, TaskKind.KNOWLEDGE).getCode());
        assertTrue(fresh.recent(2L, TaskKind.PAPER).isEmpty());
        assertTrue(fresh.recent(1L, TaskKind.KNOWLEDGE).isEmpty());
    }

    /** 两个实例争用最后一份容量，接收事务不会超卖。 */
    @Test
    void concurrentAdmissionReservesOnce() throws Exception {
        var gate = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var one = pool.submit(() -> { gate.await(); return intake.submit(file, 1L, TaskKind.PAPER, null, "one").getCode(); });
            var two = pool.submit(() -> { gate.await(); return intake.submit(file, 2L, TaskKind.PAPER, null, "two").getCode(); });
            gate.countDown();
            assertEquals(List.of(200, 429), java.util.stream.Stream.of(one.get(10, TimeUnit.SECONDS),
                    two.get(10, TimeUnit.SECONDS)).sorted().toList());
            assertEquals(4L, tasks.capacity().bytesUsed());
        } finally {
            pool.shutdownNow();
        }
    }

    /** 状态不可写时不确认接收，原件上传失败可清理。 */
    @Test
    void failedAdmissionOrStagingIsNeverAcknowledged() {
        jdbc.update("DELETE FROM upload_admission");
        assertEquals(503, intake.submit(file, 1L, TaskKind.PAPER, null, "bad").getCode());
        verifyNoInteractions(storage);
        jdbc.update("INSERT INTO upload_admission VALUES (1)");
        doThrow(new IllegalStateException()).when(storage).stagePrivate(anyString(), any(), anyLong());
        assertEquals(503, intake.submit(file, 1L, TaskKind.PAPER, null, "stage").getCode());
        assertNull(ledger.claim());
        assertEquals("FAILED", ledger.recent(1L, TaskKind.PAPER).get(0).status());
        assertEquals(410, intake.submit(file, 1L, TaskKind.PAPER, null, "stage").getCode());
        verify(storage).stagePrivate(anyString(), any(), anyLong());
        ledger.cleanup();
        verify(storage).deleteOrThrow(startsWith("private-tasks/"));
    }

    /** 旧执行者租约过期后无法发布，只有重新领取者可以提交限时草稿和通知。 */
    @Test
    void expiredWorkerCannotPublishOrNotifyTwice() {
        var old = start(TaskKind.PAPER);
        assertNull(ledger.claim());
        assertTrue(ledger.renew(old));
        jdbc.update("UPDATE processing_task SET lease_until=?", LocalDateTime.now().minusMinutes(1));
        assertFalse(ledger.renew(old));
        ledger.recover();
        assertEquals(TaskState.QUEUED, tasks.selectById(old.getTaskId()).getStatus());
        jdbc.update("UPDATE processing_task SET next_run_time=?", LocalDateTime.now().minusMinutes(1));
        var current = ledger().claim();
        assertEquals(2, current.getAttempt());
        var q = new AiRubric();
        q.setQuestion("题目原文");
        assertFalse(ledger.publishPaper(old, "过期", List.of(q)));
        ledger.progress(current, "处理第二页");
        assertTrue(ledger.publishPaper(current, "解析完成", List.of(q)));
        assertFalse(ledger.publishPaper(current, "重复", List.of(q)));
        var result = ledger().find(current.getTaskId(), 1L, TaskKind.PAPER).getData();
        assertEquals("SUCCESS", result.getStatus());
        assertEquals("题目原文", result.getResult().get(0).getQuestion());
        verify(notifications).notifyUpload(eq(1L), eq(current.getTaskId()), eq(TaskKind.PAPER), eq(true), anyString());
        doThrow(new IllegalStateException()).doNothing().when(storage).deleteOrThrow(anyString());
        ledger.cleanup();
        assertNotNull(tasks.selectById(old.getTaskId()).getSourceKey());
        ledger.cleanup();
        assertNull(tasks.selectById(old.getTaskId()).getSourceKey());
        jdbc.update("UPDATE processing_task SET expire_time=?", LocalDateTime.now().minusMinutes(1));
        assertTrue(ledger.recent(1L, TaskKind.PAPER).isEmpty());
        ledger.cleanup();
        assertNull(tasks.selectById(old.getTaskId()));
    }

    /** 未知付费结果禁止自动重放，个人模型转入平台才计一次，分片不重复扣减。 */
    @Test
    void budgetFollowsActualProviderAndBlocksBlindReplay() {
        var task = start(TaskKind.PAPER);
        var budget = new TaskBudget(task, ledger, limiter);
        var personal = new QuestionModelRouter.Plan(mock(ChatModel.class), "openai", false);
        var platform = new QuestionModelRouter.Plan(mock(ChatModel.class), "dashscope", true);
        assertSame(personal.client(), budget.bind(personal).next());
        verifyNoInteractions(limiter);
        for (int i = 0; i < 10; i++) assertSame(platform.client(), budget.bind(platform).next());
        verify(limiter).checkPlatformLimit(1L, "rubric", 5);
        jdbc.update("UPDATE processing_task SET lease_until=?", LocalDateTime.now().minusMinutes(1));
        ledger.recover();
        assertNull(ledger.claim());
        assertEquals("FAILED", ledger.find(task.getTaskId(), 1L, TaskKind.PAPER).getData().getStatus());
    }

    /** 禁止额度拒绝后降级到另一模型，额度服务仅受理一次。 */
    @Test
    void rejectedBudgetStopsEveryChunk() {
        var task = start(TaskKind.PAPER);
        var budget = new TaskBudget(task, ledger, limiter);
        doReturn(Result.error(429, "达到上限")).when(limiter).checkPlatformLimit(1L, "rubric", 5);
        var call = budget.bind(new QuestionModelRouter.Plan(mock(ChatModel.class), "dashscope", true));
        assertThrows(TaskBudget.Rejected.class, call::next);
        assertThrows(TaskBudget.Rejected.class, call::next);
        verify(limiter).checkPlatformLimit(1L, "rubric", 5);
    }

    /** 发布任一状态失败时回滚另一状态，成功只发一次通知。 */
    @Test
    void knowledgePublicationIsAtomic() {
        var task = start(TaskKind.KNOWLEDGE);
        assertThrows(IllegalStateException.class, () -> ledger.publishKnowledge(task, 1L, "完成"));
        assertEquals(TaskState.RUNNING, tasks.selectById(task.getTaskId()).getStatus());
        verifyNoInteractions(notifications);
        jdbc.update("INSERT INTO file(id,user_id,file_name,minio_key,processing_status) VALUES(1,1,'a.pdf','doc',0)");
        ledger.publishKnowledge(task, 1L, "完成");
        assertEquals(1, jdbc.queryForObject("SELECT processing_status FROM file WHERE id=1", Integer.class));
        assertEquals(TaskState.SUCCESS, tasks.selectById(task.getTaskId()).getStatus());
        assertThrows(IllegalStateException.class, () -> ledger.publishKnowledge(task, 1L, "重复"));
        verify(notifications).notifyUpload(eq(1L), anyString(), eq(TaskKind.KNOWLEDGE), eq(true), anyString());
    }

    /** 临时副本只在执行期存在，任何截断文件都会被拒绝。 */
    @Test
    void stagedCopyIsBoundedAndDeleted() throws IOException {
        var task = start(TaskKind.PAPER);
        var staged = StagedDocument.copy(task, new ByteArrayInputStream(new byte[]{1, 2, 3, 4}));
        try (staged; var stream = staged.getInputStream()) {
            assertArrayEquals(new byte[]{1, 2, 3, 4}, stream.readAllBytes());
        }
        assertThrows(IOException.class, staged::getInputStream);
        assertThrows(IOException.class, () -> StagedDocument.copy(task, new ByteArrayInputStream(new byte[]{1})));
        assertThrows(IOException.class, () -> StagedDocument.copy(task, new ByteArrayInputStream(new byte[8])));
    }

    /** 用真实调度线程走完接收、领取、读盘、提交和清理，外部存储与模型保持离线。 */
    @Test
    void dispatchPublishesOnceAndClosesFile() throws Exception {
        String id = intake.submit(file, 1L, TaskKind.PAPER, null, "async").getData();
        var source = spy(new ByteArrayInputStream(new byte[]{1, 2, 3, 4}));
        when(storage.openStream(anyString())).thenReturn(source);
        var question = new AiRubric();
        question.setQuestion("已完成");
        var parser = mock(PaperParser.class);
        when(parser.parse(any(), any(), any(), any())).thenReturn(Result.success(List.of(question)));
        var queue = new UploadTaskQueue(ledger, storage, limiter, parser, null, null);
        try {
            queue.dispatch();
            queue.dispatch();
        } finally {
            queue.shutdown();
        }
        var captured = org.mockito.ArgumentCaptor.forClass(StagedDocument.class);
        verify(parser).parse(captured.capture(), any(), any(), any());
        verify(source).close();
        assertFalse(java.nio.file.Files.exists(captured.getValue().path()));
        assertEquals("已完成", ledger().find(id, 1L, TaskKind.PAPER).getData().getResult().get(0).getQuestion());
        verify(notifications).notifyUpload(eq(1L), eq(id), eq(TaskKind.PAPER), eq(true), anyString());
        ledger.cleanup();
        verify(storage).deleteOrThrow("private-tasks/" + id);
        assertNull(ledger.claim());
    }

    /** 过期的分片和已结束任务即使持有原模型客户端也不能发起新的计费调用。 */
    @Test
    void stoppedBudgetCannotCallOrIndex() {
        var task = start(TaskKind.PAPER);
        var budget = new TaskBudget(task, ledger, limiter);
        var call = budget.bind(new QuestionModelRouter.Plan(mock(ChatModel.class), "dashscope", true));
        budget.stop();
        assertThrows(TaskBudget.Rejected.class, call::next);
        assertThrows(TaskBudget.Rejected.class, budget::beforeIndex);
        verifyNoInteractions(limiter);
        assertFalse(tasks.selectById(task.getTaskId()).getExternalStarted());
    }

    /** 即使上游误报成功，空题单也必须以失败结束，避免永久占用任务。 */
    @Test
    void emptyResultBecomesTerminalFailure() throws Exception {
        var task = start(TaskKind.PAPER);
        var parser = mock(PaperParser.class);
        when(storage.openStream(anyString())).thenReturn(new ByteArrayInputStream(new byte[]{1, 2, 3, 4}));
        when(parser.parse(any(), any(), any(), any())).thenReturn(Result.success(List.of()));
        var queue = new UploadTaskQueue(ledger, storage, limiter, parser, null, null);
        try {
            queue.execute(task);
        } finally {
            queue.shutdown();
        }
        assertEquals(TaskState.FAILED, tasks.selectById(task.getTaskId()).getStatus());
        verify(notifications).notifyUpload(eq(1L), eq(task.getTaskId()), eq(TaskKind.PAPER), eq(false), anyString());
    }
    /** 每批向量写入校验执行号和租约，同一次平台上传只计一次业务额度。 */
    @Test
    void indexBatchesShareQuotaAndStopOnLostLease() {
        var task = start(TaskKind.KNOWLEDGE);
        var budget = new TaskBudget(task, ledger, limiter);
        for (int index = 0; index < 5; index++) budget.beforeIndex();
        verify(limiter).checkPlatformLimit(1L, "knowledge", 5);
        jdbc.update("UPDATE processing_task SET lease_until=?", LocalDateTime.now().minusMinutes(1));
        assertThrows(TaskBudget.Rejected.class, budget::beforeIndex);
        assertThrows(TaskBudget.Rejected.class, budget::check);
        verifyNoMoreInteractions(limiter);
    }
    /** 注销后的排队任务不能进入外部调用，已领取的任务也无法再续期。 */
    @Test
    void deletedUserCannotRunOrRenewUploads() {
        var running = start(TaskKind.KNOWLEDGE);
        String pending = new UploadIntake(tasks, storage, transactions, 8).submit(file, 2L, TaskKind.PAPER, null, "pending").getData();
        jdbc.update("UPDATE user SET deleted=1 WHERE id IN (1,2)");
        assertFalse(ledger.renew(running));
        assertThrows(IllegalStateException.class, () -> ledger.markExternal(running));
        assertNull(ledger.claim());
        assertEquals(TaskState.FAILED, tasks.selectById(pending).getStatus());
        verifyNoInteractions(limiter);
    }
}
