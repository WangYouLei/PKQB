package pkqb.auth;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import pkqb.config.NotificationSseManager;
import pkqb.controller.admin.AdminAuthController;
import pkqb.enums.UserRole;
import pkqb.interceptor.AdminInterceptor;
import pkqb.interceptor.JwtInterceptor;
import pkqb.mapper.ClassMapper;
import pkqb.mapper.UserMapper;
import pkqb.pojo.dto.LoginRequest;
import pkqb.service.impl.AdminUserServiceImpl;
import pkqb.service.impl.UserServiceImpl;
import pkqb.support.DatabaseFixture;
import pkqb.util.JwtUtil;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 实际签发和验证登录凭证，使用隔离账号表，Redis 只替换退出标记的读写。 */
class LoginSessionsTest extends DatabaseFixture {
    /** 测试进程临时创建的签发器，与应用配置隔离。 */
    private final JwtUtil jwt = new JwtUtil(UUID.randomUUID().toString() + UUID.randomUUID(), 90_000L);
    /** 按实际写入的键模拟退出记录。 */
    private final Set<String> revoked = new HashSet<>();
    private LoginSessions sessions;

    /** 每个用例创建独立的会话标记，不连接真实 Redis。 */
    @BeforeEach
    @SuppressWarnings("unchecked")
    void prepareSessions() {
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        ValueOperations<String, Object> values = mock(ValueOperations.class);
        when(redis.hasKey(anyString())).thenAnswer(call -> revoked.contains(call.getArgument(0, String.class)));
        when(redis.opsForValue()).thenReturn(values);
        doAnswer(call -> {
            assertTrue(call.getArgument(2, Long.class) > 0);
            revoked.add(call.getArgument(0, String.class));
            return null;
        }).when(values).set(anyString(), eq("1"), anyLong(), eq(TimeUnit.MILLISECONDS));
        sessions = new LoginSessions(jwt, redis, mapper(UserMapper.class));
    }

    /** 构建带旧请求头的客户端请求。 */
    private MockHttpServletRequest request(String token) {
        var request = new MockHttpServletRequest("GET", "/api/admin/users");
        request.addHeader("token", token);
        return request;
    }

    /** 管理端退出只撤销指定请求头对应的会话，同账号学生端 Cookie 和其他设备继续有效。 */
    @Test
    void adminLogoutLeavesStudentCookieAndOtherSessionsActive() {
        jdbc.update("UPDATE user SET role=1 WHERE id=1");
        var admin = new AdminAuthController(null, sessions);
        var student = new MockHttpServletRequest();
        String browser = jwt.generateToken(1L, "甲", 0L);
        student.setCookies(new Cookie("token", browser));
        String token = jwt.generateToken(1L, "甲", 0L);
        var management = request(token);
        management.setCookies(student.getCookies());
        var other = request(jwt.generateToken(1L, "甲", 0L));
        assertNotNull(sessions.authenticate(management));
        assertEquals(200, admin.logout("").getCode());
        assertTrue(revoked.isEmpty());
        assertEquals(200, admin.logout(token).getCode());
        assertEquals(200, admin.logout(token).getCode());
        assertNull(sessions.authenticate(management));
        assertNotNull(sessions.authenticate(student));
        assertNotNull(sessions.authenticate(other));
        assertEquals(1, revoked.size());
    }

    /** 新请求使用当前昵称和角色，删除与降权无需等待角色缓存到期。 */
    @Test
    void currentRoleAndDeletionTakeEffectOnNextRequest() throws Exception {
        var login = new JwtInterceptor(sessions);
        var admin = new AdminInterceptor();
        String token = jwt.generateToken(1L, "旧昵称", 0L);
        jdbc.update("UPDATE user SET role=1 WHERE id=1");
        var first = request(token);
        var response = new MockHttpServletResponse();
        assertTrue(login.preHandle(first, response, this));
        assertTrue(admin.preHandle(first, response, this));
        assertEquals("甲", first.getAttribute("username"));
        jdbc.update("UPDATE user SET role=0 WHERE id=1");
        var second = request(token);
        assertTrue(login.preHandle(second, response, this));
        assertFalse(admin.preHandle(second, response, this));
        assertEquals(403, response.getStatus());
        jdbc.update("UPDATE user SET deleted=1 WHERE id=1");
        var deleted = new MockHttpServletResponse();
        assertFalse(login.preHandle(request(token), deleted, this));
        assertEquals(401, deleted.getStatus());
        assertThrows(IllegalArgumentException.class, () -> UserRole.requireValid(2));
    }

