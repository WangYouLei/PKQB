package pkqb.practice;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import pkqb.config.GlobalExceptionHandler.ConflictException;
import pkqb.config.GlobalExceptionHandler.PermissionDeniedException;
import pkqb.config.GlobalExceptionHandler.ResourceNotFoundException;
import pkqb.mapper.QuestionMapper;
import pkqb.mapper.RubricMapper;
import pkqb.mapper.UserMapper;
import pkqb.paper.PaperAccess;
import pkqb.pojo.dto.QuestionOrigin;
import pkqb.pojo.entity.QuestionEntity;
import pkqb.pojo.entity.QuestionResourceEntity;
import pkqb.pojo.entity.RubricEntity;
import pkqb.pojo.entity.UserEntity;
import pkqb.pojo.vo.QuestionResourceView;
import pkqb.service.QuestionResourceService;
import pkqb.util.HtmlEscapeUtil;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** 在试卷行锁保护下按需冻结题目内容。版本快照和题序分别持久化，供练习、作业和个人题库复用。 */
@Service
@RequiredArgsConstructor
public class PaperVersions {
    /** 试卷及其历史引用。 */
    private final JdbcTemplate jdbc;
    /** 试卷锁和当前可见性。 */
    private final RubricMapper papers;
    /** 账号现有的身份与班级。 */
    private final UserMapper accounts;
    /** 当前有效题目。 */
    private final QuestionMapper questions;
    /** 题图批量查询。 */
    private final QuestionResourceService resources;
    /** 内容快照编解码器。 */
    private final StudyJson json;

    /**
     * 仅供内部存储的不可变内容，保留数据库原文，避免重复转义。
     * @param type 题型编码，见 pkqb.enums.RubricQuestionTypeEnum
     * @param text 题干
     * @param optionsJson 按题图位置保留空项的选项数组
     * @param answer 参考答案或空
     * @param explanation 参考解析
     * @param stepsJson 有序计算步骤
     * @param origin 导入时的来源与确认状态，手工录入或旧试卷可为空
     * @param resources 题目、选项、答案和解析图片
     */
    public record Content(String type, String text, String optionsJson, String answer, String explanation,
                          String stepsJson, List<QuestionResourceEntity> resources, QuestionOrigin origin) {
        /** 兼容手工录入的旧试卷和内置体验题。 */
        public Content(String type, String text, String optionsJson, String answer, String explanation,
                       String stepsJson, List<QuestionResourceEntity> resources) {
            this(type, text, optionsJson, answer, explanation, stepsJson, resources, null);
        }

        /** 还原为卷内题的历史副本，只能用于服务端判分、导入和错题快照。 */
        public QuestionEntity materialize(long paperId, long questionId, int position) {
            var question = new QuestionEntity();
            question.setId(questionId);
            question.setRubricId(paperId);
            question.setOrderIndex(position);
            question.setQuestionType(type);
            question.setQuestionText(text);
            question.setOptionsJson(optionsJson);
            question.setAnswer(answer);
            question.setExplanation(explanation);
            question.setCalculationStepsJson(stepsJson);
            question.setResources(resources);
            return question;
        }

        /** 按显示阶段分离题干和解答图片，不能将答案图随题目提前下发。 */
        public List<QuestionResourceView> images(boolean solved) {
            return resources.stream().filter(img -> solved
                            ? "answer_image".equals(img.getType()) || "explanation_image".equals(img.getType())
                            : "question_image".equals(img.getType()) || "option_image".equals(img.getType()))
                    .map(QuestionResourceView::from).toList();
        }
    }

    /**
     * 卷内题号与版本。
     * @param id 不可变题目版本编号
     * @param questionId 本卷题目主键
     * @param position 卷内顺序，从一开始
     * @param topic 本版知识点
     * @param tagged 是否由作者明确标注知识点，标题回退值仅供展示
     * @param content 服务端使用的完整内容
     */
    public record Item(String id, long questionId, int position, String topic, boolean tagged, Content content) { }

    /** 读取或锁定试卷，任何历史版本的访问仍按当前归属和共享规则判断。 */
    public RubricEntity require(long userId, long paperId, boolean lock) {
        RubricEntity paper = lock ? papers.lockActive(paperId) : papers.selectById(paperId);
        return authorized(paper, accounts.selectById(userId));
    }

    /** 已固定版本的提交只读公共试卷，写入互斥缩小到当前学生，锁顺序仍为试卷、账号、会话。 */
    RubricEntity requireForPractice(long userId, long paperId) {
        var paper = papers.shareActive(paperId);
        return authorized(paper, accounts.lockLearner(userId));
    }

    /** 新建、续做与历史回顾沿用同一套当前归属和共享范围判断。 */
    private RubricEntity authorized(RubricEntity paper, UserEntity reader) {
        if (paper == null || !Integer.valueOf(0).equals(paper.getDeleted())) {
            throw new ResourceNotFoundException("试卷已删除或不存在");
        }
        if (!PaperAccess.canRead(reader, paper)) {
            throw new PermissionDeniedException("当前账号已无权访问这份试卷");
        }
        return paper;
    }

