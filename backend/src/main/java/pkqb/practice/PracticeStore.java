package pkqb.practice;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import pkqb.common.SqlLocks;
import pkqb.common.StudyTime;
import pkqb.classroom.AssignmentAccess;
import pkqb.config.GlobalExceptionHandler.ConflictException;
import pkqb.config.GlobalExceptionHandler.ResourceNotFoundException;
import pkqb.practice.PracticeModels.Mark;
import pkqb.practice.PracticeModels.Session;
import pkqb.practice.PracticeModels.State;
import pkqb.practice.PracticeModels.Submit;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** 练习的读写仓库。所有带进度的写操作均由外层已鉴权的会话行锁保护。 */
@Repository
@RequiredArgsConstructor
class PracticeStore {
    /** 共享事务中的关系数据访问。 */
    private final JdbcTemplate jdbc;
    /** 保留判分时的原始依据。 */
    private final StudyJson json;

    /**
     * 题目草稿或正式回执。
     * @param answer 本人的原始输入
     * @param hintLevel 见 PracticeModels.Help
     * @param grade 交卷前为空
     * @param attemptId 交卷编号，未交时为空
     * @param selfCorrect 自评结果，空表示尚未自评
     */
    record Entry(String answer, int hintLevel, Grading.Grade grade, String attemptId, Boolean selfCorrect) { }

    /**
     * 已发布作业指定的试卷版本。
     * @param version 作业固定版本
     * @param total 作业总题数
     * @param title 作业名称
     * @param due 截止日，Asia/Shanghai 日期 yyyy-MM-dd
     */
    record Assigned(long version, int total, String title, LocalDate due) { }

    /** 显式映射练习的状态、日期和乐观锁。 */
    private Session row(ResultSet rs, int index) throws SQLException {
        return new Session(rs.getString("id"), rs.getLong("user_id"), rs.getLong("rubric_id"),
                rs.getLong("paper_version"), rs.getString("assignment_id"), rs.getString("title"),
                State.valueOf(rs.getString("state")), rs.getLong("revision"), rs.getInt("total"),
                rs.getInt("position_no"), rs.getTimestamp("updated_at").toLocalDateTime());
    }

