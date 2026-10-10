package kr.musicletter.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** 수신자가 차단한 발신자(그 회원의 모든 박스에 적용). */
@Entity
@Table(name = "sender_block")
public class SenderBlock {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long memberId;

    @Column(nullable = false, length = 64, columnDefinition = "CHAR(64)")
    private String senderTokenHash;

    @Column(nullable = false)
    private Instant createdAt;

    protected SenderBlock() {
    }

    public SenderBlock(Long memberId, String senderTokenHash, Instant now) {
        this.memberId = memberId;
        this.senderTokenHash = senderTokenHash;
        this.createdAt = now;
    }

    public Long getId() {
        return id;
    }

    public Long getMemberId() {
        return memberId;
    }

    public String getSenderTokenHash() {
        return senderTokenHash;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
