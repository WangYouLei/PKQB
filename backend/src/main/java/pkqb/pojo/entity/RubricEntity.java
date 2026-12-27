package pkqb.pojo.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 试卷实体类
 * 对应数据库rubric表，存储试卷基本信息
 */
@Data
@TableName("rubric")
public class RubricEntity {

    /** 试卷主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 试卷标题。 */
    private String title;

    /** 兼容旧接口的班级名称。 */
    private String className;

    /** 稳定的班级主键，历史数据无法唯一匹配时为空。 */
    private Integer classId;

    /** 题目版本号，从 0 开始，每次追加或编辑后递增。 */
    private Long questionVersion;

    /** 创建者用户主键。 */
    private Long createId;

    /** 创建者学号。 */
    private String createStudentNo;

    /** true 仅本人可见，false 同班可见。 */
    private Boolean isPrivate;

    /** 有效题目数量。 */
    private Integer questionCount;

    /** 创建时间，数据库本地时间，格式 yyyy-MM-dd HH:mm:ss。 */
    private LocalDateTime createTime;

    /** 最后修改时间，数据库本地时间，格式 yyyy-MM-dd HH:mm:ss。 */
    private LocalDateTime updateTime;

    /** 删除标记，0 有效，1 已删除。 */
    private Integer deleted;

    /** 创建者显示名称。 */
    @TableField(exist = false)
    private String creatorName;
}
