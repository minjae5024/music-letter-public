package kr.musicletter.app.ops;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import kr.musicletter.app.common.Times;
import kr.musicletter.domain.EventType;
import kr.musicletter.infra.Json;
import kr.musicletter.infra.redis.RedisCounters;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 제품 지표 이벤트를 event_log 에 남긴다. IP는 넣지 않는다(actor_hash = 발신자 토큰 해시).
 * 호출한 쪽의 트랜잭션에 함께 묶이고, 실패해도 본 동작을 막지 않는다.
 */
@Component
public class EventRecorder {

    private static final Logger log = LoggerFactory.getLogger(EventRecorder.class);

    private final JdbcClient jdbc;
    private final RedisCounters counters;
    private final Clock clock;

    public EventRecorder(JdbcClient jdbc, RedisCounters counters, Clock clock) {
        this.jdbc = jdbc;
        this.counters = counters;
        this.clock = clock;
    }

    public void record(EventType type, Long boxId, Long memberId, String actorHash, Map<String, ?> meta) {
        try {
            jdbc.sql("INSERT INTO event_log (type, box_id, member_id, actor_hash, meta, created_at) "
                            + "VALUES (:type, :boxId, :memberId, :actor, :meta, :at)")
                    .param("type", type.name())
                    .param("boxId", boxId)
                    .param("memberId", memberId)
                    .param("actor", actorHash)
                    .param("meta", meta == null || meta.isEmpty() ? null : Json.write(meta))
                    .param("at", Timestamp.from(clock.instant()))
                    .update();
        } catch (RuntimeException e) {
            log.warn("event {} not recorded: {}", type, e.getClass().getSimpleName());
        }
    }

    public void record(EventType type, Long boxId, Long memberId, String actorHash) {
        record(type, boxId, memberId, actorHash, null);
    }

    /** since 이후에 남은 type 이벤트 수(경보 기준). 읽지 못하면 0. */
    public long countSince(EventType type, Instant since) {
        try {
            return jdbc.sql("SELECT COUNT(*) FROM event_log WHERE type = :type AND created_at >= :since")
                    .param("type", type.name())
                    .param("since", Timestamp.from(since))
                    .query(Long.class)
                    .single();
        } catch (RuntimeException e) {
            log.warn("event {} not counted: {}", type, e.getClass().getSimpleName());
            return 0;
        }
    }

    /** 같은 행위자·박스·날(KST)에 한 번만 남긴다(조회수 부풀림 방지). */
    public void recordOncePerDay(EventType type, Long boxId, String actorHash, Map<String, ?> meta) {
        Instant now = clock.instant();
        String key = "ml:ev:" + type.name() + ":" + boxId + ":" + actorHash + ":" + Times.dayKey(Times.kstDate(now));
        boolean first;
        try {
            first = counters.setIfAbsent(key, "1", Duration.ofHours(48));
        } catch (RuntimeException e) {
            first = true;
        }
        if (first) {
            record(type, boxId, null, actorHash, meta);
        }
    }
}
