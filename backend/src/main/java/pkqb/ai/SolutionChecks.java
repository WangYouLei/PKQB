package pkqb.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import pkqb.enums.RubricQuestionTypeEnum;
import pkqb.paper.AnswerKeys;
import pkqb.pojo.dto.SolutionRequest;
import pkqb.pojo.dto.SolutionResponse;
import pkqb.pojo.dto.SolutionResponse.Reference;
import pkqb.pojo.dto.SolutionResponse.Status;
import pkqb.practice.Grading;
import pkqb.util.LatexMathCleaner;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/** 只做确定性的一致性检查，无法解析的输出不会被转成参考答案。 */
final class SolutionChecks {
    /** 仅检查明确宣告的选项结论，避免把反例或过程中的字母误当最终答案。 */
    private static final Pattern KEY = Pattern.compile("(?:正确答案|最终答案|故选|应选)(?:为|是|[:：])?\\s*([A-Z](?:[,，、]?[A-Z])*)(?![A-Za-z])");
    /** 显式最终结果或最后一个等号的右侧可与结构化数值答案核对。 */
    private static final Pattern RESULT = Pattern.compile("(?:最终结果|最终答案|结果为|=|＝)[:：]?\\s*([^=＝，。；\\n]+)[。\\s]*$");

    /** 工具类无需实例化。 */
    private SolutionChecks() { }

    /** 提取模型返回的有界纯文本列表，按原有步骤顺序输出。 */
    private static List<String> strings(JsonNode items) {
        if (items.isTextual()) return items.asText().lines().map(String::strip).filter(s -> !s.isEmpty())
                .limit(64).map(LatexMathCleaner::clean).toList();
        if (!items.isArray()) return List.of();
        var lines = new ArrayList<String>();
        for (var item : items) {
            if (lines.size() >= 64) break;
            String text = item.asText("").strip();
            if (!text.isBlank()) lines.add(LatexMathCleaner.clean(text));
        }
        return List.copyOf(lines);
    }

    /** 解析结构化输出，并与模型引用、同版题目、原卷答案和计算步骤交叉核对。 */
    static SolutionResponse parse(ObjectMapper json, String text, SolutionRequest request, String expected,
                                  List<Reference> sources) {
        var issues = new ArrayList<String>();
        var citations = new LinkedHashSet<Reference>();
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        JsonNode root = null;
        if (start >= 0 && end > start) {
            try {
                root = json.reader().with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .readTree(text.substring(start, end + 1));
            } catch (java.io.IOException ignored) { /* 统一按无结构的建议降级。 */ }
        }
        if (root == null || !root.isObject()) {
            return new SolutionResponse("", text, List.of(), Status.UNVERIFIED,
                    List.of("模型未返回完整结构，只保留原始说明，请自行核对"), List.of(), "", List.of(), List.of(), null);
        }
        String answer = LatexMathCleaner.clean(root.path("answer").asText("").strip());
        String explanation = LatexMathCleaner.clean(root.path("explanation").asText("").strip());
        var steps = strings(root.path("steps"));
        Status status = Status.SUGGESTION;
        if (answer.isBlank() || explanation.isBlank()) {
            status = Status.UNVERIFIED;
            issues.add("答案或解析缺失，请重新核对");
        }
        var options = Objects.requireNonNullElse(request.options(), List.<String>of());
        String type = request.questionType();
        boolean choice = RubricQuestionTypeEnum.SINGLE_CHOICE.getCode().equals(type)
                || RubricQuestionTypeEnum.MULTIPLE_CHOICE.getCode().equals(type)
                || RubricQuestionTypeEnum.TRUE_FALSE.getCode().equals(type);
        if (choice) {
            String key = keys(type, answer, options);
            if (!answer.isBlank() && key.isEmpty()) {
                status = Status.CONFLICT;
                issues.add("建议答案无法唯一匹配题目的有效选项");
            }
            var matcher = KEY.matcher(explanation);
            while (matcher.find()) {
                if (!key.equals(keys(type, matcher.group(1), options))) {
                    status = Status.CONFLICT;
                    issues.add("解析中的选项结论与建议答案不一致");
                    break;
                }
            }
        }
        if (RubricQuestionTypeEnum.CALCULATION.getCode().equals(type)) {
            if (steps.isEmpty()) {
                issues.add("缺少计算步骤，不能核对推导");
                if (status != Status.CONFLICT) status = Status.UNVERIFIED;
            } else {
                String last = steps.get(steps.size() - 1);
                var matcher = RESULT.matcher(last);
                String conclusion = matcher.find() ? matcher.group(1).strip() : last.strip();
                if (different(request, answer, conclusion)) {
                    status = Status.CONFLICT;
                    issues.add("最后一步的数值与建议答案不一致");
                }
            }
        }
        if (expected != null && !expected.isBlank() && different(request, expected, answer)) {
            status = Status.CONFLICT;
            issues.add("与本轮试卷已确认的答案不同，请对照原卷");
        }
        var requested = root.path("citations");
        if (requested.isArray()) {
            boolean invalid = false;
            for (var item : requested) {
                if (!item.isIntegralNumber() || !item.canConvertToInt() || item.intValue() < 1 || item.intValue() > sources.size()) {
                    invalid = true;
                } else citations.add(sources.get(item.intValue() - 1));
            }
            if (invalid) {
                if (status != Status.CONFLICT) status = Status.UNVERIFIED;
                issues.add("模型引用了未提供的资料编号，相关引用已舍弃");
            }
        }
        return new SolutionResponse(answer, explanation, steps, status, List.copyOf(issues), List.copyOf(citations),
                root.path("diagnosis").asText("").strip(), strings(root.path("covered")), strings(root.path("missing")), null);
    }

