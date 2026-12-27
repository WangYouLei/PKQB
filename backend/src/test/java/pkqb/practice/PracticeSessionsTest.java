package pkqb.practice;

import org.junit.jupiter.api.Test;
import pkqb.classroom.Assignments;
import pkqb.classroom.MembershipService;
import pkqb.common.StudyTime;
import pkqb.config.GlobalExceptionHandler.ConflictException;
import pkqb.config.GlobalExceptionHandler.PermissionDeniedException;
import pkqb.config.GlobalExceptionHandler.ResourceNotFoundException;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;
import static pkqb.practice.PracticeModels.*;

/** 验证真实事务内的恢复、判分、双窗口提交与变更权限边界。 */
class PracticeSessionsTest extends LearningFixture {
    /** 换设备时恢复草稿，首次作答和看过提示的结果分开。 */
    @Test
    void preservesDraftAndCountsAssistance() {
        var first = start();
        assertEquals(1, first.prompt().resources().size());
        assertNull(first.solution());
        assertFalse(codec.write(first).contains("answer.png"));
        var other = start();
        assertEquals(first.id(), other.id());
        inTransaction(() -> practice.progress(2, first.id(), new Progress(0, 1, 1, "1/", 1)));
        assertThrows(ConflictException.class, () -> submit(other, "stale", "1/2"));
        var resumed = start();
        assertEquals("1/", resumed.answer());
        var progress = inTransaction(() -> practice.progress(2, first.id(), new Progress(1, 1, 1, "1/2", 0)));
        assertEquals(1, progress.hintLevel());
        var graded = submit(progress, "one", "1/2");
        assertEquals(1, graded.counts().assisted());
        assertEquals("one", graded.marks().get(0).attemptId());
        assertEquals(0, graded.counts().independent());
        assertEquals("0.5", graded.solution().answer());
        assertEquals(1, graded.solution().resources().size());
        assertEquals(graded.revision(), submit(progress, "one", "1/2").revision());
        assertThrows(ConflictException.class, () -> submit(progress, "one", "50%"));
        var next = inTransaction(() -> practice.progress(2, graded.id(), new Progress(graded.revision(), 1, 2, "", 0)));
        assertThrows(ConflictException.class, () -> submit(next, "one", "重复编号"));
        var done = submit(next, "two", "乘积与交集概率相同");
        assertEquals(State.FINISHED, done.state());
        assertEquals(List.of("one", "two"), done.marks().stream().map(Mark::attemptId).toList());
        assertEquals(1, done.counts().pending());
        assertEquals(0, wrong.getWrongQuestionStats(2L).getData().totalCount());
        var self = new Assessment(2, false);
        var assessed = inTransaction(() -> practice.assess(2, done.id(), self));
        assertFalse(assessed.marks().get(1).selfCorrect());
        inTransaction(() -> practice.assess(2, done.id(), self));
        assertThrows(ConflictException.class, () -> inTransaction(() -> practice.assess(2, done.id(), new Assessment(2,true))));
        assertEquals(1, jdbc.queryForObject("SELECT wrong_count FROM wrong_question", Integer.class));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM practice_attempt", Integer.class));
        assertNotEquals(first.id(), start().id());
    }

    /** 练习绑定旧版，编辑后仍按旧版判题，撤销共享后不再返回先前的内容。 */
    @Test
    void freezesContentButRechecksVisibility() {
        var view = start();
        jdbc.update("UPDATE question SET answer='1' WHERE id=101");
        jdbc.update("UPDATE rubric SET question_version=1 WHERE id=10");
        var result = submit(view, "initial", "1");
        assertEquals(0L, result.paperVersion());
        assertEquals(1L, result.latestVersion());
        assertEquals(1, result.counts().wrong());
        assertEquals("0.5", jdbc.queryForObject("SELECT answer FROM wrong_question", String.class));
        assertThrows(ResourceNotFoundException.class, () -> practice.read(1, view.id(), null));
        assertThrows(PermissionDeniedException.class, () -> practice.start(3, new Start(10,null)));
        jdbc.update("UPDATE rubric SET is_private=1 WHERE id=10");
        assertThrows(PermissionDeniedException.class, () -> practice.read(2, view.id(), 1));
        assertThrows(PermissionDeniedException.class, () -> submit(view, "initial", "1"));
    }

