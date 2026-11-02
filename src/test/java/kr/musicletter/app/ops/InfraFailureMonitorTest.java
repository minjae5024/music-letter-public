package kr.musicletter.app.ops;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import kr.musicletter.app.ops.InfraFailureMonitor.Kind;
import kr.musicletter.config.MusicLetterProperties.RateLimit;
import kr.musicletter.infra.discord.DiscordNotifier;
import kr.musicletter.infra.redis.RateLimiter;
import kr.musicletter.infra.redis.RedisCounters;
import kr.musicletter.support.MutableClock;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.transaction.CannotCreateTransactionException;

class InfraFailureMonitorTest {

    /** 모든 연산이 실패하는 Redis(죽은 Redis). 알림 억제도 이 카운터를 쓰므로 메모리 억제로 넘어간다. */
    static class DeadRedis extends RedisCounters {

        DeadRedis() {
            super(null);
        }

        @Override
        public long incrementBy(String key, long delta, Duration ttl) {
            throw new RedisConnectionFailureException("down");
        }

        @Override
        public boolean exists(String key) {
            throw new RedisConnectionFailureException("down");
        }

        @Override
        public boolean setIfAbsent(String key, String value, Duration ttl) {
            throw new RedisConnectionFailureException("down");
        }
    }

    private final MutableClock clock = new MutableClock(Instant.parse("2026-10-11T00:00:00Z"));
    private final List<String> posted = new CopyOnWriteArrayList<>();
    private final DeadRedis redis = new DeadRedis();
    private final DiscordNotifier discord = new DiscordNotifier(posted::add, redis, false, clock);
    private final InfraFailureMonitor monitor = new InfraFailureMonitor(discord, redis, null, clock);

    private void failEverySecond(Kind kind, int seconds, int perSecond) {
        for (int s = 0; s < seconds; s++) {
            for (int i = 0; i < perSecond; i++) {
                monitor.failed(kind);
            }
            clock.advance(Duration.ofSeconds(1));
        }
    }

    @Test
    void 같은_1초의_실패는_하나로_세고_실패한_초가_5개면_한_번_알린다() {
        failEverySecond(Kind.REDIS, 4, 20);
        assertThat(posted).isEmpty();

        failEverySecond(Kind.REDIS, 1, 1);
        failEverySecond(Kind.REDIS, 30, 5);

        assertThat(posted).singleElement().asString().startsWith("[경고] Redis 장애: 최근 10분 동안 5번");
    }

    @Test
    void 십분_창_밖으로_밀려난_실패는_세지_않는다() {
        for (int i = 0; i < 8; i++) {
            monitor.failed(Kind.DB);
            clock.advance(Duration.ofMinutes(3));
        }

        assertThat(posted).isEmpty();
    }

    @Test
    void Redis가_죽어_발신_제한이_계속_건너뛰어져도_경보는_한_시간에_한_번이다() {
        RateLimiter limiter = new RateLimiter(redis, new RateLimit(5, 20, 300, 10, 10, 20, 120, 10),
                () -> monitor.failed(Kind.REDIS));

        // 2시간 동안 1분마다 보내기 3번(검사·기록 포함). 발신 제한은 막지 않고 통과한다.
        for (int minute = 0; minute < 120; minute++) {
            for (int i = 0; i < 3; i++) {
                assertThat(limiter.checkSend("token-" + i, "ip", 1L, clock.instant())).isEmpty();
                limiter.reserveSend("token-" + i, "ip", 1L, clock.instant(), "submit-" + i, true);
                clock.advance(Duration.ofSeconds(1));
            }
            clock.advance(Duration.ofSeconds(57));
        }

        assertThat(posted).hasSize(2).allSatisfy(m -> assertThat(m).startsWith("[경고] Redis 장애"));
    }

    @Test
    void 경보_뒤_처음_성공하면_복구를_알리고_다시_끊기면_새_장애로_알린다() {
        monitor.recovered(Kind.DB);
        assertThat(posted).isEmpty();

        failEverySecond(Kind.DB, 5, 1);
        monitor.recovered(Kind.DB);
        monitor.recovered(Kind.DB);
        assertThat(posted).hasSize(2);
        assertThat(posted.get(1)).isEqualTo("[복구] DB(MySQL) 핑이 다시 성공했어요.");

        // 오락가락하면 지난 경보(4초째)에서 10분이 지나야 다시 알린다.
        failEverySecond(Kind.DB, 5, 1);
        assertThat(posted).hasSize(2);
        clock.advance(Duration.ofSeconds(593));
        failEverySecond(Kind.DB, 1, 1);
        assertThat(posted).hasSize(2);
        failEverySecond(Kind.DB, 1, 1);
        assertThat(posted).hasSize(3);
        assertThat(posted.get(2)).startsWith("[경고] DB(MySQL) 장애");
    }

    @Test
    void 연결_오류만_장애로_보고_쿼리_오류는_세지_않는다() {
        assertThat(InfraFailureMonitor.classify(new RedisConnectionFailureException("x"))).contains(Kind.REDIS);
        assertThat(InfraFailureMonitor.classify(new IllegalStateException("wrap",
                new io.lettuce.core.RedisCommandTimeoutException("timeout")))).contains(Kind.REDIS);
        assertThat(InfraFailureMonitor.classify(new CannotGetJdbcConnectionException("x"))).contains(Kind.DB);
        assertThat(InfraFailureMonitor.classify(new CannotCreateTransactionException("x",
                new SQLTransientConnectionException("pool timeout")))).contains(Kind.DB);
        assertThat(InfraFailureMonitor.classify(new DataIntegrityViolationException("dup"))).isEmpty();
        assertThat(InfraFailureMonitor.classify(new IllegalArgumentException("bug"))).isEmpty();
    }
}
