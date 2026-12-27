package pkqb.pojo.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 文件实体类
 * 对应数据库file表，存储文件元数据信息
 */
@Data
@TableName("file")
public class FileEntity {

    /** 文件记录主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 上传用户主键。 */
    private Long userId;

    /** 导出试卷主键，知识库文件为空。 */
    private Long rubricId;

    /** 文件显示名。 */
    private String fileName;

    /** 兼容历史命名的对象存储键。 */
    private String minioKey;

    /** true 仅本人可见，false 班级共享。 */
    private Boolean isPrivate;

    /** 导出时的试卷题目版本。历史导出与知识库原件为空。 */
    private Long sourceVersion;

    /** 文件处理阶段，见 pkqb.enums.FileProcessingStatus。 */
    private Integer processingStatus;

    /** 创建时间，数据库本地时间，格式 yyyy-MM-dd HH:mm:ss。 */
    private LocalDateTime createTime;

    /** 修改时间，数据库本地时间，格式 yyyy-MM-dd HH:mm:ss。 */
    @TableField(fill = FieldFill.UPDATE)
    private LocalDateTime updateTime;
}
