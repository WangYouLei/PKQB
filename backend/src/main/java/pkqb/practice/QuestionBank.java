package pkqb.practice;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import pkqb.config.GlobalExceptionHandler.ConflictException;
import pkqb.config.GlobalExceptionHandler.PermissionDeniedException;
import pkqb.config.GlobalExceptionHandler.ResourceNotFoundException;
import pkqb.mapper.QuestionMapper;
import pkqb.mapper.RubricMapper;
import pkqb.mapper.UserMapper;
import pkqb.pojo.entity.RubricEntity;
import pkqb.service.QuestionResourceService;
import pkqb.util.HtmlEscapeUtil;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/** 个人题库只复用本人拥有的不可变题目。班级共享阅读权不转化为复制权。 */
@Service
@RequiredArgsConstructor
public class QuestionBank {
    /** 历史卷题关联和收藏记录。 */
    private final JdbcTemplate jdbc;
    /** 当前试卷与版本。 */
    private final PaperVersions versions;
    /** 已确认的题目快照。 */
    private final StudyJson json;
    /** 新卷写入。 */
    private final RubricMapper papers;
    /** 为兼容旧编辑、下载和分享接口保留的卷内题目投影。 */
    private final QuestionMapper questions;
    /** 当前账号身份。 */
    private final UserMapper users;
    /** 题图引用。 */
    private final QuestionResourceService images;

    /**
     * 从本人卷内收藏，可顺便修订知识点。
     * @param rubricId 本人的试卷主键
     * @param version 正在查看的试卷版本
     * @param position 题号，从一开始
     * @param topic 知识点名称，留空时用冻结版本原标签
     */
    public record Save(@Positive long rubricId, @PositiveOrZero long version, @Positive int position,
                       @Size(max = 120) String topic) { }

    /**
     * 组卷请求。
     * @param title 新试卷标题
     * @param ids 按题序选择的个人题目版本编号，不能重复
     */
    public record Compose(@NotBlank @Size(max = 200) String title,
                          @jakarta.validation.constraints.NotEmpty @Size(max = 100)
                          List<@NotBlank @Pattern(regexp = "[a-f0-9-]{36}") String> ids) { }

    /**
     * 题库可选项。
     * @param id 不可变题目版本编号
     * @param topic 知识点或原卷名
     * @param text 题干预览
     * @param type 题型编码，见 pkqb.enums.RubricQuestionTypeEnum
     * @param seen 是否已做过该版题目
     * @param needsReview 是否曾答错或借助提示
     */
    public record Choice(String id, String topic, String text, String type, boolean seen, boolean needsReview) { }

    /** @param rubricId 可直接用于练习的新试卷主键 */
    public record Created(long rubricId) { }

    /**
     * 组卷内部使用的题目。
     * @param revision 已有版本编号，样题和生成的新题为空
     * @param topic 知识点标签，未标注时仅显示原标题
     * @param tagged 是否有明确标注，复制或组卷不能将标题提升为知识点
     * @param content 题目完整内容
     */
    private record Selected(String revision, String topic, boolean tagged, PaperVersions.Content content) { }

    /** 收藏已打开的本人试题，改标签时产生新的卷版本，旧轮次继续引用旧标签。 */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public String save(long user, Save cmd) {
        var paper = versions.require(user, cmd.rubricId(), true);
        if (paper.getCreateId() != user) throw new PermissionDeniedException("只能收藏自己试卷里的题目");
        boolean latest = paper.getQuestionVersion() == cmd.version();
        if (latest) versions.freeze(paper);
        var item = versions.item(paper.getId(), cmd.version(), cmd.position());
        String topic = Objects.toString(cmd.topic(), "").strip();
        if (!topic.isEmpty() && (!item.tagged() || !topic.equals(item.topic()))) {
            if (!latest) throw new ConflictException("旧版仍可收藏，修改知识点请先打开新版试卷");
            jdbc.update("DELETE FROM question_topic WHERE question_id=?", item.questionId());
            jdbc.update("INSERT INTO question_topic(question_id,topic) VALUES(?,?)", item.questionId(), topic);
            jdbc.update("UPDATE rubric SET question_version=question_version+1 WHERE id=?", paper.getId());
            paper.setQuestionVersion(cmd.version() + 1);
            versions.freeze(paper);
            item = versions.item(paper.getId(), paper.getQuestionVersion(), cmd.position());
        }
        if (jdbc.queryForObject("SELECT COUNT(*) FROM personal_bank WHERE user_id=? AND revision_id=?",
                Integer.class, user, item.id()) == 0) {
            jdbc.update("INSERT INTO personal_bank(user_id,revision_id) VALUES(?,?)", user, item.id());
        }
        return item.id();
    }

