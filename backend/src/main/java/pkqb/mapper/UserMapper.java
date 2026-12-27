package pkqb.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import pkqb.pojo.entity.UserEntity;

/**
 * 用户 Mapper 接口
 */
@Mapper
public interface UserMapper extends BaseMapper<UserEntity> {
    /**
     * 当前登录身份，仅查询鉴权和审计所需列。
     * @param username 最新用户名
     * @param role 账号角色，编码见 {@link pkqb.enums.UserRole}
     * @param authVersion 密码变更后递增的凭证版本
     */
    record LoginIdentity(String username, Integer role, Long authVersion) { }

    /** 按主键读取当前有效账号，已删除账号返回空。 */
    @Select("SELECT username, role, auth_version FROM `user` WHERE id=#{userId} AND deleted=0")
    LoginIdentity activeIdentity(Long userId);

    /**
     * 锁定本次答题者的身份与班级。仅查询授权必需字段，同一账号跨练习写入同一道错题时按顺序处理。
     * @param userId 当前学生主键
     * @return 有效账号的主键和班级，账号已删除时为空
     */
    @Select("SELECT id, class_id FROM `user` WHERE id=#{userId} AND deleted=0 FOR UPDATE")
    UserEntity lockLearner(@Param("userId") long userId);

    /**
     * 一条语句同时改密并废止全部旧登录凭证，拒绝覆盖并发完成的改密。
     * @param userId 目标账号主键
     * @param version 验证密码或重置前读取的凭证版本
     * @param hash 已生成的密码校验值
     * @return 受影响行数，零表示版本已变化或账号已删除
     */
    @Update("UPDATE `user` SET password_hash=#{hash}, auth_version=auth_version+1, update_time=CURRENT_TIMESTAMP "
            + "WHERE id=#{userId} AND deleted=0 AND auth_version=#{version}")
    int changePassword(@Param("userId") Long userId, @Param("version") Long version, @Param("hash") String hash);

    /** 获取有效用户的模型配置版本，用于校验远程验证期间发生的配置变更。 */
    @Select("SELECT model_config_version FROM `user` WHERE id=#{userId} AND deleted=0")
    Long modelVersion(Long userId);

    /** 在配置写入事务中递增版本，普通资料编辑不维护此列。 */
    @Update("UPDATE `user` SET model_config_version=model_config_version+1 WHERE id=#{userId} AND deleted=0")
    int advanceModelVersion(Long userId);

    /** 管理员变更班级或注销账号时同步收回原教学授权，防止转回后恢复旧权限。 */
    @org.apache.ibatis.annotations.Delete("DELETE FROM class_teacher WHERE user_id=#{id}")
    int revokeTeaching(Long id);

    /** 已通过人工分班或注销的账号不再占用待审批列表。 */
    @Update("UPDATE class_application SET state='CANCELLED', decided_at=CURRENT_TIMESTAMP "
            + "WHERE user_id=#{id} AND state='PENDING'")
    int closeApplications(Long id);
}
