package pkqb.service.impl;

import org.junit.jupiter.api.Test;
import pkqb.common.RateLimitConstants;

import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 校验自然日额度在切日边界使用同一时刻和同一时区。 */
class RateLimitServiceTest {
    /** 午夜最后一毫秒计入旧日期，新日从零点使用独立的完整计数窗口。 */
    @Test
    void keyAndExpiryCrossMidnightTogether() {
        var midnight = ZonedDateTime.of(2027, 1, 1, 0, 0, 0, 0, ZoneId.of("Asia/Shanghai"));
        var last = RateLimitServiceImpl.quota(8L, RateLimitConstants.FEATURE_CHAT, midnight.minusNanos(1_000_000));
        assertEquals("rate_limit:chat:8:2026-12-31", last.key());
        assertEquals(1L, last.ttlSeconds());
        var next = RateLimitServiceImpl.quota(8L, RateLimitConstants.FEATURE_CHAT, midnight);
        assertEquals("rate_limit:chat:8:2027-01-01", next.key());
        assertEquals(86_400L, next.ttlSeconds());
    }
}
