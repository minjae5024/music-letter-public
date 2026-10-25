package kr.musicletter.app.ops;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import kr.musicletter.infra.discord.DiscordNotifier;
import kr.musicletter.infra.redis.JobLock;
import kr.musicletter.infra.redis.RedisCounters;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 배치 잡 공통 실행기: Redis 락으로 겹침 방지, 마지막 성공 시각 기록(관리 화면·메트릭), 실패 시 디스코드.
 * 락을 못 잡은 Redis 오류와 잡의 DB 연결 오류는 장애 감시(InfraFailureMonitor)에도 센다.
 */
@Component
public class JobRunner {

    private static final Logger log = LoggerFactory.getLogger(JobRunner.class);

    public enum Job {
        SEAL_OPEN("박스 열기", Duration.ofMinutes(5)),
        OUTBOX("알림 발송", Duration.ofMinutes(10)),
        DIGEST("저녁 요약", Duration.ofMinutes(10)),
        SNAPSHOT_REFRESH("영상 정보 갱신(30일 규칙)", Duration.ofMinutes(30)),
        KAKAO_REFRESH("카카오 토큰 갱신", Duration.ofMinutes(30)),
        KAKAO_UNLINK("탈퇴 회원 카카오 연결 끊기 재시도", Duration.ofMinutes(10)),
        RETENTION("보관 기간 정리", Duration.ofMinutes(30)),
        DAILY_METRICS("일일 집계", Duration.ofMinutes(10)),
        DISCORD_SUMMARY("디스코드 일일 요약", Duration.ofMinutes(5)),
        QUOTA_MIRROR("쿼터 기록", Duration.ofMinutes(5)),
        TEMP_BLOCK_REMINDER("임시조치 만료 알림", Duration.ofMinutes(5)),
        REPORT_REMINDER("미처리 신고 다시 알림", Duration.ofMinutes(5));

        private final String label;
        private final Duration lockTtl;

        Job(String label, Duration lockTtl) {
            this.label = label;
            this.lockTtl = lockTtl;
        }

        public String label() {
            return label;
        }
    }

    /** 잡이 일을 다 하지 못했을 때. 메시지는 디스코드 경보에 그대로 나가므로 개인정보를 넣지 않는다. */
    public static class JobFailedException extends RuntimeException {

        public JobFailedException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final JobLock lock;
    private final RedisCounters counters;
    private final MlMetrics metrics;
    private final DiscordNotifier discord;
    private final InfraFailureMonitor monitor;
    private final Clock clock;

    public JobRunner(JobLock lock, RedisCounters counters, MlMetrics metrics, DiscordNotifier discord,
                     InfraFailureMonitor monitor, Clock clock) {
        this.lock = lock;
        this.counters = counters;
        this.metrics = metrics;
        this.discord = discord;
        this.monitor = monitor;
        this.clock = clock;
    }

    /** 잡을 실행하고 결과 요약을 돌려준다. 이미 실행 중이면 빈 값. */
    public Optional<Object> run(Job job, Supplier<Object> work) {
        Optional<String> token;
        try {
            token = lock.tryLock(job.name(), job.lockTtl);
        } catch (RuntimeException e) {
            log.warn("job {} lock unavailable, running without lock: {}", job, e.getClass().getSimpleName());
            monitor.failed(InfraFailureMonitor.Kind.REDIS);
            token = Optional.of("no-lock");
        }
        if (token.isEmpty()) {
            return Optional.empty();
        }
        MDC.put("reqId", "job-" + job.name().toLowerCase());
        long start = System.nanoTime();
        try {
            Object result = work.get();
            Instant now = clock.instant();
            try {
                counters.setPersistent("ml:job:last:" + job.name(), String.valueOf(now.getEpochSecond()));
            } catch (RuntimeException ignored) {
                // 기록 실패는 잡 실패가 아니다.
            }
            metrics.jobSucceeded(job.name(), now.getEpochSecond());
            long ms = (System.nanoTime() - start) / 1_000_000;
            if (result instanceof Number n && n.longValue() == 0 && (job == Job.OUTBOX || job == Job.SEAL_OPEN)) {
                log.trace("job {} idle", job);
            } else {
                log.info("job {} done in {}ms: {}", job, ms, result);
            }
            return Optional.ofNullable(result);
        } catch (RuntimeException e) {
            log.error("job {} failed", job, e);
            monitor.observe(e);
            String reason = e instanceof JobFailedException ? e.getMessage() : e.getClass().getSimpleName();
            discord.alert("job-" + job.name(), "배치 잡 실패: " + job.label() + " (" + reason + ")");
            throw e;
        } finally {
            MDC.remove("reqId");
            if (!"no-lock".equals(token.get())) {
                try {
                    lock.unlock(job.name(), token.get());
                } catch (RuntimeException ignored) {
                    // 락은 TTL로 풀린다.
                }
            }
        }
    }

    /**
     * 기동 직후 Redis 에 남은 마지막 성공 시각을 게이지(ml.job.last.success.epoch)로 다시 올린다.
     * 게이지는 프로세스 안의 값이라 재시작·슬롯 교체 뒤에는 잡이 한 번 돌기 전까지 비어 있는데, 그러면
     * "오래 성공하지 못함" 경보(deploy/grafana/alerts)가 날마다 도는 잡을 하루 동안 보지 못한다.
     * Redis 가 없으면 건너뛴다(잡이 성공하면 채워진다).
     */
    @EventListener(ApplicationReadyEvent.class)
    public void restoreLastSuccessGauges() {
        for (Job job : Job.values()) {
            String v;
            try {
                v = counters.getString("ml:job:last:" + job.name());
            } catch (RuntimeException e) {
                log.warn("job last-success gauges not restored: {}", e.getClass().getSimpleName());
                return;
            }
            if (v != null) {
                try {
                    metrics.jobSucceeded(job.name(), Long.parseLong(v));
                } catch (NumberFormatException ignored) {
                    // 손으로 넣은 값 등. 다음 성공이 채운다.
                }
            }
        }
    }

    public Map<Job, Instant> lastSuccess() {
        Map<Job, Instant> out = new LinkedHashMap<>();
        for (Job job : Job.values()) {
            try {
                String v = counters.getString("ml:job:last:" + job.name());
                out.put(job, v == null ? null : Instant.ofEpochSecond(Long.parseLong(v)));
            } catch (RuntimeException e) {
                out.put(job, null);
            }
        }
        return out;
    }
}
