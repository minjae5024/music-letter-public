package kr.musicletter.app.ops;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import kr.musicletter.domain.LetterStatus;
import kr.musicletter.domain.OutboxEnums.OutboxStatus;
import kr.musicletter.infra.card.CardCache;
import kr.musicletter.infra.persistence.EmailVerificationRepository;
import kr.musicletter.infra.persistence.LetterRepository;
import kr.musicletter.infra.persistence.NotificationOutboxRepository;
import kr.musicletter.infra.persistence.ReportRepository;
import kr.musicletter.infra.persistence.SenderBanRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 보관 기간 정리(매일 05:30 KST). 약관·처리방침의 보관 기간과 같은 값이다.
 * 정리마다 짧은 트랜잭션을 따로 쓰고, event_log 는 created_at 인덱스(V5)로 EVENT_BATCH 행씩 나눠 지운다
 * (한 번의 큰 DELETE 가 잠금을 오래 쥐어 이벤트 INSERT 와 보내기를 붙잡지 않게). 카드 파일 정리는 트랜잭션 밖이다.
 * event_log 의 행위자 값(actor_hash)은 행보다 먼저, 90일 뒤에 같은 방식으로 비운다.
 */
@Service
public class RetentionService {

    public static final Duration SENDER_LOG = Duration.ofDays(90);
    public static final Duration DELETED_LETTER = Duration.ofDays(90);
    public static final Duration REPORT = Duration.ofDays(365);
    public static final Duration SUBSCRIPTION = Duration.ofDays(90);
    /** 봉인된 박스의 열림 알림 신청은 박스가 열린 뒤 이만큼 더 둔다(SUBSCRIPTION 보다 길어질 수 있다). */
    public static final Duration SUBSCRIPTION_AFTER_UNSEAL = Duration.ofDays(7);
    public static final Duration EVENT_ACTOR = Duration.ofDays(90);
    public static final Duration OUTBOX = Duration.ofDays(30);
    public static final Duration EVENT_LOG = Duration.ofDays(365);
    public static final Duration CARD = Duration.ofDays(30);
    static final int EVENT_BATCH = 5000;

    private final LetterRepository letters;
    private final ReportRepository reports;
    private final EmailVerificationRepository verifications;
    private final NotificationOutboxRepository outbox;
    private final SenderBanRepository bans;
    private final CardCache cards;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;

    public RetentionService(LetterRepository letters, ReportRepository reports,
                            EmailVerificationRepository verifications,
                            NotificationOutboxRepository outbox, SenderBanRepository bans, CardCache cards,
                            JdbcClient jdbc, TransactionTemplate tx, Clock clock) {
        this.letters = letters;
        this.reports = reports;
        this.verifications = verifications;
        this.outbox = outbox;
        this.bans = bans;
        this.cards = cards;
        this.jdbc = jdbc;
        this.tx = tx;
        this.clock = clock;
    }

    public Map<String, Integer> run() {
        Instant now = clock.instant();
        Map<String, Integer> r = new LinkedHashMap<>();
        r.put("sender_network_cleared", clearSenderNetworkInfo(now.minus(SENDER_LOG)));
        r.put("deleted_letters_purged", inTx(() -> letters.purgeDeleted(LetterStatus.DELETED, now.minus(DELETED_LETTER))));
        r.put("reports_purged", inTx(() -> reports.deleteCreatedBefore(now.minus(REPORT))));
        r.put("subscriptions_purged", inTx(() -> purgeSubscriptions(now)));
        r.put("verifications_purged", inTx(() -> verifications.deleteExpiredBefore(now.minus(Duration.ofDays(7)))));
        r.put("outbox_purged", inTx(() -> outbox.purge(List.of(OutboxStatus.SENT, OutboxStatus.FAILED,
                OutboxStatus.CANCELLED, OutboxStatus.SKIPPED_DIGEST, OutboxStatus.DIGESTED), now.minus(OUTBOX))));
        r.put("sender_bans_purged", inTx(() -> bans.purgeExpired(now)));
        r.put("event_actors_cleared", clearEventActors(now.minus(EVENT_ACTOR)));
        r.put("events_purged", purgeEvents(now.minus(EVENT_LOG)));
        r.put("cards_deleted", cards.cleanup(now, CARD));
        return r;
    }

