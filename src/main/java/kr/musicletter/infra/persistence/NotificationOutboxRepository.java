package kr.musicletter.infra.persistence;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import kr.musicletter.domain.NotificationOutbox;
import kr.musicletter.domain.OutboxEnums.OutboxStatus;
import kr.musicletter.domain.OutboxEnums.OutboxType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface NotificationOutboxRepository extends JpaRepository<NotificationOutbox, Long> {

    boolean existsByDedupeKey(String dedupeKey);

    /** 보낼 차례가 된 알림을 잠그고 ID만 가져온다(다른 워커는 건너뛴다). */
    @Query(value = "SELECT id FROM notification_outbox WHERE status = 'PENDING' AND next_attempt_at <= :now "
            + "ORDER BY id LIMIT :limit FOR UPDATE SKIP LOCKED", nativeQuery = true)
    List<Long> lockDueIds(@Param("now") Instant now, @Param("limit") int limit);

    /** 처리 중 표시(리스). 워커가 죽으면 리스가 끝난 뒤 다시 집힌다. */
    @Modifying
    @Query("update NotificationOutbox o set o.nextAttemptAt = :leaseUntil where o.id in :ids")
    int lease(@Param("ids") Collection<Long> ids, @Param("leaseUntil") Instant leaseUntil);

    /**
     * 모아 보낼 새 편지 알림에 한 통을 더한다. 아직 보낼 때가 안 된 대기 알림일 때만 1.
     * 워커가 집으면 next_attempt_at 이 리스 만료(5분 뒤)로 밀리므로 scheduledBy(예약 시각 + 여유)로 가린다
     * (보내는 중인 알림에 더하면 그 통은 알림에서 빠진다). 0 이면 이미 나갔거나 보내는 중이거나 취소된 것이라 새 알림을 만든다.
     */
    @Modifying
    @Query(value = "UPDATE notification_outbox SET payload = JSON_SET(payload, '$.count', "
            + "CAST(JSON_EXTRACT(payload, '$.count') AS UNSIGNED) + 1) "
            + "WHERE id = :id AND status = 'PENDING' AND next_attempt_at > :now "
            + "AND next_attempt_at <= :scheduledBy", nativeQuery = true)
    int addToBatch(@Param("id") Long id, @Param("now") Instant now, @Param("scheduledBy") Instant scheduledBy);

    /**
     * 대기 알림 하나를 취소한다(봉인이 열려 모아 보낼 알림이 필요 없어졌을 때). 워커가 이미 집어 보내는 중이면
     * 워커가 보낸 뒤 SENT 로 덮어쓴다(한 번 더 가는 것뿐이다).
     */
    @Modifying
    @Query("update NotificationOutbox o set o.status = :cancelled, o.lastError = :reason "
            + "where o.id = :id and o.status = :pending")
    int cancelPending(@Param("id") Long id, @Param("reason") String reason, @Param("pending") OutboxStatus pending,
                      @Param("cancelled") OutboxStatus cancelled);

    long countByStatus(OutboxStatus status);

    List<NotificationOutbox> findByStatusOrderByIdDesc(OutboxStatus status, Pageable pageable);

    /** 아직 요약에 묶이지 않은 알림 전부(날짜 창 없음: 재시작으로 놓친 날의 것도 다음 요약에 들어간다). */
    @Query("select o from NotificationOutbox o where o.status = :status and o.type in :types "
            + "and o.memberId is not null order by o.memberId, o.id")
    List<NotificationOutbox> findForDigest(@Param("status") OutboxStatus status,
                                           @Param("types") Collection<OutboxType> types);

    @Modifying
    @Query("update NotificationOutbox o set o.status = :cancelled, o.lastError = 'member deleted' "
            + "where o.memberId = :memberId and o.status = :pending")
    int cancelPendingForMember(@Param("memberId") Long memberId, @Param("pending") OutboxStatus pending,
                               @Param("cancelled") OutboxStatus cancelled);

    /** 알림용 이메일을 지운 회원의 대기 중인 메일(인증 메일 등)을 취소하고 받는 주소도 비운다. */
    @Modifying
    @Query("update NotificationOutbox o set o.status = :cancelled, o.lastError = 'email removed', o.recipient = null "
            + "where o.memberId = :memberId and o.type = :type and o.status = :pending")
    int cancelPendingOfType(@Param("memberId") Long memberId, @Param("type") OutboxType type,
                            @Param("pending") OutboxStatus pending, @Param("cancelled") OutboxStatus cancelled);

    @Modifying
    @Query("delete from NotificationOutbox o where o.status in :statuses and o.createdAt < :cutoff")
    int purge(@Param("statuses") Collection<OutboxStatus> statuses, @Param("cutoff") Instant cutoff);
}