    /** 同一题两个窗口使用不同请求编号时，只有一个能计入排期和作答历史。 */
    @Test
    void parallelAttemptsHaveOneWinner() throws Exception {
        var view = start();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        var gate = new CountDownLatch(1);
        try {
            var attempts = List.of("a", "b").stream().map(id -> pool.submit(() -> {
                gate.await();
                try {
                    submit(view, id, "0");
                    return 1;
                } catch (ConflictException ex) {
                    return 0;
                }
            })).toList();
            gate.countDown();
            assertEquals(1, attempts.get(0).get(15, TimeUnit.SECONDS) + attempts.get(1).get(15, TimeUnit.SECONDS));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM practice_attempt", Integer.class));
            assertEquals(1, jdbc.queryForObject("SELECT wrong_count FROM wrong_question", Integer.class));
        } finally {
            pool.shutdownNow();
        }
    }

    /** 直接揭晓的作答不计独立正确，放弃后只能重新发起个人练习。 */
    @Test
    void revealAndArchiveAreExplicit() {
        var first = start();
        var revealed = inTransaction(() -> practice.progress(2, first.id(), new Progress(0, 1, 1, "", 3)));
        assertNotNull(revealed.solution());
        var answer = submit(revealed, "read", "0.5");
        assertEquals(1, answer.counts().revealed());
        assertEquals(0, answer.counts().independent());
        assertThrows(ConflictException.class, () -> practice.archive(2, answer.id(), new Archive(0)));
        inTransaction(() -> { practice.archive(2, answer.id(), new Archive(answer.revision())); return null; });
        assertEquals(State.ARCHIVED, practice.read(2, answer.id(), null).state());
        assertNotEquals(answer.id(), start().id());
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM question_revision", Integer.class));
    }

    /** 同题仅修订答案或调整题序时，按新答案核对旧输入，原始判定、进度和学生笔记不改写。 */
    @Test
    void rechecksOnlyTheOriginalSubmissionAgainstTheSamePrompt() {
        jdbc.update("INSERT INTO question_topic(question_id,topic) VALUES(101,'条件概率')");
        var old = submit(start(), "auto-wrong", "1/3");
        var notebook = new ReviewNotebook(mapper(pkqb.mapper.WrongQuestionMapper.class), grading, jdbc);
        long wrongId = jdbc.queryForObject("SELECT id FROM wrong_question", Long.class);
        inTransaction(() -> notebook.save(2, wrongId, new ReviewNotebook.Note(ReviewNotebook.Reason.CONDITION, "读题", false)));
        assertEquals(1, retests.visit(2).upcoming().size());
        assertThrows(ResourceNotFoundException.class, () -> practice.recheck(1, old.id(), 1));
        assertThrows(ConflictException.class, () -> practice.recheck(2, old.id(), 2));
        assertNull(inTransaction(() -> practice.recheck(2, old.id(), 1)).correctedVersion());
        jdbc.update("UPDATE question SET answer='1/3', order_index=3 WHERE id=101");
        jdbc.update("UPDATE rubric SET question_version=1 WHERE id=10");
        var result = inTransaction(() -> practice.recheck(2, old.id(), 1));
        assertEquals(1L, result.correctedVersion());
        assertEquals(1L, inTransaction(() -> practice.recheck(2, old.id(), 1)).correctedVersion());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM practice_correction", Integer.class));
        var current = practice.read(2, old.id(), 1);
        assertEquals(1L, current.marks().get(0).correctedVersion());
        assertEquals(Grading.Verdict.INCORRECT, current.grade().verdict());
        assertEquals(old.revision(), current.revision());
        assertEquals(0, current.counts().independent());
        var card = notebook.detail(2, wrongId);
        assertEquals("读题", card.note().note());
        assertEquals(1L, card.first().correctedVersion());
        assertTrue(card.note().paused());
        assertTrue(retests.visit(2).upcoming().isEmpty());
        jdbc.update("UPDATE topic_retest SET first_error_at=?", pkqb.common.StudyTime.now().minusDays(4));
        assertEquals(0, retests.visit(2).stats().eligible());
    }