    /** 按收藏时间分页。统计仅来自本人，已揭晓、曾答错的题可以优先巩固。 */
    public List<Choice> list(long user, int page, String topic) {
        if (page < 1 || page > 10000) throw new IllegalArgumentException("页码无效");
        String filter = Objects.toString(topic, "").strip();
        return jdbc.query("SELECT r.id,r.topic,r.content_json,COALESCE(x.done_count,0),COALESCE(x.weak_count,0) "
                        + "FROM personal_bank b JOIN question_revision r ON r.id=b.revision_id "
                        + "LEFT JOIN (SELECT i.revision_id,COUNT(*) AS done_count,"
                        + "SUM(CASE WHEN (a.verdict='INCORRECT' AND c.session_id IS NULL) OR a.hint_level>0 OR a.self_correct=0 "
                        + "THEN 1 ELSE 0 END) "
                        + "AS weak_count FROM practice_session s JOIN practice_attempt a ON a.session_id=s.id "
                        + "LEFT JOIN practice_correction c ON c.session_id=a.session_id AND c.position_no=a.position_no "
                        + "JOIN paper_revision_item i ON s.rubric_id=i.rubric_id AND s.paper_version=i.paper_version "
                        + "AND a.position_no=i.position_no WHERE s.user_id=? GROUP BY i.revision_id) x ON x.revision_id=r.id "
                        + "WHERE b.user_id=? AND (?='' OR r.topic=?) ORDER BY b.created_at DESC,r.id DESC LIMIT 40 OFFSET ?",
                (r, i) -> {
                    var value = json.read(r.getString(3), PaperVersions.Content.class);
                    return new Choice(r.getString(1), r.getString(2), HtmlEscapeUtil.unescape(value.text()), value.type(),
                            r.getInt(4) > 0, r.getInt(5) > 0);
                }, user, user, filter, filter, (page - 1) * 40);
    }

    /** 移除本人收藏，不删除已组卷、已作答的共享版本。 */
    public void remove(long user, String id) {
        jdbc.update("DELETE FROM personal_bank WHERE user_id=? AND revision_id=?", user, id);
    }

    /** 按用户指定题序生成私有练习卷，任何越权、失效引用或重复选择都会整体失败。 */
    @Transactional(rollbackFor = Exception.class)
    public Created compose(long user, Compose cmd) {
        if (cmd.ids() == null || cmd.ids().isEmpty() || cmd.ids().size() > 100
                || new LinkedHashSet<>(cmd.ids()).size() != cmd.ids().size()) {
            throw new IllegalArgumentException("请选择 1 至 100 道不重复的题目");
        }
        var args = new ArrayList<Object>();
        args.add(user);
        args.addAll(cmd.ids());
        String placeholders = cmd.ids().stream().map(id -> "?").collect(Collectors.joining(","));
        var selected = new HashMap<String, Selected>();
        jdbc.query("SELECT r.id,r.topic,r.content_json,r.topic_tagged FROM personal_bank b JOIN question_revision r "
                        + "ON r.id=b.revision_id WHERE b.user_id=? AND b.revision_id IN (" + placeholders + ") FOR UPDATE",
                r -> {
                    String id = r.getString(1);
                    selected.put(id, new Selected(id, r.getString(2), r.getBoolean(4),
                        json.read(r.getString(3), PaperVersions.Content.class)));
                }, args.toArray());
        if (selected.size() != cmd.ids().size()) throw new ResourceNotFoundException("部分题目已取消收藏或不属于本人");
        return createPrivate(user, cmd.title(), cmd.ids().stream().map(selected::get).toList());
    }

    /**
     * 将自己试卷的当前版本复制成可编辑的私人卷。沿用原题版本及题图，不带走权限、学生作答或班级作业。
     * @param user 当前作者
     * @param paperId 本人试卷编号
     * @return 新副本编号
     */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Created copy(long user, long paperId) {
        var original = versions.require(user, paperId, true);
        if (original.getCreateId() != user) throw new PermissionDeniedException("只允许复制自己创建的试卷");
        int count = versions.freeze(original);
        var items = jdbc.query("SELECT r.id,r.topic,r.content_json,r.topic_tagged FROM paper_revision_item i "
                + "JOIN question_revision r ON r.id=i.revision_id WHERE i.rubric_id=? AND i.paper_version=? "
                + "ORDER BY i.position_no", (r, i) -> new Selected(r.getString(1), r.getString(2), r.getBoolean(4),
                json.read(r.getString(3), PaperVersions.Content.class)), paperId, original.getQuestionVersion());
        if (items.size() != count) throw new ConflictException("原卷题目版本不完整，请检查试卷");
        String name = HtmlEscapeUtil.unescape(original.getTitle());
        int length = name.offsetByCodePoints(0, Math.min(192, name.codePointCount(0, name.length())));
        return materialize(user, name.substring(0, length) + " · 副本", items);
    }

