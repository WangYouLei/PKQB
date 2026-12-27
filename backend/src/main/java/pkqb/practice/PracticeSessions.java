package pkqb.practice;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import pkqb.common.StudyTime;
import pkqb.config.GlobalExceptionHandler.ConflictException;
import pkqb.pojo.entity.RubricEntity;
import pkqb.service.WrongQuestionService;
import pkqb.util.HtmlEscapeUtil;

import java.util.List;
import java.util.Objects;

import static pkqb.practice.PracticeModels.*;

/** 负责一轮练习的鉴权、进度竞争、交卷和回执。事务内不发起任何模型或对象存储请求。 */
@Service
@RequiredArgsConstructor
public class PracticeSessions {
    /** 关系数据仓库，读写使用同一事务。 */
    private final PracticeStore store;
    /** 当前阅读权限与冻结试卷。 */
    private final PaperVersions versions;
    /** 服务端统一判分和错题快照。 */
    private final PracticeSnapshot grading;
    /** 只在明确判错或学生选择需要复习时更新排期。 */
    private final WrongQuestionService wrong;
    /** 和首次客观错答一起登记同知识点复测，展示与后续作答独立进行。 */
    private final TopicRetests retests;

    /** 以本人身份进入试卷，重复进入未完成的练习直接续做，已提交的作业仅允许查看。 */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public View start(long user, Start request) {
        long paperId = request.rubricId();
        String assignment = Objects.toString(request.assignmentId(), "");
        // 作业在发布时已经冻结题序，开始答题无需给教师的原卷加写锁。
        var paper = assignment.isEmpty() ? versions.require(user, paperId, true)
                : versions.requireForPractice(user, paperId);
        var existing = store.find(user, paperId, assignment);
        PracticeStore.Assigned assigned = assignment.isEmpty() ? null : store.assigned(user, assignment, paperId, true);
        if (existing != null) return view(existing, paper, existing.position(), assigned);
        if (assigned != null) requireOpen(assigned);
        var session = assigned == null
                ? store.create(user, paperId, paper.getQuestionVersion(), assignment,
                        HtmlEscapeUtil.unescape(paper.getTitle()), versions.freeze(paper))
                : store.create(user, paperId, assigned.version(), assignment, assigned.title(), assigned.total());
        return view(session, paper, 1, assigned);
    }

    /** 重新进入或回看题目。只读翻页不会覆盖其他设备正在编辑的题号。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public View read(long user, String id, Integer position) {
        Session session = store.get(user, id, false);
        RubricEntity paper = versions.require(user, session.rubricId(), false);
        var assigned = session.assignment().isEmpty() ? null : store.assigned(user, session.assignment(), session.rubricId(), false);
        return view(session, paper, position == null ? session.position() : position, assigned);
    }

    /**
     * 同一会话的锁按试卷、答题者、会话、作业授权的顺序获取，最后才访问个人错题卡。
     * @param session 重新读取的当前会话
     * @param paper 带锁原卷
     * @param assigned 班级作业条件，个人练习为空
     */
    private record Locked(Session session, RubricEntity paper, PracticeStore.Assigned assigned) { }

    /** 先查用户自己的记录获取卷号，再按固定顺序加锁并重新核实当前权限。 */
    private Locked lock(long user, String id) {
        return lock(user, id, false);
    }

    /** 仅用新版答案复核时可能首次冻结新版本，需要独占试卷行。日常答题使用共享读锁。 */
    private Locked lock(long user, String id, boolean freezeLatest) {
        var before = store.get(user, id, false);
        var paper = freezeLatest ? versions.require(user, before.rubricId(), true)
                : versions.requireForPractice(user, before.rubricId());
        Session session = store.get(user, id, true);
        var assigned = session.assignment().isEmpty() ? null : store.assigned(user, session.assignment(), session.rubricId(), true);
        return new Locked(session, paper, assigned);
    }

    /** 到期日以北京时间当天结束为界。 */
    private static boolean ended(PracticeStore.Assigned assigned) {
        return assigned != null && assigned.due().isBefore(StudyTime.today());
    }

    /** 截止日当天仍允许提交，此后只提供已获授权的历史记录。 */
    private static void requireOpen(PracticeStore.Assigned assigned) {
        if (ended(assigned)) {
            throw new ConflictException("已过作业截止日期，当前仅可查看");
        }
    }

