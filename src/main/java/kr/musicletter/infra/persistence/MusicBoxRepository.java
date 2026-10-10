package kr.musicletter.infra.persistence;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import kr.musicletter.domain.BoxStatus;
import kr.musicletter.domain.MusicBox;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MusicBoxRepository extends JpaRepository<MusicBox, Long> {

    Optional<MusicBox> findBySlug(String slug);

    boolean existsBySlug(String slug);

    List<MusicBox> findByMemberIdAndStatusOrderByCreatedAtDesc(Long memberId, BoxStatus status);

    List<MusicBox> findByMemberId(Long memberId);

    long countByMemberIdAndStatus(Long memberId, BoxStatus status);

    long countByStatus(BoxStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from MusicBox b where b.id = :id")
    Optional<MusicBox> findByIdForUpdate(@Param("id") Long id);

    /** 회원의 박스 ID(잠그기 전에 엔티티를 읽어 두지 않으려고 ID만 받는다). id 순서. */
    @Query("select b.id from MusicBox b where b.memberId = :memberId order by b.id")
    List<Long> findIdsByMemberId(@Param("memberId") Long memberId);

    @Query("select b.id from MusicBox b where b.memberId = :memberId and b.status = :status order by b.id")
    List<Long> findIdsByMemberIdAndStatus(@Param("memberId") Long memberId, @Param("status") BoxStatus status);

    @Query("select b.id from MusicBox b where b.slug = :slug")
    Optional<Long> findIdBySlug(@Param("slug") String slug);

    /**
     * 공개 곡 수를 원자적으로 더하고 뺀다(0 아래로는 내려가지 않는다). 엔티티 버전은 올리지 않고,
     * 같은 트랜잭션의 박스 엔티티는 이 열을 쓰지 않으므로(@DynamicUpdate) 낡은 값으로 덮어쓰지 않는다.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = "UPDATE music_box SET published_count = GREATEST(CAST(published_count AS SIGNED) + :delta, 0) "
            + "WHERE id = :id", nativeQuery = true)
    int adjustPublishedCount(@Param("id") Long id, @Param("delta") int delta);

    /** 순번 충돌 뒤 자가 복구: letter_count 를 그 박스 편지의 가장 큰 순번에 맞춘다. 늘리기만 한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "UPDATE music_box b SET b.letter_count = (SELECT COALESCE(MAX(l.seq_no), 0) FROM letter l "
            + "WHERE l.box_id = :id) WHERE b.id = :id AND b.letter_count < (SELECT COALESCE(MAX(l2.seq_no), 0) "
            + "FROM letter l2 WHERE l2.box_id = :id)", nativeQuery = true)
    int resyncLetterCount(@Param("id") Long id);

    @Query("select b.id from MusicBox b where b.sealUntil <= :now and b.openedAt is null and b.status = :status")
    List<Long> findDueSealIds(@Param("now") Instant now, @Param("status") BoxStatus status, Pageable page);

    /** 봉인 개봉. 영향 행이 1일 때만 개봉 알림을 만든다(멱등). 모아 보낼 새 편지 알림 자리도 비운다. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update MusicBox b set b.openedAt = :now, b.updatedAt = :now, b.notifyLastAt = null, "
            + "b.notifyBatchId = null where b.id = :id and b.openedAt is null and b.sealUntil is not null")
    int markOpened(@Param("id") Long id, @Param("now") Instant now);
}
