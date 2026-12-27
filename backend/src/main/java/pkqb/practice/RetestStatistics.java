package pkqb.practice;

import org.springframework.jdbc.core.JdbcTemplate;
import pkqb.practice.RetestModels.Stats;

import java.time.LocalDate;

/** 个人及全站复测使用相同的资格、提示与缺席口径。站点报表只读取已经度过第七天的完整窗口。 */
public final class RetestStatistics {
    /** 原始错答被证实是误判时，不再出题，也不计入复测样本。已完成的历史结果仍留在库中。 */
    static final String VALID_FIRST_ERROR = " AND NOT EXISTS (SELECT 1 FROM practice_correction c "
            + "WHERE c.session_id=t.first_session AND c.position_no=t.first_position) ";

    /** 仅封装只读统计查询。 */
    private RetestStatistics() { }

    /** 个人页从第 3 天开始显示覆盖与参与，未返回人数只在窗口结束后统计。 */
    static Stats personal(JdbcTemplate jdbc, long user, LocalDate day) {
        return aggregate(jdbc, day, "t.user_id=? AND t.first_error_at<?", user,
                day.minusDays(TopicRetests.FIRST_DAY - 1L).atStartOfDay());
    }

    /**
     * 管理员查看的完整观察区间。
     * @param first 起始首错日期，包含当天，Asia/Shanghai，yyyy-MM-dd
     * @param last 最后首错日期，包含当天，Asia/Shanghai，yyyy-MM-dd
     * @param participants 区间内至少完成一次复测提交的去重学生人数
     * @param stats 按账号与知识点计数的复测样本
     */
    public record Cohort(LocalDate first, LocalDate last, long participants, Stats stats) { }

    /** 获取最近指定天数内已完整结束的观察窗口。授权和天数范围由报表服务检查。 */
    public static Cohort closed(JdbcTemplate jdbc, LocalDate today, int days) {
        var until = today.minusDays(TopicRetests.LAST_DAY);
        var from = until.minusDays(days);
        String filter = "t.first_error_at>=? AND t.first_error_at<?";
        long people = jdbc.queryForObject("SELECT COUNT(DISTINCT t.user_id) FROM topic_retest t "
                        + "WHERE t.verdict IS NOT NULL AND " + filter + VALID_FIRST_ERROR, Long.class,
                from.atStartOfDay(), until.atStartOfDay());
        return new Cohort(from, until.minusDays(1), people,
                aggregate(jdbc, today, filter, from.atStartOfDay(), until.atStartOfDay()));
    }

    /** 过滤条件为本类定义的常量。所有日期和用户编号均作为查询参数绑定。 */
    private static Stats aggregate(JdbcTemplate jdbc, LocalDate today, String filter, Object lower, Object upper) {
        var ended = today.minusDays(TopicRetests.LAST_DAY).atStartOfDay();
        return jdbc.queryForObject("SELECT COUNT(*),SUM(available),COUNT(opened_at),COUNT(verdict),"
                + "SUM(CASE WHEN hint_level=0 AND verdict IS NOT NULL THEN 1 ELSE 0 END),"
                + "SUM(CASE WHEN hint_level=0 AND verdict='CORRECT' THEN 1 ELSE 0 END),"
                + "SUM(CASE WHEN hint_level IN (1,2) AND verdict IS NOT NULL THEN 1 ELSE 0 END),"
                + "SUM(CASE WHEN hint_level=3 THEN 1 ELSE 0 END),"
                + "SUM(CASE WHEN first_error_at<? AND available=1 THEN 1 ELSE 0 END),"
                + "SUM(CASE WHEN first_error_at<? AND available=1 AND visited_at IS NULL THEN 1 ELSE 0 END) "
                + "FROM topic_retest t WHERE " + filter + VALID_FIRST_ERROR,
                (r, i) -> new Stats(r.getLong(1), r.getLong(2), r.getLong(3), r.getLong(4), r.getLong(5),
                        r.getLong(6), r.getLong(7), r.getLong(8), r.getLong(9), r.getLong(10)),
                ended, ended, lower, upper);
    }
}
