package pkqb.practice;

import pkqb.enums.RubricQuestionTypeEnum;
import pkqb.paper.AnswerKeys;
import pkqb.pojo.entity.QuestionResourceEntity;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 练习、复习、题库共用的确定性判分规则。原始作答不参与展示转义或表达式求值。 */
public final class Grading {
    /** 可持久化的判分结果。提示、先看答案和自评均独立记录。 */
    public enum Verdict {
        /** 规则足以确定正确。 */
        CORRECT,
        /** 规则足以确定错误。 */
        INCORRECT,
        /** 缺答案、主观题或格式存疑，需自行核对。 */
        PENDING
    }

    /**
     * 判定结果与依据。逐空反馈只在交卷后返回。
     * @param verdict 自动判定结果，见 Verdict
     * @param reason 便于学生理解的判分原因
     * @param details 按空位顺序给出的反馈
     */
    public record Grade(Verdict verdict, String reason, List<String> details) {
        /** 给出可解释的待核对原因，不作为错误写入错题本。 */
        public static Grade pending(String why) {
            return new Grade(Verdict.PENDING, why, List.of());
        }
    }

    /** 仅解析短十进制数及普通分数。拒绝指数、脚本、无穷值与复杂公式。 */
    private static final String NUMBER = "[+-]?(?:[0-9]{1,48}(?:\\.[0-9]{1,32})?|\\.[0-9]{1,32})";
    /** 可识别的单位区分大小写，避免将 m 与 M 自动等同。 */
    private static final Pattern VALUE = Pattern.compile("^(" + NUMBER + ")(?:\\s*/\\s*(" + NUMBER
            + "))?\\s*(%|％|mm|cm|km|m|毫米|厘米|千米|米|mg|kg|g|毫克|千克|克|秒|分钟|小时|s|min|h|元|角|分|°|度)?$");

    /** 工具类不可实例化。 */
    private Grading() { }

    /**
     * 按题目类型进行判定，内容与参考答案均应为展示用原文。
     * @param type 见 RubricQuestionTypeEnum
     * @param expected 参考答案，填空题以中文分号分空，以双竖线分隔可接受答案
     * @param options 文字选项，顺序与原卷一致
     * @param images 含纯图片选项的位置
     * @param input 学生作答
     * @return 自动判定或待核对结果
     */
    public static Grade evaluate(String type, String expected, List<String> options,
                                 List<QuestionResourceEntity> images, String input) {
        if (input == null || input.isBlank()) return Grade.pending("未作答，未计入正确率");
        if (expected == null || expected.isBlank()) return Grade.pending("暂无可用参考答案");
        if (is(type, RubricQuestionTypeEnum.SHORT_ANSWER)) return Grade.pending("请按参考答案和评分要点自评");
        if (is(type, RubricQuestionTypeEnum.CALCULATION)) {
            return compareNumber(expected.strip(), input.strip());
        }
        if (is(type, RubricQuestionTypeEnum.FILL_IN_THE_BLANKS)) return blanks(expected, input);
        if (!is(type, RubricQuestionTypeEnum.SINGLE_CHOICE) && !is(type, RubricQuestionTypeEnum.MULTIPLE_CHOICE)
                && !is(type, RubricQuestionTypeEnum.TRUE_FALSE)) return Grade.pending("该题型需自行核对");
        boolean bool = is(type, RubricQuestionTypeEnum.TRUE_FALSE);
        if (bool) options = List.of("正确", "错误");
        int count = options.size();
        boolean[] illustrated = new boolean[26];
        if (!bool) {
            for (var item : images) {
                String label = Objects.toString(item.getLabel(), "").strip().toUpperCase(Locale.ROOT);
                if ("option_image".equals(item.getType()) && label.matches("[A-Z]")
                        && item.getUrl() != null && !item.getUrl().isBlank()) {
                    int index = label.charAt(0) - 'A';
                    count = Math.max(count, index + 1);
                    illustrated[index] = true;
                }
            }
            if (count < 2 || count > 26) return Grade.pending("选项数量异常，请核对原卷");
            for (int index = 0; index < count; index++) {
                String label = String.valueOf((char) ('A' + index));
                String text = index < options.size() ? Objects.toString(options.get(index), "") : "";
                if (!illustrated[index] && AnswerKeys.optionBody(text, label).isBlank()) {
                    return Grade.pending(label + " 选项缺少文字或图片，请核对原卷");
                }
            }
        }
        String keys = AnswerKeys.resolve(type, expected, options, count);
        if (keys.isEmpty()) return Grade.pending("参考答案无法唯一匹配，请自行核对");
        String answer = input.toUpperCase(Locale.ROOT).replaceAll("[,，、\\s]+", "");
        if (!answer.matches("[A-Z]+") || answer.chars().max().orElse(0) - 'A' >= count
                || !is(type, RubricQuestionTypeEnum.MULTIPLE_CHOICE) && answer.length() != 1) {
            return Grade.pending("选项无效，请重新核对");
        }
        boolean same = java.util.Arrays.equals(keys.chars().distinct().sorted().toArray(),
                answer.chars().distinct().sorted().toArray());
        return decided(same, same ? "选项与参考答案一致" : "选项与参考答案不一致");
    }

    /** 对比持久化题型编码。 */
    private static boolean is(String type, RubricQuestionTypeEnum value) {
        return value.getCode().equals(type);
    }

    /** 构造确定的规则判断。 */
    private static Grade decided(boolean correct, String why) {
        return new Grade(correct ? Verdict.CORRECT : Verdict.INCORRECT, why, List.of());
    }

