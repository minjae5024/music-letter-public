package kr.musicletter.infra.redis;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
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

        final Map<String, Long> values = new ConcurrentHashMap<>();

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

        /** 자리 키 → 잡은 holder. 자리 키는 values 에도 1 로 남겨 exists 가 본다. */
        final Map<String, String> holders = new ConcurrentHashMap<>();

        @Override
        public synchronized long reserve(String holdKey, String holder, Duration holdTtl, List<Bounded> counters) {
            if (values.containsKey(holdKey)) {
                return holder.equals(holders.get(holdKey)) ? -1 : 1;
            }
            for (int i = 0; i < counters.size(); i++) {
                Bounded c = counters.get(i);
                if (c.limit() >= 0 && get(c.key()) >= c.limit()) {
                    return i + 2;
                }
            }
            values.put(holdKey, 1L);
            holders.put(holdKey, holder);
            counters.forEach(c -> values.merge(c.key(), 1L, Long::sum));
            return 0;
        }

        @Override
        public synchronized void release(String holdKey, String holder, List<String> counterKeys) {
            if (holder.equals(holders.get(holdKey))) {
                values.remove(holdKey);
                holders.remove(holdKey);
            }
            counterKeys.forEach(k -> values.computeIfPresent(k, (key, v) -> v - 1));
        }
    }

    private static RateLimiter limiter(int globalPerMinute) {
        return new RateLimiter(new MemoryCounters(), new RateLimit(5, 20, 300, 10, 10, 20, globalPerMinute, 10), null);
    }

    @Test
    void 전체_분당_한도를_0으로_두면_첫_편지부터_막힌다() {
        Instant now = Instant.parse("2026-10-06T03:00:00Z");

        assertThat(limiter(0).checkSend("token-a", "ip-a", 1L, now)).contains(RateLimiter.Rule.GLOBAL_PER_MINUTE);
        assertThat(limiter(0).reserveSend("token-a", "ip-a", 1L, now, "submit-a", true).rule())
                .contains(RateLimiter.Rule.GLOBAL_PER_MINUTE);
        assertThat(limiter(120).checkSend("token-a", "ip-a", 1L, now)).isEmpty();
    }

    /** 회귀: 긴급 정지도 Redis 카운터를 읽어 판단해서, Redis 가 죽으면 정지가 듣지 않았다. */
    @Test
    void Redis가_죽어도_긴급_정지는_막는다() {
        Instant now = Instant.parse("2026-10-06T03:00:00Z");
        RedisCounters dead = new MemoryCounters() {
            @Override
            public long incrementBy(String key, long delta, Duration ttl) {
                throw new IllegalStateException("redis down");
            }

            @Override
            public boolean exists(String key) {
                throw new IllegalStateException("redis down");
            }
        };

        assertThat(new RateLimiter(dead, new RateLimit(5, 20, 300, 10, 10, 20, 0, 10), null)
                .checkSend("token-a", "ip-a", 1L, now)).contains(RateLimiter.Rule.GLOBAL_PER_MINUTE);
        assertThat(new RateLimiter(dead, new RateLimit(5, 20, 300, 10, 10, 20, 120, 10), null)
                .checkSend("token-a", "ip-a", 1L, now)).isEmpty();
    }
}
