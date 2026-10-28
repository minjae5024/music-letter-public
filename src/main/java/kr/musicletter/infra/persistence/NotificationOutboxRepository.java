package kr.musicletter.infra.persistence;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import kr.musicletter.domain.NotificationOutbox;
import kr.musicletter.domain.OutboxEnums.OutboxChannel;
import kr.musicletter.domain.OutboxEnums.OutboxStatus;
import kr.musicletter.domain.OutboxEnums.OutboxType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface NotificationOutboxRepository extends JpaRepository<NotificationOutbox, Long> {

    boolean existsByDedupeKey(String dedupeKey);

    /**
     * 워커가 결과를 기록할 때 행을 잠그고 최신 값으로 읽는다. 잠그지 않은 스냅숏 읽기로 저장하면 그사이 커밋된
     * 탈퇴의 정리(받는 주소·내용 비우기)를 옛 값으로 덮어쓴다(엔티티 저장은 모든 칸을 UPDATE 한다).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from NotificationOutbox o where o.id = :id")
    Optional<NotificationOutbox> findByIdForUpdate(@Param("id") Long id);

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

    /**
     * 아직 요약에 묶이지 않은 알림 전부(날짜 창 없음: 재시작으로 놓친 날의 것도 다음 요약에 들어간다).
     * 잠그고 읽는다: 그사이 탈퇴가 취소·비운 행을 스냅숏 값으로 다시 DIGESTED 로 덮어쓰지 않게, 탈퇴가 먼저면 기다렸다가 뺀다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from NotificationOutbox o where o.status = :status and o.type in :types "
            + "and o.memberId is not null order by o.memberId, o.id")
    List<NotificationOutbox> findForDigest(@Param("status") OutboxStatus status,
                                           @Param("types") Collection<OutboxType> types);

    /** 탈퇴: 아직 보내지 않은 알림(대기·요약 대기)을 취소한다. */
    @Modifying
    @Query("update NotificationOutbox o set o.status = :cancelled, o.lastError = 'member deleted' "
            + "where o.memberId = :memberId and o.status in :open")
    int cancelOpenForMember(@Param("memberId") Long memberId, @Param("open") Collection<OutboxStatus> open,
                            @Param("cancelled") OutboxStatus cancelled);

    /**
     * 탈퇴: 그 회원의 알림 행 전부(보낸 기록 포함)에서 받는 주소와 내용(박스 제목·노래·인증 링크 등)을 비운다.
     * 행 자체는 발송 통계를 위해 보관 기간(30일)까지 남는다.
     */
    @Modifying
    @Query(value = "UPDATE notification_outbox SET recipient = NULL, payload = JSON_OBJECT() WHERE member_id = :memberId",
            nativeQuery = true)
    int scrubForMember(@Param("memberId") Long memberId);

    /**
     * 메일을 끈 동안(ML_MAIL_MODE=disabled) 요약을 기다리던 메일을 취소한다. 요약은 날짜 창 없이 남은 것을 모두 묶으므로,
     * 그대로 두면 메일을 다시 켠 날 지난 날의 편지가 "오늘 도착한 편지"로 나간다.
     */
    @Modifying
    @Query("update NotificationOutbox o set o.status = :cancelled, o.lastError = 'mail disabled' "
            + "where o.channel = :channel and o.status = :skipped")
    int cancelSkippedDigest(@Param("channel") OutboxChannel channel, @Param("skipped") OutboxStatus skipped,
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
