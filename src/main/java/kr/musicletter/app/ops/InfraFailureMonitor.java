package kr.musicletter.app.ops;

import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientConnectionException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import javax.sql.DataSource;
import kr.musicletter.infra.discord.DiscordNotifier;
import kr.musicletter.infra.redis.RedisCounters;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;

/**
 * Redis·DB 장애 감시. 실패를 여기저기서 삼키는 곳(발신 제한의 fail-open, 잡 락, API 500)과
 * 1분마다 도는 핑(ScheduledJobs)이 실패를 알려 주면, 최근 WINDOW 안에 실패한 초가 THRESHOLD 개 이상일 때
 * 디스코드로 알린다. 장애가 이어지면 1시간에 한 번 다시 알리고, Redis 가 죽어도 DiscordNotifier 가 메모리로 억제한다.
 * 같은 1초 안의 실패는 하나로 센다. 보내기 한 번이 Redis 를 여러 번 부르므로, 몇 초짜리 재시작에
 * 요청이 몰려도 바로 경보가 되지 않게 한다. 핑만 있어도(밤에 요청이 없어도) 5분 안팎에 경보가 난다.
 * 경보 뒤 핑이 처음 성공하면 복구를 알린다. 복구 뒤 다시 끊기면 새 장애로 알리되, 경보 사이는 10분 넘게 둔다
 * (오락가락할 때 알림이 쌓이지 않게).
 */
@Component
public class InfraFailureMonitor {

    private static final Logger log = LoggerFactory.getLogger(InfraFailureMonitor.class);

    /** 실패를 세는 창. 1분 핑 5번이 잡 실행에 밀려 늦어져도 들어가게 넉넉히 둔다. */
    static final Duration WINDOW = Duration.ofMinutes(10);
    /** 창 안에 실패한 초가 이만큼이면 알린다. */
    static final int THRESHOLD = 5;
    /** 장애가 이어질 때 다시 알리는 간격(DiscordNotifier 의 1시간 억제와 같다). */
    static final Duration REALERT = Duration.ofHours(1);
    /** 복구 뒤 새 장애를 알리기까지 지난 경보와 띄우는 최소 간격. */
    static final Duration MIN_GAP = Duration.ofMinutes(10);

    public enum Kind {
        REDIS("Redis", "발신 제한이 꺼지고(막지 않고 통과) 로그인 세션이 동작하지 않을 수 있어요"),
        DB("DB(MySQL)", "보내기·박스 열람이 실패하고 있을 수 있어요");

        private final String label;
        private final String impact;

        Kind(String label, String impact) {
            this.label = label;
            this.impact = impact;
        }
    }

    private static final class State {
        final Deque<Long> failedSeconds = new ArrayDeque<>();
        Instant lastAlertAt = Instant.EPOCH;
        /** 경보를 보낸 장애가 아직 복구되지 않았다. */
        boolean alerted;
        /** 복구될 때마다 늘린다. 경보 억제 키에 넣어, 복구 뒤 새 장애가 지난 장애의 1시간 억제에 묻히지 않게 한다. */
        int episode;
    }

    private final DiscordNotifier discord;
    private final RedisCounters redis;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final Map<Kind, State> states = new EnumMap<>(Kind.class);

    public InfraFailureMonitor(DiscordNotifier discord, RedisCounters redis, DataSource dataSource, Clock clock) {
        this.discord = discord;
        this.redis = redis;
        this.jdbc = dataSource == null ? null : new JdbcTemplate(dataSource);
        if (this.jdbc != null) {
            this.jdbc.setQueryTimeout(1);
        }
        this.clock = clock;
        for (Kind k : Kind.values()) {
            states.put(k, new State());
        }
    }

    /** 실패 하나를 센다. 기준을 넘으면 알린다(디스코드 전송은 잠금 밖에서). */
    public void failed(Kind kind) {
        Instant now = clock.instant();
        long second = now.getEpochSecond();
        State s = states.get(kind);
        int failures;
        String key;
        synchronized (s) {
            if (s.failedSeconds.isEmpty() || s.failedSeconds.peekLast() != second) {
                s.failedSeconds.addLast(second);
            }
            long oldest = now.minus(WINDOW).getEpochSecond();
            while (!s.failedSeconds.isEmpty() && s.failedSeconds.peekFirst() <= oldest) {
                s.failedSeconds.removeFirst();
            }
            failures = s.failedSeconds.size();
            Duration gap = s.alerted ? REALERT : MIN_GAP;
            if (failures < THRESHOLD || now.isBefore(s.lastAlertAt.plus(gap))) {
                return;
            }
            s.lastAlertAt = now;
            key = "infra-" + kind.name().toLowerCase() + "-" + s.episode;
        }
        log.error("{} failures in last {} min: {}", kind, WINDOW.toMinutes(), failures);
        boolean sent = discord.alert(key, kind.label + " 장애: 최근 " + WINDOW.toMinutes() + "분 동안 " + failures
                + "번(초 단위) 실패했어요. " + kind.impact + ". 서버에서 /healthz 와 journalctl -u musicletter 를 봐 주세요.",
                // 다음 경보(REALERT 뒤)와 억제 만료가 겹쳐 한 번 건너뛰지 않게 조금 짧게 둔다.
                REALERT.minusMinutes(1));
        if (sent) {
            synchronized (s) {
                s.alerted = true;
            }
        }
    }

    /** 예외가 Redis·DB 연결 문제면 센다. 아니면 아무것도 하지 않는다. */
    public void observe(Throwable e) {
        classify(e).ifPresent(this::failed);
    }

    /**
     * 원인 사슬에서 Redis·DB 연결 문제를 찾는다. RedisConnectionFailureException 도
     * DataAccessResourceFailureException 이라 Redis 를 먼저 본다. 쿼리 오류(문법·제약 위반)는 장애가 아니다.
     */
    public static Optional<Kind> classify(Throwable e) {
        boolean db = false;
        Throwable t = e;
        // 원인 사슬이 고리를 이루어도 끝나게 깊이를 묶는다.
        for (int depth = 0; t != null && depth < 20; depth++, t = t.getCause()) {
            if (t instanceof RedisConnectionFailureException || t instanceof RedisSystemException
                    || t instanceof io.lettuce.core.RedisException) {
                return Optional.of(Kind.REDIS);
            }
            db |= t instanceof DataAccessResourceFailureException || t instanceof CannotCreateTransactionException
                    || t instanceof SQLTransientConnectionException || t instanceof SQLNonTransientConnectionException
                    || t instanceof SQLRecoverableException;
        }
        return db ? Optional.of(Kind.DB) : Optional.empty();
    }

    /** DB·Redis 에 핑을 보낸다(1분마다). 실패는 세고, 경보 뒤 처음 성공하면 복구를 알린다. */
    public void probe() {
        try {
            jdbc.queryForObject("SELECT 1", Integer.class);
            recovered(Kind.DB);
        } catch (RuntimeException e) {
            failed(Kind.DB);
        }
        try {
            redis.ping();
            recovered(Kind.REDIS);
        } catch (RuntimeException e) {
            failed(Kind.REDIS);
        }
    }

    void recovered(Kind kind) {
        State s = states.get(kind);
        synchronized (s) {
            if (!s.alerted) {
                return;
            }
            s.alerted = false;
            s.episode++;
            s.failedSeconds.clear();
        }
        log.info("{} recovered", kind);
        discord.send("[복구] " + kind.label + " 핑이 다시 성공했어요.");
    }
}
