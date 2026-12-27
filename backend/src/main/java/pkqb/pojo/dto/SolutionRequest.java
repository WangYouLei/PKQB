package pkqb.pojo.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 整题解答请求，使用原始题干和有序选项，避免把长题目写入 URL。
 * @param questionText 数学公式或文本题干
 * @param questionType 题型编码，见 pkqb.enums.RubricQuestionTypeEnum
 * @param useKnowledge 是否检索当前账号有权查看的资料，未提供时延续旧接口行为
 * @param verify 是否另行请求一次独立复核，未提供或为 false 时只做规则检查
 * @param options 按 A 至 Z 原序排列的选项，纯图片选项可以保留空串
 */
public record SolutionRequest(
        @NotBlank(message = "题目内容不能为空") @Size(max = 60000, message = "题目过长") String questionText,
        @NotBlank(message = "题目类型不能为空") String questionType,
        @Size(max = 26, message = "选项数量不能超过26项") List<@Size(max = 10000) String> options, Boolean useKnowledge, Boolean verify) {
    /** 兼容只传题干、题型与选项的调用者。 */
    public SolutionRequest(String questionText, String questionType, List<String> options) {
        this(questionText, questionType, options, null, false);
    }
}
