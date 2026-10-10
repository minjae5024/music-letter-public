package kr.musicletter.infra.redis;

import java.time.Duration;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/** Redis 카운터·플래그 기본 연산. 증가와 만료 설정을 한 번에(Lua) 한다. */
public class RedisCounters {

    private static final DefaultRedisScript<Long> INCR_BY_WITH_TTL = new DefaultRedisScript<>(
            "local c = redis.call('INCRBY', KEYS[1], ARGV[1]) "
                    + "if c == tonumber(ARGV[1]) then redis.call('EXPIRE', KEYS[1], ARGV[2]) end "
                    + "return c",
            Long.class);

    private static final DefaultRedisScript<Long> DELETE_IF_EQUALS = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redis;

    public RedisCounters(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public long increment(String key, Duration ttl) {
        return incrementBy(key, 1, ttl);
    }

    public long incrementBy(String key, long delta, Duration ttl) {
        Long v = redis.execute(INCR_BY_WITH_TTL, List.of(key), String.valueOf(delta), String.valueOf(ttl.toSeconds()));
        return v == null ? 0 : v;
    }

    public long decrement(String key) {
        Long v = redis.opsForValue().decrement(key);
        return v == null ? 0 : v;
    }

    public long get(String key) {
        String v = redis.opsForValue().get(key);
        if (v == null) {
            return 0;
        }
        try {
            return Long.parseLong(v);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public String getString(String key) {
        return redis.opsForValue().get(key);
    }

    public boolean setIfAbsent(String key, String value, Duration ttl) {
        return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, value, ttl));
    }

    public void set(String key, String value, Duration ttl) {
        redis.opsForValue().set(key, value, ttl);
    }

    public void setPersistent(String key, String value) {
        redis.opsForValue().set(key, value);
    }

    public boolean exists(String key) {
        return Boolean.TRUE.equals(redis.hasKey(key));
    }

    public void delete(String key) {
        redis.delete(key);
    }

    public boolean deleteIfEquals(String key, String value) {
        Long v = redis.execute(DELETE_IF_EQUALS, List.of(key), value);
        return v != null && v > 0;
    }

    public String ping() {
        return redis.execute(connection -> connection.ping(), true);
    }
}
