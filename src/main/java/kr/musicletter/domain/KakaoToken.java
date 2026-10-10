package kr.musicletter.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** 카카오 "나에게 보내기"용 토큰. 토큰 값은 AES-256-GCM으로 암호화해 저장한다. */
@Entity
@Table(name = "kakao_token")
public class KakaoToken {

    @Id
    private Long memberId;

    @Column(nullable = false, length = 64)
    private String kakaoUserId;

    @Column(nullable = false, columnDefinition = "VARBINARY(2048)")
    private byte[] accessTokenEnc;

    @Column(nullable = false, columnDefinition = "VARBINARY(2048)")
    private byte[] refreshTokenEnc;

    @Column(nullable = false)
    private Instant accessExpiresAt;

    @Column(nullable = false)
    private Instant refreshExpiresAt;

    @Column(nullable = false, length = 200)
    private String scopes;

    private Instant lastRefreshAt;

    @Column(nullable = false)
    private int failCount;

    @Column(nullable = false)
    private Instant updatedAt;

    protected KakaoToken() {
    }

    public static KakaoToken link(Long memberId, String kakaoUserId, byte[] accessEnc, byte[] refreshEnc,
                                  Instant accessExpiresAt, Instant refreshExpiresAt, String scopes, Instant now) {
        KakaoToken t = new KakaoToken();
        t.memberId = memberId;
        t.kakaoUserId = kakaoUserId;
        t.accessTokenEnc = accessEnc;
        t.refreshTokenEnc = refreshEnc;
        t.accessExpiresAt = accessExpiresAt;
        t.refreshExpiresAt = refreshExpiresAt;
        t.scopes = scopes == null ? "" : scopes;
        t.failCount = 0;
        t.updatedAt = now;
        return t;
    }

    public void relink(String kakaoUserId, byte[] accessEnc, byte[] refreshEnc, Instant accessExpiresAt,
                       Instant refreshExpiresAt, String scopes, Instant now) {
        this.kakaoUserId = kakaoUserId;
        this.accessTokenEnc = accessEnc;
        this.refreshTokenEnc = refreshEnc;
        this.accessExpiresAt = accessExpiresAt;
        this.refreshExpiresAt = refreshExpiresAt;
        this.scopes = scopes == null ? "" : scopes;
        this.failCount = 0;
        this.updatedAt = now;
    }

    public void refreshed(byte[] accessEnc, Instant accessExpiresAt, byte[] refreshEncOrNull,
                          Instant refreshExpiresAtOrNull, Instant now) {
        this.accessTokenEnc = accessEnc;
        this.accessExpiresAt = accessExpiresAt;
        if (refreshEncOrNull != null) {
            this.refreshTokenEnc = refreshEncOrNull;
            this.refreshExpiresAt = refreshExpiresAtOrNull;
        }
        this.lastRefreshAt = now;
        this.failCount = 0;
        this.updatedAt = now;
    }

    public int recordFailure(Instant now) {
        this.failCount = Math.min(failCount + 1, 255);
        this.updatedAt = now;
        return failCount;
    }

    public boolean hasMessageScope() {
        return scopes != null && scopes.contains("talk_message");
    }

    public Long getMemberId() {
        return memberId;
    }

    public String getKakaoUserId() {
        return kakaoUserId;
    }

    public byte[] getAccessTokenEnc() {
        return accessTokenEnc;
    }

    public byte[] getRefreshTokenEnc() {
        return refreshTokenEnc;
    }

    public Instant getAccessExpiresAt() {
        return accessExpiresAt;
    }

    public Instant getRefreshExpiresAt() {
        return refreshExpiresAt;
    }

    public String getScopes() {
        return scopes;
    }

    public Instant getLastRefreshAt() {
        return lastRefreshAt;
    }

    public int getFailCount() {
        return failCount;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
