package pkqb.common;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

/** 学习业务统一使用北京时间。容器或浏览器使用其他时区时，复习、作业和复测仍在同一日切换。 */
public final class StudyTime {
    /** 统一的学习业务时区，不修改 JVM 或系统的默认时区。 */
    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /** 禁止构造工具类。 */
    private StudyTime() { }

    /** 返回北京时区当前自然日，用于复习排期和作业截止日判断。 */
    public static LocalDate today() {
        return LocalDate.now(ZONE);
    }

    /** 返回不带时区的北京时间，供数据库 DATETIME 列存储。 */
    public static LocalDateTime now() {
        return LocalDateTime.now(ZONE);
    }
}
