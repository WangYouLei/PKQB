package pkqb.util;

/** 题目和 AI 解答的原文兼容入口。展示层按上下文处理 TeX 和旧 Unicode 公式。 */
public final class LatexMathCleaner {
    private LatexMathCleaner() {
    }

    /**
     * 统一换行，保留公式、定界符和货币符号，避免用正则改写数学结构。
     * @param text 模型返回的题干、选项、答案或计算步骤
     * @return 可交给展示层的原文，空值仍为空
     */
    public static String clean(String text) {
        return text == null ? null : text.replace("\r\n", "\n");
    }
}
