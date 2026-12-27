package pkqb.practice;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pkqb.common.StudyTime;
import pkqb.classroom.AssignmentAccess;
import pkqb.config.GlobalExceptionHandler.ConflictException;
import pkqb.config.GlobalExceptionHandler.ResourceNotFoundException;
import pkqb.mapper.WrongQuestionMapper;
import pkqb.pojo.entity.WrongQuestionEntity;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** 错因、暂停计划和复习原文只向答题者本人开放。 */
@Service
@RequiredArgsConstructor
public class ReviewNotebook {
    /** 学生本人有权访问的错题。 */
    private final WrongQuestionMapper wrong;
    /** 基于错题快照的统一判分。 */
    private final PracticeSnapshot snapshots;
    /** 个人复盘记录。 */
    private final JdbcTemplate jdbc;

    /** 错因由学生主动选择，数据库保存以下固定编码。 */
    public enum Reason {
        /** 尚未标注。 */
        UNSET,
        /** 知识点没有掌握。 */
        CONCEPT,
        /** 遗漏或看错条件。 */
        CONDITION,
        /** 计算失误。 */
        CALCULATION,
        /** 题目本身有疑问。 */
        QUESTION,
        /** 其他原因，详见本人备注。 */
        OTHER
    }

    /**
     * 复盘备注。
     * @param reason 个人选择的错因，见 Reason
     * @param note 个人文字笔记
     * @param paused 是否暂停自动复习，有疑问题目自动暂停
     */
    public record Note(@NotNull Reason reason, @NotNull @Size(max = 500) String note, boolean paused) { }

    /**
     * 复习前的服务端判分请求，不推进复习计划。
     * @param answer 学生本次输入
     * @param nextReviewDate 客户端看到的计划日，Asia/Shanghai 日期 yyyy-MM-dd
     */
    public record Check(@NotBlank @Size(max = 2000) String answer, @NotNull LocalDate nextReviewDate) { }

    /**
     * 已完成的复习记录。
     * @param answer 复习时的原始作答
     * @param verdict 当时的自动判定，见 Grading.Verdict
     * @param correct 最终结果，待核对时取个人评价
     * @param reviewedAt 完成时间，Asia/Shanghai 本地 ISO 格式
     */
    public record History(String answer, Grading.Verdict verdict, boolean correct, LocalDateTime reviewedAt) { }

    /**
     * 同一试卷版本中本人的原始作答。历史数据没有对应练习时不推算。
     * @param sessionId 练习编号，进入原卷时需重新鉴权
     * @param position 该版试卷中的题号，从 1 开始
     * @param answer 本次提交原文，空串表示跳过
     * @param verdict 服务端判分，见 Grading.Verdict
     * @param hintLevel 作答时查看的提示，见 PracticeModels.Help
     * @param selfCorrect 本人自评结果，未自评为空
     * @param submittedAt 提交时间，ISO 本地日期时间，Asia/Shanghai
     * @param correctedVersion 按同题新版答案核对为正确时的版本，未发生更正则为空
     */
    public record Answer(String sessionId, int position, String answer, Grading.Verdict verdict,
                         int hintLevel, Boolean selfCorrect, LocalDateTime submittedAt, Long correctedVersion) { }

    /**
     * 本人可以继续自评的题目索引，不返回题面和参考答案。
     * @param sessionId 已提交的练习编号
     * @param rubricId 来源试卷编号
     * @param title 练习当时的标题
     * @param position 试卷内的题号，从 1 开始
     * @param submittedAt 提交时间，ISO 本地日期时间，Asia/Shanghai
     */
    public record Pending(String sessionId, long rubricId, String title, int position, LocalDateTime submittedAt) { }

    /**
     * 仅供本人查阅的错题详情。
     * @param note 当前归因和暂停状态
     * @param history 最近 20 次复习记录，时间倒序
     * @param first 同版题目首次正式提交，没有记录时为空
     * @param latest 最近一次提交，只有一次提交时与 first 相同
     */
    public record Detail(Note note, List<History> history, Answer first, Answer latest) { }

    /** 核实当前错题归属，外部无法区分他人记录与已删除记录。 */
    private WrongQuestionEntity require(long user, long id, boolean lock) {
        var row = lock ? wrong.lockForReview(id, user) : wrong.selectById(id);
        if (row == null || row.getUserId() != user) throw new ResourceNotFoundException("错题不存在");
        return row;
    }

    /** 统一判分预览，确认提交时在写事务中复核。 */
    public Grading.Grade check(long user, long id, Check check) {
        var row = require(user, id, false);
        if (!check.nextReviewDate().equals(row.getNextReviewDate()) || wrong.isPaused(id) != 0) {
            throw new ConflictException("复习计划已变化，请刷新");
        }
        return snapshots.review(row, check.answer());
    }

