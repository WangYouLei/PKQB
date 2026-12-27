package pkqb.practice;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import pkqb.common.StudyTime;
import pkqb.common.Result;
import pkqb.config.GlobalExceptionHandler.ConflictException;
import pkqb.enums.RubricQuestionTypeEnum;
import pkqb.practice.PracticeModels.Help;
import pkqb.practice.RetestModels.*;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/** 第 3 至 7 天的首次同类新题复测，不触发模型、向量查询或普通卷的新一轮练习。 */
@Service
public class TopicRetests {
    /** 首个允许作答的自然日偏移。 */
    static final int FIRST_DAY = 3;
    /** 最后一个允许作答的自然日偏移。 */
    static final int LAST_DAY = 7;
    /** 复测事务中的数据读写。 */
    private final RetestStore store;
    /** 业务时钟允许用固定日期回归边界。 */
    private final Clock clock;

    /** 默认按中国标准时间安排复测。 */
    @Autowired
    public TopicRetests(RetestStore store) {
        this(store, Clock.system(StudyTime.ZONE));
    }

    /** 隔离测试中使用固定时刻，不改操作系统时间。 */
    TopicRetests(RetestStore store, Clock clock) {
        this.store = store;
        this.clock = clock.withZone(StudyTime.ZONE);
    }

    /** 仅由正式作答的短事务调用，不通过外部请求创建或重置观察样本。 */
    void register(long user, String session, PaperVersions.Item item) {
        store.register(user, session, item);
    }

    /** 返回本人的待复测列表和实际样本数。只记窗口内的第一次访问。 */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Overview visit(long user) {
        var now = LocalDateTime.now(clock);
        var day = now.toLocalDate();
        store.visit(user, now);
        var scheduled = store.scheduled(user, day);
        var due = scheduled.stream().filter(e -> !day.isBefore(e.start())).toList();
        var upcoming = scheduled.stream().filter(e -> day.isBefore(e.start())).toList();
        return new Overview(day, due, upcoming, store.recent(user), store.stats(user, day));
    }

    /** 已完成的题可以再次回看。未完成的题只有在指定窗口内允许打开、查看提示或提交。 */
    private void checkWindow(RetestStore.Row row, LocalDateTime now) {
        if (now.toLocalDate().isBefore(row.entry().start())) throw new ConflictException("尚未到复测日期");
        if (now.toLocalDate().isAfter(row.entry().end())) throw new ConflictException("本次复测已结束，可在错题本继续复习");
    }

    /** 首次打开时重新排除最近几天已见的题干，并按学生标记的错因选择。重进不换题。 */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Result<View> open(long user, String id) {
        var row = store.lock(user, id);
        var now = LocalDateTime.now(clock);
        if (!row.done()) checkWindow(row, now);
        if (row.card() == null) {
            var card = store.choose(user, row.entry().topic(), row.reason());
            if (card == null) {
                store.unavailable(user, id);
                return Result.error(409, "该知识点目前没有未见过的复测题，仍可正常复习原题");
            }
            store.open(user, id, card, now);
            row = store.lock(user, id);
        }
        return Result.success(view(row));
    }

    /** 并发窗口不能逆转提示、覆盖正式提交或在看过答案后记作独立答对。 */
    private void writable(RetestStore.Row row, long revision, LocalDateTime now) {
        if (row.card() == null || row.done() || row.revision() != revision) {
            throw new ConflictException("复测进度已变化，请同步当前题目");
        }
        checkWindow(row, now);
    }

    /** 逐级展示两步提示，或提前揭晓并结束本次复测。相同请求重复到达时不重复记账。 */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public View hint(long user, String id, Hint cmd) {
        var row = store.lock(user, id);
        var now = LocalDateTime.now(clock);
        if (row.card() != null && row.help() == cmd.level() && row.revision() == cmd.revision() + 1) return view(row);
        writable(row, cmd.revision(), now);
        boolean reveal = cmd.level() == Help.REVEALED.code;
        if (!reveal && (cmd.level() != row.help() + 1 || cmd.level() > Help.STEP.code)) {
            throw new IllegalArgumentException("请按顺序获取提示");
        }
        store.help(user, id, cmd.level(), reveal ? now : null);
        return view(store.lock(user, id));
    }

    /** 复用普通卷的单选判分。仅接受第一次有效提交，同一编号改变选项视为冲突。 */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public View submit(long user, String id, Submit cmd) {
        var row = store.lock(user, id);
        if (row.attempt() != null && row.attempt().equals(cmd.attemptId()) && Objects.equals(row.answer(), cmd.answer())) {
            return view(row);
        }
        var now = LocalDateTime.now(clock);
        writable(row, cmd.revision(), now);
        var card = row.card();
        var grade = Grading.evaluate(RubricQuestionTypeEnum.SINGLE_CHOICE.getCode(), card.answer(), card.options(),
                List.of(), cmd.answer());
        if (grade.verdict() == Grading.Verdict.PENDING) throw new IllegalArgumentException("请选择有效选项");
        store.finish(user, id, cmd, grade.verdict(), now);
        return view(store.lock(user, id));
    }

    /** 未揭晓前只下发已经请求过的提示，不序列化题集编号、正确选项和解析。 */
    private View view(RetestStore.Row row) {
        var card = row.card();
        var solution = row.done() ? new Solution(row.answer(), row.verdict(), card.answer(), card.explanation()) : null;
        return new View(row.entry(), row.revision(), card.text(), card.options(),
                row.help() == Help.REVEALED.code ? List.of() : card.hints().subList(0, Math.min(row.help(), card.hints().size())),
                solution);
    }
}
