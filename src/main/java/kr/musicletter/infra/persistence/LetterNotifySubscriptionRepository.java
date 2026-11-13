package kr.musicletter.infra.persistence;

import java.util.Collection;
import java.util.Optional;
import kr.musicletter.domain.LetterNotifySubscription;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LetterNotifySubscriptionRepository extends JpaRepository<LetterNotifySubscription, Long> {

    Optional<LetterNotifySubscription> findByLetterId(Long letterId);

    Optional<LetterNotifySubscription> findByUnsubscribeToken(String unsubscribeToken);

    /** 지운 편지의 "열면 알림" 신청(발신자 이메일)을 지운다. 편지를 지우는 트랜잭션 안에서 부른다. */
    @Modifying
    @Query("DELETE FROM LetterNotifySubscription s WHERE s.letterId IN :letterIds")
    int deleteByLetterIds(@Param("letterIds") Collection<Long> letterIds);

    /** 박스를 지우거나 탈퇴할 때: 그 박스들에 온 편지의 신청을 모두 지운다. */
    @Modifying
    @Query(value = "DELETE s FROM letter_notify_subscription s JOIN letter l ON l.id = s.letter_id "
            + "WHERE l.box_id IN (:boxIds)", nativeQuery = true)
    int deleteByBoxIds(@Param("boxIds") Collection<Long> boxIds);
}
