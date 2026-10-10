package kr.musicletter.app.report;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import kr.musicletter.app.box.LetterLocks;
import kr.musicletter.app.card.CardEvictor;
import kr.musicletter.app.common.Exceptions;
import kr.musicletter.app.common.Exceptions.RateLimitedException;
import kr.musicletter.app.common.Times;
import kr.musicletter.app.notify.NotificationService;
import kr.musicletter.app.ops.EventRecorder;
import kr.musicletter.domain.EventType;
import kr.musicletter.domain.InvalidTransitionException;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.LetterStatus;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.domain.Report;
import kr.musicletter.domain.ReportEnums.ReportAction;
import kr.musicletter.domain.ReportEnums.ReportStatus;
import kr.musicletter.domain.ReportEnums.ReporterType;
import kr.musicletter.domain.ReportReason;
import kr.musicletter.infra.discord.DiscordNotifier;
import kr.musicletter.infra.persistence.LetterRepository;
import kr.musicletter.infra.persistence.MemberRepository;
import kr.musicletter.infra.persistence.MusicBoxRepository;
import kr.musicletter.infra.persistence.ReportRepository;
import kr.musicletter.infra.redis.RateLimiter;
import kr.musicletter.infra.redis.RedisCounters;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 신고와 관리자 조치. 접수 즉시 디스코드로 알리고, 24시간 안에 1차 조치(숨김·임시조치·삭제·기각)한다.
 * 임시조치는 30일(정보통신망법 44조의2). 결정이 필요한 임시조치(만료 7일 전·만료)는 관리 화면 대시보드에 늘 보이고,
 * 디스코드에는 편지마다 "만료 7일 전"과 "만료" 때 한 번씩만 알린다.
 * 편지를 바꿀 때는 박스 행 → 편지 행 순서로 잠그고(LetterLocks), 공개 곡 수는 원자적 UPDATE 로 바꾼다.
 * 공개 신고는 로그인한 회원만 한다. 사유가 개인정보·성적인 내용이거나 서로 다른 회원 2명 이상이 신고하면 공개만 자동으로 멈추고
 * '검토 중'으로 표시한다(주인이 다시 공개할 수 없음). 운영자가 조치하거나 남은 신고를 모두 기각하면 표시를 푼다.
 */
@Service
public class ReportService {

    public static final Duration TEMP_BLOCK = Duration.ofDays(30);
    public static final Duration REMIND_BEFORE = Duration.ofDays(7);
    /** 이만큼 지나도록 처리하지 않은 신고는 디스코드로 한 번 더 알린다(1차 조치 기한 24시간의 절반). */
    public static final Duration REPORT_REMIND_AFTER = Duration.ofHours(12);
    private static final Pattern PUBLIC_ID = Pattern.compile("([0-9A-HJKMNP-TV-Z]{26})");
    /** 한 명만 신고해도 공개를 바로 멈추는 사유. */
    static final Set<ReportReason> HOLD_REASONS = Set.of(ReportReason.PRIVACY, ReportReason.SEXUAL);
    /** 처리 전 공개 신고를 한 서로 다른 회원이 이만큼이면 공개를 멈춘다. */
    static final int HOLD_REPORTERS = 2;
    static final int REPORTS_PER_MINUTE = 3;

    private final ReportRepository reports;
    private final LetterRepository letters;
    private final MusicBoxRepository boxes;
    private final MemberRepository members;
    private final NotificationService notifications;
    private final EventRecorder events;
    private final DiscordNotifier discord;
    private final RateLimiter rateLimiter;
    private final RedisCounters counters;
    private final LetterLocks locks;
    private final CardEvictor cards;
    private final Clock clock;

    public ReportService(ReportRepository reports, LetterRepository letters, MusicBoxRepository boxes,
                         MemberRepository members, NotificationService notifications, EventRecorder events,
                         DiscordNotifier discord, RateLimiter rateLimiter, RedisCounters counters, LetterLocks locks, CardEvictor cards,
                         Clock clock) {
        this.reports = reports;
        this.letters = letters;
        this.boxes = boxes;
        this.members = members;
        this.notifications = notifications;
        this.events = events;
        this.discord = discord;
        this.rateLimiter = rateLimiter;
        this.counters = counters;
        this.locks = locks;
        this.cards = cards;
        this.clock = clock;
    }