    /** 限制修改为活动轮次的当前版本和题序。 */
    private void writable(Locked locked, long expected, int position) {
        requireOpen(locked.assigned());
        var session = locked.session();
        if (session.state() != State.ACTIVE || expected != session.revision() || position != session.position()) {
            throw new ConflictException("本轮已更新，请先同步，当前输入会保留");
        }
    }

    /** 逐题同步未交答案和提示使用情况，提交后只能翻页，不能覆盖已交答案。 */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public View progress(long user, String id, Progress cmd) {
        Locked locked = lock(user, id);
        var session = locked.session();
        writable(locked, cmd.revision(), cmd.position());
        validatePosition(session, cmd.target());
        var previous = store.entry(id, cmd.position());
        if (previous.grade() == null) {
            store.saveDraft(id, cmd.position(), cmd.answer(), Math.max(previous.hintLevel(), cmd.hintLevel()));
        }
        store.advance(session, cmd.target(), State.ACTIVE);
        return view(store.get(user, id, false), locked.paper(), cmd.target(), locked.assigned());
    }

    /** 本轮同一道题只能正式提交一次。网络重发先核对回执，成功后再写错题与推进进度。 */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public View submit(long user, String id, Submit cmd) {
        var locked = lock(user, id);
        var s = locked.session();
        validatePosition(s, cmd.position());
        var previous = store.entry(id, cmd.position());
        if (previous.grade() != null) {
            if (previous.attemptId().equals(cmd.attemptId()) && previous.answer().equals(cmd.answer())
                    && cmd.skipped() == cmd.answer().isBlank()) return view(s, locked.paper(), s.position(), locked.assigned());
            throw new ConflictException("此题已在另一窗口提交，请同步练习记录");
        }
        writable(locked, cmd.revision(), cmd.position());
        if (cmd.skipped() != cmd.answer().isBlank()) throw new IllegalArgumentException("请输入答案或明确选择跳过");
        var item = versions.item(s.rubricId(), s.version(), cmd.position());
        var q = item.content().materialize(s.rubricId(), item.questionId(), cmd.position());
        int hint = cmd.skipped() ? Help.REVEALED.code : previous.hintLevel();
        Grading.Grade result = grading.grade(q, item.content().resources(), cmd.answer());
        store.record(id, cmd, hint, result);
        if (result.verdict() == Grading.Verdict.INCORRECT && hint < Help.REVEALED.code) {
            wrong.recordSnapshot(user, q, q.getResources(), s.version(), cmd.answer());
            if (item.tagged()) retests.register(user, s.id(), item);
        }
        State next = store.marks(id).size() == s.total() ? State.FINISHED : State.ACTIVE;
        store.advance(s, cmd.position(), next);
        return view(store.get(user, id, false), locked.paper(), cmd.position(), locked.assigned());
    }

    /** 对客观依据不足的题目自行核对。自评不能提高独立正确率，选择仍需复习时加入复习计划。 */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public View assess(long user, String id, Assessment cmd) {
        Locked locked = lock(user, id);
        var s = locked.session();
        requireOpen(locked.assigned());
        validatePosition(s, cmd.position());
        var entry = store.entry(id, cmd.position());
        if (entry.grade() == null || entry.grade().verdict() != Grading.Verdict.PENDING
                || entry.hintLevel() == Help.REVEALED.code || s.state() == State.ARCHIVED) {
            throw new ConflictException("当前题目不能自评");
        }
        if (entry.selfCorrect() == null) {
            store.assess(id, cmd.position(), cmd.correct());
            if (!cmd.correct()) {
                var item = versions.item(s.rubricId(), s.version(), cmd.position());
                var q = item.content().materialize(s.rubricId(), item.questionId(), cmd.position());
                wrong.recordSnapshot(user, q, q.getResources(), s.version(), entry.answer());
            }
            store.advance(s, s.position(), s.state());
        } else if (!entry.selfCorrect().equals(cmd.correct())) {
            throw new ConflictException("该题已提交自评");
        }
        return view(store.get(user, id, false), locked.paper(), cmd.position(), locked.assigned());
    }

