package pkqb.practice;

import org.junit.jupiter.api.Test;
import pkqb.common.StudyTime;
import pkqb.config.GlobalExceptionHandler.PermissionDeniedException;
import pkqb.insights.LearningMeasures;
import pkqb.insights.LearningReport;
import pkqb.insights.SolutionMeasures;
import pkqb.pojo.dto.SolutionResponse;

import static org.junit.jupiter.api.Assertions.*;

/** 验证真实会话、提交和复测事实产生的报表，禁止普通用户查看或借空样本虚构比率。 */
class LearningReportTest extends LearningFixture {
    /** 普通账号即使直接调用服务也不应拿到汇总，空样本必须保留为零。 */
    @Test
    void requiresCurrentAdminAndBoundedRange() {
        var reports = new LearningReport(jdbc, memberships);
        assertThrows(PermissionDeniedException.class, () -> reports.overview(1, 30));
        jdbc.update("UPDATE `user` SET role=1 WHERE id=3");
        assertThrows(IllegalArgumentException.class, () -> reports.overview(3, 100000));
        var empty = reports.overview(3, 30);
        assertEquals(0, empty.first().started());
        assertEquals(0, empty.attempts().submitted());
        assertEquals(0, empty.retests().stats().eligible());
        assertTrue(empty.solutions().isEmpty());
        assertEquals(0, empty.workflow().proofMs());
        jdbc.update("UPDATE `user` SET deleted=1 WHERE id=3");
        assertThrows(PermissionDeniedException.class, () -> reports.overview(3, 7));
    }

    /** 只统计首轮完成情况，后续练习仍计入提交量。已自评、提前看答案和更正均有独立口径。 */
    @Test
    void separatesOriginalVerdictFromCorrectionsAndAdoption() {
        jdbc.update("UPDATE `user` SET role=1 WHERE id=3");
        var first = submit(start(), "first-answer", "1/3");
        var second = inTransaction(() -> practice.progress(2, first.id(), new PracticeModels.Progress(1,1,2,"",0)));
        var done = submit(second, "second-answer", "自我判断");
        inTransaction(() -> practice.assess(2, done.id(), new PracticeModels.Assessment(2, true)));
        jdbc.update("UPDATE question SET answer='1/3' WHERE id=101");
        jdbc.update("UPDATE rubric SET question_version=1 WHERE id=10");
        inTransaction(() -> practice.recheck(2, first.id(), 1));
        submit(start(), "new-attempt", "");
        var workflow = new LearningMeasures(jdbc);
        workflow.resume(true, 20);
        workflow.resume(false, 1200);
        workflow.published(50L, 16);
        var measures = new SolutionMeasures(jdbc);
        var sample = new SolutionMeasures.Sample(SolutionMeasures.Purpose.TUTOR, true, false,
                SolutionResponse.Status.SUGGESTION, 2, 2, 60);
        measures.adopt(2, measures.record(2, sample));
        measures.record(2, new SolutionMeasures.Sample(SolutionMeasures.Purpose.TUTOR, true, false,
                SolutionResponse.Status.CONFLICT, 2, 1, 40));
        var report = new LearningReport(jdbc, memberships).overview(3, 7);
        assertEquals(new LearningReport.First(1,1), report.first());
        assertEquals(new LearningReport.Attempts(3,0,0,1,1,1,1,1), report.attempts());
        assertEquals(new LearningReport.Workflow(1,1,1,16,50000), report.workflow());
        assertEquals(new LearningReport.Solutions(SolutionMeasures.Purpose.TUTOR, true,2,1,1,0,0,1,4,3,100),
                report.solutions().get(0));
        assertFalse(codec.write(report).contains("自我判断"));
        assertFalse(codec.write(report).contains("first-answer"));
        jdbc.update("UPDATE practice_session SET created_at=? WHERE id=?", StudyTime.today().minusDays(10).atStartOfDay(), first.id());
        assertEquals(0, new LearningReport(jdbc, memberships).overview(3, 7).first().started());
    }

    /** 仅纳入完整结束的第 3 至 7 天观察期，已提交人数与知识点样本分别去重。 */
    @Test
    void usesOnlyClosedWindowsAndCountsPeopleSeparately() {
        var now = StudyTime.today();
        jdbc.update("UPDATE `user` SET role=1 WHERE id=3");
        for (int day : new int[]{7,8,9,10,11,14,15}) {
            jdbc.update("INSERT INTO topic_retest(id,user_id,topic,wrong_id,first_session,first_position,first_error_at,"
                            + "available) VALUES(?,2,?,1,?,1,?,?)",
                    "match-" + day, "知识点" + day, "s-" + day, now.minusDays(day).atTime(12,0), day != 14);
        }
        jdbc.update("UPDATE topic_retest SET visited_at=?, opened_at=?, verdict='CORRECT' WHERE id IN ('match-8','match-9')",
                now.minusDays(4).atTime(12,0), now.minusDays(4).atTime(12,0));
        jdbc.update("UPDATE topic_retest SET hint_level=1 WHERE id='match-9'");
        jdbc.update("INSERT INTO practice_correction VALUES('s-11',1,2,?)", now.atStartOfDay());
        var report = new LearningReport(jdbc, memberships).overview(3, 7).retests();
        assertEquals(now.minusDays(14), report.first());
        assertEquals(now.minusDays(8), report.last());
        assertEquals(1, report.participants());
        assertEquals(new RetestModels.Stats(4,3,2,2,1,1,1,0,3,1), report.stats());
    }
}
