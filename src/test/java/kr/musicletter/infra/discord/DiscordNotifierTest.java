package kr.musicletter.infra.discord;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import kr.musicletter.infra.redis.RedisCounters;
import kr.musicletter.support.MutableClock;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;

class DiscordNotifierTest {

    /** setIfAbsent 만 흉내 내는 카운터. down 이면 Redis 가 죽은 것처럼 던진다. */
    static class FlakyCounters extends RedisCounters {

        volatile boolean down;
        private final Set<String> keys = ConcurrentHashMap.newKeySet();

        FlakyCounters() {
            super(null);
        }

        @Override
        public boolean setIfAbsent(String key, String value, Duration ttl) {
            if (down) {
                throw new RedisConnectionFailureException("down");
            }
            return keys.add(key);
        }
    }

    private final MutableClock clock = new MutableClock(Instant.parse("2026-10-11T00:00:00Z"));
    private final List<String> posted = new CopyOnWriteArrayList<>();
    private final FlakyCounters counters = new FlakyCounters();
    private final DiscordNotifier discord = new DiscordNotifier(posted::add, counters, false, clock);

    @Test
    void Redis가_죽어도_같은_알림은_억제_시간_동안_한_번만_보낸다() {
        counters.down = true;

        assertThat(discord.alert("redis", "첫 경보")).isTrue();
        assertThat(discord.alert("redis", "또 경보")).isFalse();
        assertThat(discord.alert("db", "다른 경보")).isTrue();
        clock.advance(Duration.ofMinutes(59));
        assertThat(discord.alert("redis", "아직 억제")).isFalse();
        clock.advance(Duration.ofMinutes(1));
        assertThat(discord.alert("redis", "한 시간 뒤")).isTrue();

        assertThat(posted).containsExactly("[경고] 첫 경보", "[경고] 다른 경보", "[경고] 한 시간 뒤");
    }

    @Test
    void Redis로_보낸_뒤_Redis가_죽어도_같은_알림을_다시_보내지_않는다() {
        assertThat(discord.alert("job-OUTBOX", "잡 실패")).isTrue();
        counters.down = true;

        assertThat(discord.alert("job-OUTBOX", "잡 실패")).isFalse();
        clock.advance(Duration.ofHours(1));
        assertThat(discord.alert("job-OUTBOX", "잡 실패")).isTrue();
        assertThat(posted).hasSize(2);
    }
}
