package kr.musicletter.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import kr.musicletter.domain.OutboxEnums.OutboxChannel;
import kr.musicletter.domain.OutboxEnums.OutboxStatus;
import kr.musicletter.domain.OutboxEnums.OutboxType;

/**
 * 알림 아웃박스. 트랜잭션 안에서 먼저 기록하고 워커가 보낸다.
 * 처음 시도가 실패하면 1분·5분·30분·2시간·6시간 뒤 다시 보내고(재시도 5번), 여섯 번째도 실패하면 FAILED.
 */
@Entity
@Table(name = "notification_outbox")
public class NotificationOutbox {

    public static final List<Duration> BACKOFF = List.of(
            Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(30), Duration.ofHours(2),
            Duration.ofHours(6));
    /** 처음 시도 1번 + 재시도 BACKOFF.size()번. */
    public static final int MAX_ATTEMPTS = BACKOFF.size() + 1;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 120)
    private String dedupeKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private OutboxChannel channel;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private OutboxType type;

    private Long memberId;

    @Column(length = 254)
    private String recipient;

    @Column(nullable = false, length = 16)
    private String refType;

    @Column(nullable = false)
    private Long refId;

    @Column(nullable = false, columnDefinition = "JSON")
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private OutboxStatus status;

    @Column(nullable = false)
    private int attempts;

    @Column(nullable = false)
    private Instant nextAttemptAt;

    @Column(length = 300)
    private String lastError;

    @Column(nullable = false)
    private Instant createdAt;

    private Instant sentAt;

    protected NotificationOutbox() {
    }

    public static NotificationOutbox create(OutboxChannel channel, OutboxType type, Long memberId, String recipient,
                                            String refType, Long refId, String payloadJson, Instant now) {
        NotificationOutbox o = new NotificationOutbox();
        o.channel = channel;
        o.type = type;
        o.memberId = memberId;
        o.recipient = recipient;
        o.refType = refType;
        o.refId = refId;
        o.payload = payloadJson;
        o.status = OutboxStatus.PENDING;
        o.attempts = 0;
        o.nextAttemptAt = now;
        o.createdAt = now;
        o.dedupeKey = dedupeKey(type, channel, refType, refId);
        return o;
    }

    public static NotificationOutbox createWithKey(String dedupeKey, OutboxChannel channel, OutboxType type,
                                                   Long memberId, String recipient, String refType, Long refId,
                                                   String payloadJson, Instant now) {
        NotificationOutbox o = create(channel, type, memberId, recipient, refType, refId, payloadJson, now);
        o.dedupeKey = dedupeKey;
        return o;
    }

    public static String dedupeKey(OutboxType type, OutboxChannel channel, String refType, Long refId) {
        return type + ":" + channel + ":" + refType + ":" + refId;
    }

    /** 처음 시도를 뒤로 미룬다(모아 보낼 새 편지 알림). */
    public void scheduleAt(Instant at) {
        this.nextAttemptAt = at;
    }

    /** 인증 링크처럼 민감한 내용은 보낸 뒤 지운다. */
    public void scrubPayload() {
        this.payload = "{}";
    }

    public void markSent(Instant now) {
        status = OutboxStatus.SENT;
        sentAt = now;
        lastError = null;
        if (memberId == null) {
            recipient = null; // 회원이 아닌 수신 주소는 발송 뒤 남기지 않는다.
        }
    }

    /** 실패를 기록하고 다음 시도 시각을 정한다. 마지막 시도였으면 true. */
    public boolean markFailure(String error, Instant now) {
        attempts += 1;
        lastError = error == null ? null : (error.length() > 300 ? error.substring(0, 300) : error);
        if (attempts >= MAX_ATTEMPTS) {
            status = OutboxStatus.FAILED;
            if (memberId == null) {
                recipient = null;
            }
            return true;
        }
        nextAttemptAt = now.plus(BACKOFF.get(attempts - 1));
        return false;
    }

    public void skipToDigest(Instant now) {
        status = OutboxStatus.SKIPPED_DIGEST;
        lastError = "mail budget exhausted";
        nextAttemptAt = now;
    }

    /** 저녁 요약에 묶였다. 같은 알림이 다음 요약에 다시 들어가지 않는다. */
    public void markDigested() {
        if (status != OutboxStatus.SKIPPED_DIGEST) {
            throw new IllegalStateException("only SKIPPED_DIGEST can be digested: " + status);
        }
        status = OutboxStatus.DIGESTED;
    }

    public void cancel(String reason) {
        status = OutboxStatus.CANCELLED;
        lastError = reason;
        if (memberId == null) {
            recipient = null;
        }
    }

    public void retryNow(Instant now) {
        status = OutboxStatus.PENDING;
        attempts = 0;
        nextAttemptAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getDedupeKey() {
        return dedupeKey;
    }

    public OutboxChannel getChannel() {
        return channel;
    }

    public OutboxType getType() {
        return type;
    }

    public Long getMemberId() {
        return memberId;
    }

    public String getRecipient() {
        return recipient;
    }

    public String getRefType() {
        return refType;
    }

    public Long getRefId() {
        return refId;
    }

    public String getPayload() {
        return payload;
    }

    public OutboxStatus getStatus() {
        return status;
    }

    public int getAttempts() {
        return attempts;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public String getLastError() {
        return lastError;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getSentAt() {
        return sentAt;
    }
}
