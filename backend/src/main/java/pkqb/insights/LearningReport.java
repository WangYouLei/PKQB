package pkqb.insights;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import pkqb.classroom.MembershipService;
import pkqb.common.StudyTime;
import pkqb.practice.RetestStatistics;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** 管理端学习成效报表。固定查询窗口，只返回合计值，不按个人、班级、题目或文件下钻。 */
@Service
@RequiredArgsConstructor
public class LearningReport {
    /** 限定统计区间，避免无界读取历史记录。 */
    private static final Set<Integer> WINDOWS = Set.of(7, 30, 90);
    /** 聚合查询使用同一只读事务快照。 */
    private final JdbcTemplate jdbc;
    /** 在管理端拦截器之外再次核对有效账号与管理员角色。 */
    private final MembershipService memberships;

    /**
     * 首轮个人练习指标，按账号去重，不包含教师作业。
     * @param started 区间内首次开始练习的学生人数，归档也保留分母
     * @param finished 其中第一轮目前已完成的人数
     */
    public record First(long started, long finished) { }

    /**
     * 原始作答记录。更正作为独立维度，不回填首次成绩。
     * @param submitted 正式提交总数，含明确跳过
     * @param independent 未看提示或答案且由规则判对
     * @param assisted 仅看提示后规则判对
     * @param wrong 未提前揭晓时由规则判错
     * @param pending 待核对总数，含已自评
     * @param assessed 待核对中已自评的数量
     * @param revealed 提前查看或跳过的总数
     * @param corrected 规则判错后经同题新版答案证实原作答正确的数量
     */
    public record Attempts(long submitted, long independent, long assisted, long wrong, long pending,
                           long assessed, long revealed, long corrected) { }

    /**
     * 续做与导入体验，按服务端收到的请求和整卷发布样本统计。
     * @param resumed 成功读取进度的请求次数
     * @param failed 读取进度失败的请求次数
     * @param proofed 有有效计时的整卷发布份数
     * @param items 上述试卷涉及的总题量
     * @param proofMs 上述试卷的前台活跃校对总时长，单位毫秒
     */
    public record Workflow(long resumed, long failed, long proofed, long items, long proofMs) { }

    /**
     * 同一入口内按是否主动复核分组。额度单位为平台功能次数，不代表供应商账单。
     * @param purpose 使用入口，见 SolutionMeasures.Purpose
     * @param review 是否主动请求复核
     * @param samples 已准入的整题请求数，含模型失败
     * @param suggested 可供采纳的建议数
     * @param conflicts 检出冲突的解答数
     * @param unverified 无法核对的解答数
     * @param failed 调用失败或被撤回的解答数
     * @param adopted 明确采纳过的解答数
     * @param rounds 准入后的主解答和复核轮次总数
     * @param units 累计平台功能额度次数，个人凭据不占用
     * @param elapsedMs 上述请求的累计耗时，单位毫秒
     */
    public record Solutions(SolutionMeasures.Purpose purpose, boolean review, long samples, long suggested,
                            long conflicts, long unverified, long failed, long adopted, long rounds, long units,
                            long elapsedMs) { }

    /**
     * 管理员查看的固定区间学习简报。
     * @param start 练习、导入、解题起始日，Asia/Shanghai，yyyy-MM-dd
     * @param end 练习、导入、解题截止日，包含今天，Asia/Shanghai，yyyy-MM-dd
     * @param first 首轮个人练习情况
     * @param attempts 全部个人练习和作业首次提交情况
     * @param retests 具有完整第 3 至 7 天窗口的复测样本及其独立的首错日期范围
     * @param workflow 续做和校对的累计值
     * @param solutions 结构化解题入口的使用情况
     */
    public record Report(LocalDate start, LocalDate end, First first, Attempts attempts, RetestStatistics.Cohort retests,
                         Workflow workflow, List<Solutions> solutions) { }

