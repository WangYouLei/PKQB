package pkqb.practice;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.transaction.TransactionDefinition;
import pkqb.classroom.MembershipService;
import pkqb.mapper.QuestionMapper;
import pkqb.mapper.QuestionResourceMapper;
import pkqb.mapper.RubricMapper;
import pkqb.mapper.UserMapper;
import pkqb.mapper.WrongQuestionMapper;
import pkqb.service.QuestionResourceService;
import pkqb.service.impl.WrongQuestionServiceImpl;
import pkqb.support.DatabaseFixture;

/** 练习、错题、题库和教学模块共享的真实关系库与生产 Mapper。 */
abstract class LearningFixture extends DatabaseFixture {
    /** 练习事务入口。 */
    protected PracticeSessions practice;
    /** 使用隔离数据库中的错答与练习题集。 */
    protected TopicRetests retests;
    /** 当前班级资格。 */
    protected MembershipService memberships;
    /** 历史卷题快照。 */
    protected PaperVersions versions;
    /** 已有错题排期服务。 */
    protected WrongQuestionServiceImpl wrong;
    /** 判题与图片快照。 */
    protected PracticeSnapshot grading;
    /** 试卷版本序列化器。 */
    protected StudyJson codec;
    /** 原始卷题图片。 */
    protected QuestionResourceService images;

    /** 准备同班互读的双题试卷，包括一道客观数值题和一道需要自评的简答题。 */
    @BeforeEach
    void prepareLearning() {
        transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        var json = new ObjectMapper().findAndRegisterModules();
        codec = new StudyJson(json);
        images = new QuestionResourceService(mapper(QuestionResourceMapper.class));
        memberships = new MembershipService(jdbc);
        grading = new PracticeSnapshot(json);
        versions = new PaperVersions(jdbc, mapper(RubricMapper.class), mapper(UserMapper.class),
                mapper(QuestionMapper.class), images, codec);
        wrong = new WrongQuestionServiceImpl(mapper(WrongQuestionMapper.class), mapper(QuestionMapper.class),
                mapper(UserMapper.class), mapper(RubricMapper.class), images, grading);
        retests = new TopicRetests(new RetestStore(jdbc, codec));
        practice = new PracticeSessions(new PracticeStore(jdbc, codec), versions, grading, wrong, retests);
        jdbc.update("INSERT INTO rubric(id,title,class_id,class_name,create_id,is_private,question_count)"
                + " VALUES(10,'概率与统计',1,'一班',1,0,2)");
        jdbc.update("INSERT INTO question(id,rubric_id,order_index,question_text,question_type,answer,explanation)"
                + " VALUES(101,10,1,'一半等于多少？','calculation','0.5','二分之一'),"
                + "(102,10,2,'如何判断独立？','short_answer','使用乘法公式','考察交集概率')");
        jdbc.update("INSERT INTO question_resource(question_id,type,url) VALUES "
                + "(101,'answer_image','https://example.invalid/answer.png'),"
                + "(101,'question_image','https://example.invalid/q.png')");
    }

    /** 本班同学以自己的账号进入个人练习。 */
    protected PracticeModels.View start() {
        return inTransaction(() -> practice.start(2, new PracticeModels.Start(10, null)));
    }

    /** 通过正式入口提交当前题。 */
    protected PracticeModels.View submit(PracticeModels.View view, String attemptId, String answer) {
        return inTransaction(() -> practice.submit(2, view.id(), new PracticeModels.Submit(view.revision(),
                view.position(), attemptId, answer, answer.isBlank())));
    }
}
