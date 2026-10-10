package kr.musicletter.infra.persistence;

import java.time.Instant;
import java.util.Optional;
import kr.musicletter.domain.EmailVerification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EmailVerificationRepository extends JpaRepository<EmailVerification, Long> {

    Optional<EmailVerification> findByTokenHash(String tokenHash);

    @Modifying
    @Query("delete from EmailVerification v where v.expiresAt < :cutoff")
    int deleteExpiredBefore(@Param("cutoff") Instant cutoff);

    @Modifying
    @Query("delete from EmailVerification v where v.memberId = :memberId")
    int deleteByMember(@Param("memberId") Long memberId);
}