    /** 根据管理员身份获取最近 7、30 或 90 天的统计，使用同一业务日作为所有区间的基准。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report overview(long admin, int days) {
        memberships.requireAdmin(admin);
        if (!WINDOWS.contains(days)) throw new IllegalArgumentException("请选择 7、30 或 90 天");
        var today = StudyTime.today();
        var start = today.minusDays(days - 1L);
        var until = today.plusDays(1);
        return new Report(start, today, first(start, until), attempts(start, until),
                RetestStatistics.closed(jdbc, today, days), workflow(start, until), solutions(start, until));
    }

    /** 先限定开始日，再排除历史上已有更早个人练习的账号。时间精度一致时以唯一编号稳定排序。 */
    private First first(LocalDate start, LocalDate until) {
        return jdbc.queryForObject("SELECT COUNT(*),SUM(CASE WHEN s.state='FINISHED' THEN 1 ELSE 0 END) "
                + "FROM practice_session s WHERE s.created_at>=? AND s.created_at<? AND s.assignment_id='' "
                + "AND NOT EXISTS (SELECT 1 FROM practice_session prev WHERE prev.user_id=s.user_id "
                + "AND prev.assignment_id='' AND (prev.created_at<s.created_at "
                + "OR (prev.created_at=s.created_at AND prev.id<s.id)))",
                (r, i) -> new First(r.getLong(1), r.getLong(2)), start.atStartOfDay(), until.atStartOfDay());
    }

    /** 保留自动判错的原分母，单独计算其中已得到更正凭据的数量。 */
    private Attempts attempts(LocalDate start, LocalDate until) {
        return jdbc.queryForObject("SELECT COUNT(*),"
                + "SUM(CASE WHEN p.hint_level=0 AND p.verdict='CORRECT' THEN 1 ELSE 0 END),"
                + "SUM(CASE WHEN p.hint_level IN (1,2) AND p.verdict='CORRECT' THEN 1 ELSE 0 END),"
                + "SUM(CASE WHEN p.hint_level<3 AND p.verdict='INCORRECT' THEN 1 ELSE 0 END),"
                + "SUM(CASE WHEN p.hint_level<3 AND p.verdict='PENDING' THEN 1 ELSE 0 END),"
                + "COUNT(p.self_correct),SUM(CASE WHEN p.hint_level=3 THEN 1 ELSE 0 END),COUNT(c.session_id) "
                + "FROM practice_attempt p LEFT JOIN practice_correction c ON c.session_id=p.session_id "
                + "AND c.position_no=p.position_no WHERE p.submitted_at>=? AND p.submitted_at<?",
                (r, i) -> new Attempts(r.getLong(1), r.getLong(2), r.getLong(3), r.getLong(4), r.getLong(5),
                        r.getLong(6), r.getLong(7), r.getLong(8)), start.atStartOfDay(), until.atStartOfDay());
    }

    /** 使用匿名日累计，旧版未记录用时的发布不会被误当作零耗时。 */
    private Workflow workflow(LocalDate start, LocalDate until) {
        return jdbc.queryForObject("SELECT SUM(CASE WHEN kind='RESUME_OK' THEN samples ELSE 0 END),"
                + "SUM(CASE WHEN kind='RESUME_ERROR' THEN samples ELSE 0 END),"
                + "SUM(CASE WHEN kind='PROOF' THEN samples ELSE 0 END),SUM(items),"
                + "SUM(CASE WHEN kind='PROOF' THEN elapsed_ms ELSE 0 END) "
                + "FROM learning_daily WHERE study_day>=? AND study_day<?",
                (r, i) -> new Workflow(r.getLong(1),r.getLong(2),r.getLong(3),r.getLong(4),r.getLong(5)),
                start, until);
    }

    /** 仅取分组总量，不能由一次采纳反推答案必然正确。 */
    private List<Solutions> solutions(LocalDate start, LocalDate until) {
        return jdbc.query("SELECT purpose,requested_review,COUNT(*),"
                + "SUM(CASE WHEN outcome='SUGGESTION' THEN 1 ELSE 0 END),"
                + "SUM(CASE WHEN outcome='CONFLICT' THEN 1 ELSE 0 END),"
                + "SUM(CASE WHEN outcome='UNVERIFIED' THEN 1 ELSE 0 END),"
                + "SUM(CASE WHEN outcome='FAILED' THEN 1 ELSE 0 END),"
                + "SUM(adopted),SUM(rounds),SUM(platform_units),SUM(elapsed_ms) FROM solution_measure "
                + "WHERE study_day>=? AND study_day<? GROUP BY purpose,requested_review ORDER BY purpose,requested_review",
                (r, i) -> new Solutions(SolutionMeasures.Purpose.valueOf(r.getString(1)), r.getBoolean(2),
                        r.getLong(3), r.getLong(4), r.getLong(5), r.getLong(6), r.getLong(7), r.getLong(8),
                        r.getLong(9), r.getLong(10), r.getLong(11)), start, until);
    }
}