    /** 读取指定错题的私人复盘和最近的判定记录。 */
    @Transactional(readOnly = true)
    public Detail detail(long user, long id) {
        var row = require(user, id, false);
        var note = jdbc.query("SELECT reason,note,paused FROM review_note WHERE wrong_id=?",
                (r, i) -> new Note(Reason.valueOf(r.getString(1)), r.getString(2), r.getBoolean(3)), id)
                .stream().findFirst().orElse(new Note(Reason.UNSET, "", false));
        var history = jdbc.query("SELECT answer_text,verdict,correct,reviewed_at FROM review_history WHERE wrong_id=? "
                        + "ORDER BY due_date DESC LIMIT 20",
                (r, i) -> new History(r.getString(1), Grading.Verdict.valueOf(r.getString(2)),
                        r.getBoolean(3), r.getTimestamp(4).toLocalDateTime()), id);
        return new Detail(note, history, submission(row, true), submission(row, false));
    }

    /** 只读本人同版同题记录，排除改卷前后的不同内容和其他学生的作答。 */
    private Answer submission(WrongQuestionEntity row, boolean first) {
        if (row.getSourceVersion() == null) return null;
        String order = first ? "ASC" : "DESC";
        return jdbc.query("SELECT s.id,p.position_no,p.answer_text,p.verdict,p.hint_level,p.self_correct,p.submitted_at,"
                + "c.corrected_version FROM practice_session s JOIN practice_attempt p ON p.session_id=s.id "
                + "LEFT JOIN practice_correction c ON c.session_id=p.session_id AND c.position_no=p.position_no "
                + "JOIN paper_revision_item i ON i.rubric_id=s.rubric_id AND i.paper_version=s.paper_version "
                + "AND i.position_no=p.position_no WHERE s.user_id=? AND s.rubric_id=? AND s.paper_version=? "
                + "AND i.question_id=? ORDER BY p.submitted_at " + order + ",s.id " + order + " LIMIT 1",
                (r, i) -> new Answer(r.getString(1), r.getInt(2), r.getString(3), Grading.Verdict.valueOf(r.getString(4)),
                        r.getInt(5), r.getObject(6, Boolean.class), r.getTimestamp(7).toLocalDateTime(), r.getObject(8, Long.class)),
                row.getUserId(), row.getRubricId(), row.getSourceVersion(), row.getQuestionId())
                .stream().findFirst().orElse(null);
    }

    /**
     * 分页列出尚未自评的正式作答。排除已揭晓、归档、已截止及访问权已变更的练习。
     * @param user 当前用户
     * @param paper 可选原试卷编号
     * @param page 页码，从 1 开始
     * @return 每页最多 20 题，按提交时间倒序
     */
    public List<Pending> pending(long user, Long paper, int page) {
        if (page < 1) throw new IllegalArgumentException("页码应从 1 开始");
        var args = new java.util.ArrayList<Object>();
        args.add(user);
        args.add(StudyTime.today());
        if (paper != null) args.add(paper);
        args.add((page - 1L) * 20);
        return jdbc.query("SELECT s.id,s.rubric_id,s.title,p.position_no,p.submitted_at FROM practice_session s "
                + "JOIN practice_attempt p ON p.session_id=s.id JOIN rubric r ON r.id=s.rubric_id AND r.deleted=0 "
                + "JOIN `user` u ON u.id=s.user_id AND u.deleted=0 "
                + "WHERE s.user_id=? AND s.state<>'ARCHIVED' AND p.verdict='PENDING' AND p.self_correct IS NULL "
                + "AND p.hint_level<3 AND (r.create_id=u.id OR (r.is_private=0 AND r.class_id=u.class_id)) "
                + "AND (s.assignment_id='' OR EXISTS (SELECT 1" + AssignmentAccess.VISIBLE_ROSTER
                + "WHERE m.user_id=s.user_id AND a.id=s.assignment_id AND a.rubric_id=s.rubric_id "
                + "AND a.due_date>=?)) " + (paper == null ? "" : "AND s.rubric_id=? ")
                + "ORDER BY p.submitted_at DESC,s.id DESC,p.position_no DESC LIMIT 20 OFFSET ?",
                (r, i) -> new Pending(r.getString(1), r.getLong(2), r.getString(3), r.getInt(4),
                        r.getTimestamp(5).toLocalDateTime()), args.toArray());
    }

    /** 更改本人错因，题目被质疑时暂停。恢复时沿用原计划日，不额外累计答题次数。 */
    @Transactional(rollbackFor = Exception.class)
    public Note save(long user, long id, Note note) {
        require(user, id, true);
        var value = new Note(note.reason(), note.note().strip(), note.paused() || note.reason() == Reason.QUESTION);
        wrong.clearNote(id);
        jdbc.update("INSERT INTO review_note(wrong_id,reason,note,paused) VALUES(?,?,?,?)",
                id, value.reason().name(), value.note(), value.paused());
        return value;
    }
}
