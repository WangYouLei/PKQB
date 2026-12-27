package pkqb.service.impl;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import pkqb.common.Result;
import pkqb.service.RateLimitService;
import pkqb.service.UserApiKeyService;

import java.time.ZonedDateTime;
import java.util.Collections;

/**
 * 速率限制服务实现类
 * 基于Redis实现用户AI功能调用次数限制
 */
@Service
public class RateLimitServiceImpl implements RateLimitService {

    private final StringRedisTemplate stringRedisTemplate;
    private final UserApiKeyService userApiKeyService;

    private static final String KEY_PREFIX = "rate_limit:";

    /**
     * Lua脚本：原子地检查并增加使用次数
     * KEYS[1] = 限流key
     * ARGV[1] = 限制次数
     * ARGV[2] = 过期时间（秒）
     * 返回值：-1 表示超限，否则返回当前使用次数
     */
    private static final String CHECK_AND_INCREMENT_SCRIPT =
            "local current = redis.call('GET', KEYS[1]) " +
            "if current and tonumber(current) >= tonumber(ARGV[1]) then " +
            "  return -1 " +
            "end " +
            "local result = redis.call('INCR', KEYS[1]) " +
            "if result == 1 then " +
            "  redis.call('EXPIRE', KEYS[1], ARGV[2]) " +
            "end " +
            "return result";

    private static final String INCREMENT_AND_EXPIRE_SCRIPT =
            "local result = redis.call('INCR', KEYS[1]) " +
            "if result == 1 then " +
            "  local seconds = tonumber(ARGV[1]) " +
            "  redis.call('EXPIRE', KEYS[1], seconds) " +
            "end " +
            "return result";

    private final DefaultRedisScript<Long> checkAndIncrementScript;
    private final DefaultRedisScript<Long> incrementAndExpireScript;

    public RateLimitServiceImpl(StringRedisTemplate stringRedisTemplate, UserApiKeyService userApiKeyService) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.userApiKeyService = userApiKeyService;

        this.checkAndIncrementScript = new DefaultRedisScript<>();
        this.checkAndIncrementScript.setScriptText(CHECK_AND_INCREMENT_SCRIPT);
        this.checkAndIncrementScript.setResultType(Long.class);

        this.incrementAndExpireScript = new DefaultRedisScript<>();
        this.incrementAndExpireScript.setScriptText(INCREMENT_AND_EXPIRE_SCRIPT);
        this.incrementAndExpireScript.setResultType(Long.class);
    }

    @Override
    public Result<?> checkLimit(Long userId, String feature, int limit) {
        if (!shouldRateLimit(userId)) {
            return null;
        }
        return checkPlatformLimit(userId, feature, limit);
    }

    /** 原子检查并扣减一次平台额度，无法确认扣减时不放行。 */
    @Override
    public Result<?> checkPlatformLimit(Long userId, String feature, int limit) {
        DailyQuota quota = quota(userId, feature, ZonedDateTime.now());
        Long result = stringRedisTemplate.execute(
                checkAndIncrementScript,
                Collections.singletonList(quota.key()),
                String.valueOf(limit),
                String.valueOf(quota.ttlSeconds())
        );
        if (result == null) return Result.error(503, "额度检查暂不可用，请稍后重试");
        if (result == -1) {
            return Result.error(429, "今日使用次数已达上限(" + limit + "次)，请明天再试");
        }
        return null;
    }

    @Override
    public void incrementUsage(Long userId, String feature) {
        if (!shouldRateLimit(userId)) {
            return;
        }
        DailyQuota quota = quota(userId, feature, ZonedDateTime.now());
        stringRedisTemplate.execute(
                incrementAndExpireScript,
                Collections.singletonList(quota.key()),
                String.valueOf(quota.ttlSeconds())
        );
    }

    @Override
    public Long getTodayUsage(Long userId, String feature) {
        String key = quota(userId, feature, ZonedDateTime.now()).key();
        String value = stringRedisTemplate.opsForValue().get(key);
        if (value == null) {
            return 0L;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    @Override
    public boolean shouldRateLimit(Long userId) {
        return userApiKeyService.getApiKeyMode(userId) == pkqb.enums.ApiKeyMode.LOCAL;
    }

    /**
     * 当天计数所需的 Redis 参数。
     * @param key 用户、功能和业务日期组成的计数键，沿用原格式
     * @param ttlSeconds 到下一个本地自然日的秒数，至少一秒
     */
    record DailyQuota(String key, long ttlSeconds) { }

    /** 从同一个时间点生成计数键和过期秒数，避免午夜跨日时向 Redis 提交零秒过期时间。 */
    static DailyQuota quota(Long userId, String feature, ZonedDateTime now) {
        var date = now.toLocalDate();
        long next = date.plusDays(1).atStartOfDay(now.getZone()).toEpochSecond();
        String key = KEY_PREFIX + feature + ":" + userId + ":" + date;
        return new DailyQuota(key, Math.max(1L, next - now.toEpochSecond()));
    }
}
