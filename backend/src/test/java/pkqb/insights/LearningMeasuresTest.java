package pkqb.insights;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import pkqb.common.StudyTime;
import pkqb.config.GlobalExceptionHandler.ResourceNotFoundException;
import pkqb.pojo.dto.SolutionResponse;
import pkqb.support.DatabaseFixture;

import static org.junit.jupiter.api.Assertions.*;

/** 验证日汇总、授权采纳和自动去除身份字段。所有用例均在一次性测试库内运行。 */
class LearningMeasuresTest extends DatabaseFixture {
    /** 同日累加时长和题数，缺少计时的旧客户端不产生虚假的零秒校对。 */
    @Test
    void countsOnlyTimedPublishesAndSeparatesFailures() {
        var measures = new LearningMeasures(jdbc);
        measures.published(20L, 7);
        measures.published(6L, 2);
        measures.published(null, 10);
        measures.published(-1L, 100);
        measures.published(604801L, 200);
        measures.resume(true, 19);
        measures.resume(false, 31);
        assertEquals(3L, jdbc.queryForObject("SELECT COUNT(*) FROM learning_daily", Long.class));
        assertEquals(2L, jdbc.queryForObject("SELECT samples FROM learning_daily WHERE kind='PROOF'", Long.class));
        assertEquals(26000L, jdbc.queryForObject("SELECT elapsed_ms FROM learning_daily WHERE kind='PROOF'", Long.class));
        assertEquals(9L, jdbc.queryForObject("SELECT items FROM learning_daily WHERE kind='PROOF'", Long.class));
        assertEquals(31L, jdbc.queryForObject("SELECT elapsed_ms FROM learning_daily WHERE kind='RESUME_ERROR'", Long.class));
    }

    /** 只有本人的有效建议能被采纳，重复确认不增加成本或采纳数，失效后不再保留身份。 */
    @Test
    void adoptionIsScopedAndExpiresWithoutErasingTotals() {
        var measures = new SolutionMeasures(jdbc);
        var purpose = SolutionMeasures.Purpose.TUTOR;
        var ok = new SolutionMeasures.Sample(purpose, true, true, SolutionResponse.Status.SUGGESTION, 2, 2, 80);
        String id = measures.record(1, ok);
        assertNotNull(id);
        assertThrows(ResourceNotFoundException.class, () -> measures.adopt(2, id));
        measures.adopt(1, id);
        measures.adopt(1, id);
        assertNull(measures.record(1, new SolutionMeasures.Sample(purpose, false, false, null, 0, 0, 5)));
        assertNull(measures.record(1, new SolutionMeasures.Sample(purpose, true, false,
                SolutionResponse.Status.CONFLICT, 2, 0, 10)));
        assertNull(measures.record(1, new SolutionMeasures.Sample(purpose, false, false, null, 1, 1, 120)));
        assertEquals(1L, jdbc.queryForObject("SELECT SUM(adopted) FROM solution_measure", Long.class));
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(owner_id) FROM solution_measure", Long.class));
        jdbc.update("UPDATE solution_measure SET study_day=? WHERE id=?", StudyTime.today().minusDays(30), id);
        assertThrows(ResourceNotFoundException.class, () -> measures.adopt(1, id));
        measures.anonymize();
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(owner_id) FROM solution_measure", Long.class));
        assertEquals(3L, jdbc.queryForObject("SELECT SUM(platform_units) FROM solution_measure", Long.class));
        assertEquals(3L, jdbc.queryForObject("SELECT COUNT(*) FROM solution_measure", Long.class));
    }

    /** 统计依赖不可用时，原发布结果和解题响应仍可返回。 */
    @Test
    void measuresDoNotGateThePrimaryOperation() {
        var unavailable = new JdbcTemplate();
        assertDoesNotThrow(() -> new LearningMeasures(unavailable).resume(true, 1));
        assertNull(new SolutionMeasures(unavailable).record(1, new SolutionMeasures.Sample(
                SolutionMeasures.Purpose.EDITOR, false, false, SolutionResponse.Status.SUGGESTION, 1, 1, 10)));
    }
}
