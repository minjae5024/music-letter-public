package kr.musicletter.infra.persistence;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.LetterStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LetterRepository extends JpaRepository<Letter, Long> {

    Optional<Letter> findByPublicId(String publicId);

    Optional<Letter> findBySubmitKey(String submitKey);

    /** 편지의 박스 ID. 박스를 먼저 잠그려고 엔티티 없이 값만 읽는다(박스 ID 는 바뀌지 않는다). */
    @Query("select l.boxId from Letter l where l.id = :id")
    Optional<Long> findBoxIdById(@Param("id") Long id);

    /** 발신자 차단 때 숨길 편지(박스들을 잠근 뒤, id 순서로 잠근다). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from Letter l where l.boxId in :boxIds and l.senderTokenHash = :hash and l.status in :statuses "
            + "order by l.id")
    List<Letter> lockBySenderInBoxes(@Param("boxIds") Collection<Long> boxIds, @Param("hash") String hash,
                                     @Param("statuses") Collection<LetterStatus> statuses);

    /** 오늘 들어온 편지 모두 숨기기(박스를 잠근 뒤, id 순서로 잠근다). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from Letter l where l.boxId = :boxId and l.createdAt >= :since and l.status in :statuses "
            + "order by l.id")
    List<Letter> lockArrivedSince(@Param("boxId") Long boxId, @Param("since") Instant since,
                                  @Param("statuses") Collection<LetterStatus> statuses);

    /** 관리 화면: 박스의 편지(지운 편지 포함, 최근 순). */
    Page<Letter> findByBoxIdOrderByIdDesc(Long boxId, Pageable pageable);

    @Query("select l.publicId from Letter l where l.boxId in :boxIds")
    List<String> findPublicIdsByBoxIdIn(@Param("boxIds") Collection<Long> boxIds);

    /** 처음 읽을 때만 1(여러 탭에서 동시에 열어도 발신자 알림은 한 번). */
    @Modifying
    @Query("update Letter l set l.readAt = :now where l.id = :id and l.readAt is null")
    int markRead(@Param("id") Long id, @Param("now") Instant now);

    Page<Letter> findByBoxIdAndStatusInOrderByCreatedAtDescIdDesc(Long boxId, Collection<LetterStatus> statuses,
                                                            Pageable pageable);

    Page<Letter> findByBoxIdAndStatusOrderByPublishedAtDescIdDesc(Long boxId, LetterStatus status, Pageable pageable);

    List<Letter> findTop4ByBoxIdAndStatusOrderByPublishedAtDescIdDesc(Long boxId, LetterStatus status);

    long countByBoxIdAndStatusIn(Long boxId, Collection<LetterStatus> statuses);

    long countByBoxIdAndReadAtIsNullAndStatusIn(Long boxId, Collection<LetterStatus> statuses);

    List<Letter> findByBoxIdAndStatusNot(Long boxId, LetterStatus status);

    @Query("select l.createdAt from Letter l where l.boxId = :boxId and l.status <> :deleted order by l.createdAt desc")
    List<Instant> findArrivalTimes(@Param("boxId") Long boxId, @Param("deleted") LetterStatus deleted,
                                   Pageable pageable);

    boolean existsBySenderTokenHashAndCreatedAtAfter(String senderTokenHash, Instant after);

    long countBySenderTokenHash(String senderTokenHash);

    @Query("select l from Letter l where l.boxId in :boxIds and l.senderTokenHash = :hash and l.status in :statuses")
    List<Letter> findBySenderInBoxes(@Param("boxIds") Collection<Long> boxIds, @Param("hash") String hash,
                                     @Param("statuses") Collection<LetterStatus> statuses);

    /**
     * 정보가 오래된 영상 편지의 서로 다른 영상 ID(직접 적은 노래는 유튜브 데이터가 없어 대상이 아니다). 영상 ID 순서로
     * afterVideoId 다음부터 읽는다: 영상을 찾지 못한 편지는 받은 시각을 바꾸지 않으므로, 한 번 실행 안에서 같은 영상을
     * 다시 읽지 않게 영상 ID 로 넘어간다. 갱신 비용이 편지 수가 아니라 서로 다른 영상 수를 따르게 한다.
     */
    @Query("select distinct l.videoId from Letter l where l.status <> :deleted and l.videoId is not null "
            + "and (l.snapshotFetchedAt is null or l.snapshotFetchedAt < :cutoff) and l.videoId > :afterVideoId "
            + "order by l.videoId asc")
    List<String> findStaleVideoIds(@Param("cutoff") Instant cutoff, @Param("deleted") LetterStatus deleted,
                                   @Param("afterVideoId") String afterVideoId, Pageable pageable);

    /** 그 영상들을 담은 지우지 않은 편지의 [id, 영상 ID], id 순서(오래되지 않은 편지도 함께 맞춘다). */
    @Query("select l.id, l.videoId from Letter l where l.videoId in :videoIds and l.status <> :deleted order by l.id asc")
    List<Object[]> findIdsByVideoIds(@Param("videoIds") Collection<String> videoIds,
                                     @Param("deleted") LetterStatus deleted);

    /**
     * 영상 정보 갱신(30일 규칙). 같은 영상을 담은 편지들(ids)에 한 번 받은 정보를 넣는다. 영상 정보 칸만 바꾸는 UPDATE 라
     * 그사이 바뀐 상태·메시지를 덮어쓰지 않고, 지운 편지에는 쓰지 않는다(지운 내용을 되살리지 않게).
     */
    @Modifying
    @Query("update Letter l set l.videoTitle = :title, l.channelTitle = :channel, l.thumbnailUrl = :thumb, "
            + "l.thumbnailLargeUrl = :large, l.durationSeconds = :duration, l.embeddable = :embeddable, "
            + "l.snapshotFetchedAt = :now where l.id in :ids and l.status <> :deleted")
    int refreshSnapshots(@Param("ids") Collection<Long> ids, @Param("title") String title,
                         @Param("channel") String channel, @Param("thumb") String thumbnailUrl,
                         @Param("large") String thumbnailLargeUrl, @Param("duration") Integer durationSeconds,
                         @Param("embeddable") Boolean embeddable, @Param("now") Instant now,
                         @Param("deleted") LetterStatus deleted);

    /**
     * 갱신 때 영상을 찾지 못함(Letter.markUnavailable 과 같은 칸). 지운 편지에는 쓰지 않는다. 받은 시각은 그대로 두어
     * 영상이 돌아오지 않으면 마지막으로 받은 때부터 30일 안에 purgeVideoData 가 영상 ID까지 지운다.
     */
    @Modifying
    @Query("update Letter l set l.embeddable = false, l.videoTitle = null, l.channelTitle = null, "
            + "l.thumbnailUrl = null, l.thumbnailLargeUrl = null, l.durationSeconds = null "
            + "where l.id in :ids and l.status <> :deleted")
    int markSnapshotsUnavailable(@Param("ids") Collection<Long> ids, @Param("deleted") LetterStatus deleted);

    /** 30일 규칙: cutoff 전에 받은 뒤 다시 받지 못한 영상 정보가 남은 편지(지운 편지 포함). */
    @Query("select l from Letter l where l.videoId is not null "
            + "and (l.snapshotFetchedAt is null or l.snapshotFetchedAt < :cutoff) order by l.id asc")
    List<Letter> findVideoDataToPurge(@Param("cutoff") Instant cutoff, Pageable pageable);

    /** 영상 ID와 영상 정보를 모두 지운다. 편지는 "영상 정보를 지운 편지"(Letter.videoExpired)로 남는다. */
    @Modifying
    @Query("update Letter l set l.videoId = null, l.videoTitle = null, l.channelTitle = null, l.thumbnailUrl = null, "
            + "l.thumbnailLargeUrl = null, l.durationSeconds = null, l.embeddable = null, l.snapshotFetchedAt = null "
            + "where l.id in :ids")
    int purgeVideoData(@Param("ids") Collection<Long> ids);

    /**
     * 탈퇴: 박스들의 편지를 한 번에 지운다(Letter.delete 와 같은 칸을 비운다). UPDATE 는 현재 값을 읽으므로
     * 트랜잭션이 시작된 뒤 도착한 편지도 빠지지 않는다. 박스를 먼저 잠근 뒤 부른다.
     */
    @Modifying(flushAutomatically = true)
    @Query("update Letter l set l.status = :deleted, l.message = null, l.nickname = null, l.songTitle = null, "
            + "l.songArtist = null, l.videoTitle = null, l.channelTitle = null, l.thumbnailUrl = null, "
            + "l.thumbnailLargeUrl = null, l.publishedAt = null, l.deletedAt = :now "
            + "where l.boxId in :boxIds and l.status <> :deleted")
    int deleteAllInBoxes(@Param("boxIds") Collection<Long> boxIds, @Param("deleted") LetterStatus deleted,
                         @Param("now") Instant now);

    /** findStaleSnapshots 와 같은 조건의 개수(갱신 실패 경보·일일 요약). */
    @Query("select count(l) from Letter l where l.status <> :deleted and l.videoId is not null "
            + "and (l.snapshotFetchedAt is null or l.snapshotFetchedAt < :cutoff)")
    long countStaleSnapshots(@Param("cutoff") Instant cutoff, @Param("deleted") LetterStatus deleted);

    @Query("select count(distinct l.boxId) from Letter l where l.videoId = :videoId and l.createdAt > :after")
    long countDistinctBoxesForVideoSince(@Param("videoId") String videoId, @Param("after") Instant after);

    @Query("select l from Letter l where l.status = :status and l.adminBlockUntil is not null "
            + "and l.adminBlockUntil < :cutoff order by l.adminBlockUntil asc")
    List<Letter> findAdminBlocksExpiringBefore(@Param("status") LetterStatus status, @Param("cutoff") Instant cutoff);

    /**
     * 발신 IP 해시·UA 가 남은, cutoff 전에 온 편지 id(afterId 다음부터 id 순서). 잠그지 않고 읽는다.
     * 90일 지난 편지의 IP 해시·UA 는 지운다(발신자 구분 해시는 차단 기능 때문에 편지와 함께 둔다).
     */
    @Query("select l.id from Letter l where l.createdAt < :cutoff and l.id > :afterId "
            + "and (l.senderIpHash is not null or l.senderUa is not null) order by l.id asc")
    List<Long> findIdsWithSenderNetworkInfo(@Param("cutoff") Instant cutoff, @Param("afterId") long afterId,
                                            Pageable pageable);

    @Modifying
    @Query("update Letter l set l.senderIpHash = null, l.senderUa = null where l.id in :ids")
    int clearSenderNetworkInfo(@Param("ids") Collection<Long> ids);

    /** 삭제된 지 90일 지난 행을 지운다(해시도 함께 사라진다). */
    @Modifying
    @Query("delete from Letter l where l.status = :deleted and l.deletedAt < :cutoff")
    int purgeDeleted(@Param("deleted") LetterStatus deleted, @Param("cutoff") Instant cutoff);
}
