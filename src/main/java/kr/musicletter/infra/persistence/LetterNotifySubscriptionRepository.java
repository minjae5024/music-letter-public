package kr.musicletter.infra.persistence;

import java.util.Optional;
import kr.musicletter.domain.LetterNotifySubscription;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LetterNotifySubscriptionRepository extends JpaRepository<LetterNotifySubscription, Long> {

    Optional<LetterNotifySubscription> findByLetterId(Long letterId);

    Optional<LetterNotifySubscription> findByUnsubscribeToken(String unsubscribeToken);
}
