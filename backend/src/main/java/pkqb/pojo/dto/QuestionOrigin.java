package pkqb.pojo.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/**
 * 导入题的校对依据，只保留定位信息与答案来源，不保留原件地址。
 * @param page PDF 起始页，从 1 开始，无法定位时为空
 * @param region 视觉模型标记或用户重新框选的题目区域，无法确定时为空
 * @param locator 服务端记录的解析页范围、文本片段或本地题序
 * @param originalAnswer 第一次从给定原文提取的候选答案，无答案时为空
 * @param suggestedAnswer 另行生成的 AI 解题建议，未经用户采纳不得作为判分依据
 * @param confirmed 用户是否确认本次发布的参考答案，不确认时仅供自行核对
 */
public record QuestionOrigin(@Min(1) @Max(100000) Integer page, @Valid Region region,
                             @Size(max = 160) String locator, @Size(max = 20000) String originalAnswer,
                             @Size(max = 20000) String suggestedAnswer, boolean confirmed) {

    /**
     * 相对于可见页面的千分位矩形，原点在左上方。
     * @param left 左边界，0 至 999
     * @param top 上边界，0 至 999
     * @param right 右边界，1 至 1000，必须大于左边界
     * @param bottom 下边界，1 至 1000，必须大于上边界
     */
    public record Region(@Min(0) @Max(999) int left, @Min(0) @Max(999) int top,
                         @Min(1) @Max(1000) int right, @Min(1) @Max(1000) int bottom) {

        /** 对外部模型返回的区域做边界校验，不对非法坐标猜测或修补。 */
        public boolean valid() {
            return left >= 0 && top >= 0 && right <= 1000 && bottom <= 1000 && left < right && top < bottom;
        }
    }

    /** 解析阶段只能提供原文候选，不能替使用者确认或携带额外模型建议。 */
    public static QuestionOrigin extracted(Integer page, Region region, String locator, String answer) {
        return new QuestionOrigin(page, page != null && region != null && region.valid() ? region : null,
                locator, answer, null, false);
    }
}
