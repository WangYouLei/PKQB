package pkqb.classroom;

import org.junit.jupiter.api.Test;
import pkqb.config.GlobalExceptionHandler.ConflictException;
import pkqb.config.GlobalExceptionHandler.PermissionDeniedException;
import pkqb.mapper.ClassMapper;
import pkqb.mapper.UserMapper;
import pkqb.pojo.dto.RegisterRequest;
import pkqb.service.impl.UserServiceImpl;
import pkqb.support.DatabaseFixture;

import static org.junit.jupiter.api.Assertions.*;

/** 验证注册、入班和授权不会为普通账号隐式开放班级资料。 */
class MembershipTest extends DatabaseFixture {
    /** 个人无需班级，申请必须由管理员通过，批准后才能单独开通教师权限。 */
    @Test
    void membershipIsApprovedAndScoped() {
        jdbc.update("UPDATE `user` SET role=1 WHERE id=1");
        var membership = new MembershipService(jdbc);
        var service = new UserServiceImpl(mapper(UserMapper.class), mapper(ClassMapper.class), null, null, membership);
        var req = new RegisterRequest();
        req.setUsername("新同学");
        req.setPassword("local-test");
        req.setStudentNo("004");
        inTransaction(() -> { service.register(req); return null; });
        long user = jdbc.queryForObject("SELECT id FROM `user` WHERE student_no='004'", Long.class);
        assertNull(membership.mine(user).classId());
        inTransaction(() -> { membership.apply(user, "一班"); return null; });
        assertNull(membership.mine(user).classId());
        assertThrows(ConflictException.class, () -> membership.apply(user, "二班"));
        String request = membership.pending(1).get(0).id();
        assertThrows(PermissionDeniedException.class, () -> membership.decide(2, request, true));
        assertThrows(ConflictException.class, () -> membership.cancel(3, request));
        inTransaction(() -> { membership.decide(1, request, true); return null; });
        assertEquals(1, membership.mine(user).classId());
        assertThrows(ConflictException.class, () -> membership.decide(1, request, true));
        assertThrows(PermissionDeniedException.class, () -> membership.requireTeacher(user));
        membership.teaching(1, new MembershipService.Teaching(user, 1, true));
        assertEquals(1, membership.requireTeacher(user));
        assertEquals(1, membership.teachers(1).size());
        jdbc.update("UPDATE `user` SET class_id=2 WHERE id=?", user);
        assertThrows(PermissionDeniedException.class, () -> membership.requireTeacher(user));
        assertTrue(membership.teachers(1).isEmpty());
    }

    /** 旧版注册带班名时只申请。撤销、拒绝和同名班级错误均不会错误绑定。 */
    @Test
    void classNameOnlyRequestsAdmission() {
        jdbc.update("UPDATE `user` SET role=1 WHERE id=1");
        var membership = new MembershipService(jdbc);
        var service = new UserServiceImpl(mapper(UserMapper.class), mapper(ClassMapper.class), null, null, membership);
        var req = new RegisterRequest();
        req.setUsername("申请人");
        req.setPassword("local-test");
        req.setStudentNo("007");
        req.setClassName("一班");
        inTransaction(() -> { service.register(req); return null; });
        var entry = membership.pending(1).get(0);
        assertNull(membership.mine(entry.userId()).classId());
        membership.cancel(entry.userId(), entry.id());
        membership.apply(entry.userId(), "二班");
        var next = membership.mine(entry.userId()).latest();
        assertEquals(2, next.classId());
        membership.decide(1, next.id(), false);
        assertTrue(membership.pending(1).isEmpty());
        assertNull(membership.mine(entry.userId()).classId());
        assertThrows(IllegalArgumentException.class, () -> membership.apply(entry.userId(), "不存在的班级"));
    }
}
