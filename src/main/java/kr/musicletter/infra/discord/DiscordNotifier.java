package kr.musicletter.infra.discord;

import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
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
 */
public class DiscordNotifier implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(DiscordNotifier.class);
    private static final Duration SUPPRESS = Duration.ofHours(1);

    private final DiscordTransport transport;
    private final RedisCounters counters;
    private final ExecutorService executor;
    private final boolean async;

    public DiscordNotifier(DiscordTransport transport, RedisCounters counters, boolean async) {
        this.transport = transport;
        this.counters = counters;
        this.async = async;
        this.executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(200),
                r -> {
                    Thread t = new Thread(r, "discord-notifier");
                    t.setDaemon(true);
                    return t;
                });
    }

    /** 1시간에 한 번만 보내는 알림. */
    public void alert(String key, String message) {
        alert(key, message, SUPPRESS);
    }

    /** suppress 동안 한 번만 보내는 알림(하루 한 번이면 되는 알림). */
    public void alert(String key, String message, Duration suppress) {
        boolean first;
        try {
            first = counters.setIfAbsent("ml:alert:" + key, "1", suppress);
        } catch (RuntimeException e) {
            first = true;
        }
        if (first) {
            send("[경고] " + message);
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
