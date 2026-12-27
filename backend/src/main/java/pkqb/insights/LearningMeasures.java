package pkqb.insights;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import pkqb.common.StudyTime;

/** 服务端按北京时间将续做和校对汇总到当天。指标不参与交卷或发布事务，也不记录账号与业务内容。 */
@Service
@Slf4j
@RequiredArgsConstructor
public class LearningMeasures {
    /** 匿名日统计存储。 */
    private final JdbcTemplate jdbc;

    /** 每一项对应 learning_daily.kind 中的固定编码。 */
    private enum Kind {
        /** 按编号读取上次进度成功。 */
        RESUME_OK,
        /** 读取失败，包括已撤回或失去权限。 */
        RESUME_ERROR,
        /** 独立发布一份经过校对的完整试卷。 */
        PROOF
    }

    /** 汇总服务端收到的恢复请求，不含回看指定题号和服务端未收到的离线操作。 */
    public void resume(boolean success, long elapsedMs) {
        append(success ? Kind.RESUME_OK : Kind.RESUME_ERROR, Math.max(0, elapsedMs), 0);
    }

    /**
     * 仅汇总成功发布且完整计时的新卷，保留旧客户端未提交计时的语义。
     * @param seconds 前台活跃时间估计值，单位秒，单份上限七天
     * @param items 已发布题量，不接收客户端单独上报的题数
     */
    public void published(Long seconds, int items) {
        if (seconds != null && seconds >= 1 && seconds <= 604800 && items > 0) {
            append(Kind.PROOF, seconds * 1000, items);
        }
    }

    /** 单条语句原子累加并发事件。指标故障不得将已经成功的发布变为失败响应。 */
    private void append(Kind kind, long elapsedMs, int items) {
        try {
            jdbc.update("INSERT INTO learning_daily(study_day,kind,samples,elapsed_ms,items) VALUES(?,?,1,?,?) "
                            + "ON DUPLICATE KEY UPDATE samples=samples+1,elapsed_ms=elapsed_ms+?,items=items+?",
                    StudyTime.today(), kind.name(), elapsedMs, items, elapsedMs, items);
        } catch (RuntimeException ex) {
            log.warn("未能更新学习日统计，类型={}，异常类型={}", kind, ex.getClass().getSimpleName());
        }
    }
}
