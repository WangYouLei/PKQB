package pkqb.practice;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import pkqb.config.GlobalExceptionHandler.ResourceNotFoundException;
import pkqb.practice.RetestCatalog.Card;
import pkqb.practice.RetestModels.Entry;
import pkqb.practice.RetestModels.Stats;
import pkqb.practice.ReviewNotebook.Reason;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/** 复测事实的唯一写入口。所有变更都绑定本人，正式作答行在同一短事务内加锁。 */
@Repository
@RequiredArgsConstructor
class RetestStore {
    /** 复测和练习使用同一数据源，首次错答与观察起点一同提交。 */
    private final JdbcTemplate jdbc;
    /** 只在首次进入时序列化选定的题目，后续使用冻结内容。 */
    private final StudyJson json;

    /**
     * 已被本事务锁定的本人进度。
     * @param entry 首错知识点和窗口
     * @param reason 学生当前主动标记的错因，见 ReviewNotebook.Reason
     * @param revision 多端并发校验版本
     * @param card 本次已打开的冻结新题，开始前为空
     * @param help 查看过的最高提示级别，见 PracticeModels.Help
     * @param attempt 首次有效提交的客户端编号
     * @param answer 第一次选择，未提交时为空
     * @param verdict 自动判定，见 Grading.Verdict，提前揭晓时为空
     * @param done 是否已经提交或主动揭晓
     */
    record Row(Entry entry, Reason reason, long revision, Card card, int help, String attempt,
               String answer, Grading.Verdict verdict, boolean done) { }

    /** 只有已明确标注的首次客观错答可以建立观察起点，原有复习排期不受影响。 */
    void register(long user, String session, PaperVersions.Item item) {
        if (!item.tagged() || item.topic().isBlank()) return;
        if (jdbc.queryForObject("SELECT COUNT(*) FROM topic_retest WHERE user_id=? AND topic=?",
                Integer.class, user, item.topic()) > 0) return;
        boolean available = choose(user, item.topic(), Reason.UNSET) != null;
        try {
            jdbc.update("INSERT INTO topic_retest(id,user_id,topic,wrong_id,first_session,first_position,first_error_at,available) "
                    + "SELECT ?,w.user_id,?,w.id,p.session_id,p.position_no,p.submitted_at,? FROM wrong_question w "
                    + "JOIN practice_attempt p ON p.session_id=? AND p.position_no=? WHERE w.user_id=? AND w.question_id=?",
                    UUID.randomUUID().toString(), item.topic(), available, session, item.position(), user, item.questionId());
        } catch (DuplicateKeyException ex) {
            // 并发提交不同卷中的同一知识点时，只保留先落库的首错，不覆盖已选题目。
            if (jdbc.queryForObject("SELECT COUNT(*) FROM topic_retest WHERE user_id=? AND topic=?",
                    Integer.class, user, item.topic()) == 0) throw ex;
        }
    }

    /** 保守排除已开始练习的整卷和个人题库，不因同一内容在别的卷上换了编号就重新计为新题。 */
    Card choose(long user, String topic, Reason reason) {
        List<Card> candidates = RetestCatalog.candidates(topic);
        if (candidates.isEmpty()) return null;
        var args = new ArrayList<Object>();
        candidates.forEach(c -> args.add(PaperVersions.stemKey(c.text())));
        args.add(user);
        args.add(user);
        String marks = String.join(",", Collections.nCopies(candidates.size(), "?"));
        var seen = jdbc.queryForList("SELECT DISTINCT v.stem_key FROM question_revision v WHERE v.stem_key IN (" + marks + ") "
                + "AND (EXISTS (SELECT 1 FROM paper_revision_item i JOIN practice_session s ON s.rubric_id=i.rubric_id "
                + "AND s.paper_version=i.paper_version WHERE s.user_id=? AND i.revision_id=v.id) "
                + "OR EXISTS (SELECT 1 FROM personal_bank b WHERE b.user_id=? AND b.revision_id=v.id))",
                String.class, args.toArray());
        return RetestCatalog.choose(candidates, reason, new HashSet<>(seen));
    }

    /** 仅记录窗口内第一次访问，不把未来的预约和过期后的回顾算作实际返回。 */
    void visit(long user, LocalDateTime now) {
        LocalDate day = now.toLocalDate();
        jdbc.update("UPDATE topic_retest SET visited_at=? WHERE user_id=? AND visited_at IS NULL AND first_error_at>=? "
                + "AND first_error_at<?", now, user, day.minusDays(TopicRetests.LAST_DAY).atStartOfDay(),
                day.minusDays(TopicRetests.FIRST_DAY - 1L).atStartOfDay());
    }

