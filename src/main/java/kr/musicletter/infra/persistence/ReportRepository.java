package kr.musicletter.infra.persistence;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import kr.musicletter.domain.Report;
import kr.musicletter.domain.ReportEnums.ReportStatus;
import kr.musicletter.domain.ReportEnums.ReporterType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReportRepository extends JpaRepository<Report, Long> {

    List<Report> findByStatusOrderByCreatedAtAsc(ReportStatus status, Pageable pageable);

    List<Report> findAllByOrderByCreatedAtDesc(Pageable pageable);

    List<Report> findByStatusAndCreatedAtBeforeOrderByCreatedAtAsc(ReportStatus status, Instant before,
                                                                   Pageable pageable);

    long countByStatus(ReportStatus status);

    long countBySenderTokenHash(String senderTokenHash);

    List<Report> findByLetterIdOrderByCreatedAtDesc(Long letterId);

    boolean existsByLetterIdAndReporterType(Long letterId, ReporterType reporterType);

    long countByLetterIdAndStatus(Long letterId, ReportStatus status);

    /** 30일 규칙: 신고에 복사해 둔 유튜브 영상 ID는 cutoff 전에 접수한 신고부터 지운다(신고 기록 자체는 1년 둔다). */
    @Modifying
    @Query("update Report r set r.videoId = null where r.videoId is not null and r.createdAt < :cutoff")
    int purgeVideoIds(@Param("cutoff") Instant cutoff);

    /**
     * 편지의 처리 전 신고를 잠금 읽기(FOR SHARE)로 가져온다. 편지 행을 잠근 뒤에 부른다.
     * MySQL REPEATABLE READ 의 일반 SELECT 는 트랜잭션의 첫 읽기 때 만든 스냅샷을 보므로, 편지 잠금을 기다리는 동안
     * 다른 회원이 커밋한 신고를 놓친다. 잠금 읽기는 커밋된 최신 행을 본다.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    List<Report> findByLetterIdAndReporterTypeAndStatus(Long letterId, ReporterType reporterType, ReportStatus status);

    @Modifying
    @Query("update Report r set r.reporterMemberId = null where r.reporterMemberId = :memberId")
    int clearReporter(@Param("memberId") Long memberId);

    @Modifying
    @Query("delete from Report r where r.createdAt < :cutoff")
    int deleteCreatedBefore(@Param("cutoff") Instant cutoff);
}
