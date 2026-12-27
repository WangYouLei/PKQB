package pkqb.pojo.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("notification")
public class NotificationEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;
    /** 关联任务号，旧通知和导出通知没有关联任务。 */
    private String taskId;

    private String type;

    private String title;

    private String message;

    private Boolean isRead;

    private LocalDateTime createTime;
}
