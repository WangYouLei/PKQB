package pkqb.classroom;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import pkqb.common.StudyTime;
import pkqb.config.GlobalExceptionHandler.ConflictException;
import pkqb.config.GlobalExceptionHandler.PermissionDeniedException;
import pkqb.config.GlobalExceptionHandler.ResourceNotFoundException;
import pkqb.practice.PaperVersions;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** 在当前班级内布置共享试卷，并按冻结版本统计本人布置的作业。 */
@Service
@RequiredArgsConstructor
public class Assignments {
    /** 教师的实时班级资格。 */
    private final MembershipService membership;
    /** 试卷权限与历史版本。 */
    private final PaperVersions versions;
    /** 发布名单与学情统计。 */
    private final JdbcTemplate jdbc;

    /**
     * 仅允许本人当前班级中的共享卷。
     * @param rubricId 已由本教师发布的共享卷主键
     * @param title 作业名称
     * @param dueDate 截止日，Asia/Shanghai 日期 yyyy-MM-dd，当天可交
     */
    public record Create(@Positive long rubricId, @NotBlank @Size(max = 200) String title,
                         @NotNull LocalDate dueDate) { }

    /**
     * 作业概览。
     * @param id 作业编号
     * @param title 作业标题
     * @param rubricId 作业来源卷
     * @param total 题数
     * @param dueDate 截止日，Asia/Shanghai yyyy-MM-dd
     * @param withdrawn 教师是否已撤回或原卷已不可读
     * @param ended 是否已过截止日期
     */
    public record Assignment(String id, String title, long rubricId, int total, LocalDate dueDate,
                             boolean withdrawn, boolean ended) { }

    /**
     * 学生本人的作业状态。
     * @param task 作业概况
     * @param sessionId 已开始时的练习编号
     * @param submitted 已交题数
     * @param finished 本次作业是否已交完
     */
    public record StudentTask(Assignment task, String sessionId, int submitted, boolean finished) { }

    /**
     * 作业进度只展示姓名、完成量和统计，不向教师提供学生的个人作答原文。
     * @param userId 本班学生主键
     * @param name 学生姓名
     * @param submitted 完成提交的题数
     * @param independent 独立答对数
     * @param assisted 借助提示后答对数
     * @param wrong 答错数
     * @param pending 待自评或已自评数
     * @param revealed 看过答案或主动跳过的数量
     */
    public record Student(long userId, String name, int submitted, int independent, int assisted, int wrong,
                          int pending, int revealed) { }

    /**
     * 分题统计，无学生答案正文。
     * @param position 题号，从一开始
     * @param topic 知识点
     * @param submitted 已提交人数
     * @param independent 独立答对人数
     * @param wrong 答错人数
     */
    public record Difficulty(int position, String topic, int submitted, int independent, int wrong) { }

    /**
     * 教师查看本班本人布置作业的学习概况。
     * @param task 作业信息
     * @param students 当前仍在班的受邀学生
     * @param questions 按原题顺序统计的薄弱点
     */
    public record Report(Assignment task, List<Student> students, List<Difficulty> questions) { }