    /** 题面、图、权限发生变化或模型已没有标准答案时，不能把另一版的结果套到旧输入上。 */
    @Test
    void changedQuestionOrRevokedAccessCannotConfirmCorrection() {
        var old = submit(start(), "initial-text", "1/3");
        jdbc.update("UPDATE question SET answer='1/3', question_text='另一题' WHERE id=101");
        jdbc.update("UPDATE rubric SET question_version=1 WHERE id=10");
        assertNull(inTransaction(() -> practice.recheck(2, old.id(), 1)).correctedVersion());
        jdbc.update("UPDATE question SET question_text='一半等于多少？' WHERE id=101");
        jdbc.update("UPDATE question_resource SET url='https://example.invalid/new.png' WHERE type='question_image'");
        jdbc.update("UPDATE rubric SET question_version=2 WHERE id=10");
        assertNull(inTransaction(() -> practice.recheck(2, old.id(), 1)).correctedVersion());
        jdbc.update("UPDATE rubric SET is_private=1 WHERE id=10");
        assertThrows(PermissionDeniedException.class, () -> inTransaction(() -> practice.recheck(2, old.id(), 1)));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM practice_correction", Integer.class));
    }

    /** 同卷不同学生保存时，第一份草稿尚未提交也不能阻塞另一位学生写草稿和交题。 */
    @Test
    void classmatesCanWriteTheSameAssignmentIndependently() throws Exception {
        jdbc.update("UPDATE `user` SET role=1 WHERE id=3");
        jdbc.update("INSERT INTO `user`(id,username,password_hash,student_no,class_id) VALUES(4,'丁','test','004',1)");
        memberships.teaching(3, new MembershipService.Teaching(1, 1, true));
        var teacher = new Assignments(memberships, versions, jdbc);
        var task = inTransaction(() -> teacher.publish(1, new Assignments.Create(10, "一起练习", StudyTime.today())));
        var request = new Start(10, task.id());
        var first = inTransaction(() -> practice.start(2, request));
        var second = inTransaction(() -> practice.start(4, request));
        var pool = Executors.newSingleThreadExecutor();
        try {
            inTransaction(() -> {
                practice.progress(2, first.id(), new Progress(0, 1, 1, "一半", 0));
                var classmate = pool.submit(() -> inTransaction(() -> {
                    var saved = practice.progress(4, second.id(), new Progress(0, 1, 1, "50%", 0));
                    return practice.submit(4, saved.id(), new Submit(saved.revision(), 1, "four", "50%", false));
                }));
                var result = assertDoesNotThrow(() -> classmate.get(5, TimeUnit.SECONDS));
                assertEquals(Grading.Verdict.CORRECT, result.grade().verdict());
                return null;
            });
            assertEquals("一半", practice.read(2, first.id(), null).answer());
            assertEquals(1, practice.read(4, second.id(), null).marks().size());
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    /** MySQL 的共享锁必须约束撤回操作。撤回提交后，下一次写入立即失去访问资格。 */
    @Test
    void savingProtectsTheAccessDecisionUntilCommit() throws Exception {
        var view = start();
        var pool = Executors.newSingleThreadExecutor();
        var changing = new CountDownLatch(1);
        try {
            var withdrawal = inTransaction(() -> {
                practice.progress(2, view.id(), new Progress(0, 1, 1, "甲", 0));
                var update = pool.submit(() -> {
                    changing.countDown();
                    return jdbc.update("UPDATE rubric SET is_private=1 WHERE id=10");
                });
                assertTrue(assertDoesNotThrow(() -> changing.await(5, TimeUnit.SECONDS)));
                // H2 不支持共享读锁，只有 MySQL 负责验证并发撤回的等待行为。
                if (mysql) assertThrows(TimeoutException.class, () -> update.get(350, TimeUnit.MILLISECONDS));
                return update;
            });
            assertEquals(1, withdrawal.get(5, TimeUnit.SECONDS));
            assertThrows(PermissionDeniedException.class, () -> inTransaction(() ->
                    practice.progress(2, view.id(), new Progress(1, 1, 1, "乙", 0))));
            assertEquals("甲", jdbc.queryForObject("SELECT answer_text FROM practice_draft WHERE session_id=?",
                    String.class, view.id()));
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }
}
