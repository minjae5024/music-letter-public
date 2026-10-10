package kr.musicletter.infra.redis;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import kr.musicletter.config.MusicLetterProperties.RateLimit;
import org.junit.jupiter.api.Test;

/**
 * README "긴급 정지": ML_RL_GLOBAL_SEND_PER_MIN=0 으로 두고 재시작하면 모든 보내기가 막힌다.
 * 운영 절차로 적어 둔 동작이라 발신 제한을 고칠 때 깨지지 않게 묶어 둔다.
 */
class RateLimiterEmergencyStopTest {

    /** Redis 없이 도는 카운터(만료는 무시한다). */
    static class MemoryCounters extends RedisCounters {

        private final Map<String, Long> values = new ConcurrentHashMap<>();

        MemoryCounters() {
            super(null);
        }

        @Override
        public long incrementBy(String key, long delta, Duration ttl) {
            return values.merge(key, delta, Long::sum);
        }

        @Override
        public long get(String key) {
            return values.getOrDefault(key, 0L);
        }

        @Override
        public boolean exists(String key) {
            return values.containsKey(key);
        }

        @Override
        public void set(String key, String value, Duration ttl) {
            values.put(key, 1L);
        }
    }

    private static RateLimiter limiter(int globalPerMinute) {
        return new RateLimiter(new MemoryCounters(), new RateLimit(5, 20, 300, 10, 10, 20, globalPerMinute, 10), null);
    }

    @Test
    void 전체_분당_한도를_0으로_두면_첫_편지부터_막힌다() {
        Instant now = Instant.parse("2026-10-06T03:00:00Z");

        assertThat(limiter(0).checkSend("token-a", "ip-a", 1L, now)).contains(RateLimiter.Rule.GLOBAL_PER_MINUTE);
        assertThat(limiter(120).checkSend("token-a", "ip-a", 1L, now)).isEmpty();
    }
}