    /** 新用户可用的私有样卷，不涉及模型、上传或班级权限。已有样卷时直接进入。 */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Created sample(long user) {
        String title = "体验练习 · 条件概率与独立性";
        jdbc.queryForObject("SELECT id FROM `user` WHERE id=? AND deleted=0 FOR UPDATE", Long.class, user);
        var old = jdbc.queryForList("SELECT id FROM rubric WHERE create_id=? AND title=? AND deleted=0 AND question_count>0 "
                + "ORDER BY id DESC LIMIT 1", Long.class, user, title);
        if (!old.isEmpty()) return new Created(old.get(0));
        return createPrivate(user, title, List.of(
                example("条件概率", "从 24 名数学社成员中随机抽 1 人，其中 8 人也参加物理社。抽中物理社成员的概率是多少？",
                        "1/5|1/3|1/2|3/5", "B", "抽取范围是数学社的 24 人。8 / 24 = 1/3。"),
                example("事件独立性", "事件 A 与 B 独立，P(A)=0.6，P(B)=0.5。已知 B 发生，A 发生的概率是多少？",
                        "0.3|0.5|0.6|1", "C", "两个事件独立，已知 B 发生不会改变 A 发生的概率。"),
                new Selected(null, "不放回抽样", true, new PaperVersions.Content("calculation",
                        "袋中有 3 个红球和 2 个蓝球，第一次取出 1 个红球且不放回。第二次随机取到红球的概率是多少？",
                        null, "1/2", "剩下 2 个红球、2 个蓝球，总数为 4，概率等于 2/4。",
                        json.write(List.of("更新红球数量 3 − 1 = 2", "更新总数 5 − 1 = 4", "计算 2/4 = 1/2")), List.of()))));
    }

    /** 为原创样题构造标准的选择题选项和解析。 */
    private Selected example(String topic, String text, String options, String key, String explanation) {
        return new Selected(null, topic, true, new PaperVersions.Content("single_choice", text,
                json.write(Arrays.asList(options.split("\\|"))), key, explanation, null, List.of()));
    }

    /** 为个人题库或已采纳的变式题创建可编辑私有卷，原有接口继续读取卷内实体。 */
    private Created createPrivate(long user, String title, List<Selected> items) {
        if (items.isEmpty() || items.size() > 100) throw new IllegalArgumentException("组卷题量无效");
        return materialize(user, title, items);
    }

    /** 写入可编辑卷及引用的冻结版本。组卷按提交上限校验，已有卷的整卷复制保留完整题序。 */
    private Created materialize(long user, String title, List<Selected> items) {
        var account = users.selectById(user);
        if (account == null) throw new PermissionDeniedException("账号不可用");
        var paper = new RubricEntity();
        paper.setTitle(HtmlEscapeUtil.escapeBasic(title.strip()));
        paper.setCreateId(user);
        paper.setCreateStudentNo(account.getStudentNo());
        paper.setClassName("未关联班级");
        paper.setIsPrivate(true);
        paper.setQuestionVersion(0L);
        paper.setQuestionCount(items.size());
        paper.setDeleted(0);
        papers.insert(paper);
        var links = new ArrayList<Object[]>();
        int position = 0;
        for (Selected item : items) {
            var q = item.content().materialize(paper.getId(), 0, ++position);
            q.setId(null);
            q.setDeleted(0);
            questions.insert(q);
            if (item.content().origin() != null) {
                questions.addOrigin(q.getId(), json.write(item.content().origin()));
            }
            int order = 0;
            for (var image : item.content().resources()) {
                images.saveResource(q.getId(), image.getType(), image.getLabel(), image.getUrl(),
                        image.getMimeType(), order++);
            }
            if (item.tagged()) {
                jdbc.update("INSERT INTO question_topic(question_id,topic) VALUES(?,?)", q.getId(), item.topic());
            }
            if (item.revision() != null) links.add(new Object[]{paper.getId(), 0L, position, q.getId(), item.revision()});
        }
        if (links.size() == items.size()) versions.link(links);
        else if (!links.isEmpty()) throw new IllegalArgumentException("组卷来源不一致");
        return new Created(paper.getId());
    }
}
