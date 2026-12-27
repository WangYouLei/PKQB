package pkqb.insights;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import pkqb.common.StudyTime;
import pkqb.config.GlobalExceptionHandler.ResourceNotFoundException;
import pkqb.pojo.dto.SolutionResponse;

import java.util.UUID;

/** 只保存一次求解的方式、耗时、额度与采纳状态。问题、回答、资料和模型配置均不进入统计表。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SolutionMeasures {
    /** 每条可采纳建议使用单独的回执。 */
    private final JdbcTemplate jdbc;
    /** 允许本人提交采纳反馈的自然日数。 */
    private static final int RETENTION_DAYS = 30;

    /** 生成解答的业务入口，统计时同类入口内比较。 */
    public enum Purpose {
        /** 结合已提交作答的题内答疑。 */
        TUTOR,
        /** 原卷校对和题库编辑。 */
        EDITOR
    }

    /**
     * 一次请求内的计量数据。不可用平台额度推算供应商实际费用。
     * @param purpose 使用入口
     * @param review 是否主动请求独立复核
     * @param material 是否允许检索资料
     * @param status 一致性检查结果，调用失败时为空
     * @param rounds 准入成功的求解轮数，复核计入额外一轮
     * @param units 消耗的平台功能额度次数，未使用平台凭据时为零
     * @param elapsedMs 总耗时，毫秒
     */
    public record Sample(Purpose purpose, boolean review, boolean material, SolutionResponse.Status status,
                         int rounds, int units, long elapsedMs) { }

    /**
     * 结束求解后独立登记一次。无法统计时照常展示解答，拒绝、冲突及未核验结果不生成可采纳回执。
     * @param user 登录账号，仅对可采纳回执临时保留
     * @param sample 不包含任何题目内容的使用统计
     * @return 仅本次可采纳的解答返回随机回执编号
     */
    public String record(long user, Sample sample) {
        if (sample.rounds() == 0) return null;
        String id = UUID.randomUUID().toString();
        boolean candidate = sample.status() == SolutionResponse.Status.SUGGESTION;
        try {
            jdbc.update("INSERT INTO solution_measure(id,owner_id,study_day,purpose,requested_review,used_material,"
                            + "outcome,rounds,platform_units,elapsed_ms) VALUES(?,?,?,?,?,?,?,?,?,?)",
                    id, candidate ? user : null, StudyTime.today(), sample.purpose().name(), sample.review(),
                    sample.material(), sample.status() == null ? "FAILED" : sample.status().name(),
                    sample.rounds(), sample.units(), sample.elapsedMs());
            return candidate ? id : null;
        } catch (RuntimeException ex) {
            log.warn("解答计量未完成，异常类型={}", ex.getClass().getSimpleName());
            return null;
        }
    }

    /** 按回执和登录账号确认采纳，不修改答案、成绩或历史建议。多次确认只计一次。 */
    public void adopt(long user, String id) {
        var since = StudyTime.today().minusDays(RETENTION_DAYS - 1L);
        String condition = " WHERE id=? AND owner_id=? AND study_day>=? AND outcome=?";
        String candidate = SolutionResponse.Status.SUGGESTION.name();
        if (jdbc.update("UPDATE solution_measure SET adopted=1" + condition, id, user, since, candidate) == 0
                && jdbc.queryForList("SELECT id FROM solution_measure" + condition, String.class,
                    id, user, since, candidate).isEmpty()) {
            throw new ResourceNotFoundException("解答回执不可用或已过期");
        }
    }

    /** 清除过期回执与账号之间的联系，后续仅保留没有内容和身份的统计。 */
    @Scheduled(fixedDelay = 3_600_000, initialDelay = 3_600_000)
    public void anonymize() {
        jdbc.update("UPDATE solution_measure SET owner_id=NULL WHERE owner_id IS NOT NULL AND study_day<?",
                StudyTime.today().minusDays(RETENTION_DAYS - 1L));
    }
}