    /** 수신자 신고: 신고와 함께 편지를 숨긴다. */
    @Transactional
    public Report reportByMember(Long memberId, Long letterId, ReportReason reason, String detail) {
        LetterLocks.Locked locked = locks.lock(letterId)
                .filter(x -> x.letter().getStatus() != LetterStatus.DELETED && x.box().isOwnedBy(memberId))
                .orElseThrow(() -> new Exceptions.NotFoundException("편지를 찾을 수 없어요."));
        Letter letter = locked.letter();
        Instant now = clock.instant();
        Report report = reports.save(Report.of(letter, ReporterType.MEMBER, memberId, null, reason, trim(detail), now));
        if (letter.getStatus() == LetterStatus.RECEIVED || letter.getStatus() == LetterStatus.PUBLISHED) {
            LetterStatus before = letter.getStatus();
            letter.hide(now);
            adjustPublished(locked.box(), before, letter.getStatus());
        }
        afterReport(report, letter, false);
        return report;
    }

    /** 공개 신고 결과. held 는 이 신고로 공개를 자동으로 멈췄는지. */
    public record PublicReport(Report report, boolean held) {
    }

    /**
     * 공개 신고: 로그인한 회원이 공개된 편지를 신고한다. 같은 회원이 처리 전인 같은 편지를 다시 신고하면 409.
     * 회원당 분당 3건, 하루 ml.rate-limit.member-report-daily 건. 처리 결과는 회원의 인증된 이메일로 알린다.
     */
    @Transactional
    public PublicReport reportByPublic(Long memberId, String letterRef, ReportReason reason, String detail) {
        Objects.requireNonNull(memberId, "memberId");
        Instant now = clock.instant();
        String subject = "m" + memberId;
        if (!rateLimiter.tryAcquirePerMinute("report", subject, REPORTS_PER_MINUTE, now)) {
            throw new RateLimitedException(RateLimiter.Rule.REPORT_PER_MINUTE.name(),
                    RateLimiter.Rule.REPORT_PER_MINUTE.message(REPORTS_PER_MINUTE));
        }
        String publicId = extractPublicId(letterRef)
                .orElseThrow(() -> Exceptions.badRequest("INVALID_LETTER", "신고할 편지 주소를 다시 확인해 주세요."));
        Long letterId = letters.findByPublicId(publicId).filter(l -> l.getStatus() == LetterStatus.PUBLISHED)
                .map(Letter::getId).orElseThrow(ReportService::notPublished);
        LetterLocks.Locked locked = locks.lock(letterId).filter(x -> x.letter().getStatus() == LetterStatus.PUBLISHED)
                .orElseThrow(ReportService::notPublished);
        Letter letter = locked.letter();
        Set<Long> reporters = new HashSet<>();
        for (Report open : reports.findByLetterIdAndReporterTypeAndStatus(letterId, ReporterType.PUBLIC,
                ReportStatus.OPEN)) {
            if (open.getReporterMemberId() != null) {
                reporters.add(open.getReporterMemberId());
            }
        }
        if (reporters.contains(memberId)) {
            throw Exceptions.conflict("이미 신고한 편지예요. 24시간 안에 확인할게요.");
        }
        int daily = rateLimiter.limits().memberReportDaily();
        if (!rateLimiter.tryAcquireDaily("report", subject, daily, now)) {
            throw new RateLimitedException(RateLimiter.Rule.MEMBER_REPORT_DAILY.name(),
                    RateLimiter.Rule.MEMBER_REPORT_DAILY.message(daily));
        }
        // 연락 이메일은 받지 않는다(결과는 회원의 알림용 이메일로).
        Report report = reports.save(Report.of(letter, ReporterType.PUBLIC, memberId, null, reason, trim(detail), now));
        reporters.add(memberId);
        boolean held = HOLD_REASONS.contains(reason) || reporters.size() >= HOLD_REPORTERS;
        if (held) {
            letter.holdForReview(now);
            adjustPublished(locked.box(), LetterStatus.PUBLISHED, letter.getStatus());
            // 메시지가 그려진 공개 카드 이미지도 바로 지운다.
            cards.letter(letter.getPublicId());
        }
        afterReport(report, letter, held);
        return new PublicReport(report, held);
    }

    private static Exceptions.UserFacingException notPublished() {
        return Exceptions.badRequest("INVALID_LETTER", "공개된 편지만 이 양식으로 신고할 수 있어요.");
    }

    static Optional<String> extractPublicId(String ref) {
        if (ref == null) {
            return Optional.empty();
        }
        Matcher m = PUBLIC_ID.matcher(ref.strip().toUpperCase());
        String last = null;
        while (m.find()) {
            last = m.group(1);
        }
        return Optional.ofNullable(last);
    }

