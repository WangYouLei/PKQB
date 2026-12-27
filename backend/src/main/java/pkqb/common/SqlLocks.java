package pkqb.common;

/** 练习写入时的共享读锁，保护授权信息，同时允许同卷学生并发提交。 */
public final class SqlLocks {
    /**
     * 业务库 MySQL 8 执行共享锁。H2 无此语法，会忽略 MySQL 的可执行注释。
     * 真实的权限变更互斥由独立 MySQL 回归验证，不能依赖 H2 模拟。
     */
    public static final String FOR_SHARE = " /*! FOR SHARE */";

    /** 仅提供固定 SQL 后缀。 */
    private SqlLocks() { }
}
