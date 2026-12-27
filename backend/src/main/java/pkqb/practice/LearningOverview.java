package pkqb.practice;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import pkqb.common.StudyTime;
import pkqb.classroom.Assignments;
import pkqb.classroom.MembershipService;
import pkqb.enums.MasteryLevel;
import pkqb.util.HtmlEscapeUtil;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** 今日学习的只读查询，不加载整卷、模型凭据、聊天正文或其他人的练习。 */
@Service
@RequiredArgsConstructor
public class LearningOverview {
    /** 按账号和有效权限过滤的查询入口。 */
    private final JdbcTemplate jdbc;
    /** 当前班级及教师授权。 */
    private final MembershipService membership;
    /** 只返回本人名单内、当前仍共享的作业。 */
    private final Assignments assignments;

    /**
     * 最近练习，保留保存位置和完成量。
     * @param id 会话编号
     * @param title 本次练习标题
     * @param rubricId 来源卷主键
     * @param state 练习状态
     * @param position 上次题号
     * @param total 总题数
     * @param submitted 成功提交的题数
     * @param independent 独立答对题数
     * @param updatedAt 上次同步时间，Asia/Shanghai 本地 ISO 日期时间
     */
    public record Recent(String id, String title, long rubricId, PracticeModels.State state, int position, int total,
                         int submitted, int independent, LocalDateTime updatedAt) { }

    /**
     * 近期薄弱知识点，样本不足时只显示实际计数。
     * @param topic 作者标注的知识点或试卷标题
     * @param attempts 自动判分且未提前看答案的作答数
     * @param independent 独立答对题数
     * @param assisted 提示后答对题数
     * @param incorrect 答错题数
     */
    public record Topic(String topic, int attempts, int independent, int assisted, int incorrect) { }

    /**
     * 可直接开始的试卷。
     * @param id 可访问的试卷主键
     * @param title 当前试卷标题
     * @param total 题目数量
     * @param own 是否本人的试卷
     */
    public record Paper(long id, String title, int total, boolean own) { }

    /**
     * 今日学习首页。
     * @param today 北京日期 yyyy-MM-dd
     * @param member 个人或班级身份
     * @param due 到期且未暂停的复习数量
     * @param drafts 本人主动保存的有效校对草稿数
     * @param active 最近的未完成个人练习
     * @param completed 最近完成的个人练习
     * @param tasks 班级作业
     * @param topics 最近 30 天的薄弱知识点
     * @param papers 可练习的近期试卷
     */
    public record Today(LocalDate today, MembershipService.Membership member, int due, int drafts, List<Recent> active,
                        List<Recent> completed, List<Assignments.StudentTask> tasks, List<Topic> topics,
                        List<Paper> papers) { }

    /** 同一只读快照内获取首页各入口。自评、提前揭晓和跳过不计入独立答题能力。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Today today(long user) {
        LocalDate date = StudyTime.today();
        int due = jdbc.queryForObject("SELECT COUNT(*) FROM wrong_question w LEFT JOIN review_note n ON n.wrong_id=w.id "
                        + "WHERE w.user_id=? AND w.next_review_date<=? AND w.mastery_level<? AND COALESCE(n.paused,0)=0",
                Integer.class, user, date, MasteryLevel.MASTERED.code());
        int drafts = jdbc.queryForObject("SELECT COUNT(*) FROM paper_draft WHERE owner_id=? AND deleted=0", Integer.class, user);
        var topics = jdbc.query("SELECT v.topic,COUNT(*),"
                        + "SUM(CASE WHEN p.verdict='CORRECT' AND p.hint_level=0 THEN 1 ELSE 0 END),"
                        + "SUM(CASE WHEN p.verdict='CORRECT' AND p.hint_level>0 THEN 1 ELSE 0 END),"
                        + "SUM(CASE WHEN p.verdict='INCORRECT' THEN 1 ELSE 0 END) AS errors FROM practice_session s "
                        + "JOIN practice_attempt p ON p.session_id=s.id JOIN paper_revision_item i ON i.rubric_id=s.rubric_id "
                        + "AND i.paper_version=s.paper_version AND i.position_no=p.position_no "
                        + "JOIN question_revision v ON v.id=i.revision_id WHERE s.user_id=? AND p.hint_level<3 "
                        + "AND p.verdict<>'PENDING' AND p.submitted_at>=? AND NOT EXISTS (SELECT 1 FROM practice_correction c "
                + "WHERE c.session_id=p.session_id AND c.position_no=p.position_no) GROUP BY v.topic "
                        + "ORDER BY errors DESC, COUNT(*) DESC,v.topic LIMIT 6",
                (r, i) -> new Topic(r.getString(1), r.getInt(2), r.getInt(3), r.getInt(4), r.getInt(5)),
                user, date.minusDays(29).atStartOfDay());
        var papers = jdbc.query("SELECT r.id,r.title,r.question_count,r.create_id FROM rubric r "
                        + "JOIN `user` u ON u.id=? AND u.deleted=0 WHERE r.deleted=0 AND r.question_count>0 "
                        + "AND (r.create_id=u.id OR (r.is_private=0 AND r.class_id=u.class_id)) "
                        + "ORDER BY r.update_time DESC,r.id DESC LIMIT 6",
                (r, i) -> new Paper(r.getLong(1), HtmlEscapeUtil.unescape(r.getString(2)), r.getInt(3),
                        r.getLong(4) == user), user);
        return new Today(date, membership.mine(user), due, drafts, recent(user, PracticeModels.State.ACTIVE),
                recent(user, PracticeModels.State.FINISHED), assignments.mine(user), topics, papers);
    }

    /** 只列出当前仍可读的个人轮次，班级作业另行按名单查询。 */
    private List<Recent> recent(long user, PracticeModels.State state) {
        return jdbc.query("SELECT s.id,s.title,s.rubric_id,s.state,s.position_no,s.total,"
                        + "(SELECT COUNT(*) FROM practice_attempt p WHERE p.session_id=s.id),"
                        + "(SELECT COUNT(*) FROM practice_attempt p WHERE p.session_id=s.id AND p.hint_level=0 "
                        + "AND p.verdict='CORRECT'),s.updated_at FROM practice_session s "
                        + "JOIN rubric r ON r.id=s.rubric_id AND r.deleted=0 JOIN `user` u ON u.id=s.user_id AND u.deleted=0 "
                        + "WHERE s.user_id=? AND s.assignment_id='' AND s.state=? "
                        + "AND (r.create_id=u.id OR (r.class_id=u.class_id AND r.is_private=0)) "
                        + "ORDER BY s.updated_at DESC,s.id DESC LIMIT 8",
                (r, i) -> new Recent(r.getString(1), r.getString(2), r.getLong(3),
                        PracticeModels.State.valueOf(r.getString(4)), r.getInt(5), r.getInt(6), r.getInt(7), r.getInt(8),
                        r.getTimestamp(9).toLocalDateTime()), user, state.name());
    }
}
