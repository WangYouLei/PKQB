package pkqb.practice;

import org.junit.jupiter.api.Test;
import pkqb.classroom.Assignments;
import pkqb.config.GlobalExceptionHandler.PermissionDeniedException;
import pkqb.config.GlobalExceptionHandler.ResourceNotFoundException;
import pkqb.mapper.QuestionMapper;
import pkqb.mapper.RubricMapper;
import pkqb.mapper.UserMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 验证个人组卷的所有权、历史版本复用和首页统计。 */
class PersonalBankTest extends LearningFixture {
    /** 从真实存储创建独立题库。 */
    private QuestionBank bank() {
        return new QuestionBank(jdbc, versions, codec, mapper(RubricMapper.class), mapper(QuestionMapper.class),
                mapper(UserMapper.class), images);
    }

    /** 同一题可被不同卷引用，原题修改后继续保留收藏的内容。 */
    @Test
    void reuseDoesNotCopyPermissionsOrRewriteOldVersions() {
        var bank = bank();
        var request = new QuestionBank.Save(10,0,1,"分数");
        assertThrows(PermissionDeniedException.class, () -> inTransaction(() -> bank.save(2,request)));
        var id = inTransaction(() -> bank.save(1, request));
        assertEquals(id, bank.list(1,1,"分数").get(0).id());
        assertEquals(id, inTransaction(() -> bank.save(1, new QuestionBank.Save(10,1,1,null))));
        assertThrows(pkqb.config.GlobalExceptionHandler.ConflictException.class,
                () -> inTransaction(() -> bank.save(1, new QuestionBank.Save(10,0,1,"修改旧题标签"))));
        var compose = new QuestionBank.Compose("重练卷", List.of(id));
        assertThrows(ResourceNotFoundException.class, () -> inTransaction(() -> bank.compose(2,compose)));
        jdbc.update("UPDATE question SET answer='3' WHERE id=101");
        jdbc.update("UPDATE rubric SET question_version=2 WHERE id=10");
        long copy = inTransaction(() -> bank.compose(1, compose)).rubricId();
        var view = inTransaction(() -> practice.start(1, new PracticeModels.Start(copy, null)));
        assertEquals(id, view.prompt().revisionId());
        assertNotEquals(101L, view.prompt().id());
        assertEquals("0.5", jdbc.queryForObject("SELECT answer FROM question WHERE rubric_id=?", String.class, copy));
        assertThrows(PermissionDeniedException.class, () -> practice.start(2, new PracticeModels.Start(copy, null)));
        bank.remove(1,id);
        assertTrue(bank.list(1,1,null).isEmpty());
        assertEquals(id, practice.read(1,view.id(),1).prompt().revisionId());
    }

    /** 首次体验不会重复建卷，最近轮次和知识点按本人统计，撤回共享后隐藏入口。 */
    @Test
    void sampleAndHomeAreRealPracticeData() {
        var bank = bank();
        var overview = new LearningOverview(jdbc, memberships, new Assignments(memberships,versions,jdbc));
        var sample = inTransaction(() -> bank.sample(2));
        assertEquals(sample, inTransaction(() -> bank.sample(2)));
        var sampleView = inTransaction(() -> practice.start(2, new PracticeModels.Start(sample.rubricId(), null)));
        assertEquals(3, sampleView.total());
        assertTrue(sampleView.prompt().optionsJson().contains("1/3"));
        submit(sampleView,"trial","B");
        submit(start(),"mistake","0.25");
        var today = overview.today(2);
        assertEquals(2, today.active().size());
        assertEquals(2, today.topics().size());
        assertEquals(1, today.topics().get(0).incorrect());
        assertEquals(1, today.topics().get(1).independent());
        assertTrue(overview.today(1).active().isEmpty());
        jdbc.update("UPDATE rubric SET is_private=1 WHERE id=10");
        assertEquals(1, overview.today(2).active().size());
    }

    /** 只读成员不能复制整卷。副本可独立编辑且不会带走原作者的作答记录。 */
    @Test
    void paperCopyKeepsQuestionsAndImagesPrivate() {
        var bank = bank();
        assertThrows(PermissionDeniedException.class, () -> inTransaction(() -> bank.copy(2, 10)));
        var original = inTransaction(() -> practice.start(1, new PracticeModels.Start(10, null)));
        long copy = inTransaction(() -> bank.copy(1, 10)).rubricId();
        var session = inTransaction(() -> practice.start(1, new PracticeModels.Start(copy, null)));
        assertTrue(session.title().endsWith("副本"));
        assertEquals(2, session.total());
        assertTrue(session.marks().isEmpty());
        assertEquals(original.prompt().revisionId(), session.prompt().revisionId());
        assertNotEquals(original.prompt().id(), session.prompt().id());
        assertEquals(1, session.prompt().resources().size());
        assertThrows(PermissionDeniedException.class, () -> practice.start(2, new PracticeModels.Start(copy, null)));
        jdbc.update("UPDATE question SET answer='10' WHERE rubric_id=?", copy);
        assertEquals("0.5", jdbc.queryForObject("SELECT answer FROM question WHERE id=101", String.class));
    }

    /** 标题仅作展示，收藏、二次组卷、编辑副本都不能凭空产生复测标签。 */
    @Test
    void titleFallbackIsNotAnExplicitTag() {
        var bank = bank();
        jdbc.update("UPDATE rubric SET title='条件概率' WHERE id=10");
        String id = inTransaction(() -> bank.save(1, new QuestionBank.Save(10, 0, 1, null)));
        long copy = inTransaction(() -> bank.copy(1, 10)).rubricId();
        long composed = inTransaction(() -> bank.compose(1, new QuestionBank.Compose("另一份卷", List.of(id)))).rubricId();
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM question_topic", Integer.class));
        for (long paper : List.of(copy, composed)) {
            var view = inTransaction(() -> practice.start(1, new PracticeModels.Start(paper, null)));
            assertFalse(view.prompt().tagged());
        }
        String tagged = inTransaction(() -> bank.save(1, new QuestionBank.Save(10, 0, 1, "条件概率")));
        assertNotEquals(id, tagged);
        assertTrue(versions.item(10, 1, 1).tagged());
    }
}
