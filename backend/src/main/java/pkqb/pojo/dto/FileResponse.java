package pkqb.pojo.dto;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 文件响应 DTO
 * 用于返回文件信息的响应数据
 */
@Data
public class FileResponse {

    /** 文件记录主键。 */
    private Long id;
    /** 关联试卷主键，仅生成的 HTML 试卷有值。 */
    private Long rubricId;
    /** 生成 HTML 时的试卷版本。独立原件和旧版导出件为空。 */
    private Long sourceVersion;
    /** 原卷未共享或未绑定班级时为 true，此时不可单独将在线副本设为公开。 */
    private boolean sharingRestricted;
    /** 下载时的媒体类型，由文件所属业务及原始扩展名确定。 */
    private String contentType;
    /** 上传用户主键。 */
    private Long userId;
    /** 文件显示名，包含原扩展名。 */
    private String fileName;
    /** true 仅本人可见，false 同班可见。 */
    private Boolean isPrivate;
    /** 上传者昵称。 */
    private String creatorName;
    /** 创建时间，数据库本地时间，格式 yyyy-MM-dd HH:mm:ss。 */
    private LocalDateTime createTime;
    /** 修改时间，数据库本地时间，格式 yyyy-MM-dd HH:mm:ss。 */
    private LocalDateTime updateTime;
}
