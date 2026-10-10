package kr.musicletter.infra.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import kr.musicletter.domain.SenderBan;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SenderBanRepository extends JpaRepository<SenderBan, Long> {

    Optional<SenderBan> findBySenderTokenHash(String senderTokenHash);

    boolean existsBySenderTokenHashAndExpiresAtAfter(String senderTokenHash, Instant now);

    List<SenderBan> findByExpiresAtAfterOrderByCreatedAtDesc(Instant now, Pageable pageable);

    @Modifying
    @Query("delete from SenderBan b where b.expiresAt <= :now")
    int purgeExpired(@Param("now") Instant now);
}
