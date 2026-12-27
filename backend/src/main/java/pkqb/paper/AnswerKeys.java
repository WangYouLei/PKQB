package pkqb.paper;

import pkqb.enums.RubricQuestionTypeEnum;

import java.util.List;
import java.util.Objects;

/** 将题库答案规范为可判分的选项字母，供在线错题核对和 HTML 导出共用。 */
public final class AnswerKeys {
    /** 仅提供静态方法，禁止实例化。 */
    private AnswerKeys() {
    }

    /** 只去掉与序号一致的已有前缀，保留正文中的字母、标点和公式。 */
    public static String optionBody(String text, String label) {
        return text.strip().replaceFirst("(?i)^" + java.util.regex.Pattern.quote(label) + "[.．、:：)）]\\s*", "");
    }

    /**
     * 将参考答案映射为导出页面使用的固定选项标识，原文单独展示。
     * @param type 题型编码，见 RubricQuestionTypeEnum
     * @param answer 解码后的参考答案
     * @param options 文字选项
     * @param count 包括纯图片选项在内的选项总数
     * @return 可用于判题的字母组合，无法无歧义判题时返回空串
     */
    public static String resolve(String type, String answer, List<String> options, int count) {
        if (answer == null || answer.isBlank() || count < 1 || count > 26) return "";
        answer = answer.strip();
        String upper = answer.toUpperCase(java.util.Locale.ROOT);
        if (RubricQuestionTypeEnum.TRUE_FALSE.getCode().equals(type)) {
            return switch (upper) {
                case "√", "正确", "对", "是", "YES", "TRUE", "1", "A" -> "A";
                case "×", "错误", "错", "否", "NO", "FALSE", "0", "B" -> "B";
                default -> "";
            };
        }
        if (RubricQuestionTypeEnum.MULTIPLE_CHOICE.getCode().equals(type)) {
            String keys = upper.replaceAll("[,，、\\s]+", "");
            return keys.matches("[A-Z]+") && keys.chars().allMatch(c -> c - 'A' < count) ? keys : "";
        }
        if (!RubricQuestionTypeEnum.SINGLE_CHOICE.getCode().equals(type)) return "";
        if (upper.matches("[A-Z]")) return upper.charAt(0) - 'A' < count ? upper : "";
        String match = "";
        for (int i = 0; i < Math.min(26, options.size()); i++) {
            String label = String.valueOf((char) ('A' + i));
            String text = Objects.toString(options.get(i), "").strip();
            if (text.equals(answer) || optionBody(text, label).equals(answer)) {
                if (!match.isEmpty()) return "";
                match = label;
            }
        }
        return match;
    }
}
