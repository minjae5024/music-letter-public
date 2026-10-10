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
import kr.musicletter.infra.persistence.LetterNotifySubscriptionRepository;
import kr.musicletter.infra.persistence.LetterRepository;
import kr.musicletter.infra.persistence.NotificationOutboxRepository;
import kr.musicletter.infra.persistence.ReportRepository;
import kr.musicletter.infra.persistence.SenderBanRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 보관 기간 정리(매일 05:30 KST). 약관·처리방침의 보관 기간과 같은 값이다.
 * 정리마다 짧은 트랜잭션을 따로 쓰고, event_log 는 created_at 인덱스(V5)로 EVENT_BATCH 행씩 나눠 지운다
 * (한 번의 큰 DELETE 가 잠금을 오래 쥐어 이벤트 INSERT 와 보내기를 붙잡지 않게). 카드 파일 정리는 트랜잭션 밖이다.
 */
@Service
public class RetentionService {

    public static final Duration SENDER_LOG = Duration.ofDays(90);
    public static final Duration DELETED_LETTER = Duration.ofDays(90);
    public static final Duration REPORT = Duration.ofDays(365);
    public static final Duration SUBSCRIPTION = Duration.ofDays(90);
    public static final Duration OUTBOX = Duration.ofDays(30);
    public static final Duration EVENT_LOG = Duration.ofDays(365);
    public static final Duration CARD = Duration.ofDays(30);
    static final int EVENT_BATCH = 5000;

    private final LetterRepository letters;
    private final ReportRepository reports;
    private final LetterNotifySubscriptionRepository subscriptions;
    private final EmailVerificationRepository verifications;
    private final NotificationOutboxRepository outbox;
    private final SenderBanRepository bans;
    private final CardCache cards;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;

    public RetentionService(LetterRepository letters, ReportRepository reports,
                            LetterNotifySubscriptionRepository subscriptions, EmailVerificationRepository verifications,
                            NotificationOutboxRepository outbox, SenderBanRepository bans, CardCache cards,
                            JdbcClient jdbc, TransactionTemplate tx, Clock clock) {
        this.letters = letters;
        this.reports = reports;
        this.subscriptions = subscriptions;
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
        r.put("sender_network_cleared", inTx(() -> letters.clearSenderNetworkInfo(now.minus(SENDER_LOG))));
        r.put("deleted_letters_purged", inTx(() -> letters.purgeDeleted(LetterStatus.DELETED, now.minus(DELETED_LETTER))));
        r.put("reports_purged", inTx(() -> reports.deleteCreatedBefore(now.minus(REPORT))));
        r.put("subscriptions_purged", inTx(() -> subscriptions.deleteCreatedBefore(now.minus(SUBSCRIPTION))));
        r.put("verifications_purged", inTx(() -> verifications.deleteExpiredBefore(now.minus(Duration.ofDays(7)))));
        r.put("outbox_purged", inTx(() -> outbox.purge(List.of(OutboxStatus.SENT, OutboxStatus.FAILED,
                OutboxStatus.CANCELLED, OutboxStatus.SKIPPED_DIGEST, OutboxStatus.DIGESTED), now.minus(OUTBOX))));
        r.put("sender_bans_purged", inTx(() -> bans.purgeExpired(now)));
        r.put("events_purged", purgeEvents(now.minus(EVENT_LOG)));
        r.put("cards_deleted", cards.cleanup(now, CARD));
        return r;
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
