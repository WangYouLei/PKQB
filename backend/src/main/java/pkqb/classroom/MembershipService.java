package pkqb.classroom;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pkqb.config.GlobalExceptionHandler.ConflictException;
import pkqb.config.GlobalExceptionHandler.PermissionDeniedException;
import pkqb.config.GlobalExceptionHandler.ResourceNotFoundException;
import pkqb.enums.UserRole;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** 入班审批与班内教师委派。单个账号仅有一个当前班级，不改变旧角色编码。 */
@Service
@RequiredArgsConstructor
public class MembershipService {
    /** 使用与用户 Mapper 相同的事务和数据源。 */
    private final JdbcTemplate jdbc;

    /** 申请流转状态，数据库使用枚举名称。 */
    public enum State {
        /** 已申请，等待核实学号。 */
        PENDING,
        /** 已由管理员批准。 */
        APPROVED,
        /** 已由管理员拒绝。 */
        REJECTED,
        /** 申请人撤销或因重新分班而取消。 */
        CANCELLED
    }

    /**
     * 班级身份，未分班时班级字段为空。
     * @param classId 当前有效班级主键
     * @param className 当前班级名称
     * @param teacher 是否具备当前班级的教学权限
     * @param latest 最近一次申请，未申请过时为空
     */
    public record Membership(Integer classId, String className, boolean teacher, Application latest) { }

    /**
     * 审核单，只有本人或管理员可看。
     * @param id 申请编号
     * @param userId 申请账号主键
     * @param username 申请人昵称
     * @param studentNo 申请人学号或个人编号
     * @param classId 申请班级主键
     * @param className 申请班级名称
     * @param state 审核进度，见 State
     * @param createdAt 申请时间，Asia/Shanghai 本地 ISO 格式
     */
    public record Application(String id, long userId, String username, String studentNo, int classId,
                              String className, State state, LocalDateTime createdAt) { }

    /** @param className 希望加入的班级全名 */
    public record Apply(@NotBlank @Size(max = 100) String className) { }

    /** @param approve true 表示批准，false 表示拒绝 */
    public record Decision(@NotNull Boolean approve) { }

    /**
     * 教师授权变更。
     * @param userId 被授权的班级成员
     * @param classId 操作时看到的班级编号，防止转班后误授权
     * @param enabled true 授权，false 收回
     */
    public record Teaching(@Positive long userId, @Positive int classId, boolean enabled) { }

    /**
     * 班级内教师名册。
     * @param userId 教师账号主键
     * @param username 教师姓名
     * @param classId 班级编号
     * @param className 班级名称
     */
    public record Teacher(long userId, String username, int classId, String className) { }

    /** 仅返回申请时必需的展示字段，不向前端暴露账号实体。 */
    private static final String APPLICATION = "SELECT a.id,a.user_id,u.username,u.student_no,a.class_id,c.class_name,"
            + "a.state,a.created_at FROM class_application a JOIN `user` u ON u.id=a.user_id AND u.deleted=0 "
            + "LEFT JOIN class c ON c.id=a.class_id ";

    /** 同一审批单在管理端和个人端共享一致的字段映射。 */
    private List<Application> list(String condition, Object... args) {
        return jdbc.query(APPLICATION + condition, (r, i) -> new Application(r.getString(1), r.getLong(2),
                r.getString(3), r.getString(4), r.getInt(5), r.getString(6), State.valueOf(r.getString(7)),
                r.getTimestamp(8).toLocalDateTime()), args);
    }

    /** 展示最近一次申请和当前有效的班级身份。 */
    public Membership mine(long userId) {
        var latest = list("WHERE a.user_id=? ORDER BY CASE WHEN a.state='PENDING' THEN 0 ELSE 1 END, a.created_at DESC, a.id DESC LIMIT 1", userId);
        return jdbc.query("SELECT c.id,c.class_name,t.user_id FROM `user` u LEFT JOIN class c ON u.class_id=c.id "
                        + "LEFT JOIN class_teacher t ON t.class_id=c.id AND t.user_id=u.id WHERE u.id=? AND u.deleted=0",
                (r, i) -> new Membership(r.getObject(1, Integer.class), r.getString(2), r.getObject(3) != null,
                        latest.isEmpty() ? null : latest.get(0)), userId).stream().findFirst()
                .orElseThrow(() -> new PermissionDeniedException("账号不可用"));
    }

    /** 教师权限以当前班级和现存授权为准，不能依赖浏览器上传的班级编号。 */
    public int requireTeacher(long userId) {
        return jdbc.query("SELECT c.id FROM class_teacher t JOIN `user` u ON t.user_id=u.id AND u.class_id=t.class_id "
                        + "JOIN class c ON u.class_id=c.id WHERE u.id=? AND u.deleted=0",
                (r, i) -> r.getInt(1), userId).stream().findFirst()
                .orElseThrow(() -> new PermissionDeniedException("需要当前班级的教师授权"));
    }