    /** 查找本人的会话，不能用他人的编号探测内容或修改进度。 */
    Session get(long user, String id, boolean lock) {
        return jdbc.query("SELECT * FROM practice_session WHERE user_id=? AND id=?" + (lock ? " FOR UPDATE" : ""),
                this::row, user, id).stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("未找到本次练习"));
    }

    /** 组卷首次启动已由试卷锁串行化。个人恢复未完成轮次，作业只允许单轮。 */
    Session find(long user, long paper, String assignment) {
        String state = assignment.isEmpty() ? " AND state='ACTIVE'" : "";
        return jdbc.query("SELECT * FROM practice_session WHERE user_id=? AND rubric_id=? AND assignment_id=?"
                + state + " ORDER BY updated_at DESC LIMIT 1 FOR UPDATE", this::row, user, paper, assignment)
                .stream().findFirst().orElse(null);
    }

    /** 读取教师布置的版本，名单、当前班级、原卷共享和撤回状态必须同时有效。 */
    Assigned assigned(long user, String assignment, long paper, boolean lock) {
        return jdbc.query("SELECT a.paper_version,a.total,a.title,a.due_date"
                        + AssignmentAccess.VISIBLE_ROSTER
                        + "WHERE a.id=? AND a.rubric_id=? AND m.user_id=?" + (lock ? SqlLocks.FOR_SHARE : ""),
                (r, i) -> new Assigned(r.getLong(1), r.getInt(2), r.getString(3), r.getDate(4).toLocalDate()),
                assignment, paper, user).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("作业已撤回或不在当前班级名单内"));
    }

    /** 创建新的独立轮次，不接受客户端提供的卷版本或题量。 */
    Session create(long user, long paper, long version, String assignment, String title, int total) {
        String id = UUID.randomUUID().toString();
        var now = StudyTime.now();
        jdbc.update("INSERT INTO practice_session(id,user_id,rubric_id,paper_version,assignment_id,title,total,"
                + "position_no,state,created_at,updated_at) VALUES (?,?,?,?,?,?,?,1,?,?,?)", id, user, paper, version,
                assignment, title, total, State.ACTIVE.name(), now, now);
        return get(user, id, false);
    }

    /** 在持锁事务内以版本号更新，任意失败都会回滚同一事务里的判分和复习变更。 */
    void advance(Session s, int position, State next) {
        if (jdbc.update("UPDATE practice_session SET position_no=?,state=?,revision=revision+1,updated_at=? "
                        + "WHERE id=? AND user_id=? AND revision=? AND state=?", position, next.name(), StudyTime.now(), s.id(),
                s.userId(), s.revision(), s.state().name()) != 1) throw new ConflictException("其他设备已更新这次练习");
    }

    /** 按顺序返回轻量状态。不会装载其他题的答案正文。 */
    List<Mark> marks(String id) {
        return jdbc.query("SELECT p.position_no,p.verdict,p.hint_level,p.self_correct,p.attempt_id,c.corrected_version "
                        + "FROM practice_attempt p LEFT JOIN practice_correction c ON c.session_id=p.session_id "
                        + "AND c.position_no=p.position_no WHERE p.session_id=? ORDER BY p.position_no",
                (r, i) -> new Mark(r.getInt(1), Grading.Verdict.valueOf(r.getString(2)), r.getInt(3),
                        r.getObject(4) == null ? null : r.getBoolean(4), r.getString(5), r.getObject(6, Long.class)), id);
    }

    /** 优先读取不可变正式回执，否则取尚未提交的草稿。 */
    Entry entry(String session, int position) {
        var answers = jdbc.query("SELECT answer_text,hint_level,feedback_json,attempt_id,self_correct "
                        + "FROM practice_attempt WHERE session_id=? AND position_no=?",
                (r, i) -> new Entry(r.getString(1), r.getInt(2), json.read(r.getString(3), Grading.Grade.class),
                        r.getString(4), r.getObject(5) == null ? null : r.getBoolean(5)), session, position);
        if (!answers.isEmpty()) return answers.get(0);
        return jdbc.query("SELECT answer_text,hint_level FROM practice_draft WHERE session_id=? AND position_no=?",
                (r, i) -> new Entry(r.getString(1), r.getInt(2), null, null, null), session, position)
                .stream().findFirst().orElse(new Entry("", 0, null, null, null));
    }

    /** 保存草稿。提示级别在业务层取历史最高值，重复保存相同内容不会生成多行。 */
    void saveDraft(String id, int position, String answer, int hint) {
        jdbc.update("DELETE FROM practice_draft WHERE session_id=? AND position_no=?", id, position);
        jdbc.update("INSERT INTO practice_draft(session_id,position_no,answer_text,hint_level) VALUES(?,?,?,?)",
                id, position, answer, hint);
    }

    /** 提交编号和题号有独立唯一约束，避免重复提交及双窗口各写一条。 */
    void record(String id, Submit submit, int hint, Grading.Grade grade) {
        try {
            jdbc.update("INSERT INTO practice_attempt(session_id,position_no,attempt_id,answer_text,verdict,hint_level,"
                            + "feedback_json,submitted_at) VALUES(?,?,?,?,?,?,?,?)", id, submit.position(), submit.attemptId(),
                    submit.answer(), grade.verdict().name(), hint, json.write(grade), StudyTime.now());
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            throw new ConflictException("提交标识已被使用，请同步最新记录");
        }
        jdbc.update("DELETE FROM practice_draft WHERE session_id=? AND position_no=?", id, submit.position());
    }

    /** 自评只能写入一次，不能改写自动判分和独立答对数。 */
    void assess(String id, int position, boolean correct) {
        if (jdbc.update("UPDATE practice_attempt SET self_correct=? WHERE session_id=? AND position_no=? "
                        + "AND verdict=? AND self_correct IS NULL", correct, id, position, Grading.Verdict.PENDING.name()) != 1) {
            throw new ConflictException("本题已自评或不需要自评");
        }
    }

    /** 同一份提交最多确认一次，不因重复操作、再次改卷而重写已确认的依据。 */
    Long corrected(String session, int position) {
        return jdbc.queryForList("SELECT corrected_version FROM practice_correction WHERE session_id=? AND position_no=?",
                Long.class, session, position).stream().findFirst().orElse(null);
    }

    /** 不修改原始判分和复盘文字。仅当错题卡还是这道题的旧版时暂停该卡，避免影响新版的真实错答。 */
    void correct(Session s, PaperVersions.Item item, long version) {
        jdbc.update("INSERT INTO practice_correction(session_id,position_no,corrected_version,confirmed_at) VALUES(?,?,?,?)",
                s.id(), item.position(), version, StudyTime.now());
        var cards = jdbc.queryForList("SELECT id FROM wrong_question WHERE user_id=? AND question_id=? "
                + "AND source_version=? FOR UPDATE", Long.class, s.userId(), item.questionId(), s.version());
        for (long id : cards) {
            if (jdbc.queryForList("SELECT wrong_id FROM review_note WHERE wrong_id=?", Long.class, id).isEmpty()) {
                jdbc.update("INSERT INTO review_note(wrong_id,reason,note,paused) VALUES(?,?,?,1)",
                        id, ReviewNotebook.Reason.QUESTION.name(), "");
            } else {
                jdbc.update("UPDATE review_note SET paused=1 WHERE wrong_id=?", id);
            }
        }
    }
}
