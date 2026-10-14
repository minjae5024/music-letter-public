package kr.musicletter.app.ops;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import kr.musicletter.app.ops.JobRunner.Job;
import kr.musicletter.infra.discord.DiscordNotifier;
import kr.musicletter.infra.discord.LoggingDiscordTransport;
import kr.musicletter.infra.redis.JobLock;
import kr.musicletter.infra.redis.RedisCounters;
import org.junit.jupiter.api.Test;

/** 잡 마지막 성공 시각 게이지: 성공 때 갱신, 기동 때 Redis 값 복원. Redis 는 메모리 가짜로 대신한다. */
class JobRunnerTest {

    private static final Instant NOW = Instant.parse("2026-10-14T12:00:00Z");

    /** ml:job:last:* 와 잡 락만 흉내 낸다. */
    static class FakeCounters extends RedisCounters {

        final Map<String, String> values = new HashMap<>();
        boolean down;

        FakeCounters() {
            super(null);
        }

        private void check() {
            if (down) {
                throw new IllegalStateException("redis down");
            }
        }

        @Override
        public String getString(String key) {
            check();
            return values.get(key);
        }

        @Override
        public void setPersistent(String key, String value) {
            check();
            values.put(key, value);
        }

        @Override
        public boolean setIfAbsent(String key, String value, Duration ttl) {
            check();
            return values.putIfAbsent(key, value) == null;
        }

        @Override
        public boolean deleteIfEquals(String key, String value) {
            check();
            return values.remove(key, value);
        }
    }

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final MlMetrics metrics = new MlMetrics(registry);
    private final FakeCounters counters = new FakeCounters();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final DiscordNotifier discord = new DiscordNotifier(new LoggingDiscordTransport(), counters, false);
    // 장애 감시는 DB 없이(핑 없이) 만든다. 이 테스트는 잡 실행·게이지 복원만 본다.
    private final JobRunner runner = new JobRunner(new JobLock(counters), counters, metrics, discord,
            new InfraFailureMonitor(discord, counters, null, clock), clock);

    private Double gauge(Job job) {
        Gauge g = registry.find("ml.job.last.success.epoch").tag("job", job.name()).gauge();
        return g == null ? null : g.value();
    }

    @Test
    void 잡이_성공하면_마지막_성공_시각을_게이지와_Redis에_남긴다() {
        runner.run(Job.QUOTA_MIRROR, () -> "ok");

        assertThat(gauge(Job.QUOTA_MIRROR)).isEqualTo((double) NOW.getEpochSecond());
        assertThat(counters.values).containsEntry("ml:job:last:QUOTA_MIRROR", String.valueOf(NOW.getEpochSecond()));
        assertThat(counters.values).doesNotContainKey("ml:lock:job:QUOTA_MIRROR");
    }

    @Test
    void 기동_때_Redis의_마지막_성공_시각을_게이지로_복원한다() {
        counters.values.put("ml:job:last:RETENTION", "1760000000");

        runner.restoreLastSuccessGauges();

        assertThat(gauge(Job.RETENTION)).isEqualTo(1760000000d);
        assertThat(gauge(Job.DIGEST)).isNull();
    }

    @Test
    void 복원한_값은_그_사이의_성공_시각보다_앞서지_않는다() {
        metrics.jobSucceeded(Job.RETENTION.name(), 1760000100L);
        counters.values.put("ml:job:last:RETENTION", "1760000000");

        runner.restoreLastSuccessGauges();

        assertThat(gauge(Job.RETENTION)).isEqualTo(1760000100d);
    }

    @Test
    void Redis가_없으면_복원을_건너뛰고_예외를_내지_않는다() {
        counters.down = true;

        runner.restoreLastSuccessGauges();

        assertThat(registry.find("ml.job.last.success.epoch").gauges()).isEmpty();
    }
}
