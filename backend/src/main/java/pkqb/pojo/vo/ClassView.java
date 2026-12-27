package pkqb.pojo.vo;

import pkqb.pojo.entity.ClassEntity;

import java.time.LocalDateTime;

/**
 * 班级名册视图，显式维持对外字段，避免持久层新增列改变接口。
 * @param id 记录主键
 * @param className 班级名称
 * @param createTime 创建时间，Asia/Shanghai 本地 ISO 日期时间
 */
public record ClassView(
        Integer id,
        String className,
        LocalDateTime createTime) {
    /** 从已完成权限检查的班级名册记录构建响应，保留空值和旧编码。 */
    public static ClassView from(ClassEntity row) {
        if (row == null) return null;
        return new ClassView(
                row.getId(),
                row.getClassName(),
                row.getCreateTime());
    }
}
