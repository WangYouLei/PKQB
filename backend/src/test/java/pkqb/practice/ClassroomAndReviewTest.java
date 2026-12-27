package pkqb.practice;

import org.junit.jupiter.api.Test;
import pkqb.common.StudyTime;
import pkqb.classroom.Assignments;
import pkqb.classroom.MembershipService;
import pkqb.config.GlobalExceptionHandler.ConflictException;
import pkqb.config.GlobalExceptionHandler.PermissionDeniedException;
import pkqb.config.GlobalExceptionHandler.ResourceNotFoundException;
import pkqb.mapper.WrongQuestionMapper;
import pkqb.service.WrongQuestionService.Filter;
import pkqb.pojo.dto.ReviewResultRequest;

import static org.junit.jupiter.api.Assertions.*;

/** 验证班级内最小授权、不可重交的作业和只对本人开放的复盘。 */
class ClassroomAndReviewTest extends LearningFixture {
    /** 学生转班、试卷撤回、教师撤职后即时失去相应权限。 */
    @Test
    void revocationSuspendsAssignmentWithoutDeletingProgress() {
        jdbc.update("UPDATE `user` SET role=1 WHERE id=3");
        var teaching = new Assignments(memberships, versions, jdbc);
        var book = new ReviewNotebook(mapper(WrongQuestionMapper.class), grading, jdbc);
        memberships.teaching(3, new MembershipService.Teaching(1, 1, true));
        var task = inTransaction(() -> teaching.publish(1, new Assignments.Create(10, "课堂", StudyTime.today().plusDays(2))));
        var start = new PracticeModels.Start(10, task.id());
        var view = inTransaction(() -> practice.start(2, start));
        var next = inTransaction(() -> practice.progress(2, view.id(), new PracticeModels.Progress(0,1,2,"",0)));
        var submitted = submit(next, "open-answer", "我会使用乘法公式");
        assertEquals(1, book.pending(2, 10L, 1).size());

        memberships.teaching(3, new MembershipService.Teaching(1, 1, false));
        assertTrue(teaching.mine(2).isEmpty());
        assertTrue(book.pending(2, 10L, 1).isEmpty());
        assertThrows(ResourceNotFoundException.class, () -> practice.read(2, view.id(), null));
        assertThrows(ResourceNotFoundException.class, () -> inTransaction(() -> practice.start(2, start)));
        assertThrows(ResourceNotFoundException.class, () -> inTransaction(() ->
                practice.assess(2, view.id(), new PracticeModels.Assessment(2, true))));

        memberships.teaching(3, new MembershipService.Teaching(1, 1, true));
        assertEquals(1, teaching.mine(2).get(0).submitted());
        assertEquals(submitted.revision(), practice.read(2, view.id(), null).revision());
        assertEquals(1, book.pending(2, null, 1).size());
        jdbc.update("UPDATE `user` SET class_id=2 WHERE id=1");
        assertTrue(teaching.mine(2).isEmpty());
        assertThrows(ResourceNotFoundException.class, () -> practice.read(2, view.id(), null));
    }

    /** 验证已发布的卷版本、原名单与当前班级共同限制访问。 */
    @Test
    void assignedVersionAndClassRosterStayBound() {
        jdbc.update("UPDATE `user` SET role=1 WHERE id=3");
        var teaching = new Assignments(memberships, versions, jdbc);
        var cmd = new Assignments.Create(10, "课堂练习", StudyTime.today().plusDays(2));
        assertThrows(PermissionDeniedException.class, () -> inTransaction(() -> teaching.publish(1, cmd)));
        memberships.teaching(3, new MembershipService.Teaching(1, 1, true));
        var task = inTransaction(() -> teaching.publish(1, cmd));
        assertEquals(1, teaching.teaching(1).size());
        assertEquals(1, teaching.mine(2).size());
        assertTrue(teaching.mine(3).isEmpty());
        assertFalse(teaching.mine(2).get(0).finished());
        var start = new PracticeModels.Start(10, task.id());
        jdbc.update("UPDATE rubric SET question_version=4 WHERE id=10");
        var view = inTransaction(() -> practice.start(2, start));
        assertEquals(0L, view.paperVersion());
        assertThrows(ConflictException.class, () -> practice.archive(2, view.id(), new PracticeModels.Archive(0)));
        var first = submit(view, "answer", "50%");
        var next = inTransaction(() -> practice.progress(2, first.id(), new PracticeModels.Progress(1,1,2,"",0)));
        submit(next, "skip", "");
        assertTrue(teaching.mine(2).get(0).finished());
        assertEquals(view.id(), inTransaction(() -> practice.start(2, start)).id());
        var report = teaching.report(1, task.id());
        assertEquals(1, report.students().size());
        assertEquals(2, report.students().get(0).submitted());
        assertEquals(1, report.students().get(0).independent());
        assertEquals(1, report.students().get(0).revealed());
        assertEquals(1, report.questions().get(0).independent());
        assertFalse(codec.write(report).contains("50%"));
        jdbc.update("UPDATE `user` SET class_id=2 WHERE id=2");
        assertTrue(teaching.report(1, task.id()).students().isEmpty());
        assertTrue(teaching.mine(2).isEmpty());
        jdbc.update("UPDATE `user` SET class_id=1 WHERE id=2");
        teaching.withdraw(1, task.id());
        assertThrows(ResourceNotFoundException.class, () -> practice.read(2, view.id(), 1));
        memberships.teaching(3, new MembershipService.Teaching(1, 1, false));
        assertThrows(PermissionDeniedException.class, () -> teaching.report(1, task.id()));
    }