    /** 读取当前版本的题目总数。只允许在调用方已取得试卷行锁的事务中首次冻结。 */
    public int freeze(RubricEntity paper) {
        long paperId = paper.getId();
        long version = paper.getQuestionVersion();
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM paper_revision_item WHERE rubric_id=? AND paper_version=?",
                Integer.class, paperId, version);
        if (count != null && count > 0) return count;
        List<QuestionEntity> rows = questions.selectList(new LambdaQueryWrapper<QuestionEntity>()
                .eq(QuestionEntity::getRubricId, paperId).eq(QuestionEntity::getDeleted, 0)
                .orderByAsc(QuestionEntity::getOrderIndex, QuestionEntity::getId));
        if (rows.isEmpty()) throw new ConflictException("试卷暂无题目，请先添加题目");
        var media = resources.getByQuestionIds(rows.stream().map(QuestionEntity::getId).toList());
        var topics = new HashMap<Long, String>();
        jdbc.query("SELECT t.question_id,t.topic FROM question_topic t JOIN question q ON q.id=t.question_id "
                        + "WHERE q.rubric_id=? AND q.deleted=0",
                rs -> { topics.put(rs.getLong(1), rs.getString(2)); }, paperId);
        var origins = new HashMap<Long, QuestionOrigin>();
        jdbc.query("SELECT o.question_id,o.origin_json FROM question_origin o JOIN question q ON q.id=o.question_id "
                        + "WHERE q.rubric_id=? AND q.deleted=0",
                rs -> { origins.put(rs.getLong(1), json.read(rs.getString(2), QuestionOrigin.class)); }, paperId);
        var known = new HashMap<String, String>();
        jdbc.query("SELECT question_id,content_hash,id FROM question_revision WHERE rubric_id=?",
                rs -> { known.put(rs.getLong(1) + "/" + rs.getString(2), rs.getString(3)); }, paperId);
        var newItems = new ArrayList<Object[]>();
        var links = new ArrayList<Object[]>();
        for (QuestionEntity q : rows) {
            long id = q.getId();
            var content = new Content(q.getQuestionType(), q.getQuestionText(), q.getOptionsJson(), q.getAnswer(),
                    q.getExplanation(), q.getCalculationStepsJson(), media.getOrDefault(id, List.of()), origins.get(id));
            String encoded = json.write(content);
            String topic = topics.getOrDefault(id, shortTopic(paper.getTitle()));
            boolean tagged = topics.containsKey(id);
            String hash = fingerprint(json.write(topic) + tagged + encoded);
            String revision = known.get(id + "/" + hash);
            if (revision == null) {
                revision = UUID.randomUUID().toString();
                newItems.add(new Object[]{revision, id, paperId, version, encoded, hash, topic, tagged, stemKey(q.getQuestionText())});
            }
            links.add(new Object[]{paperId, version, links.size() + 1, id, revision});
        }
        if (!newItems.isEmpty()) {
            jdbc.batchUpdate("INSERT INTO question_revision(id,question_id,rubric_id,source_version,content_json,"
                    + "content_hash,topic,topic_tagged,stem_key) VALUES(?,?,?,?,?,?,?,?,?)", newItems);
        }
        link(links);
        return rows.size();
    }

    /** 将已验证的版本列表绑定到新卷，题号从一开始且不可重复。 */
    public void link(List<Object[]> links) {
        jdbc.batchUpdate("INSERT INTO paper_revision_item(rubric_id,paper_version,position_no,question_id,revision_id) "
                + "VALUES(?,?,?,?,?)", links);
    }

    /** 仅按所属题目和序号检索冻结项，版本缺失时禁止用现行题替代。 */
    public Item item(long paperId, long version, int position) {
        return jdbc.query("SELECT r.id,i.question_id,i.position_no,r.topic,r.topic_tagged,r.content_json FROM paper_revision_item i "
                        + "JOIN question_revision r ON r.id=i.revision_id "
                        + "WHERE i.rubric_id=? AND i.paper_version=? AND i.position_no=?",
                (r, i) -> new Item(r.getString(1), r.getLong(2), r.getInt(3), r.getString(4), r.getBoolean(5),
                        json.read(r.getString(6), Content.class)), paperId, version, position)
                .stream().findFirst().orElseThrow(() -> new ConflictException("该版本题目不存在，请重新打开练习"));
    }

    /** 在已授权且锁定的新版本中按同一个原题主键查找，题目调序不影响核对。 */
    Item latest(RubricEntity paper, long questionId) {
        freeze(paper);
        var positions = jdbc.queryForList("SELECT position_no FROM paper_revision_item "
                + "WHERE rubric_id=? AND paper_version=? AND question_id=?", Integer.class,
                paper.getId(), paper.getQuestionVersion(), questionId);
        return positions.isEmpty() ? null : item(paper.getId(), paper.getQuestionVersion(), positions.get(0));
    }

    /** 仅保留前 120 个码点作为缺省标签，避免截断非 BMP 字符。 */
    private static String shortTopic(String title) {
        String text = Objects.toString(HtmlEscapeUtil.unescape(title), "综合练习").strip();
        return text.substring(0, text.offsetByCodePoints(0, Math.min(text.codePointCount(0, text.length()), 120)));
    }

    /** 比对题干时忽略排版空白，不使用题干摘要判断两道题是否为同一题。 */
    static String stemKey(String text) {
        String raw = HtmlEscapeUtil.unescape(Objects.toString(text, ""));
        return fingerprint(raw.replaceAll("[\\s\\p{Z}]+", ""));
    }

    /** 对本人同一道原题的完整内容做稳定去重，不按标题或文本前缀合并不同题。 */
    private static String fingerprint(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("无法为题目版本生成摘要", e);
        }
    }
}