    /** 从尚未结束的观察中取出可用新题。已暂停、学生删除和没有合格新题的记录不推荐。 */
    List<Entry> scheduled(long user, LocalDate day) {
        return jdbc.query("SELECT t.id,t.topic,t.first_error_at,t.opened_at FROM topic_retest t "
                + "JOIN wrong_question w ON w.id=t.wrong_id AND w.user_id=t.user_id "
                + "LEFT JOIN review_note n ON n.wrong_id=w.id WHERE t.user_id=? AND t.available=1 AND t.completed_at IS NULL "
                + "AND COALESCE(n.paused,0)=0 AND t.first_error_at>=?" + RetestStatistics.VALID_FIRST_ERROR + "ORDER BY t.first_error_at,t.id",
                (r, i) -> entry(r.getString(1), r.getString(2), r.getDate(3).toLocalDate(), r.getTimestamp(4) != null),
                user, day.minusDays(TopicRetests.LAST_DAY).atStartOfDay());
    }

    /** 保留最近六道完成题的回看入口，不再提供第二次提交。 */
    List<Entry> recent(long user) {
        return jdbc.query("SELECT t.id,t.topic,t.first_error_at FROM topic_retest t "
                + "JOIN wrong_question w ON w.id=t.wrong_id AND w.user_id=t.user_id "
                + "LEFT JOIN review_note n ON n.wrong_id=w.id WHERE t.user_id=? AND t.completed_at IS NOT NULL "
                + "AND COALESCE(n.paused,0)=0" + RetestStatistics.VALID_FIRST_ERROR + "ORDER BY t.completed_at DESC,t.id LIMIT 6",
                (r, i) -> entry(r.getString(1), r.getString(2), r.getDate(3).toLocalDate(), true), user);
    }

    /** 固定窗口的首尾日期均允许提交，跨月与跨年时按自然日运算。 */
    private Entry entry(String id, String topic, LocalDate first, boolean started) {
        return new Entry(id, topic, first.plusDays(TopicRetests.FIRST_DAY), first.plusDays(TopicRetests.LAST_DAY), started);
    }

    /** 锁定当前用户的单条进度，同时校验错题是否仍存在或暂停。 */
    Row lock(long user, String id) {
        return jdbc.query("SELECT t.*,n.reason FROM topic_retest t "
                + "JOIN wrong_question w ON w.id=t.wrong_id AND w.user_id=t.user_id "
                + "LEFT JOIN review_note n ON n.wrong_id=w.id WHERE t.user_id=? AND t.id=? "
                + "AND t.available=1 AND COALESCE(n.paused,0)=0" + RetestStatistics.VALID_FIRST_ERROR + "FOR UPDATE", (r, i) -> {
            String reason = r.getString("reason");
            String content = r.getString("question_json");
            String verdict = r.getString("verdict");
            var key = entry(id, r.getString("topic"), r.getDate("first_error_at").toLocalDate(), content != null);
            return new Row(key, reason == null ? Reason.UNSET : Reason.valueOf(reason), r.getLong("revision"),
                    content == null ? null : json.read(content, Card.class), r.getInt("hint_level"),
                    r.getString("attempt_id"), r.getString("answer_key"), verdict == null ? null : Grading.Verdict.valueOf(verdict),
                    r.getTimestamp("completed_at") != null);
        }, user, id).stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("复测已暂停或不可用"));
    }

    /** 首次打开时固定题目与首次访问时间。 */
    void open(long user, String id, Card card, LocalDateTime now) {
        jdbc.update("UPDATE topic_retest SET question_json=?,opened_at=?,visited_at=COALESCE(visited_at,?) "
                + "WHERE user_id=? AND id=? AND opened_at IS NULL", json.write(card), now, now, user, id);
    }

    /** 重新核对可见历史后已无未见题，撤销题目供应标记并保留真实的首错样本。 */
    void unavailable(long user, String id) {
        jdbc.update("UPDATE topic_retest SET available=0 WHERE user_id=? AND id=? AND opened_at IS NULL", user, id);
    }

    /** 记录递增的提示或提前揭晓，调用前已经持有进度锁。 */
    void help(long user, String id, int level, LocalDateTime closed) {
        jdbc.update("UPDATE topic_retest SET hint_level=?,revision=revision+1,completed_at=? WHERE user_id=? AND id=?",
                level, closed, user, id);
    }

    /** 第一次有效提交后冻结结果，重试不再写库。 */
    void finish(long user, String id, RetestModels.Submit cmd, Grading.Verdict verdict, LocalDateTime now) {
        jdbc.update("UPDATE topic_retest SET attempt_id=?,answer_key=?,verdict=?,completed_at=?,revision=revision+1 "
                + "WHERE user_id=? AND id=?", cmd.attemptId(), cmd.answer(), verdict.name(), now, user, id);
    }

    /** 观察单位是账号和知识点。仍处于窗口内，或根本没有合格题目的记录不归为未返回。 */
    Stats stats(long user, LocalDate day) {
        return RetestStatistics.personal(jdbc, user, day);
    }
}