    /** 只允许对本班已共享的本人试卷布置作业，冻结发布当时的题序和学生名单。 */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Assignment publish(long teacher, Create command) {
        if (command.dueDate().isBefore(StudyTime.today())) throw new IllegalArgumentException("截止日不能早于今天");
        var paper = versions.require(teacher, command.rubricId(), true);
        int classId = membership.requireTeacher(teacher);
        if (paper.getCreateId() != teacher || !Integer.valueOf(classId).equals(paper.getClassId())
                || !Boolean.FALSE.equals(paper.getIsPrivate())) {
            throw new PermissionDeniedException("请先把自己的试卷共享到当前班级");
        }
        int count = versions.freeze(paper);
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO class_assignment(id,teacher_id,class_id,rubric_id,paper_version,title,total,due_date) "
                        + "VALUES(?,?,?,?,?,?,?,?)", id, teacher, classId, paper.getId(), paper.getQuestionVersion(),
                command.title().strip(), count, command.dueDate());
        int included = jdbc.update("INSERT INTO assignment_member(assignment_id,user_id) SELECT ?,u.id FROM `user` u "
                + "LEFT JOIN class_teacher t ON t.user_id=u.id AND t.class_id=u.class_id "
                + "WHERE u.deleted=0 AND u.class_id=? AND u.role=0 AND t.user_id IS NULL", id, classId);
        if (included == 0) throw new ConflictException("当前班级还没有可接收作业的学生");
        return new Assignment(id, command.title().strip(), paper.getId(), count, command.dueDate(), false, false);
    }

    /** 教师只能撤回自己当前班级的作业，原始答题记录保留。 */
    @Transactional(rollbackFor = Exception.class)
    public void withdraw(long userId, String id) {
        int classId = membership.requireTeacher(userId);
        if (jdbc.update("UPDATE class_assignment SET withdrawn=1 WHERE id=? AND teacher_id=? AND class_id=? "
                + "AND withdrawn=0", id, userId, classId) != 1) throw new ConflictException("作业已撤回或不属于当前教师");
    }

    /** 查询最近发布的作业，私有化或移除来源试卷时视为当前不可用。 */
    public List<Assignment> teaching(long userId) {
        int classId = membership.requireTeacher(userId);
        return jdbc.query("SELECT a.id,a.title,a.rubric_id,a.total,a.due_date,a.withdrawn,r.id "
                        + "FROM class_assignment a LEFT JOIN rubric r ON r.id=a.rubric_id AND r.class_id=a.class_id "
                        + "AND r.deleted=0 AND r.is_private=0 WHERE a.class_id=? AND a.teacher_id=? "
                        + "ORDER BY a.created_at DESC,a.id DESC LIMIT 100",
                (r, i) -> new Assignment(r.getString(1), r.getString(2), r.getLong(3), r.getInt(4),
                        r.getDate(5).toLocalDate(), r.getBoolean(6) || r.getObject(7) == null,
                        r.getDate(5).toLocalDate().isBefore(StudyTime.today())), classId, userId);
    }

    /** 查询本人的班级作业，先给出未完成且尚未到期的作业。 */
    public List<StudentTask> mine(long user) {
        return jdbc.query("SELECT a.id,a.title,a.rubric_id,a.total,a.due_date,s.id,s.state,"
                        + "(SELECT COUNT(*) FROM practice_attempt p WHERE p.session_id=s.id)"
                        + AssignmentAccess.VISIBLE_ROSTER
                        + "LEFT JOIN practice_session s ON s.assignment_id=a.id AND s.user_id=m.user_id "
                        + "WHERE m.user_id=? ORDER BY CASE WHEN a.due_date>=? AND (s.id IS NULL OR s.state='ACTIVE') "
                        + "THEN 0 ELSE 1 END,a.due_date,a.created_at DESC LIMIT 50",
                (r, i) -> new StudentTask(new Assignment(r.getString(1), r.getString(2), r.getLong(3),
                        r.getInt(4), r.getDate(5).toLocalDate(), false, r.getDate(5).toLocalDate().isBefore(StudyTime.today())),
                        r.getString(6), r.getInt(8), "FINISHED".equals(r.getString(7))), user, StudyTime.today());
    }

    /** 同一事务快照读取教师资格与两类统计，所有参与者仍须属于原班级。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report report(long user, String id) {
        int classId = membership.requireTeacher(user);
        var task = jdbc.query("SELECT id,title,rubric_id,total,due_date,withdrawn FROM class_assignment "
                        + "WHERE id=? AND teacher_id=? AND class_id=?",
                (r, i) -> new Assignment(r.getString(1), r.getString(2), r.getLong(3), r.getInt(4),
                        r.getDate(5).toLocalDate(), r.getBoolean(6), r.getDate(5).toLocalDate().isBefore(StudyTime.today())),
                id, user, classId).stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("作业不存在"));
        var students = jdbc.query("SELECT u.id,u.username,COUNT(p.position_no),"
                        + "SUM(CASE WHEN p.hint_level=0 AND p.verdict='CORRECT' THEN 1 ELSE 0 END),"
                        + "SUM(CASE WHEN p.hint_level IN (1,2) AND p.verdict='CORRECT' THEN 1 ELSE 0 END),"
                        + "SUM(CASE WHEN p.hint_level<3 AND p.verdict='INCORRECT' THEN 1 ELSE 0 END),"
                        + "SUM(CASE WHEN p.hint_level<3 AND p.verdict='PENDING' THEN 1 ELSE 0 END),"
                        + "SUM(CASE WHEN p.hint_level=3 THEN 1 ELSE 0 END) FROM assignment_member m "
                        + "JOIN `user` u ON u.id=m.user_id AND u.deleted=0 AND u.class_id=? "
                        + "LEFT JOIN practice_session s ON s.assignment_id=m.assignment_id AND s.user_id=m.user_id "
                        + "LEFT JOIN practice_attempt p ON p.session_id=s.id WHERE m.assignment_id=? "
                        + "GROUP BY u.id,u.username ORDER BY u.id",
                (r, i) -> new Student(r.getLong(1), r.getString(2), r.getInt(3), r.getInt(4),
                        r.getInt(5), r.getInt(6), r.getInt(7), r.getInt(8)), classId, id);
        var questions = jdbc.query("SELECT i.position_no,v.topic,COUNT(x.session_id),"
                        + "SUM(CASE WHEN x.hint_level=0 AND x.verdict='CORRECT' THEN 1 ELSE 0 END),"
                        + "SUM(CASE WHEN x.hint_level<3 AND x.verdict='INCORRECT' THEN 1 ELSE 0 END) "
                        + "FROM class_assignment a JOIN paper_revision_item i ON i.rubric_id=a.rubric_id "
                        + "AND i.paper_version=a.paper_version JOIN question_revision v ON v.id=i.revision_id "
                        + "LEFT JOIN (SELECT p.session_id,p.position_no,p.hint_level,p.verdict FROM practice_attempt p "
                        + "JOIN practice_session s ON p.session_id=s.id JOIN `user` u ON u.id=s.user_id "
                        + "AND u.deleted=0 AND u.class_id=? WHERE s.assignment_id=?) x ON x.position_no=i.position_no "
                        + "WHERE a.id=? GROUP BY i.position_no,v.topic ORDER BY i.position_no",
                (r, i) -> new Difficulty(r.getInt(1), r.getString(2), r.getInt(3), r.getInt(4), r.getInt(5)),
                classId, id, id);
        return new Report(task, students, questions);
    }
}
