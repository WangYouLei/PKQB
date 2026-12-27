package pkqb.practice;

import org.junit.jupiter.api.Test;
import pkqb.common.StudyTime;
import pkqb.config.GlobalExceptionHandler.ConflictException;
import pkqb.config.GlobalExceptionHandler.ResourceNotFoundException;
import pkqb.mapper.WrongQuestionMapper;
import pkqb.practice.RetestModels.Hint;
import pkqb.practice.RetestModels.Submit;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** 用固定时钟验证首次错误、日期边界、题目筛除、互斥和复测统计，不依赖模型或外部服务。 */
class TopicRetestsTest extends LearningFixture {
    /** 从月末跨月验证，以中国标准时间为准。 */
    private static final LocalDate FIRST = LocalDate.of(2026, 1, 30);

    /** 创建指定日期零点的被测服务。 */
    private TopicRetests day(int offset) {
        var zoned = FIRST.plusDays(offset).atStartOfDay(StudyTime.ZONE);
        return new TopicRetests(new RetestStore(jdbc, codec), Clock.fixed(zoned.toInstant(), StudyTime.ZONE));
    }

    /** 给第一题标注知识点并通过正式作答创建复测样本，仅在测试库中回拨首次错误时间。 */
    private String mistake(String topic) {
        jdbc.update("INSERT INTO question_topic(question_id,topic) VALUES(101,?)", topic);
        submit(start(), "mistake", "0.3");
        jdbc.update("UPDATE topic_retest SET first_error_at=?", FIRST.atTime(LocalTime.of(23, 59)));
        return jdbc.queryForObject("SELECT id FROM topic_retest WHERE user_id=2", String.class);
    }

    /** 逐题用各自的原始计数或概率独立验算，确保选项只有一个等价值且正确选项与之相符。 */
    @Test
    void everyReviewedCardHasOneCorrectAnswer() {
        var codes = new HashSet<String>();
        var stems = new HashSet<String>();
        for (var card : RetestCatalog.CARDS) {
            String expected = switch (card.code()) {
                case "library" -> "9/24";
                case "transfer" -> "14/40";
                case "orchard" -> "18/45";
                case "two-days" -> "40%";
                case "two-sensors" -> (7 * 6) + "/100";
                case "two-lamps" -> ((10 - 8) * (10 - 9)) + "/100";
                case "cards" -> "6/9";
                case "tickets" -> (5 - 1) + "/" + (15 - 2);
                case "marbles" -> (5 - 2) + "/" + (8 + 5 - 3);
                default -> fail("新增题目需提供独立的验算依据");
            };
            assertTrue(codes.add(card.code()));
            assertTrue(stems.add(PaperVersions.stemKey(card.text())));
            assertEquals(4, card.options().size());
            assertEquals(2, card.hints().size());
            int count = 0;
            for (int n = 0; n < card.options().size(); n++) {
                var grade = Grading.evaluate("calculation", expected, List.of(), List.of(), card.options().get(n));
                assertNotEquals(Grading.Verdict.PENDING, grade.verdict(), card.code());
                if (grade.verdict() == Grading.Verdict.CORRECT) {
                    count++;
                    assertEquals(card.answer(), Character.toString('A' + n), card.code());
                }
            }
            assertEquals(1, count, card.code());
        }
        assertEquals(9, codes.size());
    }

