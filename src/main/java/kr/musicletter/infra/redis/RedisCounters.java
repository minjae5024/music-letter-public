package kr.musicletter.infra.redis;

import java.time.Duration;
import java.util.ArrayList;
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

    /**
     * KEYS[1] 자리 잡기 키, KEYS[2..] 카운터. ARGV[1] 자리 값, ARGV[2] 자리 만료(초), ARGV[3..] 카운터마다 한도·만료(초) 쌍.
     * 한도가 음수면 그 카운터는 보지 않고 세기만 한다.
     */
    private static final DefaultRedisScript<Long> RESERVE = new DefaultRedisScript<>(
            "local held = redis.call('GET', KEYS[1]) "
                    + "if held then if held == ARGV[1] then return -1 end return 1 end "
                    + "for i = 2, #KEYS do "
                    + "  local limit = tonumber(ARGV[2 * i - 1]) "
                    + "  if limit >= 0 and tonumber(redis.call('GET', KEYS[i]) or '0') >= limit then return i end "
                    + "end "
                    + "redis.call('SET', KEYS[1], ARGV[1], 'EX', ARGV[2]) "
                    + "for i = 2, #KEYS do "
                    + "  if redis.call('INCR', KEYS[i]) == 1 then redis.call('EXPIRE', KEYS[i], ARGV[2 * i]) end "
                    + "end "
                    + "return 0",
            Long.class);

    /** RESERVE 를 되돌린다. 그사이 만료된 카운터는 만들지 않는다(만료 없는 -1 이 남지 않게). */
    private static final DefaultRedisScript<Long> RELEASE = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then redis.call('DEL', KEYS[1]) end "
                    + "for i = 2, #KEYS do "
                    + "  if redis.call('EXISTS', KEYS[i]) == 1 then redis.call('DECR', KEYS[i]) end "
                    + "end "
                    + "return 0",
            Long.class);

    /** KEYS 의 합이 ARGV[1] 보다 작으면 마지막 키를 하나 늘리고(처음이면 ARGV[2]초 만료) 새 합을, 아니면 -1. */
    private static final DefaultRedisScript<Long> INCR_IF_SUM_BELOW = new DefaultRedisScript<>(
            "local sum = 0 "
                    + "for i = 1, #KEYS do sum = sum + tonumber(redis.call('GET', KEYS[i]) or '0') end "
                    + "if sum >= tonumber(ARGV[1]) then return -1 end "
                    + "if redis.call('INCR', KEYS[#KEYS]) == 1 then redis.call('EXPIRE', KEYS[#KEYS], ARGV[2]) end "
                    + "return sum + 1",
            Long.class);

    /** 카운터 하나의 한도와 만료. limit 이 음수면 세기만 한다. */
    public record Bounded(String key, long limit, Duration ttl) {
    }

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

    /**
     * 자리 잡기와 한도 확인·증가를 한 번에 한다. 0 이면 잡았고, -1 이면 같은 holder 가 이미 자리를 잡고 있고,
     * 1 이면 다른 holder 가 잡고 있고, 2 이상이면 counters 의 (반환값 - 2)번째 카운터가 한도에 닿았다.
     * 잡지 못하면 아무것도 바꾸지 않는다.
     */
    public long reserve(String holdKey, String holder, Duration holdTtl, List<Bounded> counters) {
        List<String> keys = new ArrayList<>();
        List<String> args = new ArrayList<>();
        keys.add(holdKey);
        args.add(holder);
        args.add(String.valueOf(holdTtl.toSeconds()));
        for (Bounded c : counters) {
            keys.add(c.key());
            args.add(String.valueOf(c.limit()));
            args.add(String.valueOf(c.ttl().toSeconds()));
        }
        Long v = redis.execute(RESERVE, keys, args.toArray());
        return v == null ? 0 : v;
    }

    /** reserve 로 잡은 자리를 놓고 센 카운터를 하나씩 되돌린다. 자리 값이 holder 일 때만 자리를 지운다. */
    public void release(String holdKey, String holder, List<String> counterKeys) {
        List<String> keys = new ArrayList<>();
        keys.add(holdKey);
        keys.addAll(counterKeys);
        redis.execute(RELEASE, keys, holder);
    }

    /**
     * 여러 카운터(예: 시간 묶음)의 합이 limit 보다 작을 때만 마지막 키를 하나 늘린다. 한 번에(Lua) 해서 두 워커가 겹쳐도
     * 합이 limit 을 넘지 않는다. 늘렸으면 새 합, 한도에 닿았으면 -1.
     */
    public long incrementIfSumBelow(List<String> keys, long limit, Duration ttl) {
        Long v = redis.execute(INCR_IF_SUM_BELOW, keys, String.valueOf(limit), String.valueOf(ttl.toSeconds()));
        return v == null ? -1 : v;
    }

    /** 여러 카운터의 합(없는 키는 0). */
    public long sum(List<String> keys) {
        List<String> values = redis.opsForValue().multiGet(keys);
        long total = 0;
        if (values != null) {
            for (String v : values) {
                if (v != null) {
                    try {
                        total += Long.parseLong(v);
                    } catch (NumberFormatException ignored) {
                        // 숫자가 아니면 0 으로 본다(get 과 같게).
                    }
                }
            }
        }
        return total;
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