    /**
     * 原始提交判错后，由学生主动请求按新版参考答案复核。新旧题面必须完全相同。
     * @param user 当前登录账号
     * @param id 本人的练习会话
     * @param position 该会话的原始题号，不能用新版题号代替
     * @return 更正凭据或保留原判的原因，不改变原始成绩和作答进度
     */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Recheck recheck(long user, String id, int position) {
        var locked = lock(user, id, true);
        var session = locked.session();
        validatePosition(session, position);
        var entry = store.entry(id, position);
        if (entry.grade() == null || entry.grade().verdict() != Grading.Verdict.INCORRECT
                || entry.hintLevel() >= Help.REVEALED.code) {
            throw new ConflictException("只能核对未提前揭晓且由系统判错的作答");
        }
        Long existing = store.corrected(id, position);
        if (existing != null) return new Recheck(existing, "已确认原作答正确，保留首次判定供回顾。");
        long version = locked.paper().getQuestionVersion();
        if (version <= session.version()) return new Recheck(null, "原卷尚无更新，仍保留首次判定。");
        var original = versions.item(session.rubricId(), session.version(), position);
        var latest = versions.latest(locked.paper(), original.questionId());
        if (latest == null || !samePrompt(original.content(), latest.content())) {
            return new Recheck(null, "题目已移除或题面发生变化，无法用新题核对旧作答。");
        }
        var content = latest.content();
        var result = grading.grade(content.materialize(session.rubricId(), latest.questionId(), latest.position()),
                content.resources(), entry.answer());
        if (result.verdict() != Grading.Verdict.CORRECT) {
            return new Recheck(null, "未能确认原作答正确。" + result.reason());
        }
        store.correct(session, original, version);
        return new Recheck(version, "按新版答案确认原作答正确，已暂停该版错题的自动复习。首次判定仍可回顾。");
    }

    /** 新版改动只能涉及解答与非题面信息。题图和选项图按同一顺序比对，信息不足时保守拒绝。 */
    private static boolean samePrompt(PaperVersions.Content before, PaperVersions.Content after) {
        return Objects.equals(before.type(), after.type()) && Objects.equals(before.text(), after.text())
                && Objects.equals(before.optionsJson(), after.optionsJson()) && before.images(false).equals(after.images(false));
    }

    /** 只允许主动结束本人的个人练习，保留已交记录，作业不能重开绕过交卷限制。 */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public void archive(long user, String id, Archive cmd) {
        var locked = lock(user, id);
        var session = locked.session();
        if (!session.assignment().isEmpty()) throw new ConflictException("班级作业不能重新开启");
        writable(locked, cmd.revision(), session.position());
        store.advance(session, session.position(), State.ARCHIVED);
    }

    /** 严格限制题号，避免将未存在的题存为进度。 */
    private static void validatePosition(Session s, int position) {
        if (position < 1 || position > s.total()) throw new IllegalArgumentException("题号不在本次练习范围内");
    }

    /** 只加载当前题完整内容，已揭晓和未揭晓的资源按类型分开投影。 */
    private View view(Session s, RubricEntity paper, int position, PracticeStore.Assigned assigned) {
        validatePosition(s, position);
        var item = versions.item(s.rubricId(), s.version(), position);
        var q = item.content();
        var entry = store.entry(s.id(), position);
        var prompt = new Prompt(item.questionId(), item.id(), item.topic(), item.tagged(), q.type(), HtmlEscapeUtil.unescape(q.text()),
                q.optionsJson(), q.images(false));
        Solution solution = entry.grade() != null || entry.hintLevel() == Help.REVEALED.code
                ? new Solution(HtmlEscapeUtil.unescape(q.answer()), HtmlEscapeUtil.unescape(q.explanation()),
                        q.stepsJson(), q.images(true), paper.getCreateId() == s.userId() ? q.origin() : null) : null;
        List<Mark> marks = store.marks(s.id());
        return new View(s.id(), s.rubricId(), s.version(), paper.getCreateId() == s.userId(), paper.getQuestionVersion(), s.assignment(),
                s.state() == State.ARCHIVED || ended(assigned), s.title(),
                s.state(), s.revision(), s.total(), position, prompt, entry.answer(), entry.hintLevel(), entry.grade(),
                solution, marks, count(marks), s.updatedAt());
    }

    /** 先区分看过答案的记录，再按判定与提示分类，五类计数互斥。 */
    static Counts count(List<Mark> marks) {
        int independent = 0, assisted = 0, incorrect = 0, pending = 0, revealed = 0;
        for (var mark : marks) {
            if (mark.hintLevel() >= Help.REVEALED.code) revealed++;
            else if (mark.verdict() == Grading.Verdict.PENDING) pending++;
            else if (mark.verdict() == Grading.Verdict.INCORRECT) incorrect++;
            else if (mark.hintLevel() > Help.NONE.code) assisted++;
            else independent++;
        }
        return new Counts(independent, assisted, incorrect, pending, revealed);
    }
}