    /** 第 2 天尚未开放，第 3 天起可打开，重复打开仍是同一题，第 7 天提交有效，第 8 天只能回顾。 */
    @Test
    void oneFirstAttemptAcrossDevicesAndDateBoundaries() {
        String id = mistake("条件概率");
        var before = day(2).visit(2);
        assertTrue(before.due().isEmpty());
        assertEquals(0, before.stats().eligible());
        assertEquals(FIRST.plusDays(3), before.upcoming().get(0).start());
        assertThrows(ConflictException.class, () -> inTransaction(() -> day(2).open(2, id)));
        assertThrows(ResourceNotFoundException.class, () -> inTransaction(() -> day(3).open(1, id)));
        assertEquals(id, day(3).visit(2).due().get(0).id());
        var view = inTransaction(() -> day(3).open(2, id)).getData();
        assertNull(view.solution());
        assertTrue(view.hints().isEmpty());
        assertFalse(codec.write(view).contains("explanation"));
        assertEquals(view, inTransaction(() -> day(7).open(2, id)).getData());
        var cmd = new Submit(0, "first", "B");
        var result = inTransaction(() -> day(7).submit(2, id, cmd));
        assertEquals(Grading.Verdict.CORRECT, result.solution().verdict());
        assertEquals(result, inTransaction(() -> day(8).submit(2, id, cmd)));
        assertThrows(ConflictException.class, () -> inTransaction(() -> day(7).submit(2, id, new Submit(0, "first", "A"))));
        assertEquals(result, inTransaction(() -> day(8).open(2, id)).getData());
        var after = day(8).visit(2);
        assertTrue(after.due().isEmpty());
        assertEquals(new RetestModels.Stats(1,1,1,1,1,1,0,0,1,0), after.stats());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM practice_attempt", Integer.class));
    }

    /** 未按时返回、来过却未作答和主动揭晓分开统计，超期不能再提交。 */
    @Test
    void closedWindowIsNotAnIncorrectSubmission() {
        String id = mistake("事件独立性");
        var after = day(8).visit(2);
        assertTrue(after.due().isEmpty());
        assertEquals(1, after.stats().absent());
        assertEquals(0, after.stats().submitted());
        assertThrows(ConflictException.class, () -> inTransaction(() -> day(8).open(2, id)));
        inTransaction(() -> day(6).open(2, id));
        assertEquals(0, day(8).visit(2).stats().absent());
        assertThrows(ConflictException.class, () -> inTransaction(() -> day(8).submit(2, id, new Submit(0,"late","A"))));
        var revealed = inTransaction(() -> day(7).hint(2, id, new Hint(0,3)));
        assertNull(revealed.solution().verdict());
        assertThrows(ConflictException.class, () -> inTransaction(() -> day(7).submit(2, id, new Submit(1,"seen","D"))));
        assertEquals(new RetestModels.Stats(1,1,1,0,0,0,0,1,1,0), day(8).visit(2).stats());
    }

    /** 学生暂停后不能推送。恢复后优先匹配自己标注的错因，提示后作答不会落入独立正确率。 */
    @Test
    void pauseReasonHintAndCrossWindowConflict() {
        String id = mistake("条件概率");
        var notes = new ReviewNotebook(mapper(WrongQuestionMapper.class), grading, jdbc);
        long wrongId = jdbc.queryForObject("SELECT wrong_id FROM topic_retest", Long.class);
        inTransaction(() -> notes.save(2, wrongId, new ReviewNotebook.Note(ReviewNotebook.Reason.QUESTION, "有疑问", false)));
        assertTrue(day(3).visit(2).due().isEmpty());
        assertThrows(ResourceNotFoundException.class, () -> inTransaction(() -> day(3).open(2,id)));
        inTransaction(() -> notes.save(2, wrongId, new ReviewNotebook.Note(ReviewNotebook.Reason.CALCULATION, "约分", false)));
        var view = inTransaction(() -> day(3).open(2,id)).getData();
        assertTrue(view.text().contains("果园"));
        assertThrows(IllegalArgumentException.class, () -> inTransaction(() -> day(3).hint(2,id,new Hint(0,2))));
        var step = inTransaction(() -> day(3).hint(2,id,new Hint(0,1)));
        assertEquals(1, step.hints().size());
        assertEquals(step, inTransaction(() -> day(3).hint(2,id,new Hint(0,1))));
        assertThrows(ConflictException.class, () -> inTransaction(() -> day(3).submit(2,id,new Submit(0,"old","B"))));
        var result = inTransaction(() -> day(3).submit(2,id,new Submit(1,"fresh","A")));
        assertEquals(Grading.Verdict.CORRECT, result.solution().verdict());
        assertEquals(new RetestModels.Stats(1,1,1,1,0,0,1,0,0,0), day(4).visit(2).stats());
    }

