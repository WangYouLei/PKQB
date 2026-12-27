package pkqb.pojo.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import pkqb.enums.TaskKind;
import pkqb.enums.TaskState;

import java.time.LocalDateTime;

/** 上传任务内部记录。原件位置、执行编号和结果草稿不随任务列表返回。 */
@Data
@TableName("processing_task")
public class ProcessingTaskEntity {
    /** 服务端生成的任务号，UUID 格式。 */
    @TableId(type = IdType.INPUT)
    private String taskId;
    /** 提交用户主键，仅本人可查。 */
    private Long userId;
    /** 业务类型，PAPER 解析试卷、KNOWLEDGE 录入知识库。 */
    private TaskKind kind;
    /** 提交请求标识，同一用户、业务类型内重试复用。 */
    private String requestId;
    /** 文件内容和提交参数摘要，防止相同请求号对应不同输入。 */
    private String requestDigest;
    /** 解析模型，1 文本、2 视觉，空值自动选择或不适用。 */
    private Integer modelType;
    /** 私有原件暂存对象键，确认清理后置空。 */
    private String sourceKey;
    /** 原始文件名，不用于构造本地路径。 */
    private String fileName;
    /** 原件的 MIME 类型。 */
    private String mediaType;
    /** 原件大小，单位字节。 */
    private Long fileSize;
    /** 状态，RECEIVING 接收、QUEUED 排队、RUNNING 执行、SUCCESS 完成、FAILED 失败。 */
    private TaskState status;
    /** 面向用户的进度说明或失败提示。 */
    private String message;
    /** 试卷解析草稿，JSON 题目数组，终态保留两小时。 */
    private String resultJson;
    /** 领取次数，同时作为防止旧执行者发布的执行编号。 */
    private Integer attempt;
    /** 是否已进入模型或索引调用，0 未开始、1 已开始，结果不明时不自动重放。 */
    private Boolean externalStarted;
    /** 本次领取租约的到期时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss。 */
    private LocalDateTime leaseUntil;
    /** 排队任务最早领取时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss。 */
    private LocalDateTime nextRunTime;
    /** 终态结果保留截止时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss。 */
    private LocalDateTime expireTime;
    /** 任务登记时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss。 */
    private LocalDateTime createTime;
    /** 进度或租约最后更新时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss。 */
    private LocalDateTime updateTime;
}
