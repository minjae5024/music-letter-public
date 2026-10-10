package kr.musicletter.infra.persistence;

import java.time.Instant;
import java.util.List;
import kr.musicletter.domain.KakaoToken;
import org.springframework.data.jpa.repository.JpaRepository;

public interface KakaoTokenRepository extends JpaRepository<KakaoToken, Long> {

    List<KakaoToken> findByRefreshExpiresAtBefore(Instant cutoff);

    long countByFailCountGreaterThan(int failCount);
}
