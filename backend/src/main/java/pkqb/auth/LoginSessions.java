package pkqb.auth;

import io.jsonwebtoken.Claims;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import pkqb.mapper.UserMapper;
import pkqb.util.JwtUtil;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;

/** 学生端、管理端和通知连接共享的会话校验。数据库只按主键读取鉴权所需列。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class LoginSessions {
    /** 请求内的已校验身份，由登录拦截器写入，后续处理不再解析凭证。 */
    public static final String ATTRIBUTE = LoginSessions.class.getName() + ".identity";
    /** V3 之前的退出记录只读兼容，等待原有过期时间到达。 */
    private static final String LEGACY_PREFIX = "token:blacklist:";
    /** 按凭证摘要存储退出标记，避免在键名和长连接中保留可用凭证。 */
    private static final String REVOKED_PREFIX = "token:revoked:";
    private final JwtUtil jwt;
    private final RedisTemplate<String, Object> redis;
    private final UserMapper users;

    /**
     * 已校验身份，仅用于应用内部，不作为接口响应。
     * @param userId 用户主键
     * @param username 本次请求读取的最新用户名
     * @param role 当前角色，编码见 {@link pkqb.enums.UserRole}
     * @param version 密码变更时递增的会话版本
     * @param expiresAt 到期时间，UTC Unix 纪元毫秒
     * @param revocationKey 退出标记键，只含凭证的摘要
     */
    public record Identity(Long userId, String username, Integer role, long version, long expiresAt,
                           String revocationKey) { }

    /** 验证登录凭证并查询当前角色。已退出、过期、版本过旧或已删除的账号返回空。 */
    public Identity authenticate(HttpServletRequest request) {
        String token = token(request, true);
        if (token == null || token.isBlank()) return null;
        Long userId;
        Long version;
        long expiresAt;
        try {
            Claims claims = jwt.parseToken(token);
            userId = claims.get("userId", Long.class);
            version = claims.get("authVersion", Long.class);
            expiresAt = claims.getExpiration().getTime();
        } catch (RuntimeException ex) {
            log.debug("登录凭证校验失败，异常类型={}", ex.getClass().getSimpleName());
            return null;
        }
        if (userId == null || expiresAt <= System.currentTimeMillis()) return null;
        String key = key(token);
        if (Boolean.TRUE.equals(redis.hasKey(key))) return null;
        if (version == null) {
            if (Boolean.TRUE.equals(redis.hasKey(LEGACY_PREFIX + token))) return null;
            version = 0L;
        }
        UserMapper.LoginIdentity account = users.activeIdentity(userId);
        if (account == null || !version.equals(account.authVersion())) return null;
        return new Identity(userId, account.username(), account.role(), version, expiresAt, key);
    }

    /** 长连接推送业务数据前复核账号和单个凭证的退出标记。 */
    public boolean current(Identity identity) {
        if (identity.expiresAt() <= System.currentTimeMillis()
                || Boolean.TRUE.equals(redis.hasKey(identity.revocationKey()))) return false;
        UserMapper.LoginIdentity account = users.activeIdentity(identity.userId());
        return account != null && Long.valueOf(identity.version()).equals(account.authVersion());
    }

    /** 仅撤销本次请求携带的有效凭证，退出记录在凭证到期后自动清除。 */
    public void revoke(HttpServletRequest request) {
        revokeToken(token(request, false));
    }

    /**
     * 撤销指定登录凭证，过期或空凭证直接忽略。管理端只传请求头，避免误用同源学生端的 Cookie。
     * @param token 当前会话的令牌，退出标记只保留到该令牌到期
     */
    public void revokeToken(String token) {
        if (token == null || token.isBlank()) return;
        long remaining = jwt.getTokenRemainingExpiration(token);
        if (remaining > 0) redis.opsForValue().set(key(token), "1", remaining, TimeUnit.MILLISECONDS);
    }

    /** 沿用请求头、旧客户端订阅查询参数以及浏览器 HttpOnly Cookie 的优先级。 */
    private String token(HttpServletRequest request, boolean allowQuery) {
        String token = request.getHeader("token");
        if (token != null) return token;
        if (allowQuery && request.getParameter("token") != null) return request.getParameter("token");
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if ("token".equals(cookie.getName())) return cookie.getValue();
            }
        }
        return null;
    }

    /** 生成定长、不可直接用作登录凭证的 Redis 键。 */
    private String key(String token) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return REVOKED_PREFIX + HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("当前运行环境缺少标准摘要算法", ex);
        }
    }
}