    /**
     * "열리면 알려 주기" 신청은 max(신청 + 90일, 박스가 열리는 날 + 7일)이 지나면 지운다.
     * 1년 봉인 박스에 보낸 신청이 열리기도 전에 사라지지 않게 한다. 열리는 날은 일찍 열었으면 그 시각, 아니면
     * 봉인 기한(연장했으면 연장한 기한)이다. 편지·박스가 없으면 90일 규칙만 쓴다.
     * 지운 편지의 신청은 기간과 상관없이 지운다(편지를 지울 때 함께 지우지만, 그 전에 남은 행도 정리한다).
     */
    int purgeSubscriptions(Instant now) {
        return jdbc.sql("""
                        DELETE s FROM letter_notify_subscription s
                        LEFT JOIN letter l ON l.id = s.letter_id
                        LEFT JOIN music_box b ON b.id = l.box_id
                        WHERE (s.created_at < :created
                               AND (b.seal_until IS NULL
                                    OR COALESCE(LEAST(b.opened_at, b.seal_until), b.seal_until) < :unsealed))
                           OR l.status = 'DELETED'
                        """)
                .param("created", Timestamp.from(now.minus(SUBSCRIPTION)))
                .param("unsealed", Timestamp.from(now.minus(SUBSCRIPTION_AFTER_UNSEAL)))
                .update();
    }

    /**
     * 90일 지난 이벤트의 actor_hash 를 EVENT_BATCH 행씩 비운다(2주 검증 신호는 그 안의 값만 쓴다).
     * 아직 비우지 않은 가장 오래된 시각을 한 번 찾아 거기서부터 비운다. 예전에는 묶음마다 이미 비운 몇 달 치 행을 처음부터
     * 다시 훑었다(event_log 는 1년 둔다). 고정 기간으로 자르지 않으므로 잡이 오래 멈췄다 돌아와도 놓치는 행이 없다.
     */
    int clearEventActors(Instant cutoff) {
        Timestamp at = Timestamp.from(cutoff);
        Timestamp from = jdbc.sql("SELECT MIN(created_at) FROM event_log WHERE created_at < :cutoff AND actor_hash IS NOT NULL")
                .param("cutoff", at).query(Timestamp.class).optional().orElse(null);
        if (from == null) {
            return 0;
        }
        int total = 0;
        while (true) {
            Integer n = tx.execute(s -> jdbc.sql("UPDATE event_log SET actor_hash = NULL "
                            + "WHERE created_at >= :from AND created_at < :cutoff AND actor_hash IS NOT NULL "
                            + "ORDER BY created_at LIMIT " + EVENT_BATCH)
                    .param("from", from).param("cutoff", at).update());
            int cleared = n == null ? 0 : n;
            total += cleared;
            if (cleared < EVENT_BATCH) {
                return total;
            }
        }
    }

    /**
     * 90일 지난 편지의 발신 IP 해시·UA 를 EVENT_BATCH 통씩 비운다. 대상 id 를 먼저 읽고(잠그지 않는 읽기) 그 id 만
     * 고쳐서, 한 번의 UPDATE 가 편지 표를 통째로 훑으며 최근 편지 행까지 잠그지 않게 한다(보내기·공개와 겹치지 않게).
     */
    int clearSenderNetworkInfo(Instant cutoff) {
        int total = 0;
        long afterId = 0;
        while (true) {
            List<Long> ids = letters.findIdsWithSenderNetworkInfo(cutoff, afterId, PageRequest.of(0, EVENT_BATCH));
            if (ids.isEmpty()) {
                return total;
            }
            total += inTx(() -> letters.clearSenderNetworkInfo(ids));
            afterId = ids.get(ids.size() - 1);
            if (ids.size() < EVENT_BATCH) {
                return total;
            }
        }
    }

    /** created_at 인덱스 범위로 EVENT_BATCH 행씩 지운다. 한 묶음이 한 트랜잭션이다. */
    int purgeEvents(Instant cutoff) {
        Timestamp at = Timestamp.from(cutoff);
        int total = 0;
        while (true) {
            Integer n = tx.execute(s -> jdbc.sql("DELETE FROM event_log WHERE created_at < :cutoff "
                            + "ORDER BY created_at LIMIT " + EVENT_BATCH)
                    .param("cutoff", at).update());
            int deleted = n == null ? 0 : n;
            total += deleted;
            if (deleted < EVENT_BATCH) {
                return total;
            }
        }
    }

    private int inTx(Supplier<Integer> work) {
        Integer n = tx.execute(s -> work.get());
        return n == null ? 0 : n;
    }
}
