package pkqb.pojo.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 添加错题请求
 */
@Data
public class WrongQuestionRequest {

    /** 原题目ID */
    @NotNull(message = "题目ID不能为空")
    private Long questionId;

    /** 所属试卷ID */
    @NotNull(message = "试卷ID不能为空")
    private Long rubricId;

    /** 用户错误答案 */
    @Size(max = 2000, message = "用户答案长度不能超过2000个字符")
    private String userAnswer;

    /** 打开试卷时的题目版本，旧客户端可不传。 */
    @jakarta.validation.constraints.PositiveOrZero(message = "试卷版本无效")
    private Long version;

    /** 同一作答的唯一标识，网络重试必须复用。旧客户端可不传。 */
    @jakarta.validation.constraints.Pattern(regexp = "[A-Za-z0-9_-]{1,64}", message = "作答标识无效")
    private String attemptId;
}
