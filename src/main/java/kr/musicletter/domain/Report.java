package kr.musicletter.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import kr.musicletter.domain.ReportEnums.ReportAction;
import kr.musicletter.domain.ReportEnums.ReportStatus;
import kr.musicletter.domain.ReportEnums.ReporterType;

/**
 * 신고. 편지가 지워져도 1년 남도록 편지 FK 없이 내용 스냅샷을 복사해 둔다.
 */
@Entity
@Table(name = "report")
public class Report {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long letterId;

    @Column(nullable = false, length = 26, columnDefinition = "CHAR(26)")
    private String letterPublicId;

    private Long boxId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private ReporterType reporterType;

    private Long reporterMemberId;

    @Column(length = 254)
    private String contactEmail;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ReportReason reason;

    @Column(length = 500)
    private String detail;

    @Column(length = 100)
    private String messageSnapshot;

    @Column(length = 20)
    private String nicknameSnapshot;

    /** 직접 적은 노래("제목 · 가수"). */
    @Column(length = 150)
    private String songSnapshot;

    /** 검색·링크로 고른 편지만 있다(직접 적은 편지는 null). */
    @Column(length = 11, columnDefinition = "CHAR(11)")
    private String videoId;

    @Column(length = 64, columnDefinition = "CHAR(64)")
    private String senderTokenHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ReportStatus status;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private ReportAction action;

    private Instant tempBlockUntil;

    @Column(length = 500)
    private String adminNote;

    @Column(nullable = false)
    private Instant createdAt;

    private Instant actionedAt;

    protected Report() {
    }

    public static Report of(Letter letter, ReporterType type, Long reporterMemberId, String contactEmail,
                            ReportReason reason, String detail, Instant now) {
        Report r = new Report();
        r.letterId = letter.getId();
        r.letterPublicId = letter.getPublicId();
        r.boxId = letter.getBoxId();
        r.reporterType = type;
        r.reporterMemberId = reporterMemberId;
        r.contactEmail = contactEmail;
        r.reason = reason;
        r.detail = detail;
        r.messageSnapshot = letter.getMessage();
        r.nicknameSnapshot = letter.getNickname();
        r.songSnapshot = letter.songLine();
        r.videoId = letter.getVideoId();
        r.senderTokenHash = letter.getSenderTokenHash();
        r.status = ReportStatus.OPEN;
        r.createdAt = now;
        return r;
    }

    public void resolve(ReportAction resolution, Instant tempUntil, String note, Instant now) {
        if (status != ReportStatus.OPEN) {
            throw new InvalidTransitionException("이미 처리한 신고예요.");
        }
        this.action = resolution;
        this.status = resolution == ReportAction.NONE ? ReportStatus.DISMISSED : ReportStatus.ACTIONED;
        this.tempBlockUntil = resolution == ReportAction.TEMP_BLOCK ? tempUntil : null;
        this.adminNote = note;
        this.actionedAt = now;
    }

    public void clearReporter() {
        this.reporterMemberId = null;
    }

    public Long getId() {
        return id;
    }

    public Long getLetterId() {
        return letterId;
    }

    public String getLetterPublicId() {
        return letterPublicId;
    }

    public Long getBoxId() {
        return boxId;
    }

    public ReporterType getReporterType() {
        return reporterType;
    }

    public Long getReporterMemberId() {
        return reporterMemberId;
    }

    public String getContactEmail() {
        return contactEmail;
    }

    public ReportReason getReason() {
        return reason;
    }

    public String getDetail() {
        return detail;
    }

    public String getMessageSnapshot() {
        return messageSnapshot;
    }

    public String getNicknameSnapshot() {
        return nicknameSnapshot;
    }

    public String getSongSnapshot() {
        return songSnapshot;
    }

    public String getVideoId() {
        return videoId;
    }

    public String getSenderTokenHash() {
        return senderTokenHash;
    }

    public ReportStatus getStatus() {
        return status;
    }

    public ReportAction getAction() {
        return action;
    }

    public Instant getTempBlockUntil() {
        return tempBlockUntil;
    }

    public String getAdminNote() {
        return adminNote;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getActionedAt() {
        return actionedAt;
    }
}
