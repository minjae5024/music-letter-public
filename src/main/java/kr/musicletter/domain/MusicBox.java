package kr.musicletter.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import org.hibernate.annotations.DynamicUpdate;

/**
 * 뮤직박스. 한 회원이 여러 개를 가질 수 있다.
 * 봉인은 날짜 봉인만 있다. SEALED 판정은 저장된 상태가 아니라 시각으로 계산한다.
 * 바뀐 열만 쓰고(@DynamicUpdate) 버전을 확인한다(@Version). 공개 곡 수는 엔티티가 아니라
 * MusicBoxRepository.adjustPublishedCount 의 원자적 UPDATE 로만 바꾼다(낡은 값으로 letter_count 를 덮어쓰지 않게).
 * 주인은 편지 받기를 잠시 멈출 수 있고(pausedAt, 봉인 중에도), 관리자는 박스를 정지할 수 있다(suspendedAt).
 */
@Entity
@Table(name = "music_box")
@DynamicUpdate
public class MusicBox {

    public static final int TITLE_MAX = 30;
    public static final int DESCRIPTION_MAX = 80;
    public static final String SUSPENDED_MESSAGE = "운영 정책에 따라 닫힌 뮤직박스예요.";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long memberId;

    @Column(nullable = false, length = 8, columnDefinition = "CHAR(8)")
    private String slug;

    @Column(nullable = false, length = TITLE_MAX)
    private String title;

    @Column(length = DESCRIPTION_MAX)
    private String description;

    private Instant sealUntil;

    private Instant openedAt;

    private Instant pausedAt;

    private Instant suspendedAt;

    /** 마지막으로 보냈거나 예약한 새 편지 알림 시각(알림 묶음). */
    private Instant notifyLastAt;

    /** 모아 보낼 대기 알림(notification_outbox.id). 예약 시각은 notifyLastAt. */
    private Long notifyBatchId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private BoxStatus status;

    @Column(nullable = false)
    private int letterCount;

    @Column(nullable = false)
    private int publishedCount;

    private Instant deletedAt;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected MusicBox() {
    }

    public static MusicBox create(Long memberId, String slug, String title, String description, Instant sealUntil,
                                  Instant now) {
        MusicBox b = new MusicBox();
        b.memberId = memberId;
        b.slug = slug;
        b.title = title;
        b.description = description;
        b.sealUntil = sealUntil;
        b.status = BoxStatus.ACTIVE;
        b.createdAt = now;
        b.updatedAt = now;
        return b;
    }

    /** 봉인 날짜가 있고, 아직 열지 않았고, 날짜가 지나지 않았으면 봉인 중이다. */
    public boolean isSealed(Instant now) {
        return sealUntil != null && openedAt == null && now.isBefore(sealUntil);
    }

    public boolean isActive() {
        return status == BoxStatus.ACTIVE;
    }

    /** 관리자가 정지한 박스. 주인은 수신함을 볼 수 있지만 공개 페이지·보내기·카드는 410·404 다. */
    public boolean isSuspended() {
        return suspendedAt != null;
    }

    /** 밖에 보여도 되는 박스(활성이고 정지되지 않음). */
    public boolean isPublic() {
        return isActive() && !isSuspended();
    }

    /** 주인이 편지 받기를 멈춘 박스. 보내기 화면은 안내를 보이고 보내기를 막는다. */
    public boolean isPaused() {
        return pausedAt != null;
    }

    public boolean isOwnedBy(Long candidateMemberId) {
        return memberId != null && memberId.equals(candidateMemberId);
    }

    /** 새 편지의 n통째 번호. 행 잠금(SELECT ... FOR UPDATE) 안에서만 부른다. */
    public int nextSeq() {
        letterCount += 1;
        return letterCount;
    }

    public void rename(String newTitle, String newDescription, Instant now) {
        this.title = newTitle;
        this.description = newDescription;
        this.updatedAt = now;
    }

    public void changeSeal(Instant newSealUntil, Instant now) {
        if (!isSealed(now)) {
            throw new InvalidTransitionException("열리기 전인 박스만 여는 날을 바꿀 수 있어요.");
        }
        BoxSealPolicy.validate(newSealUntil, now, createdAt);
        this.sealUntil = newSealUntil;
        this.updatedAt = now;
    }

    /** 상태가 from → to 로 바뀔 때 공개 곡 수의 변화(-1·0·+1). 값은 저장소의 원자적 UPDATE 로 반영한다. */
    public static int publishedDelta(LetterStatus from, LetterStatus to) {
        if (from == LetterStatus.PUBLISHED && to != LetterStatus.PUBLISHED) {
            return -1;
        }
        if (from != LetterStatus.PUBLISHED && to == LetterStatus.PUBLISHED) {
            return 1;
        }
        return 0;
    }

    public void pause(Instant now) {
        if (pausedAt == null) {
            pausedAt = now;
            updatedAt = now;
        }
    }

    public void resume(Instant now) {
        if (pausedAt != null) {
            pausedAt = null;
            updatedAt = now;
        }
    }

    public void suspend(Instant now) {
        if (suspendedAt == null) {
            suspendedAt = now;
            updatedAt = now;
        }
    }

    public void unsuspend(Instant now) {
        if (suspendedAt != null) {
            suspendedAt = null;
            updatedAt = now;
        }
    }

    /** 새 편지 알림을 at 에 보냈거나 예약했다. batchId 는 모아 보낼 대기 알림(바로 보냈으면 null). */
    public void recordNotify(Instant at, Long batchId) {
        this.notifyLastAt = at;
        this.notifyBatchId = batchId;
    }

    /** 봉인이 열려 모아 보낼 알림을 취소했다. 다음 편지는 바로 알린다. */
    public void clearNotifyBatch() {
        this.notifyLastAt = null;
        this.notifyBatchId = null;
    }

    public void markDeleted(Instant now) {
        this.status = BoxStatus.DELETED;
        this.title = "";
        this.description = null;
        this.publishedCount = 0;
        this.deletedAt = now;
        this.updatedAt = now;
    }

    public void detachMember() {
        this.memberId = null;
    }

    /** 카드 캐시 버전. 내용이 바뀌면 값이 바뀐다. */
    public String cardVersion(Instant now) {
        return updatedAt.getEpochSecond() + "-" + letterCount + "-" + publishedCount + "-" + (isSealed(now) ? "s" : "o");
    }

    public Long getId() {
        return id;
    }

    public Long getMemberId() {
        return memberId;
    }

    public String getSlug() {
        return slug;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public Instant getSealUntil() {
        return sealUntil;
    }

    public Instant getOpenedAt() {
        return openedAt;
    }

    public Instant getPausedAt() {
        return pausedAt;
    }

    public Instant getSuspendedAt() {
        return suspendedAt;
    }

    public Instant getNotifyLastAt() {
        return notifyLastAt;
    }

    public Long getNotifyBatchId() {
        return notifyBatchId;
    }

    public BoxStatus getStatus() {
        return status;
    }

    public int getLetterCount() {
        return letterCount;
    }

    public int getPublishedCount() {
        return publishedCount;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public long getVersion() {
        return version;
    }
}
