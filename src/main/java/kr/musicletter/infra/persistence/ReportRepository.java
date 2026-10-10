package kr.musicletter.infra.persistence;

import java.time.Instant;
import java.util.List;
import kr.musicletter.domain.Report;
import kr.musicletter.domain.ReportEnums.ReportStatus;
import kr.musicletter.domain.ReportEnums.ReporterType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReportRepository extends JpaRepository<Report, Long> {

    List<Report> findByStatusOrderByCreatedAtAsc(ReportStatus status, Pageable pageable);

    List<Report> findAllByOrderByCreatedAtDesc(Pageable pageable);

    long countByStatus(ReportStatus status);

    long countBySenderTokenHash(String senderTokenHash);

    List<Report> findByLetterIdOrderByCreatedAtDesc(Long letterId);

    boolean existsByLetterIdAndReporterType(Long letterId, ReporterType reporterType);

    @Modifying
    @Query("update Report r set r.reporterMemberId = null where r.reporterMemberId = :memberId")
    int clearReporter(@Param("memberId") Long memberId);

    @Modifying
    @Query("delete from Report r where r.createdAt < :cutoff")
    int deleteCreatedBefore(@Param("cutoff") Instant cutoff);
}