    /** 字母排序、去重，判断题沿用已有编码。 */
    private static String keys(String type, String answer, List<String> options) {
        int count = RubricQuestionTypeEnum.TRUE_FALSE.getCode().equals(type) ? 2 : options.size();
        String raw = AnswerKeys.resolve(type, answer, options, count);
        return raw.chars().sorted().distinct().collect(StringBuilder::new, StringBuilder::appendCodePoint,
                StringBuilder::append).toString();
    }

    /** 只在已有题型规则明确判定冲突时标红。两种开放式表述的差别不当作错误。 */
    static boolean different(SolutionRequest q, String a, String b) {
        if (a == null || b == null || a.isBlank() || b.isBlank() || a.strip().equals(b.strip())) return false;
        List<String> options = q.options() == null ? List.of() : q.options();
        String left = keys(q.questionType(), a, options);
        String right = keys(q.questionType(), b, options);
        if (!left.isEmpty() && !right.isEmpty()) return !left.equals(right);
        return Grading.evaluate(q.questionType(), a, options, List.of(), b).verdict() == Grading.Verdict.INCORRECT;
    }

    /** 复制已允许的结构化文字字段，不信任模型返回的题型、网址、确认状态或知识点。 */
    static pkqb.common.Result<pkqb.pojo.dto.AiRubric> variant(ObjectMapper json, String raw, SolutionRequest q, String topic) {
        try {
            int start = raw.indexOf('{');
            int end = raw.lastIndexOf('}');
            if (start < 0 || end <= start) return pkqb.common.Result.error(422, "没有得到完整的新题");
            var root = json.readTree(raw.substring(start, end + 1));
            String text = root.path("question").asText("").strip();
            var options = strings(root.path("options"));
            String answer = root.path("answer").asText("").strip();
            String explanation = root.path("explanation").asText("").strip();
            if (text.isBlank() || text.length() > 6000 || text.equals(q.questionText().strip())
                    || answer.isBlank() || answer.length() > 2000 || explanation.isBlank() || explanation.length() > 8000
                    || options.size() > 26 || options.stream().anyMatch(option -> option.length() > 2000)) {
                return pkqb.common.Result.error(422, "新题内容重复或不完整，请重新生成");
            }
            String type = q.questionType();
            boolean choice = RubricQuestionTypeEnum.SINGLE_CHOICE.getCode().equals(type)
                    || RubricQuestionTypeEnum.MULTIPLE_CHOICE.getCode().equals(type);
            if (choice && (options.size() < 2 || options.stream().distinct().count() != options.size()
                    || keys(type, answer, options).isEmpty())
                    || RubricQuestionTypeEnum.TRUE_FALSE.getCode().equals(type) && keys(type, answer, options).isEmpty()) {
                return pkqb.common.Result.error(422, "新题答案与选项不匹配，请重新生成");
            }
            var result = new pkqb.pojo.dto.AiRubric();
            result.setQuestion(text);
            result.setQuestionType(type);
            result.setTopic(topic);
            result.setOptions(choice ? options.toArray(String[]::new) : new String[0]);
            result.setAnswer(answer);
            result.setExplanation(explanation);
            result.setCalculationSteps(strings(root.path("calculationSteps")));
            result.setResources(List.of());
            result.setOrigin(new pkqb.pojo.dto.QuestionOrigin(null, null, "AI 生成的同类题", "", answer, false));
            return pkqb.common.Result.success(result);
        } catch (java.io.IOException ex) {
            return pkqb.common.Result.error(422, "新题数据无法读取，请重新生成");
        }
    }

    /** 复核不覆盖首轮推导。结论有冲突时保留双方以便人工核对。 */
    static SolutionResponse combine(SolutionRequest q, SolutionResponse answer, SolutionResponse check) {
        var notes = new ArrayList<>(answer.checks());
        Status state = answer.status();
        if (check.status() == Status.CONFLICT || different(q, answer.answer(), check.answer())) {
            notes.add("独立复核发现结论不一致，请核对原题和依据");
            state = Status.CONFLICT;
        } else if (check.status() == Status.UNVERIFIED) {
            notes.add("独立复核没有得到完整结论");
            if (state != Status.CONFLICT) state = Status.UNVERIFIED;
        }
        return new SolutionResponse(answer.answer(), answer.explanation(), answer.steps(), state, List.copyOf(notes),
                answer.references(), answer.diagnosis(), answer.covered(), answer.missing(),
                new SolutionResponse.Verification(check.answer(), check.explanation(), check.status()));
    }
}
