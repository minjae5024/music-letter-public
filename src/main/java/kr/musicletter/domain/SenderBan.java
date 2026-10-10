package kr.musicletter.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;

/**
 * 관리자가 막은 발신자(브라우저 구분값 해시). 모든 박스에 적용하고, 수신자 차단처럼 성공한 것처럼 보이게 한다.
 * 신고 기록과 같은 기간(1년)이 지나면 정리 잡이 지운다. IP 해시로 막는 것은 하지 않는다(공유 IP 의 다른 사람까지 막힌다).
 */
@Entity
@Table(name = "sender_ban")
public class SenderBan {

    public static final Duration DURATION = Duration.ofDays(365);
    public static final int NOTE_MAX = 200;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 64, columnDefinition = "CHAR(64)")
    private String senderTokenHash;

    @Column(length = 26, columnDefinition = "CHAR(26)")
    private String letterPublicId;

    @Column(length = NOTE_MAX)
    private String note;

    private Long createdBy;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant expiresAt;

    protected SenderBan() {
    }

    public static SenderBan of(String senderTokenHash, String letterPublicId, String note, Long adminMemberId,
                               Instant now) {
        SenderBan b = new SenderBan();
        b.senderTokenHash = senderTokenHash;
        b.letterPublicId = letterPublicId;
        b.note = note;
        b.createdBy = adminMemberId;
        b.createdAt = now;
        b.expiresAt = now.plus(DURATION);
        return b;
    }

    public boolean activeAt(Instant now) {
        return now.isBefore(expiresAt);
    }

    public Long getId() {
        return id;
    }

    public String getSenderTokenHash() {
        return senderTokenHash;
    }

    public String getLetterPublicId() {
        return letterPublicId;
    }

    public String getNote() {
        return note;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
