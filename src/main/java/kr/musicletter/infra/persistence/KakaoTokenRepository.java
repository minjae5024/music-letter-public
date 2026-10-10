package kr.musicletter.infra.persistence;

import java.time.Instant;
import java.util.List;
import kr.musicletter.domain.KakaoToken;
import org.springframework.data.jpa.repository.JpaRepository;

public interface KakaoTokenRepository extends JpaRepository<KakaoToken, Long> {

    List<KakaoToken> findByRefreshExpiresAtBefore(Instant cutoff);

    long countByFailCountGreaterThan(int failCount);

    /** 이 카카오 계정을 알림용으로 연결한 회원이 있는지(연결 끊기·동의 철회 전에 본다). */
    boolean existsByKakaoUserId(String kakaoUserId);

    boolean existsByKakaoUserIdAndMemberIdNot(String kakaoUserId, Long memberId);
}
