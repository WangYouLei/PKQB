package pkqb.pojo.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import lombok.ToString;
import pkqb.enums.ModelChannel;

import java.time.LocalDateTime;

/**
 * 用户实体类
 * 对应数据库user表，存储用户基本信息
 */
@Data
@TableName("user")
public class UserEntity {

    /** 账号主键，学生端与管理端共用。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 用户名，作为显示昵称和管理端登录名。 */
    private String username;

    /** 密码校验值，仅用于认证，禁止出现在响应和日志中。 */
    @JsonIgnore
    @ToString.Exclude
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String passwordHash;

    /** 登录版本只通过改密语句递增，普通资料保存不能回写旧版本。 */
    @JsonIgnore
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Long authVersion;

    /** 学生端登录学号或管理员编号。 */
    private String studentNo;

    /** 所属班级主键，未入班时为空。 */
    private Integer classId;

    /** 兼容旧版个人密钥密文，禁止序列化和打印。 */
    @JsonIgnore
    @ToString.Exclude
    private String apiKey;

    /**
     * 用户 API Key 对应的模型渠道
     * dashscope=阿里云百炼，openai=OpenAI兼容接口，zhipu=智谱GLM 等
     * 默认为 dashscope
     */
    private String modelChannel;

    /** 个人头像的对象键或历史地址。 */
    private String avatarUrl;

    /** 角色：0普通用户 1管理员 */
    private Integer role;

    /** 逻辑删除：0未删除 1已删除 */
    @TableLogic
    private Integer deleted;

    /** 创建时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss。 */
    private LocalDateTime createTime;

    /** 最近修改时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss。 */
    private LocalDateTime updateTime;

    /**
     * 获取模型渠道枚举
     */
    public ModelChannel getModelChannelEnum() {
        return ModelChannel.fromCode(this.modelChannel);
    }

    /**
     * 设置模型渠道（自动转换为代码）
     */
    public void setModelChannelEnum(ModelChannel channel) {
        this.modelChannel = channel.getCode();
    }
}
