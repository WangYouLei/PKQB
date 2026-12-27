package pkqb.practice;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import pkqb.enums.RubricQuestionTypeEnum;
import pkqb.pojo.dto.WrongQuestionRequest;
import pkqb.pojo.entity.QuestionEntity;
import pkqb.pojo.entity.QuestionResourceEntity;
import pkqb.util.HtmlEscapeUtil;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/** 错题快照及客观题判分，依赖调用方传入同一事务读取的题目和配图。 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PracticeSnapshot {
    /** 与应用共用同一个支持日期类型的 JSON 编解码器。 */
    private final ObjectMapper json;

    /** 给作答请求生成稳定摘要，回执无需重复保存学生输入的正文。 */
    public String digest(WrongQuestionRequest request) {
        try {
            String value = request.getRubricId() + "/" + request.getQuestionId() + "/" + request.getVersion()
                    + "/" + json.writeValueAsString(request.getUserAnswer());
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException | JsonProcessingException e) {
            throw new IllegalStateException("作答回执生成失败", e);
        }
    }

    /** 保存同版题图，空数组明确表示原题当时没有图片。失败时回滚整个错题事务。 */
    public String encode(List<QuestionResourceEntity> images) {
        try {
            return json.writeValueAsString(images);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("保存题目配图快照失败", e);
        }
    }

    /** 历史缺失或损坏的快照不能用原题最新图片替代。 */
    public List<QuestionResourceEntity> decode(String snapshot) {
        if (snapshot == null) return List.of();
        try {
            var images = json.readValue(snapshot, new TypeReference<List<QuestionResourceEntity>>() {});
            return images == null ? List.of() : images;
        } catch (JsonProcessingException e) {
            log.warn("错题配图快照无法读取");
            return List.of();
        }
    }

    /**
     * 校验新版客户端的错答。客观题必须具有唯一判分依据，主观题仍按原接口保留学生输入。
     * @return 不可记错时给出原因，确实答错时返回空值
     */
    public String rejection(QuestionEntity q, List<QuestionResourceEntity> images, String answer) {
        if (answer == null || answer.isBlank()) return "请先作答";
        Grading.Grade result = grade(q, images, answer);
        return switch (result.verdict()) {
            case CORRECT -> "答案正确，无需记录错题";
            case INCORRECT -> null;
            case PENDING -> result.reason();
        };
    }

    /** 对从数据库读取的版本题判定，先解码历史 HTML 实体，保留原始提交。 */
    public Grading.Grade grade(QuestionEntity question, List<QuestionResourceEntity> images, String answer) {
        return Grading.evaluate(question.getQuestionType(), HtmlEscapeUtil.unescape(question.getAnswer()),
                options(question), images, answer);
    }

    /** 复习时从错题本取同版答案和图片，禁止重新加载可能已经改动的原题。 */
    public Grading.Grade review(pkqb.pojo.entity.WrongQuestionEntity item, String answer) {
        QuestionEntity q = new QuestionEntity();
        q.setQuestionType(item.getQuestionType());
        q.setOptionsJson(item.getOptionsJson());
        q.setAnswer(item.getAnswer());
        return grade(q, decode(item.getResourceSnapshotJson()), answer);
    }

    /** 解析文字选项，损坏的选项结构交由判题规则返回待核对。 */
    private List<String> options(QuestionEntity question) {
        if (RubricQuestionTypeEnum.TRUE_FALSE.getCode().equals(question.getQuestionType())) {
            return List.of("正确", "错误");
        }
        if (question.getOptionsJson() == null) return List.of();
        try {
            List<String> values = json.readValue(question.getOptionsJson(), new TypeReference<>() {});
            return values == null ? List.of() : values;
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }
}
