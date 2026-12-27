package pkqb.documents;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import pkqb.enums.RubricQuestionTypeEnum;
import pkqb.paper.AnswerKeys;
import pkqb.pojo.entity.QuestionEntity;
import pkqb.pojo.entity.QuestionResourceEntity;
import pkqb.pojo.entity.RubricEntity;
import pkqb.util.HtmlEscapeUtil;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** 只消费已锁定版本的题目与图片引用，渲染期间不再查询业务表。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaperHtmlRenderer {
    /** 解析兼容旧接口的选项数组。 */
    private final ObjectMapper objectMapper;

    /**
     * 生成HTML内容 - 从模板文件读取
     */
    public String render(RubricEntity rubric, List<QuestionEntity> questions, ExportImages images) {
        try {
            // 读取模板文件
            Resource resource = new ClassPathResource("templates/rubric-template.html");
            String template;
            try (InputStream inputStream = resource.getInputStream()) {
                template = new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
            }

            // 准备数据（数据库中已转义，无需再次转义）
            String title = rubric.getTitle();
            String questionCount = String.valueOf(questions.size());

            // 替换标题和题目数量
            template = template.replace("{{title}}", title);
            template = template.replace("{{questionCount}}", questionCount);

            // 生成题目列表
            StringBuilder questionsHtml = new StringBuilder();
            for (int i = 0; i < questions.size(); i++) {
                QuestionEntity q = questions.get(i);
                String questionText = q.getQuestionText();
                String questionTypeLabel = HtmlEscapeUtil.escapeBasic(getTypeLabel(q.getQuestionType()));
                String questionTypeRaw = HtmlEscapeUtil.escapeBasic(q.getQuestionType());
                String answer = Objects.toString(q.getAnswer(), "").strip();
                String explanation = q.getExplanation();

                // 解析选项
                List<String> options = RubricQuestionTypeEnum.TRUE_FALSE.getCode().equals(q.getQuestionType())
                        ? List.of("正确", "错误") : parseOptions(q.getOptionsJson());
                boolean isMultipleChoice = RubricQuestionTypeEnum.MULTIPLE_CHOICE.getCode().equals(questionTypeRaw);

                // 获取该题目的图片资源
                List<QuestionResourceEntity> resources = q.getResources() == null ? List.of() : q.getResources();
                List<QuestionResourceEntity> questionImages = resources.stream().filter(r -> "question_image".equals(r.getType())).collect(Collectors.toList());
                List<QuestionResourceEntity> answerImages = resources.stream().filter(r -> "answer_image".equals(r.getType())).collect(Collectors.toList());
                List<QuestionResourceEntity> explanationImages = resources.stream().filter(r -> "explanation_image".equals(r.getType())).collect(Collectors.toList());
                Map<String, List<QuestionResourceEntity>> optionImagesMap = resources.stream()
                        .filter(r -> "option_image".equals(r.getType()) && r.getLabel() != null)
                        .collect(Collectors.groupingBy(r -> r.getLabel().toUpperCase()));

                int optionCount = options.size();
                for (String label : optionImagesMap.keySet()) {
                    if (label.matches("[A-Z]")) optionCount = Math.max(optionCount, label.charAt(0) - 'A' + 1);
                }
                String keys = AnswerKeys.resolve(q.getQuestionType(), HtmlEscapeUtil.unescape(answer), options, optionCount);
                boolean canAnswer = !keys.isEmpty();

                questionsHtml.append("            <div class=\"question-item\" data-question-index=\"").append(i).append("\" data-answer=\"").append(keys).append("\" data-question-type=\"").append(questionTypeRaw).append("\">\n");
                questionsHtml.append("                <div class=\"question-header\">\n");
                questionsHtml.append("                    <h3>").append(i + 1).append(". ").append(questionText).append("</h3>\n");
                questionsHtml.append("                    <span class=\"question-type\">").append(questionTypeLabel).append("</span>\n");
                questionsHtml.append("                </div>\n");

                // 题目图片
                for (QuestionResourceEntity img : questionImages) {
                    String base64 = images.dataUri(img.getUrl());
                    if (base64 != null) {
                        questionsHtml.append("                <div class=\"question-image\"><img src=\"").append(base64).append("\" alt=\"题目图片\"></div>\n");
                    }
                }

                // 选项的身份来自顺序，内容仅用于展示。支持图片占位及完全没有文字的选项。
                if (optionCount > 0) {
                    questionsHtml.append("                <div class=\"options\">\n");
                    for (int index = 0; index < optionCount; index++) {
                        String optionLabel = String.valueOf((char) ('A' + index));
                        String text = index < options.size() ? Objects.toString(options.get(index), "") : "";
                        String body = AnswerKeys.optionBody(text, optionLabel);
                        List<QuestionResourceEntity> optionImages = optionImagesMap.get(optionLabel);
                        StringBuilder optionContent = new StringBuilder(HtmlEscapeUtil.escapeBasic(optionLabel))
                                .append(". ").append(HtmlEscapeUtil.escapeBasic(body));
                        if (optionImages != null) {
                            for (QuestionResourceEntity img : optionImages) {
                                String base64 = images.dataUri(img.getUrl());
                                if (base64 != null) {
                                    optionContent.append("<br><img class=\"option-image\" src=\"").append(base64).append("\" alt=\"选项").append(optionLabel).append("图片\">");
                                }
                            }
                        }
                        if (canAnswer && index < 26) {
                            questionsHtml.append("                    <div class=\"option\" data-option=\"")
                                    .append(optionLabel).append("\" onclick=\"selectOption(this)\">")
                                    .append(optionContent).append("</div>\n");
                        } else {
                            questionsHtml.append("                    <div class=\"option-disabled\">")
                                    .append(optionContent).append("</div>\n");
                        }
                    }
                    questionsHtml.append("                </div>\n");
                }

                // 多选题确认按钮
                if (canAnswer && isMultipleChoice) {
                    questionsHtml.append("                <button class=\"submit-btn\" style=\"display:none;\" onclick=\"submitMultipleChoice(this.closest('.question-item'))\">确认答案</button>\n");
                }

                // 缺少标准答案时不作自动判定。
                if (answer.isEmpty()) {
                    questionsHtml.append("                <p>暂无标准答案，请自行评估。</p>\n");
                }
                if (!answer.isEmpty() && !canAnswer && optionCount > 0) {
                    questionsHtml.append("                <p>参考答案无法匹配选项，请切换到背题模式自行核对。</p>\n");
                }
                if (!answer.isEmpty() || !answerImages.isEmpty()) {
                    questionsHtml.append("                <div class=\"answer\">\n");
                    questionsHtml.append("                    ✓ 答案：").append(answer).append("\n");
                    for (QuestionResourceEntity img : answerImages) {
                        String base64 = images.dataUri(img.getUrl());
                        if (base64 != null) {
                            questionsHtml.append("                    <br><img class=\"answer-image\" src=\"").append(base64).append("\" alt=\"答案图片\">\n");
                        }
                    }
                    questionsHtml.append("                </div>\n");
                }

                // 解析
                if ((explanation != null && !explanation.isEmpty()) || !explanationImages.isEmpty()) {
                    questionsHtml.append("                <div class=\"explanation\">\n");
                    questionsHtml.append("                    💡 解析：").append(Objects.toString(explanation, "")).append("\n");
                    for (QuestionResourceEntity img : explanationImages) {
                        String base64 = images.dataUri(img.getUrl());
                        if (base64 != null) {
                            questionsHtml.append("                    <br><img class=\"explanation-image\" src=\"").append(base64).append("\" alt=\"解析图片\">\n");
                        }
                    }
                    questionsHtml.append("                </div>\n");
                }

                questionsHtml.append("            </div>\n");
            }

            // 替换题目列表
            template = template.replace("{{questions}}", questionsHtml.toString());

            return template;
        } catch (Exception e) {
            log.error("读取模板文件失败: {}", e.getMessage(), e);
            images.markReadOnly();
            return generateSimpleHtml(rubric, questions);
        }
    }

    /**
     * 降级方案：生成简单HTML
     */
    private String generateSimpleHtml(RubricEntity rubric, List<QuestionEntity> questions) {
        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"UTF-8\"><title>").append(rubric.getTitle()).append("</title></head><body>");
        sb.append("<h1>").append(rubric.getTitle()).append("</h1>");
        sb.append("<p>交互试卷生成失败，以下为只读版本。</p>");
        sb.append("<p>共 ").append(questions.size()).append(" 道题目</p>");

        for (int i = 0; i < questions.size(); i++) {
            QuestionEntity q = questions.get(i);
            sb.append("<div class=\"question\"><h3>").append(i + 1).append(". ").append(q.getQuestionText()).append("</h3>");
            List<String> options = parseOptions(q.getOptionsJson());
            if (options != null && !options.isEmpty()) {
                sb.append("<ul>");
                for (String opt : options) {
                    sb.append("<li>").append(HtmlEscapeUtil.escapeBasic(Objects.toString(opt, ""))).append("</li>");
                }
                sb.append("</ul>");
            }
            if (q.getAnswer() != null && !q.getAnswer().isEmpty()) {
                sb.append("<p><strong>答案：</strong>").append(q.getAnswer()).append("</p>");
            }
            if (q.getExplanation() != null && !q.getExplanation().isEmpty()) {
                sb.append("<p><strong>解析：</strong>").append(q.getExplanation()).append("</p>");
            }
            sb.append("</div>");
        }
        sb.append("</body></html>");
        return sb.toString();
    }

    /** 兼容空值及无法解析的旧选项，避免单题导致整卷降级。 */
    private List<String> parseOptions(String optionsJson) {
        if (optionsJson == null || optionsJson.isEmpty()) {
            return List.of();
        }
        try {
            List<String> parsed = objectMapper.readValue(optionsJson, new com.fasterxml.jackson.core.type.TypeReference<>() { });
            return parsed == null ? List.of() : parsed;
        } catch (Exception e) {
            log.warn("导出时无法解析题目选项，异常类型={}", e.getClass().getSimpleName());
            return List.of();
        }
    }

    /**
     * 获取题型标签
     */
    private String getTypeLabel(String questionType) {
        for (RubricQuestionTypeEnum type : RubricQuestionTypeEnum.values()) {
            if (type.getCode().equals(questionType)) {
                return type.getValue();
            }
        }
        return Objects.toString(questionType, "未知");
    }
}