    /** 复习沿用错题快照；暂停、恢复、一次性提交和删除都要同时处理排期和历史。 */
    @Test
    void notebookIsPrivateAndReadyForReview() {
        var book = new ReviewNotebook(mapper(WrongQuestionMapper.class), grading, jdbc);
        submit(start(), "wrong", "1/3");
        long id = jdbc.queryForObject("SELECT id FROM wrong_question", Long.class);
        jdbc.update("UPDATE wrong_question SET next_review_date=?", StudyTime.today());
        jdbc.update("UPDATE question SET answer='1' WHERE id=101");
        assertThrows(ResourceNotFoundException.class, () -> book.detail(1, id));
        var note = inTransaction(() -> book.save(2, id, new ReviewNotebook.Note(ReviewNotebook.Reason.QUESTION,"题图疑问",false)));
        assertTrue(note.paused());
        assertEquals(1, wrong.getWrongQuestions(2L, 1, 20, Filter.PAUSED, 10L).getData().getTotal());
        assertEquals(0, wrong.getWrongQuestions(2L, 1, 20, Filter.PAUSED, 11L).getData().getTotal());
        assertEquals(0, wrong.getTodayReviewQuestions(2L).getData().size());
        assertEquals(0, wrong.getWrongQuestionStats(2L).getData().todayReviewCount());
        inTransaction(() -> book.save(2, id, new ReviewNotebook.Note(ReviewNotebook.Reason.CONDITION,"检查条件",false)));
        assertEquals(1, wrong.getTodayReviewQuestions(2L).getData().size());
        var check = new ReviewNotebook.Check("1/2", StudyTime.today());
        assertEquals(Grading.Verdict.CORRECT, book.check(2, id, check).verdict());
        var request = new ReviewResultRequest();
        request.setWrongQuestionId(id);
        request.setNextReviewDate(StudyTime.today());
        request.setAnswer("50%");
        request.setCorrect(false);
        assertEquals(409, inTransaction(() -> wrong.submitReviewResult(request, 2L)).getCode());
        request.setCorrect(true);
        assertEquals(200, inTransaction(() -> wrong.submitReviewResult(request, 2L)).getCode());
        assertEquals(409, inTransaction(() -> wrong.submitReviewResult(request, 2L)).getCode());
        assertEquals(1, book.detail(2, id).history().size());
        assertEquals("50%", book.detail(2, id).history().get(0).answer());
        inTransaction(() -> wrong.batchDeleteWrongQuestions(java.util.List.of(id), 2L));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM review_history", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM review_note", Integer.class));
    }

    /** 待核对只包含可继续自评的本人作答，撤权后立即移除，不把自评算入独立答对。 */
    @Test
    void pendingFollowsVisibilityAndAssessment() {
        var book = new ReviewNotebook(mapper(WrongQuestionMapper.class), grading, jdbc);
        var first = submit(start(), "first", "1/2");
        var second = inTransaction(() -> practice.progress(2, first.id(), new PracticeModels.Progress(1,1,2,"",0)));
        var done = submit(second, "answer", "用乘法公式");
        assertEquals(2, book.pending(2, 10L, 1).get(0).position());
        assertTrue(book.pending(2, 11L, 1).isEmpty());
        assertTrue(book.pending(1, null, 1).isEmpty());
        assertTrue(book.pending(2, null, 2).isEmpty());
        jdbc.update("UPDATE rubric SET is_private=1 WHERE id=10");
        assertTrue(book.pending(2, null, 1).isEmpty());
        jdbc.update("UPDATE rubric SET is_private=0 WHERE id=10");
        inTransaction(() -> practice.assess(2, done.id(), new PracticeModels.Assessment(2, true)));
        assertTrue(book.pending(2, null, 1).isEmpty());
        assertEquals(1, practice.read(2, done.id(), null).counts().independent());
    }

    /** 错题卡保留同版第一次和最近一次作答，反复答错在分页前筛选。 */
    @Test
    void firstAndLatestAreBoundToTheSamePaperVersion() {
        var book = new ReviewNotebook(mapper(WrongQuestionMapper.class), grading, jdbc);
        var first = submit(start(), "first", "1/3");
        var second = inTransaction(() -> practice.progress(2, first.id(), new PracticeModels.Progress(1,1,2,"",0)));
        submit(second, "skip", "");
        assertTrue(book.pending(2, null, 1).isEmpty());
        assertEquals(0, wrong.getWrongQuestions(2L, 1, 20, Filter.REPEATED, null).getData().getTotal());
        var latest = submit(start(), "second", "1/4");
        long id = jdbc.queryForObject("SELECT id FROM wrong_question", Long.class);
        var detail = book.detail(2, id);
        assertEquals("1/3", detail.first().answer());
        assertEquals(1, detail.first().position());
        assertEquals("1/4", detail.latest().answer());
        assertEquals(latest.id(), detail.latest().sessionId());
        assertEquals(1, wrong.getWrongQuestions(2L, 1, 20, Filter.REPEATED, 10L).getData().getTotal());
        jdbc.update("UPDATE wrong_question SET source_version=NULL WHERE id=?", id);
        assertNull(book.detail(2, id).first());
        assertNull(book.detail(2, id).latest());
    }
}
