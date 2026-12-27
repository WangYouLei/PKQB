package pkqb.pojo.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 仅更新创建者提交的试卷属性，未提交的属性沿用原值。 */
@Data
public class RubricUpdateRequest {
    /** 要修改的试卷主键。 */
    @NotNull(message = "试卷ID不能为空")
    private Long id;

    /** 试卷标题，传入时不允许空白或 HTML 标签。 */
    @Size(max = 200, message = "试卷标题长度不能超过200个字符")
    @Pattern(regexp = "(?s)(?=.*\\S)[^<>]+", message = "试卷标题不能为空或包含<>字符")
    private String title;

    /** 可选的班级名称，兼容原更新接口。 */
    @Size(max = 100, message = "班级名称长度不能超过100个字符")
    @Pattern(regexp = "(?s)(?=.*\\S)[^<>]+", message = "班级名称不能为空或包含<>字符")
    private String className;

    /** 班级编号。新客户端使用当前账号所属班级的稳定编号，旧客户端仍可只提交名称。 */
    @jakarta.validation.constraints.Positive(message = "班级编号无效")
    private Integer classId;

    /** true 仅创建者可见，false 同班可见。 */
    private Boolean isPrivate;
}
