package kr.musicletter.app.ops;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import kr.musicletter.app.common.Times;
import kr.musicletter.domain.EventType;
import kr.musicletter.infra.Json;
import kr.musicletter.infra.crypto.Hashing;
import kr.musicletter.infra.redis.RedisCounters;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 제품 지표 이벤트를 event_log 에 남긴다. IP는 넣지 않는다.
 * actor_hash 에는 발신자 토큰 해시를 그대로 두지 않고 지표 전용 값(Hashing.eventActor)으로 바꿔 넣는다
 * (편지·차단 표의 sender_token_hash 와 이어지지 않게). 90일이 지나면 RetentionService 가 비운다.
 * 회원 ID와 행위자 값은 한 행에 함께 남기지 않는다(익명 발신자와 회원이 이어지지 않게).
 * 호출한 쪽의 트랜잭션에 함께 묶이고, 실패해도 본 동작을 막지 않는다.
 */
@Component
public class EventRecorder {

    private static final Logger log = LoggerFactory.getLogger(EventRecorder.class);

    private final JdbcClient jdbc;
    private final RedisCounters counters;
    private final Hashing hashing;
    private final Clock clock;

    public EventRecorder(JdbcClient jdbc, RedisCounters counters, Hashing hashing, Clock clock) {
        this.jdbc = jdbc;
        this.counters = counters;
        this.hashing = hashing;
        this.clock = clock;
    }

    /** senderTokenHash 는 발신자 토큰 해시(SenderIdentityService). 저장할 때 지표 전용 값으로 바꾼다. */
    public void record(EventType type, Long boxId, Long memberId, String senderTokenHash, Map<String, ?> meta) {
        if (memberId != null && senderTokenHash != null) {
            // 회원과 익명 발신자를 잇는 행을 만들지 않는다. 회원 쪽 이벤트에서는 행위자 값을 버린다.
            senderTokenHash = null;
        }
        String actor = hashing.eventActor(senderTokenHash);
        try {
            jdbc.sql("INSERT INTO event_log (type, box_id, member_id, actor_hash, meta, created_at) "
                            + "VALUES (:type, :boxId, :memberId, :actor, :meta, :at)")
                    .param("type", type.name())
                    .param("boxId", boxId)
                    .param("memberId", memberId)
                    .param("actor", actor)
                    .param("meta", meta == null || meta.isEmpty() ? null : Json.write(meta))
                    .param("at", Timestamp.from(clock.instant()))
                    .update();
        } catch (RuntimeException e) {
            log.warn("event {} not recorded: {}", type, e.getClass().getSimpleName());
        }
    }

    /**
     * 유입 경로 한 단계를 남긴다. 어느 게시물에서 온 사람이 어디까지 갔는지 세는 데만 쓰므로
     * 박스·회원·행위자 값을 넣지 않는다(가입·박스 만들기 단계가 회원과 이어지지 않게).
     */
    public void recordSource(Utm.Step step, Map<String, String> utm) {
        Map<String, String> meta = new java.util.LinkedHashMap<>();
        meta.put("step", step.key());
        if (utm != null) {
            meta.putAll(utm);
        }
        record(EventType.SOURCE_HIT, null, null, null, meta);
    }

    public void record(EventType type, Long boxId, Long memberId, String senderTokenHash) {
        record(type, boxId, memberId, senderTokenHash, null);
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
    public void recordOncePerDay(EventType type, Long boxId, String senderTokenHash, Map<String, ?> meta) {
        Instant now = clock.instant();
        String key = "ml:ev:" + type.name() + ":" + boxId + ":" + hashing.eventActor(senderTokenHash) + ":"
                + Times.dayKey(Times.kstDate(now));
        boolean first;
        try {
            first = counters.setIfAbsent(key, "1", Duration.ofHours(48));
        } catch (RuntimeException e) {
            first = true;
        }
        if (first) {
            record(type, boxId, null, senderTokenHash, meta);
        }
    }
}
