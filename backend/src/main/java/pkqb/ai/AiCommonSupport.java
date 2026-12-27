package pkqb.ai;

import pkqb.pojo.dto.AiRubric;
import pkqb.util.LatexMathCleaner;

import java.util.List;

/** 解析、解题共用的无状态校验和数学公式清理工具。 */
public final class AiCommonSupport {

    /** 仅提供静态方法，禁止实例化。 */
    private AiCommonSupport() {
    }

    /** 识别凭据或模型配置错误，避免同一配置重复请求。 */
    public static boolean isApiKeyOrModelError(Throwable e) {
        if (e == null) return false;
        String message = e.getMessage();
        if (message == null) {
            message = e.getClass().getSimpleName();
        }
        String lowerMessage = message.toLowerCase();
        return lowerMessage.contains("invalid api")
                || lowerMessage.contains("invalid api-key")
                || lowerMessage.contains("invalid apikey")
                || lowerMessage.contains("invalid key")
                || lowerMessage.contains("api key") && lowerMessage.contains("invalid")
                || lowerMessage.contains("authentication")
                || lowerMessage.contains("unauthorized")
                || lowerMessage.contains("401")
                || lowerMessage.contains("403")
                || lowerMessage.contains("model") && lowerMessage.contains("not found")
                || lowerMessage.contains("model") && lowerMessage.contains("does not exist")
                || lowerMessage.contains("quota")
                || lowerMessage.contains("rate limit");
    }

    /**
     * 原地统一题干、答案、选项和计算步骤的换行符，保留 LaTeX 结构供展示层渲染。
     */
    public static void sanitizeRubricMath(List<AiRubric> rubrics) {
        if (rubrics == null) {
            return;
        }
        for (AiRubric rubric : rubrics) {
            if (rubric == null) continue;
            rubric.setQuestion(LatexMathCleaner.clean(rubric.getQuestion()));
            rubric.setAnswer(LatexMathCleaner.clean(rubric.getAnswer()));
            rubric.setExplanation(LatexMathCleaner.clean(rubric.getExplanation()));
            if (rubric.getOptions() != null) {
                for (int i = 0; i < rubric.getOptions().length; i++) {
                    rubric.getOptions()[i] = LatexMathCleaner.clean(rubric.getOptions()[i]);
                }
            }
            if (rubric.getCalculationSteps() != null) {
                rubric.setCalculationSteps(rubric.getCalculationSteps().stream()
                        .map(LatexMathCleaner::clean)
                        .collect(java.util.stream.Collectors.toList()));
            }
        }
    }
}
