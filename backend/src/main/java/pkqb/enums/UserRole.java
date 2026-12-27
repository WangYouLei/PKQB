package pkqb.enums;

/** 账号角色，数据库和前端沿用整数编码。 */
public enum UserRole {
    /** 普通用户，可使用学生端。 */
    USER(0),
    /** 管理员，可访问管理端。 */
    ADMIN(1);

    /** 角色的持久化编码。 */
    private final int code;

    /** 绑定既有业务编码。 */
    UserRole(int code) {
        this.code = code;
    }

    /** 返回写入用户表的整数。 */
    public int code() {
        return code;
    }

    /** 对空值和未定义编码一律拒绝授权。 */
    public boolean matches(Integer value) {
        return value != null && value == code;
    }

    /** 校验管理端提交的编码，防止写入无法识别的角色。 */
    public static int requireValid(Integer value) {
        for (UserRole role : values()) {
            if (role.matches(value)) return role.code();
        }
        throw new IllegalArgumentException("角色必须为普通用户或管理员");
    }
}
