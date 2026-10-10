package kr.musicletter.infra.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import kr.musicletter.domain.KakaoUnlinkRetry;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface KakaoUnlinkRetryRepository extends JpaRepository<KakaoUnlinkRetry, Long> {

    /**
     * 탈퇴 트랜잭션 안에서 재시도 대상을 넣는다. 같은 카카오 회원번호가 이미 있으면(다시 가입했다가 또 탈퇴) 처음부터 다시 센다.
     * 중복으로 탈퇴가 실패하지 않게 ON DUPLICATE KEY 로 쓴다.
     */
    @Modifying
    @Query(value = "INSERT INTO kakao_unlink_retry (kakao_user_id, attempts, next_attempt_at, created_at) "
            + "VALUES (:kakaoUserId, 0, :next, :now) "
            + "ON DUPLICATE KEY UPDATE attempts = 0, next_attempt_at = :next, last_error = NULL, created_at = :now",
            nativeQuery = true)
    int upsert(@Param("kakaoUserId") String kakaoUserId, @Param("next") Instant next, @Param("now") Instant now);

    Optional<KakaoUnlinkRetry> findByKakaoUserId(String kakaoUserId);

    @Query("select r from KakaoUnlinkRetry r where r.nextAttemptAt <= :now order by r.id")
    List<KakaoUnlinkRetry> findDue(@Param("now") Instant now, Pageable page);

    @Modifying
    @Query("delete from KakaoUnlinkRetry r where r.kakaoUserId = :kakaoUserId")
    int deleteByKakaoUserId(@Param("kakaoUserId") String kakaoUserId);

    @Modifying
    @Query("delete from KakaoUnlinkRetry r where r.createdAt < :cutoff")
    int purgeCreatedBefore(@Param("cutoff") Instant cutoff);
}