    /** 按空位依次判断。文本不匹配时，只有明确列举了候选答案的空位才判错。 */
    private static Grade blanks(String expected, String submitted) {
        String[] keys = expected.split("[;；]", -1);
        String[] answers = submitted.split("[;；]", -1);
        if (keys.length != answers.length || keys.length > 40) return Grade.pending("请核对填空数量，用分号分隔各空");
        var details = new ArrayList<String>();
        Verdict result = Verdict.CORRECT;
        for (int i = 0; i < keys.length; i++) {
            String answer = answers[i].strip();
            String[] accepted = keys[i].split("\\|\\|", -1);
            if (accepted.length > 20 || answer.isEmpty() || java.util.Arrays.stream(accepted).anyMatch(String::isBlank)) {
                return Grade.pending("存在空缺或答案格式不明确");
            }
            boolean matched = false;
            boolean unresolved = false;
            for (String value : accepted) {
                String target = value.strip();
                // 数值和显式误差必须先按量纲与分母校验。两边同为 1/0 或含歧义的“分”也不能按文本判对。
                boolean quantity = target.contains("±") || VALUE.matcher(target).matches();
                if (!quantity && target.equals(answer)) {
                    matched = true;
                    break;
                }
                Grade numeric = compareNumber(target, answer);
                if (numeric.verdict() == Verdict.CORRECT) {
                    matched = true;
                    break;
                }
                if (numeric.verdict() == Verdict.PENDING && (accepted.length == 1 || quantity)) {
                    unresolved = true;
                }
            }
            if (!matched && unresolved) result = Verdict.PENDING;
            if (!matched && !unresolved && result != Verdict.PENDING) result = Verdict.INCORRECT;
            details.add("第 " + (i + 1) + " 空" + (matched ? "正确" : unresolved ? "待核对" : "不正确"));
        }
        return new Grade(result, switch (result) {
            case CORRECT -> "各空均符合参考答案";
            case INCORRECT -> "请核对标出的空位";
            case PENDING -> "有答案无法自动判断，请对照自评";
        }, List.copyOf(details));
    }

    /**
     * 统一到同一量纲下的有理数，交叉相乘避免循环小数截断和浮点误差。
     * @param numerator 换算后分子
     * @param denominator 换算后正分母
     * @param dimension 量纲，相同量纲才可比较
     */
    private record Quantity(BigDecimal numerator, BigDecimal denominator, String dimension) { }

    /** 仅允许明确的单位换算；负分母移至分子，零分母不参与自动判分。 */
    private static Quantity parse(String raw) {
        if (raw.length() > 160) return null;
        Matcher match = VALUE.matcher(raw.strip());
        if (!match.matches()) return null;
        BigDecimal n = new BigDecimal(match.group(1));
        BigDecimal d = match.group(2) == null ? BigDecimal.ONE : new BigDecimal(match.group(2));
        if (d.signum() == 0) return null;
        if (d.signum() < 0) { n = n.negate(); d = d.negate(); }
        String unit = Objects.toString(match.group(3), "");
        return switch (unit) {
            case "%" , "％" -> new Quantity(n, d.movePointRight(2), "标量");
            case "m", "米" -> new Quantity(n, d, "长度");
            case "km", "千米" -> new Quantity(n.movePointRight(3), d, "长度");
            case "cm", "厘米" -> new Quantity(n, d.movePointRight(2), "长度");
            case "mm", "毫米" -> new Quantity(n, d.movePointRight(3), "长度");
            case "kg", "千克" -> new Quantity(n.movePointRight(3), d, "质量");
            case "g", "克" -> new Quantity(n, d, "质量");
            case "mg", "毫克" -> new Quantity(n, d.movePointRight(3), "质量");
            case "s", "秒" -> new Quantity(n, d, "时长");
            case "min", "分钟" -> new Quantity(n.multiply(BigDecimal.valueOf(60)), d, "时长");
            case "h", "小时" -> new Quantity(n.multiply(BigDecimal.valueOf(3600)), d, "时长");
            case "元" -> new Quantity(n, d, "人民币");
            case "角" -> new Quantity(n, d.movePointRight(1), "人民币");
            case "分" -> null;
            case "°", "度" -> new Quantity(n, d, "角度");
            default -> new Quantity(n, d, "标量");
        };
    }

    /** 参考答案可写为“数值±绝对误差”，未声明误差时要求数学等价。 */
    private static Grade compareNumber(String expected, String submitted) {
        String[] limits = expected.split("±", -1);
        Quantity reference = parse(limits[0]);
        Quantity actual = parse(submitted);
        if (limits.length > 2 || actual == null || reference == null) {
            return Grade.pending("含过程、公式或不确定的单位，请对照参考步骤自评");
        }
        if (!reference.dimension().equals(actual.dimension())) return Grade.pending("单位不一致或缺失，请核对量纲");
        BigDecimal diff = reference.numerator().multiply(actual.denominator())
                .subtract(actual.numerator().multiply(reference.denominator())).abs();
        if (limits.length == 1) return decided(diff.signum() == 0, diff.signum() == 0 ? "数值等价" : "数值与参考结果不符");
        Quantity tolerance = parse(limits[1]);
        if (tolerance == null || !tolerance.dimension().equals(reference.dimension())
                || tolerance.numerator().signum() < 0) return Grade.pending("误差范围或单位无效，请核对");
        boolean within = diff.multiply(tolerance.denominator()).compareTo(tolerance.numerator()
                .multiply(actual.denominator()).multiply(reference.denominator())) <= 0;
        return decided(within, within ? "结果在允许误差内" : "结果超出允许误差");
    }
}