    /** 同一秒登录的两个设备有独立退出标记，关闭失效的订阅不会误删另一台设备。 */
    @Test
    void logoutOnlyRevokesOneConnectionAndNeverStoresRawToken() {
        String token = jwt.generateToken(1L, "甲", 0L);
        String another = jwt.generateToken(1L, "甲", 0L);
        assertNotEquals(token, another);
        var cookieRequest = new MockHttpServletRequest();
        cookieRequest.setCookies(new Cookie("token", token));
        var queryRequest = new MockHttpServletRequest();
        queryRequest.setParameter("token", another);
        var first = sessions.authenticate(cookieRequest);
        var second = sessions.authenticate(queryRequest);
        assertNotNull(first);
        assertNotNull(second);
        var push = new NotificationSseManager(sessions);
        try {
            push.register(first);
            push.register(second);
            assertEquals(1, push.getOnlineCount());
            sessions.revoke(cookieRequest);
            assertEquals(Set.of(first.revocationKey()), revoked);
            assertFalse(first.revocationKey().contains(token));
            assertNull(sessions.authenticate(cookieRequest));
            assertFalse(sessions.current(first));
            assertTrue(sessions.current(second));
            assertTrue(push.sendToUser(1L, "{}"));
            sessions.revoke(request(another));
            assertFalse(push.sendToUser(1L, "{}"));
            assertFalse(push.isUserOnline(1L));
        } finally {
            push.destroy();
        }
    }

    /** 旧凭证隐含版本零，并兼容既有退出记录，改密后仅新版本能通过。 */
    @Test
    void legacyTokensAndPasswordChangesAreVersioned() {
        var users = mapper(UserMapper.class);
        var token = jwt.generateToken(1L, "甲", null);
        assertNull(jwt.parseToken(token).get("authVersion"));
        var legacy = sessions.authenticate(request(token));
        assertNotNull(legacy);
        revoked.add("token:blacklist:" + token);
        assertNull(sessions.authenticate(request(token)));
        revoked.clear();
        var stale = users.selectById(1L);
        assertEquals(1, users.changePassword(1L, 0L, "test-new"));
        assertEquals(0, users.changePassword(1L, 0L, "test-stale"));
        assertNull(sessions.authenticate(request(token)));
        assertFalse(sessions.current(legacy));
        stale.setUsername("最新昵称");
        users.updateById(stale);
        assertEquals(1L, users.activeIdentity(1L).authVersion());
        assertEquals("test-new", users.selectById(1L).getPasswordHash());
        assertNotNull(sessions.authenticate(request(jwt.generateToken(1L, "甲", 1L))));
    }

    /** 真实走管理端重置、学生端登录和自助改密，校验旧会话与过期提交都失效。 */
    @Test
    void adminResetAndStudentChangeInvalidateOldSessions() {
        var users = mapper(UserMapper.class);
        var classes = mapper(ClassMapper.class);
        var student = new UserServiceImpl(users, classes, jwt, null, null);
        var admin = new AdminUserServiceImpl(users, classes);
        String old = jwt.generateToken(1L, "甲", 0L);
        String password = UUID.randomUUID().toString();
        admin.resetPassword(1L, password);
        assertNull(sessions.authenticate(request(old)));
        var login = new LoginRequest();
        login.setStudentNo("001");
        login.setPassword(password);
        var current = request(student.login(login).getToken());
        assertEquals(1L, sessions.authenticate(current).version());
        String replacement = UUID.randomUUID().toString();
        student.updatePassword(1L, password, replacement);
        assertNull(sessions.authenticate(current));
        login.setPassword(replacement);
        assertEquals(2L, sessions.authenticate(request(student.login(login).getToken())).version());
    }
}