    /** 锁定当前账号，确保申请、审批、转班和教学授权按相同顺序变更。 */
    private Integer lockClass(long userId) {
        List<Integer> rows = jdbc.query("SELECT class_id FROM `user` WHERE id=? AND deleted=0 FOR UPDATE",
                (r, i) -> r.getObject(1, Integer.class), userId);
        if (rows.isEmpty()) throw new ResourceNotFoundException("账号不存在");
        return rows.get(0);
    }

    /** 按完整名称确认唯一目标。待审期间用户仍为个人身份，不可读取该班级资料。 */
    @Transactional(rollbackFor = Exception.class)
    public void apply(long userId, String name) {
        if (lockClass(userId) != null) throw new ConflictException("已经有班级，请由管理员办理转班");
        var ids = jdbc.query("SELECT id FROM class WHERE class_name=? LIMIT 2 FOR UPDATE",
                (r, i) -> r.getInt(1), name.strip());
        if (ids.size() != 1) throw new IllegalArgumentException("无法确定班级，请核对完整名称");
        try {
            jdbc.update("INSERT INTO class_application(id,user_id,class_id,state) VALUES (?,?,?,?)",
                    UUID.randomUUID().toString(), userId, ids.get(0), State.PENDING.name());
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            throw new ConflictException("已有入班申请，请待审核或先撤销");
        }
    }

    /** 本人只能撤销自己的待审核申请。 */
    public void cancel(long userId, String id) {
        if (jdbc.update("UPDATE class_application SET state=?,decided_by=?,decided_at=CURRENT_TIMESTAMP "
                        + "WHERE id=? AND user_id=? AND state=?", State.CANCELLED.name(), userId, id, userId,
                State.PENDING.name()) != 1) throw new ConflictException("申请已处理，请刷新");
    }

    /** 二次核验管理员身份，避免内部调用绕过管理端约束。 */
    public void requireAdmin(long userId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM `user` WHERE id=? AND deleted=0 AND role=?",
                Integer.class, userId, UserRole.ADMIN.code());
        if (!Integer.valueOf(1).equals(count)) throw new PermissionDeniedException("需要管理员权限");
    }

    /** 按最早提交优先返回最多 100 条待审申请，处理后继续加载。 */
    public List<Application> pending(long adminId) {
        requireAdmin(adminId);
        return list("WHERE a.state=? ORDER BY a.created_at,a.id LIMIT 100", State.PENDING.name());
    }

    /** 审批时再次核对班级是否存在及账号是否已转班，任一写入冲突时回滚整个审批。 */
    @Transactional(rollbackFor = Exception.class)
    public void decide(long adminId, String id, boolean approve) {
        requireAdmin(adminId);
        Application row = list("WHERE a.id=? AND a.state=?", id, State.PENDING.name()).stream().findFirst()
                .orElseThrow(() -> new ConflictException("申请已经处理"));
        Integer existing = lockClass(row.userId());
        if (approve && (existing != null || jdbc.queryForList("SELECT id FROM class WHERE id=? FOR UPDATE",
                Integer.class, row.classId()).isEmpty())) throw new ConflictException("班级或成员信息已变更，无法批准");
        if (jdbc.update("UPDATE class_application SET state=?,decided_by=?,decided_at=CURRENT_TIMESTAMP "
                        + "WHERE id=? AND state=?", (approve ? State.APPROVED : State.REJECTED).name(),
                adminId, id, State.PENDING.name()) != 1) throw new ConflictException("申请已处理，请刷新");
        if (approve && jdbc.update("UPDATE `user` SET class_id=? WHERE id=? AND class_id IS NULL AND deleted=0",
                row.classId(), row.userId()) != 1) throw new ConflictException("成员班级已变更");
    }

    /** 管理员为班级成员授予或收回教学权限。管理员权限始终另行判断。 */
    @Transactional(rollbackFor = Exception.class)
    public void teaching(long adminId, Teaching req) {
        requireAdmin(adminId);
        if (!Integer.valueOf(req.classId()).equals(lockClass(req.userId()))) {
            throw new ConflictException("成员已转班，请刷新名册");
        }
        jdbc.update("DELETE FROM class_teacher WHERE user_id=?", req.userId());
        if (req.enabled()) {
            jdbc.update("INSERT INTO class_teacher(user_id,class_id,granted_by) VALUES(?,?,?)",
                    req.userId(), req.classId(), adminId);
        }
    }

    /** 返回已生效的教师名单，供管理员核对或撤回。 */
    public List<Teacher> teachers(long adminId) {
        requireAdmin(adminId);
        return jdbc.query("SELECT u.id,u.username,c.id,c.class_name FROM class_teacher t JOIN `user` u "
                + "ON t.user_id=u.id AND u.class_id=t.class_id JOIN class c ON c.id=u.class_id "
                + "WHERE u.deleted=0 ORDER BY c.id,u.id", (r, i) ->
                new Teacher(r.getLong(1), r.getString(2), r.getInt(3), r.getString(4)));
    }
}
