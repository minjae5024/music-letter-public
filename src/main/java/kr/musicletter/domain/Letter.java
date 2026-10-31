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
import java.time.Duration;
import java.time.Instant;
import org.hibernate.annotations.DynamicUpdate;

/**
 * 편지 한 통: 노래 + 100자 메시지 + 익명/별명.
 * 노래는 발신자가 직접 적은 제목·가수(songTitle·songArtist, 기본)이거나 검색·링크로 고른 유튜브 영상(videoId + 영상 정보)이다.
 * 발신자 원값(IP·쿠키)은 없고 해시만 둔다. 삭제하면 내용은 즉시 비우고 해시는 90일 뒤 행과 함께 지운다.
 * 바뀐 열만 쓰고 버전을 확인한다. 상태를 바꿀 때는 박스 행을 먼저 잠그고 편지를 잠금 읽기로 가져온다(LetterLocks).
 */
@Entity
@Table(name = "letter")
@DynamicUpdate
public class Letter {

    public static final int MESSAGE_MAX = 100;
    public static final int NICKNAME_MAX = 20;
    /** 직접 적는 노래 제목·가수의 최대 글자 수. */
    public static final int SONG_TITLE_MAX = 60;
    public static final int SONG_ARTIST_MAX = 40;
    /** 유튜브 비인가 데이터 30일 규칙보다 앞서 갱신·대체하는 기준. */
    public static final Duration SNAPSHOT_STALE_AFTER = Duration.ofDays(25);
    public static final Duration SNAPSHOT_EXPIRES_AFTER = Duration.ofDays(30);
    /**
     * 이 시간 안에 다시 받지 못한 영상 정보는 영상 ID까지 지운다(SnapshotRefreshService, 매일 한 번). 잡이 하루 한 번 돌아
     * 하루 늦게 지워질 수 있으므로 30일보다 하루 앞에서 자른다.
     */
    public static final Duration SNAPSHOT_PURGE_AFTER = Duration.ofDays(29);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 26, columnDefinition = "CHAR(26)")
    private String publicId;

    @Column(nullable = false)
    private Long boxId;

    @Column(nullable = false)
    private int seqNo;

    @Column(nullable = false, length = 36, columnDefinition = "CHAR(36)")
    private String submitKey;

    /** 검색·링크로 고른 영상. 직접 적은 편지는 null. */
    @Column(length = 11, columnDefinition = "CHAR(11)")
    private String videoId;

    /** 발신자가 직접 적은 노래 제목. 영상 편지는 null. 유튜브 데이터가 아니라 30일 규칙 대상이 아니다. */
    @Column(length = 100)
    private String songTitle;

    /** 직접 적은 가수(선택). */
    @Column(length = 100)
    private String songArtist;

    @Column(length = 200)
    private String videoTitle;

    @Column(length = 100)
    private String channelTitle;

    @Column(length = 300)
    private String thumbnailUrl;

    @Column(length = 300)
    private String thumbnailLargeUrl;

    private Integer durationSeconds;

    private Boolean embeddable;

    private Instant snapshotFetchedAt;

    @Column(length = MESSAGE_MAX)
    private String message;

    @Column(length = NICKNAME_MAX)
    private String nickname;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private LetterSource source;

    @Column(length = 64, columnDefinition = "CHAR(64)")
    private String senderTokenHash;

    @Column(length = 64, columnDefinition = "CHAR(64)")
    private String senderIpHash;

    @Column(length = 200)
    private String senderUa;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private LetterStatus status;

    private Instant readAt;
    private Instant publishedAt;
    private Instant hiddenAt;
    private Instant adminBlockUntil;
    /** 공개 신고로 공개가 자동 취소된 시각('검토 중'). 값이 있는 동안 주인은 다시 공개할 수 없다. */
    private Instant reviewHoldAt;
    private Instant deletedAt;

    @Column(nullable = false)
    private Instant createdAt;

    @Version
    private long version;

    protected Letter() {
    }

    public static Letter receive(String publicId, Long boxId, int seqNo, String submitKey, VideoSnapshot video,
                                 String message, String nickname, LetterSource source, String senderTokenHash,
                                 String senderIpHash, String senderUa, Instant now) {
        Letter l = new Letter();
        l.publicId = publicId;
        l.boxId = boxId;
        l.seqNo = seqNo;
        l.submitKey = submitKey;
        l.videoId = video.videoId();
        l.applySnapshot(video, now);
        l.message = message;
        l.nickname = nickname;
        l.source = source;
        l.senderTokenHash = senderTokenHash;
        l.senderIpHash = senderIpHash;
        l.senderUa = senderUa;
        l.status = LetterStatus.RECEIVED;
        l.createdAt = now;
        return l;
    }

    /** 노래를 직접 적어 보낸 편지(영상 없음). 가수는 비어 있을 수 있다. */
    public static Letter receiveText(String publicId, Long boxId, int seqNo, String submitKey, String songTitle,
                                     String songArtist, String message, String nickname, String senderTokenHash,
                                     String senderIpHash, String senderUa, Instant now) {
        Letter l = new Letter();
        l.publicId = publicId;
        l.boxId = boxId;
        l.seqNo = seqNo;
        l.submitKey = submitKey;
        l.songTitle = songTitle;
        l.songArtist = songArtist;
        l.message = message;
        l.nickname = nickname;
        l.source = LetterSource.TEXT;
        l.senderTokenHash = senderTokenHash;
        l.senderIpHash = senderIpHash;
        l.senderUa = senderUa;
        l.status = LetterStatus.RECEIVED;
        l.createdAt = now;
        return l;
    }

    private void transition(LetterStatus next) {
        if (!status.canTransitionTo(next)) {
            throw new InvalidTransitionException("지금은 이 편지를 그렇게 바꿀 수 없어요. 새로고침해 주세요.");
        }
        status = next;
    }

    public void publish(Instant now) {
        if (reviewHoldAt != null) {
            throw new InvalidTransitionException("신고가 들어와 운영자가 확인하고 있어요. 확인이 끝날 때까지 공개할 수 없어요.");
        }
        transition(LetterStatus.PUBLISHED);
        publishedAt = now;
    }

    public void unpublish() {
        if (status != LetterStatus.PUBLISHED) {
            throw new InvalidTransitionException("공개된 편지가 아니에요.");
        }
        transition(LetterStatus.RECEIVED);
        publishedAt = null;
    }

    /**
     * 공개 신고로 공개를 자동으로 멈춘다. 받은 상태로 돌리고 '검토 중'으로 표시해, 운영자가 정할 때까지 주인이 다시 공개하지 못한다.
     */
    public void holdForReview(Instant now) {
        if (status != LetterStatus.PUBLISHED) {
            throw new InvalidTransitionException("공개된 편지가 아니에요.");
        }
        transition(LetterStatus.RECEIVED);
        publishedAt = null;
        reviewHoldAt = now;
    }

    /** 운영자가 신고를 모두 기각했다. 주인이 다시 공개할 수 있다. */
    public void releaseReviewHold() {
        reviewHoldAt = null;
    }

    public boolean isUnderReview() {
        return reviewHoldAt != null;
    }

    /** 주인·신고로 숨긴다. 관리자가 조치한 편지는 숨길 수 없다(조치를 푸는 것은 adminRestore 만). */
    public void hide(Instant now) {
        if (status == LetterStatus.ADMIN_BLOCKED) {
            throw new InvalidTransitionException("지금은 이 편지를 그렇게 바꿀 수 없어요. 새로고침해 주세요.");
        }
        transition(LetterStatus.HIDDEN);
        hiddenAt = now;
        publishedAt = null;
    }

    public void unhide() {
        if (status != LetterStatus.HIDDEN) {
            throw new InvalidTransitionException("숨긴 편지가 아니에요.");
        }
        transition(LetterStatus.RECEIVED);
        hiddenAt = null;
    }

    /** 관리자 조치. until 이 null 이면 무기한 숨김, 값이 있으면 임시조치(30일). */
    public void adminBlock(Instant until) {
        transition(LetterStatus.ADMIN_BLOCKED);
        adminBlockUntil = until;
        publishedAt = null;
        // 운영자가 결정했으므로 '검토 중'은 끝난다. 나중에 조치를 풀면 공개는 주인이 다시 정한다.
        reviewHoldAt = null;
    }

    /**
     * 관리자 조치를 푼다. 조치 전에 주인이 숨겼거나 수신자 신고로 숨겨진 편지(hiddenAt 있음)는 숨김으로,
     * 그 밖에는 받은 상태로 돌린다(공개는 주인이 다시 정한다).
     */
    public void adminRestore() {
        if (status != LetterStatus.ADMIN_BLOCKED) {
            throw new InvalidTransitionException("조치된 편지가 아니에요.");
        }
        transition(hiddenAt != null ? LetterStatus.HIDDEN : LetterStatus.RECEIVED);
        adminBlockUntil = null;
    }

    /** 내용은 즉시 비우고 해시·영상 ID·시각만 남긴다(90일 뒤 정리 잡이 행을 지운다). */
    public void delete(Instant now) {
        transition(LetterStatus.DELETED);
        message = null;
        nickname = null;
        songTitle = null;
        songArtist = null;
        videoTitle = null;
        channelTitle = null;
        thumbnailUrl = null;
        thumbnailLargeUrl = null;
        publishedAt = null;
        reviewHoldAt = null;
        deletedAt = now;
    }

    /** 처음 읽을 때만 true. */
    public boolean markRead(Instant now) {
        if (readAt == null) {
            readAt = now;
            return true;
        }
        return false;
    }

    /** 영상 정보를 넣는다. 받은 시각은 YouTube API 에서 받은 때(캐시 값이면 처음 받은 때), 모르면 now. */
    public void applySnapshot(VideoSnapshot video, Instant now) {
        this.videoTitle = video.title();
        this.channelTitle = video.channel();
        this.thumbnailUrl = video.thumbnailUrl();
        this.thumbnailLargeUrl = video.thumbnailLargeUrl();
        this.durationSeconds = video.durationSeconds();
        this.embeddable = video.embeddable();
        this.snapshotFetchedAt = video.fetchedAt() != null ? video.fetchedAt() : now;
    }

    /**
     * 갱신 때 영상을 찾지 못함(삭제·비공개). 갱신하지 못한 제목·채널·썸네일은 30일 규칙에 따라 지우고
     * 재생할 수 없는 영상으로 둔다. 받은 시각은 그대로 두어, 영상이 돌아오지 않으면 그 시각부터 30일 안에 영상 ID까지 지운다.
     */
    public void markUnavailable(Instant now) {
        this.embeddable = Boolean.FALSE;
        this.videoTitle = null;
        this.channelTitle = null;
        this.thumbnailUrl = null;
        this.thumbnailLargeUrl = null;
        this.durationSeconds = null;
    }

    /** 검색·링크로 고른 유튜브 영상이 있는 편지인가(직접 적은 편지는 false). */
    public boolean hasVideo() {
        return videoId != null;
    }

    /** 유튜브 영상으로 보냈지만 30일 규칙으로 영상 ID까지 지운 편지(노래 정보가 남아 있지 않다). */
    public boolean videoExpired() {
        return videoId == null && source != null && source != LetterSource.TEXT;
    }

    /** 30일이 지난 스냅샷은 제목·썸네일을 쓰지 않는다(유튜브 정책). 영상이 없는 편지는 늘 false. */
    public boolean snapshotUsable(Instant now) {
        return hasVideo() && snapshotFetchedAt != null && now.isBefore(snapshotFetchedAt.plus(SNAPSHOT_EXPIRES_AFTER));
    }

    /** 영상이 있고, 임베드가 막혔다고 확인된 영상이 아니면 재생할 수 있다(확인 불가=null 은 재생 시도). */
    public boolean isPlayable() {
        return hasVideo() && !Boolean.FALSE.equals(embeddable);
    }

    public boolean hasNickname() {
        return nickname != null && !nickname.isBlank();
    }

    /** 화면용 썸네일 주소(스냅샷이 없으면 유튜브 기본 썸네일). 영상이 없으면 null. 30일 규칙 판단은 호출하는 쪽이 한다. */
    public String thumbOrDefault() {
        if (!hasVideo()) {
            return null;
        }
        return thumbnailUrl != null ? thumbnailUrl : "https://i.ytimg.com/vi/" + videoId + "/mqdefault.jpg";
    }

    /** 영상 편지는 영상 주소, 직접 적은 편지는 "가수 제목"으로 찾는 유튜브 검색 주소. 영상 정보를 지운 편지는 null. */
    public String youtubeUrl() {
        if (hasVideo()) {
            return "https://www.youtube.com/watch?v=" + videoId;
        }
        if (videoExpired()) {
            return null;
        }
        String q = (songArtist == null ? "" : songArtist + " ") + (songTitle == null ? "" : songTitle);
        return "https://www.youtube.com/results?search_query="
                + java.net.URLEncoder.encode(q.strip(), java.nio.charset.StandardCharsets.UTF_8);
    }

    /** 직접 적은 노래를 한 줄로("제목 · 가수"). 영상 편지는 null. */
    public String songLine() {
        if (songTitle == null) {
            return null;
        }
        return songArtist == null ? songTitle : songTitle + " · " + songArtist;
    }

    public String cardVersion() {
        long published = publishedAt == null ? 0 : publishedAt.getEpochSecond();
        long fetched = snapshotFetchedAt == null ? 0 : snapshotFetchedAt.getEpochSecond();
        return published + "-" + fetched;
    }

    public Long getId() {
        return id;
    }

    public String getPublicId() {
        return publicId;
    }

    public Long getBoxId() {
        return boxId;
    }

    public int getSeqNo() {
        return seqNo;
    }

    public String getSubmitKey() {
        return submitKey;
    }

    public String getVideoId() {
        return videoId;
    }

    public String getSongTitle() {
        return songTitle;
    }

    public String getSongArtist() {
        return songArtist;
    }

    public String getVideoTitle() {
        return videoTitle;
    }

    public String getChannelTitle() {
        return channelTitle;
    }

    public String getThumbnailUrl() {
        return thumbnailUrl;
    }

    /** API가 준 maxres 썸네일(카드용). 없으면 null. */
    public String getThumbnailLargeUrl() {
        return thumbnailLargeUrl;
    }

    public Integer getDurationSeconds() {
        return durationSeconds;
    }

    public Boolean getEmbeddable() {
        return embeddable;
    }

    public Instant getSnapshotFetchedAt() {
        return snapshotFetchedAt;
    }

    public String getMessage() {
        return message;
    }

    public String getNickname() {
        return nickname;
    }

    public LetterSource getSource() {
        return source;
    }

    public String getSenderTokenHash() {
        return senderTokenHash;
    }

    public String getSenderIpHash() {
        return senderIpHash;
    }

    public String getSenderUa() {
        return senderUa;
    }

    public LetterStatus getStatus() {
        return status;
    }

    public Instant getReadAt() {
        return readAt;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public Instant getHiddenAt() {
        return hiddenAt;
    }

    public Instant getAdminBlockUntil() {
        return adminBlockUntil;
    }

    public Instant getReviewHoldAt() {
        return reviewHoldAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public long getVersion() {
        return version;
    }
}
