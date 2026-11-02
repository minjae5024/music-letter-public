package kr.musicletter.app.ops;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/** 운영 메트릭. /actuator/prometheus 로 나간다(관리 포트, 로컬·Tailscale만). */
@Component
public class MlMetrics {

    private final MeterRegistry registry;
    private final Counter lettersSent;
    private final Counter boxesCreated;
    private final Counter redisFailures;
    private final Map<String, AtomicLong> jobLastSuccess = new ConcurrentHashMap<>();

    public MlMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.lettersSent = Counter.builder("ml.letters.sent").register(registry);
        this.boxesCreated = Counter.builder("ml.boxes.created").register(registry);
        this.redisFailures = Counter.builder("ml.redis.failures").register(registry);
    }

    public void letterSent() {
        lettersSent.increment();
    }

    public void boxCreated() {
        boxesCreated.increment();
    }

    public void redisFailure() {
        redisFailures.increment();
    }

    public void search(String result) {
        registry.counter("ml.search", "result", result).increment();
    }

    public void filterBlocked(String rule) {
        registry.counter("ml.filter.blocked", "rule", rule).increment();
    }

    public void rateLimited(String rule) {
        registry.counter("ml.ratelimit.hits", "rule", rule).increment();
    }

    /** 봇 확인: required(토큰 요구), passed, failed, unavailable(Cloudflare 에 묻지 못함). */
    public void turnstile(String result) {
        registry.counter("ml.turnstile", "result", result).increment();
    }

    public void notification(String channel, String status) {
        registry.counter("ml.notifications", "channel", channel, "status", status).increment();
    }

    public void cardRendered(String kind, long nanos) {
        Timer.builder("ml.card.render").tag("kind", kind).register(registry)
                .record(nanos, java.util.concurrent.TimeUnit.NANOSECONDS);
    }

    /** 렌더 슬롯이 모자라 카드를 그리지 못하고 503 으로 돌려보냈다. */
    public void cardBusy(String kind) {
        registry.counter("ml.card.busy", "kind", kind).increment();
    }

    /** 외부 호출 시간과 결과(성공/실패)를 남긴다. */
    public <T> T external(String target, Supplier<T> call) {
        long start = System.nanoTime();
        String outcome = "success";
        try {
            return call.get();
        } catch (RuntimeException e) {
            outcome = "error";
            throw e;
        } finally {
            Timer.builder("ml.external.call").tag("target", target).tag("outcome", outcome).register(registry)
                    .record(System.nanoTime() - start, java.util.concurrent.TimeUnit.NANOSECONDS);
        }
    }

    public void externalVoid(String target, Runnable call) {
        external(target, () -> {
            call.run();
            return null;
        });
    }

    /** 마지막 성공 시각. 재시작 뒤 Redis 에서 복원한 값(JobRunner)이 그 사이의 성공보다 앞서지 않게 큰 값만 남긴다. */
    public void jobSucceeded(String job, long epochSecond) {
        jobLastSuccess.computeIfAbsent(job, j -> {
            AtomicLong holder = new AtomicLong();
            Gauge.builder("ml.job.last.success.epoch", holder, AtomicLong::get).tag("job", j).register(registry);
            return holder;
        }).accumulateAndGet(epochSecond, Math::max);
    }

    /** 값을 읽을 때마다 공급자를 부르는 게이지. 실패하면 NaN. */
    public void gauge(String name, Supplier<Number> supplier) {
        Gauge.builder(name, () -> {
            try {
                Number n = supplier.get();
                return n == null ? Double.NaN : n.doubleValue();
            } catch (RuntimeException e) {
                return Double.NaN;
            }
        }).register(registry);
    }
}
