package kr.musicletter.infra.persistence;

import java.time.Instant;
import java.util.Optional;
import kr.musicletter.domain.LetterNotifySubscription;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LetterNotifySubscriptionRepository extends JpaRepository<LetterNotifySubscription, Long> {

    Optional<LetterNotifySubscription> findByLetterId(Long letterId);

    Optional<LetterNotifySubscription> findByUnsubscribeToken(String unsubscribeToken);

    @Modifying
    @Query("delete from LetterNotifySubscription s where s.createdAt < :cutoff")
    int deleteCreatedBefore(@Param("cutoff") Instant cutoff);
}
