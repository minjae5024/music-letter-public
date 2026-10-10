package kr.musicletter.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * 탈퇴한 회원의 카카오 연결 끊기 재시도 대상. 카카오 회원번호만 둔다.
 * 커밋 뒤 첫 시도가 실패하면 1·3·6·12·24·24·24시간 뒤 다시 끊고(재시도 7번), 여덟 번째도 실패하면 행을 지운다.
 * 7일이 지난 행도 지운다(KEEP). 성공하면 바로 지운다.
 */
@Entity
@Table(name = "kakao_unlink_retry")
public class KakaoUnlinkRetry {

    public static final List<Duration> BACKOFF = List.of(
            Duration.ofHours(1), Duration.ofHours(3), Duration.ofHours(6), Duration.ofHours(12), Duration.ofHours(24),
            Duration.ofHours(24), Duration.ofHours(24));
    /** 처음 시도 1번 + 재시도 BACKOFF.size()번. */
    public static final int MAX_ATTEMPTS = BACKOFF.size() + 1;
    /** 처리방침에 적는 최장 보관 기간. */
    public static final Duration KEEP = Duration.ofDays(7);
    /** 행을 넣고 커밋 뒤 첫 시도를 하는 동안 잡이 같은 행을 집지 않게 두는 여유. */
    public static final Duration FIRST_GRACE = Duration.ofMinutes(10);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 64)
    private String kakaoUserId;

    @Column(nullable = false)
    private int attempts;

    @Column(nullable = false)
    private Instant nextAttemptAt;

    @Column(length = 120)
    private String lastError;

    @Column(nullable = false)
    private Instant createdAt;

    protected KakaoUnlinkRetry() {
    }

    /** 실패를 기록하고 다음 시도 시각을 정한다. 마지막 시도였으면 true(행을 지울 차례). */
    public boolean markFailure(String error, Instant now) {
        attempts = Math.min(attempts + 1, 255);
        lastError = error == null ? null : (error.length() > 120 ? error.substring(0, 120) : error);
        if (attempts >= MAX_ATTEMPTS) {
            return true;
        }
        nextAttemptAt = now.plus(BACKOFF.get(attempts - 1));
        return false;
    }

    public Long getId() {
        return id;
    }

    public String getKakaoUserId() {
        return kakaoUserId;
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
}
