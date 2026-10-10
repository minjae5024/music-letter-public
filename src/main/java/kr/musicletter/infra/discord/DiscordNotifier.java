package kr.musicletter.infra.discord;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import kr.musicletter.infra.redis.RedisCounters;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 운영 알림. 같은 종류는 1시간에 1번(alert), 신고·요약은 억제 없이(send).
 * 전송은 별도 스레드에서 한다(알림 때문에 요청이 느려지지 않게).
 * 억제 기록은 Redis 에 두고, Redis 를 못 쓰면 이 프로세스 메모리로 억제한다(Redis 장애 알림이 쏟아지지 않게).
 */
public class DiscordNotifier implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(DiscordNotifier.class);
    private static final Duration SUPPRESS = Duration.ofHours(1);
    /** 메모리 억제 기록이 이만큼 쌓이면 끝난 것을 지운다. */
    private static final int MEMORY_PRUNE_AT = 1000;

    private final DiscordTransport transport;
    private final RedisCounters counters;
    private final ExecutorService executor;
    private final boolean async;
    private final Clock clock;
    /** 키 → 억제가 끝나는 시각. Redis 를 못 쓸 때만 읽는다. */
    private final Map<String, Instant> suppressedUntil = new ConcurrentHashMap<>();

    public DiscordNotifier(DiscordTransport transport, RedisCounters counters, boolean async) {
        this(transport, counters, async, Clock.systemUTC());
    }

    public DiscordNotifier(DiscordTransport transport, RedisCounters counters, boolean async, Clock clock) {
        this.transport = transport;
        this.counters = counters;
        this.async = async;
        this.clock = clock;
        this.executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(200),
                r -> {
                    Thread t = new Thread(r, "discord-notifier");
                    t.setDaemon(true);
                    return t;
                });
    }

    /** 1시간에 한 번만 보내는 알림. 보냈으면 true. */
    public boolean alert(String key, String message) {
        return alert(key, message, SUPPRESS);
    }

    /** suppress 동안 한 번만 보내는 알림(하루 한 번이면 되는 알림). 보냈으면 true. */
    public boolean alert(String key, String message, Duration suppress) {
        if (!firstTime(key, suppress)) {
            return false;
        }
        send("[경고] " + message);
        return true;
    }

    /**
     * key 가 suppress 동안 처음이면 true(Redis 키 ml:alert:{key}).
     * Redis 를 못 쓰면 메모리 기록으로 판단한다. Redis 로 판단한 것도 메모리에 남겨 두어,
     * 보낸 뒤 Redis 가 죽어도 같은 알림을 다시 보내지 않는다.
     */
    public boolean firstTime(String key, Duration suppress) {
        Instant now = clock.instant();
        Instant until = now.plus(suppress);
        pruneMemory(now);
        boolean first;
        try {
            first = counters.setIfAbsent("ml:alert:" + key, "1", suppress);
        } catch (RuntimeException e) {
            boolean[] fresh = {false};
            suppressedUntil.compute(key, (k, prev) -> {
                if (prev != null && prev.isAfter(now)) {
                    return prev;
                }
                fresh[0] = true;
                return until;
            });
            return fresh[0];
        }
        if (first) {
            suppressedUntil.put(key, until);
        }
        return first;
    }

    private void pruneMemory(Instant now) {
        if (suppressedUntil.size() >= MEMORY_PRUNE_AT) {
            suppressedUntil.values().removeIf(until -> !until.isAfter(now));
        }
    }

    public void send(String message) {
        if (!async) {
            deliver(message);
            return;
        }
        try {
            executor.execute(() -> deliver(message));
        } catch (RejectedExecutionException e) {
            log.warn("discord queue full, dropped: {}", message.replace('\n', ' '));
        }
    }

    private void deliver(String message) {
        try {
            transport.post(message);
        } catch (RuntimeException e) {
            log.warn("discord post failed: {}", e.getClass().getSimpleName());
        }
    }

    @Override
    public void close() {
        executor.shutdown();
    }
}
