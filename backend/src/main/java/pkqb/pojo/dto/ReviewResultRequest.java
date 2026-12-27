package pkqb.pojo.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;
import java.time.LocalDate;

/**
 * 复习结果提交请求
 */
@Data
public class ReviewResultRequest {

    /** 错题记录ID */
    @NotNull(message = "错题ID不能为空")
    private Long wrongQuestionId;

    /** 复习结果：true=答对，false=答错 */
    @NotNull(message = "复习结果不能为空")
    private Boolean correct;

    /** 新客户端提交复习原文，由服务端再次判分，旧客户端省略时仍视为自评。 */
    @jakarta.validation.constraints.Size(max = 2000)
    private String answer;

    /** 本次计划日期，服务器本地日期 yyyy-MM-dd，用于识别重复提交，兼容旧请求省略。 */
    private LocalDate nextReviewDate;
}
