package kr.musicletter.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** 발신자의 "주인이 열면 알림 받기" 신청. 편지 행과 분리하고, 발송 직후 지운다. */
@Entity
@Table(name = "letter_notify_subscription")
public class LetterNotifySubscription {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long letterId;

    @Column(nullable = false, length = 254)
    private String email;

    @Column(nullable = false, length = 32, columnDefinition = "CHAR(32)")
    private String unsubscribeToken;

    private Instant notifiedAt;

    @Column(nullable = false)
    private Instant createdAt;

    protected LetterNotifySubscription() {
    }

    public LetterNotifySubscription(Long letterId, String email, String unsubscribeToken, Instant now) {
        this.letterId = letterId;
        this.email = email;
        this.unsubscribeToken = unsubscribeToken;
        this.createdAt = now;
    }

    public void markNotified(Instant now) {
        this.notifiedAt = now;
    }

    public Long getId() {
        return id;
    }

    public Long getLetterId() {
        return letterId;
    }

    public String getEmail() {
        return email;
    }

    public String getUnsubscribeToken() {
        return unsubscribeToken;
    }

    public Instant getNotifiedAt() {
        return notifiedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