    private void afterReport(Report report, Letter letter, boolean held) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("reporter_type", report.getReporterType().name());
        meta.put("reason", report.getReason().name());
        if (held) {
            meta.put("review_hold", true);
        }
        events.record(EventType.REPORT_CREATED, letter.getBoxId(), report.getReporterMemberId(), null, meta);
        long sameSender = report.getSenderTokenHash() == null ? 0 : reports.countBySenderTokenHash(report.getSenderTokenHash());
        discord.send("[신고] #" + report.getId() + " · " + report.getReason().label() + " · "
                + (report.getReporterType() == ReporterType.MEMBER ? "수신자" : "공개") + " 신고"
                + (held ? " · 공개를 자동으로 멈춤(검토 중)" : "")
                + (sameSender >= 3 ? " · 같은 발신자 신고 " + sameSender + "건" : "")
                + "\n24시간 안에 관리 화면에서 1차 조치해 주세요.");
    }

    @Transactional(readOnly = true)
    public List<Report> openReports() {
        return reports.findByStatusOrderByCreatedAtAsc(ReportStatus.OPEN, PageRequest.of(0, 200));
    }

    @Transactional(readOnly = true)
    public List<Report> recentReports() {
        return reports.findAllByOrderByCreatedAtDesc(PageRequest.of(0, 100));
    }

    @Transactional(readOnly = true)
    public long countBySender(String senderTokenHash) {
        return senderTokenHash == null ? 0 : reports.countBySenderTokenHash(senderTokenHash);
    }

    /**
     * 관리자 조치. HIDE=무기한 숨김, TEMP_BLOCK=30일 임시조치, DELETE=삭제, NONE=기각.
     * 공개가 자동으로 멈춘 편지('검토 중')는 조치하면 표시가 끝나고, 기각하면 그 편지에 처리 전 신고가 더 없을 때 표시를 푼다.
     */
    @Transactional
    public void resolve(Long reportId, ReportAction action, String note) {
        Report report = reports.findById(reportId)
                .orElseThrow(() -> new Exceptions.NotFoundException("신고를 찾을 수 없어요."));
        Instant now = clock.instant();
        Instant until = action == ReportAction.TEMP_BLOCK ? now.plus(TEMP_BLOCK) : null;
        try {
            report.resolve(action, until, trim(note), now);
        } catch (InvalidTransitionException e) {
            throw Exceptions.conflict(e.getMessage());
        }
        if (action != ReportAction.NONE && report.getLetterId() != null) {
            locks.lock(report.getLetterId()).filter(x -> x.letter().getStatus() != LetterStatus.DELETED)
                    .ifPresent(x -> applyToLetter(x, action, until, now));
        } else if (report.getLetterId() != null) {
            // 방금 기각한 신고는 세기 전에 flush 되어 빠진다. 검토 중인 편지는 공개 상태가 아니라 새 공개 신고가 들어오지 않는다.
            locks.lock(report.getLetterId())
                    .filter(x -> x.letter().isUnderReview()
                            && reports.countByLetterIdAndStatus(x.letter().getId(), ReportStatus.OPEN) == 0)
                    .ifPresent(x -> x.letter().releaseReviewHold());
        }
        Member reporter = report.getReporterMemberId() == null ? null
                : members.findById(report.getReporterMemberId()).orElse(null);
        notifications.reportResult(report, reporter, now);
    }

    private void applyToLetter(LetterLocks.Locked locked, ReportAction action, Instant until, Instant now) {
        Letter letter = locked.letter();
        LetterStatus before = letter.getStatus();
        if (action == ReportAction.DELETE) {
            letter.delete(now);
        } else if (before != LetterStatus.ADMIN_BLOCKED) {
            letter.adminBlock(until);
        }
        adjustPublished(locked.box(), before, letter.getStatus());
        // 가린 편지·지운 편지의 카드 이미지(메시지가 그려져 있다)는 바로 지운다.
        cards.letter(letter.getPublicId());
    }

    /**
     * 관리자 조치를 푼다. 조치 전에 숨겨져 있던 편지(주인이 숨겼거나 수신자 신고로 숨겨짐)는 숨김으로,
     * 그 밖에는 받은 상태로 돌린다.
     */
    @Transactional
    public void restore(Long letterId, Long adminMemberId) {
        LetterLocks.Locked locked = locks.lock(letterId)
                .orElseThrow(() -> new Exceptions.NotFoundException("편지를 찾을 수 없어요."));
        Letter letter = locked.letter();
        try {
            letter.adminRestore();
        } catch (InvalidTransitionException e) {
            throw Exceptions.conflict(e.getMessage());
        }
        events.record(EventType.ADMIN_ACTION, letter.getBoxId(), adminMemberId, null,
                Map.of("action", "LETTER_RESTORE", "letter", letter.getPublicId(), "to", letter.getStatus().name()));
    }

    private void adjustPublished(MusicBox box, LetterStatus before, LetterStatus after) {
        int delta = MusicBox.publishedDelta(before, after);
        if (delta != 0) {
            boxes.adjustPublishedCount(box.getId(), delta);
        }
    }

    /** 결정이 필요한 임시조치: 만료가 7일 안으로 다가왔거나 지난 편지(관리 화면 대시보드 목록). */
    @Transactional(readOnly = true)
    public List<Letter> expiringTempBlocks() {
        return letters.findAdminBlocksExpiringBefore(LetterStatus.ADMIN_BLOCKED, clock.instant().plus(REMIND_BEFORE));
    }

    /**
     * 결정이 필요한 임시조치 중 아직 알리지 않은 것("만료 7일 전"·"만료" 단계마다 한 번).
     * 키에 만료 시각을 넣어, 복원했다가 다시 임시조치한 편지는 새 기한으로 다시 알린다.
     */
    public List<Letter> tempBlocksToRemind(List<Letter> expiring) {
        Instant now = clock.instant();
        List<Letter> out = new ArrayList<>();
        for (Letter l : expiring) {
            String stage = l.getAdminBlockUntil().isAfter(now) ? "soon" : "expired";
            boolean first;
            try {
                first = counters.setIfAbsent("ml:tempblock:remind:" + l.getId() + ":"
                        + l.getAdminBlockUntil().getEpochSecond() + ":" + stage, "1", Duration.ofDays(60));
            } catch (RuntimeException e) {
                first = true;
            }
            if (first) {
                out.add(l);
            }
        }
        return out;
    }

    public String reminderText(List<Letter> fresh, int total) {
        StringBuilder sb = new StringBuilder("[임시조치] 결정이 필요한 편지 " + fresh.size() + "건이 새로 생겼어요");
        for (Letter l : fresh.subList(0, Math.min(10, fresh.size()))) {
            boolean expired = !l.getAdminBlockUntil().isAfter(clock.instant());
            sb.append("\n- ").append(l.getPublicId()).append(expired ? " 만료됨 " : " 만료 ")
                    .append(Times.shortDateTime(l.getAdminBlockUntil()));
        }
        sb.append("\n모두 ").append(total).append("건은 관리 화면 대시보드에서 복원하거나 삭제해 주세요.");
        return sb.toString();
    }

    /** 접수 뒤 REPORT_REMIND_AFTER 가 지났는데 아직 열린 신고(오래된 것부터). */
    @Transactional(readOnly = true)
    public List<Report> overdueReports() {
        return reports.findByStatusAndCreatedAtBeforeOrderByCreatedAtAsc(ReportStatus.OPEN,
                clock.instant().minus(REPORT_REMIND_AFTER), PageRequest.of(0, 200));
    }

    /**
     * 기한을 넘긴 신고 중 아직 다시 알리지 않은 것(신고마다 한 번). 억제 기록은 DiscordNotifier 의 것을 쓴다
     * (Redis 가 죽어도 메모리로 억제해 10분마다 같은 알림이 가지 않는다). 30일이면 신고는 처리됐거나 잊힌 것이라
     * 그 뒤에 한 번 더 알려도 된다.
     */
    public List<Report> overdueReportsToRemind(List<Report> overdue) {
        List<Report> out = new ArrayList<>();
        for (Report r : overdue) {
            if (discord.firstTime("report-overdue:" + r.getId(), Duration.ofDays(30))) {
                out.add(r);
            }
        }
        return out;
    }

    public String overdueReportText(List<Report> fresh, int total) {
        StringBuilder sb = new StringBuilder("[신고] 접수 뒤 " + REPORT_REMIND_AFTER.toHours()
                + "시간이 지나도록 처리하지 않은 신고 " + fresh.size() + "건");
        for (Report r : fresh.subList(0, Math.min(10, fresh.size()))) {
            sb.append("\n- #").append(r.getId()).append(" · ").append(r.getReason().label()).append(" · 접수 ")
                    .append(Times.shortDateTime(r.getCreatedAt()));
        }
        sb.append("\n미처리 ").append(total).append("건을 접수 24시간 안에 관리 화면에서 1차 조치해 주세요.");
        return sb.toString();
    }

    static String trim(String s) {
        if (s == null) {
            return null;
        }
        String t = s.strip();
        if (t.isEmpty()) {
            return null;
        }
        return t.length() > 500 ? t.substring(0, 500) : t;
    }
}