    /** 未标注、主观自评和已经看答案的题目不创建首错复测。 */
    @Test
    void ignoresFallbackTopicAndSelfAssessment() {
        jdbc.update("UPDATE rubric SET title='条件概率' WHERE id=10");
        jdbc.update("INSERT INTO question_topic(question_id,topic) VALUES(102,'条件概率')");
        var first = submit(start(), "no-tag", "1/3");
        var next = inTransaction(() -> practice.progress(2, first.id(), new PracticeModels.Progress(1,1,2,"",0)));
        submit(next,"pending","需要核对");
        inTransaction(() -> practice.assess(2, first.id(), new PracticeModels.Assessment(2,false)));
        jdbc.update("INSERT INTO question_topic(question_id,topic) VALUES(101,'事件独立性')");
        jdbc.update("UPDATE rubric SET question_version=1 WHERE id=10");
        var retry = start();
        var revealed = inTransaction(() -> practice.progress(2,retry.id(),new PracticeModels.Progress(0,1,1,"",3)));
        submit(revealed,"with-answer","0.8");
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM topic_retest", Integer.class));
    }

    /** 同标签重复答错不延后起点。没有对应题目的知识点仍计入覆盖率分母。 */
    @Test
    void distinctTopicsAndSupply() {
        String id = mistake("暂时没有同类题");
        var current = start();
        inTransaction(() -> { practice.archive(2, current.id(), new PracticeModels.Archive(current.revision())); return null; });
        submit(start(), "again", "1/5");
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM topic_retest", Integer.class));
        assertEquals(id, jdbc.queryForObject("SELECT id FROM topic_retest", String.class));
        assertTrue(day(5).visit(2).due().isEmpty());
        assertEquals(new RetestModels.Stats(1,0,0,0,0,0,0,0,0,0), day(8).visit(2).stats());
    }

    /** 即使题号、空格不同，已打开过的同题也不能成为一份新的独立样本。 */
    @Test
    void excludesSeenStemsAndRechecksWhenOpening() {
        var pool = RetestCatalog.candidates("条件概率");
        jdbc.update("UPDATE question SET question_text=? WHERE id=102", pool.get(0).text().replace(" ", "  "));
        String id = mistake("条件概率");
        assertEquals(pool.get(1), new RetestStore(jdbc, codec).choose(2, "条件概率", ReviewNotebook.Reason.UNSET));
        var first = start();
        inTransaction(() -> { practice.archive(2, first.id(), new PracticeModels.Archive(first.revision())); return null; });
        jdbc.update("UPDATE question SET question_text=? WHERE id=101", pool.get(1).text());
        jdbc.update("UPDATE question SET question_text=? WHERE id=102", pool.get(2).text());
        jdbc.update("UPDATE rubric SET question_version=1 WHERE id=10");
        start();
        assertEquals(409, inTransaction(() -> day(3).open(2,id)).getCode());
        assertEquals(0, day(3).visit(2).stats().covered());
        assertTrue(day(3).visit(2).due().isEmpty());
    }

    /** 两个窗口同时提交不同答案，只有一次生效。 */
    @Test
    void simultaneousSubmissionsHaveOneWinner() throws Exception {
        String id = mistake("不放回抽样");
        inTransaction(() -> day(4).open(2,id));
        var pool = Executors.newFixedThreadPool(2);
        var gate = new CountDownLatch(1);
        try {
            var results = List.of("A","B").stream().map(key -> pool.submit(() -> {
                gate.await();
                try {
                    inTransaction(() -> day(4).submit(2,id,new Submit(0,key,key)));
                    return 1;
                } catch (ConflictException expected) {
                    return 0;
                }
            })).toList();
            gate.countDown();
            assertEquals(1, results.get(0).get(15, TimeUnit.SECONDS) + results.get(1).get(15, TimeUnit.SECONDS));
            assertEquals(1, day(4).visit(2).stats().submitted());
        } finally {
            pool.shutdownNow();
        }
    }
}
