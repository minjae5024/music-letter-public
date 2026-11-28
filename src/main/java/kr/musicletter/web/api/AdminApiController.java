package kr.musicletter.web.api;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import kr.musicletter.app.BannedWords;
import kr.musicletter.app.common.Exceptions;
import kr.musicletter.app.common.Exceptions.NotFoundException;
import kr.musicletter.app.common.Times;
import kr.musicletter.app.ops.AdminDashboardService;
import kr.musicletter.app.ops.JobRunner;
import kr.musicletter.app.ops.MetricsService;
import kr.musicletter.app.ops.OpsJobs;
import kr.musicletter.app.report.ModerationService;
import kr.musicletter.app.report.ReportService;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.IdGenerator;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.domain.NotificationOutbox;
import kr.musicletter.domain.OutboxEnums.OutboxChannel;
import kr.musicletter.domain.OutboxEnums.OutboxStatus;
import kr.musicletter.domain.Report;
import kr.musicletter.domain.ReportEnums.ReportAction;
import kr.musicletter.domain.SenderBan;
import kr.musicletter.infra.persistence.LetterRepository;
import kr.musicletter.infra.persistence.MusicBoxRepository;
import kr.musicletter.infra.persistence.NotificationOutboxRepository;
import kr.musicletter.infra.persistence.ReportRepository;
import kr.musicletter.web.auth.MemberPrincipal;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리 API(Tailscale 주소로만, ROLE_ADMIN): 지표·쿼터·신고 처리·임시조치·아웃박스·잡·금칙어,
 * 직접 조치(편지 삭제·박스 정지·발신자 차단)와 박스 조회. 직접 조치는 event_log ADMIN_ACTION 으로 남는다.
 */
@RestController
@RequestMapping("/api/admin")
public class AdminApiController {

    private final AdminDashboardService dashboard;
    private final ReportService reports;
    private final ModerationService moderation;
    private final ReportRepository reportRepository;
    private final LetterRepository letters;
    private final MusicBoxRepository boxes;
    private final NotificationOutboxRepository outbox;
    private final OpsJobs jobs;
    private final JobRunner jobRunner;
    private final MetricsService metrics;
    private final BannedWords bannedWords;
    private final Clock clock;
    private final MusicLetterProperties props;

    public AdminApiController(AdminDashboardService dashboard, ReportService reports, ModerationService moderation,
                              ReportRepository reportRepository, LetterRepository letters, MusicBoxRepository boxes,
                              NotificationOutboxRepository outbox, OpsJobs jobs, JobRunner jobRunner,
                              MetricsService metrics, BannedWords bannedWords, Clock clock,
                              MusicLetterProperties props) {
        this.dashboard = dashboard;
        this.reports = reports;
        this.moderation = moderation;
        this.reportRepository = reportRepository;
        this.letters = letters;
        this.boxes = boxes;
        this.outbox = outbox;
        this.jobs = jobs;
        this.jobRunner = jobRunner;
        this.metrics = metrics;
        this.bannedWords = bannedWords;
        this.clock = clock;
        this.props = props;
    }

    @GetMapping("/dashboard")
    public Map<String, Object> home() {
        AdminDashboardService.Dashboard d = dashboard.build();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("today", d.today().toString());
        m.put("todayCounts", d.todayCounts());
        m.put("yesterdayCounts", d.yesterdayCounts());
        m.put("searchUsed", d.searchUsed());
        m.put("searchLimit", d.searchLimit());
        m.put("unitsUsed", d.unitsUsed());
        m.put("unitsLimit", d.unitsLimit());
        m.put("searchOff", d.searchOff());
        m.put("mailUsed", d.mailUsed());
        m.put("mailLimit", d.mailLimit());
        m.put("outboxPending", d.outboxPending());
        m.put("outboxFailed", d.outboxFailed());
        m.put("reportsOpen", d.reportsOpen());
        m.put("members", d.members());
        m.put("activeBoxes", d.activeBoxes());
        m.put("letters", d.letters());
        m.put("kakaoFailing", d.kakaoFailing());
        m.put("cardBytes", LetterViews.bytes(d.cardBytes()));
        m.put("bannedWordCount", d.bannedWordCount());
        m.put("bannedWordSource", d.bannedWordSource());
        m.put("signals", d.signals().stream().map(AdminApiController::signal).toList());
        m.put("jobs", jobs(d.jobs()));
        m.put("youtubeMode", d.youtubeMode());
        m.put("kakaoMode", d.kakaoMode());
        m.put("mailMode", d.mailMode());
        // 결정이 필요한 임시조치(만료 7일 전·만료). 디스코드는 단계마다 한 번만 알리고 목록은 여기서 본다.
        Instant now = clock.instant();
        m.put("tempBlocks", reports.expiringTempBlocks().stream().map(l -> {
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("publicId", l.getPublicId());
            t.put("until", Times.shortDateTime(l.getAdminBlockUntil()));
            t.put("expired", !l.getAdminBlockUntil().isAfter(now));
            return t;
        }).toList());
        return m;
    }

    @GetMapping("/reports")
    public Map<String, Object> reports(@RequestParam(defaultValue = "open") String status) {
        boolean open = !"all".equals(status);
        List<Report> list = open ? reports.openReports() : reports.recentReports();
        Instant now = clock.instant();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("open", open);
        m.put("reports", list.stream().map(r -> {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("id", r.getId());
            o.put("createdAt", Times.shortDateTime(r.getCreatedAt()));
            o.put("createdRel", Times.relative(r.getCreatedAt(), now));
            o.put("reason", r.getReason().label());
            o.put("reporterType", r.getReporterType().name());
            o.put("reporterMemberId", r.getReporterMemberId());
            // V6 이전 비회원 공개 신고만 있다.
            o.put("contactEmail", r.getContactEmail());
            o.put("letterPublicId", r.getLetterPublicId());
            o.put("messageSnapshot", r.getMessageSnapshot());
            o.put("nicknameSnapshot", r.getNicknameSnapshot());
            o.put("videoId", r.getVideoId());
            o.put("songSnapshot", r.getSongSnapshot());
            o.put("detail", r.getDetail());
            o.put("senderHash", LetterViews.shortHash(r.getSenderTokenHash()));
            o.put("senderCount", reports.countBySender(r.getSenderTokenHash()));
            o.put("status", r.getStatus().name());
            o.put("action", r.getAction() == null ? null : r.getAction().label());
            o.put("tempBlockUntil", r.getTempBlockUntil() == null ? null : Times.shortDateTime(r.getTempBlockUntil()));
            o.put("adminNote", r.getAdminNote());
            return o;
        }).toList());
        m.put("actions", java.util.Arrays.stream(ReportAction.values())
                .map(a -> new Dtos.Reason(a.name(), a.label())).toList());
        return m;
    }

    public record ActionRequest(String action, String note) {
    }

    @PostMapping("/reports/{id}/action")
    public Dtos.Notice act(@PathVariable Long id, @RequestBody ActionRequest body) {
        ReportAction action;
        try {
            action = ReportAction.valueOf(body.action());
        } catch (RuntimeException e) {
            throw Exceptions.badRequest("INVALID_ACTION", "조치를 골라 주세요.");
        }
        reports.resolve(id, action, body.note());
        return new Dtos.Notice("신고 #" + id + " 처리: " + action.label());
    }

    @GetMapping("/letters/{publicId}")
    @Transactional(readOnly = true)
    public Map<String, Object> letter(@PathVariable String publicId) {
        if (!IdGenerator.isUlid(publicId)) {
            throw new NotFoundException("편지를 찾을 수 없어요.");
        }
        Letter letter = letters.findByPublicId(publicId).orElseThrow(() -> new NotFoundException("편지를 찾을 수 없어요."));
        MusicBox box = boxes.findById(letter.getBoxId()).orElse(null);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", letter.getId());
        m.put("publicId", letter.getPublicId());
        m.put("status", letter.getStatus().name());
        m.put("adminBlockUntil", letter.getAdminBlockUntil() == null ? null : Times.full(letter.getAdminBlockUntil()));
        m.put("box", box == null ? null : Map.of("slug", box.getSlug(), "title", box.getTitle(),
                "suspended", box.isSuspended(), "active", box.isActive()));
        m.put("seqNo", letter.getSeqNo());
        m.put("hasVideo", letter.hasVideo());
        m.put("videoId", letter.getVideoId());
        m.put("videoTitle", letter.getVideoTitle());
        m.put("channelTitle", letter.getChannelTitle());
        m.put("songLine", letter.songLine());
        m.put("youtubeUrl", letter.youtubeUrl());
        m.put("message", letter.getMessage());
        m.put("nickname", letter.getNickname());
        m.put("createdAt", Times.full(letter.getCreatedAt()));
        m.put("senderHash", LetterViews.shortHash(letter.getSenderTokenHash()));
        m.put("senderLetters", letter.getSenderTokenHash() == null ? 0
                : letters.countBySenderTokenHash(letter.getSenderTokenHash()));
        m.put("senderReports", reports.countBySender(letter.getSenderTokenHash()));
        m.put("senderBanned", moderation.isBanned(letter.getSenderTokenHash()));
        m.put("ipHash", LetterViews.shortHash(letter.getSenderIpHash()));
        m.put("userAgent", letter.getSenderUa());
        m.put("actions", moderation.actions(letter.getBoxId()).stream()
                .filter(a -> letter.getPublicId().equals(a.letter())).map(AdminApiController::action).toList());
        m.put("reports", reportRepository.findByLetterIdOrderByCreatedAtDesc(letter.getId()).stream().map(r -> {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("id", r.getId());
            o.put("createdAt", Times.shortDateTime(r.getCreatedAt()));
            o.put("reason", r.getReason().label());
            o.put("status", r.getStatus().name());
            o.put("action", r.getAction() == null ? null : r.getAction().label());
            o.put("adminNote", r.getAdminNote());
            return o;
        }).toList());
        return m;
    }

    @PostMapping("/letters/{id}/restore")
    public Dtos.Notice restore(@PathVariable Long id, @AuthenticationPrincipal MemberPrincipal me) {
        reports.restore(id, me == null ? null : me.memberId());
        return new Dtos.Notice("편지를 복원했어요.");
    }

    /** 편지를 바로 지운다(임시조치·숨김 편지 포함). */
    @PostMapping("/letters/{id}/delete")
    public Dtos.Notice deleteLetter(@PathVariable Long id, @RequestBody(required = false) Dtos.AdminNoteRequest body,
                                    @AuthenticationPrincipal MemberPrincipal me) {
        moderation.deleteLetter(id, note(body), me == null ? null : me.memberId());
        return new Dtos.Notice("편지를 지웠어요.");
    }

    /** 이 편지를 보낸 사람을 모든 박스에서 1년 동안 막는다(성공처럼 보이고 저장하지 않는다). */
    @PostMapping("/letters/{id}/ban-sender")
    public Dtos.Notice banSender(@PathVariable Long id, @RequestBody(required = false) Dtos.AdminNoteRequest body,
                                 @AuthenticationPrincipal MemberPrincipal me) {
        SenderBan ban = moderation.banSender(id, note(body), me == null ? null : me.memberId());
        return new Dtos.Notice("보낸 사람을 모든 박스에서 막았어요(" + Times.date(ban.getExpiresAt()) + "까지).");
    }

    @GetMapping("/sender-bans")
    public Map<String, Object> senderBans() {
        return Map.of("bans", moderation.activeBans().stream().map(b -> {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("id", b.getId());
            o.put("senderHash", LetterViews.shortHash(b.getSenderTokenHash()));
            o.put("letterPublicId", b.getLetterPublicId());
            o.put("note", b.getNote());
            o.put("createdAt", Times.shortDateTime(b.getCreatedAt()));
            o.put("expiresAt", Times.shortDateTime(b.getExpiresAt()));
            return o;
        }).toList());
    }

    @PostMapping("/sender-bans/{id}/lift")
    public Dtos.Notice liftBan(@PathVariable Long id, @AuthenticationPrincipal MemberPrincipal me) {
        moderation.liftBan(id, me == null ? null : me.memberId());
        return new Dtos.Notice("차단을 풀었어요.");
    }

    /** slug 로 박스와 편지(지운 편지 포함)를 본다. */
    @GetMapping("/boxes/{slug}")
    public Map<String, Object> box(@PathVariable String slug, @RequestParam(defaultValue = "0") int page) {
        if (!IdGenerator.isSlug(slug)) {
            throw new NotFoundException("뮤직박스를 찾을 수 없어요.");
        }
        ModerationService.BoxView view = moderation.box(slug, page);
        MusicBox box = view.box();
        Map<String, Object> m = new LinkedHashMap<>();
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("id", box.getId());
        b.put("slug", box.getSlug());
        b.put("title", box.getTitle());
        b.put("description", box.getDescription());
        b.put("status", box.getStatus().name());
        b.put("suspended", box.isSuspended());
        b.put("paused", box.isPaused());
        b.put("memberId", box.getMemberId());
        b.put("letterCount", box.getLetterCount());
        b.put("publishedCount", box.getPublishedCount());
        b.put("sealUntil", box.getSealUntil() == null ? null : Times.full(box.getSealUntil()));
        b.put("createdAt", Times.full(box.getCreatedAt()));
        m.put("box", b);
        m.put("letters", view.letters().getContent().stream().map(l -> {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("id", l.getId());
            o.put("publicId", l.getPublicId());
            o.put("seqNo", l.getSeqNo());
            o.put("status", l.getStatus().name());
            o.put("song", l.hasVideo() ? l.getVideoTitle() : l.songLine());
            o.put("message", l.getMessage());
            o.put("nickname", l.getNickname());
            o.put("senderHash", LetterViews.shortHash(l.getSenderTokenHash()));
            o.put("createdAt", Times.shortDateTime(l.getCreatedAt()));
            return o;
        }).toList());
        m.put("page", view.letters().getNumber());
        m.put("totalPages", view.letters().getTotalPages());
        m.put("actions", moderation.actions(box.getId()).stream().map(AdminApiController::action).toList());
        return m;
    }

    @PostMapping("/boxes/{slug}/suspend")
    public Dtos.Notice suspend(@PathVariable String slug, @RequestBody(required = false) Dtos.AdminNoteRequest body,
                               @AuthenticationPrincipal MemberPrincipal me) {
        moderation.suspendBox(slug, note(body), me == null ? null : me.memberId());
        return new Dtos.Notice("박스를 정지했어요. 공개 페이지와 보내기가 닫혀요.");
    }

    @PostMapping("/boxes/{slug}/unsuspend")
    public Dtos.Notice unsuspend(@PathVariable String slug, @RequestBody(required = false) Dtos.AdminNoteRequest body,
                                 @AuthenticationPrincipal MemberPrincipal me) {
        moderation.unsuspendBox(slug, note(body), me == null ? null : me.memberId());
        return new Dtos.Notice("박스 정지를 풀었어요.");
    }

    private static String note(Dtos.AdminNoteRequest body) {
        return body == null ? null : body.note();
    }

    private static Map<String, Object> action(ModerationService.ActionLog a) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("at", Times.shortDateTime(a.at()));
        o.put("adminMemberId", a.adminMemberId());
        o.put("action", a.action());
        o.put("letter", a.letter());
        o.put("note", a.note());
        return o;
    }

    @GetMapping("/outbox")
    public Map<String, Object> outbox(@RequestParam(defaultValue = "FAILED") OutboxStatus status) {
        List<NotificationOutbox> rows = outbox.findByStatusOrderByIdDesc(status, PageRequest.of(0, 100));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", status.name());
        m.put("statuses", java.util.Arrays.stream(OutboxStatus.values()).map(Enum::name).toList());
        m.put("rows", rows.stream().map(o -> {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", o.getId());
            r.put("createdAt", Times.shortDateTime(o.getCreatedAt()));
            r.put("channel", o.getChannel().name());
            r.put("type", o.getType().name());
            r.put("memberId", o.getMemberId());
            r.put("attempts", o.getAttempts());
            r.put("nextAttemptAt", o.getNextAttemptAt() == null ? null : Times.shortDateTime(o.getNextAttemptAt()));
            r.put("lastError", o.getLastError());
            r.put("status", o.getStatus().name());
            return r;
        }).toList());
        return m;
    }

    /** 다시 보내기. 메일이 꺼져 있으면(ML_MAIL_MODE=disabled) EMAIL 행은 되살려도 워커가 다시 취소하므로 거절한다. */
    @PostMapping("/outbox/{id}/retry")
    @Transactional
    public Dtos.Notice retry(@PathVariable Long id) {
        Optional<NotificationOutbox> row = outbox.findById(id);
        if (row.isPresent() && row.get().getChannel() == OutboxChannel.EMAIL && props.mail().disabled()) {
            throw Exceptions.badRequest("MAIL_DISABLED", "메일이 꺼져 있어 보낼 수 없어요.");
        }
        row.ifPresent(o -> o.retryNow(clock.instant()));
        return new Dtos.Notice(row.isPresent() ? "다시 보내도록 예약했어요." : "알림을 찾지 못했어요.");
    }

    @GetMapping("/jobs")
    public Map<String, Object> jobs() {
        return Map.of("jobs", jobs(jobRunner.lastSuccess()));
    }

    @PostMapping("/jobs/{name}/run")
    public Dtos.Notice runJob(@PathVariable String name) {
        JobRunner.Job job;
        try {
            job = JobRunner.Job.valueOf(name);
        } catch (IllegalArgumentException e) {
            throw Exceptions.badRequest("UNKNOWN_JOB", "모르는 잡이에요.");
        }
        try {
            Optional<Object> result = jobs.run(job);
            return new Dtos.Notice(job.label() + ": " + result.map(String::valueOf).orElse("이미 실행 중"));
        } catch (RuntimeException e) {
            throw Exceptions.conflict("실패: " + e.getClass().getSimpleName());
        }
    }

    @PostMapping("/banned-words/reload")
    public Dtos.Notice reloadBannedWords() {
        int n = bannedWords.reload();
        return new Dtos.Notice("금칙어 " + n + "개를 다시 읽었어요(" + bannedWords.source() + ").");
    }

    @GetMapping("/metrics")
    public Map<String, Object> metrics(@RequestParam(required = false) String from,
                                       @RequestParam(required = false) String to) {
        LocalDate today = Times.kstDate(clock.instant());
        LocalDate toDay = parse(to, today);
        LocalDate fromDay = parse(from, toDay.minusDays(13));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("from", fromDay.toString());
        m.put("to", toDay.toString());
        m.put("columns", MetricsService.COLUMNS);
        m.put("rows", metrics.dailyRows(fromDay, toDay));
        m.put("signals", metrics.signals(fromDay, toDay).stream().map(AdminApiController::signal).toList());
        // 유입 경로(SOURCE_HIT)와 박스 주인의 공유 행동. daily_metrics 에 쌓지 않고 event_log 에서 바로 센다.
        m.put("sources", metrics.sources(fromDay, toDay));
        m.put("shares", metrics.shares(fromDay, toDay));
        return m;
    }

    @GetMapping("/metrics.csv")
    public ResponseEntity<String> metricsCsv(@RequestParam(required = false) String from,
                                             @RequestParam(required = false) String to) {
        LocalDate today = Times.kstDate(clock.instant());
        LocalDate toDay = parse(to, today);
        LocalDate fromDay = parse(from, toDay.minusDays(13));
        StringBuilder sb = new StringBuilder("metric_date," + String.join(",", MetricsService.COLUMNS) + "\n");
        for (Map<String, Object> r : metrics.dailyRows(fromDay, toDay)) {
            sb.append(r.get("metric_date"));
            for (String c : MetricsService.COLUMNS) {
                sb.append(',').append(r.get(c));
            }
            sb.append('\n');
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"musicletter-metrics.csv\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(sb.toString());
    }

    private List<Map<String, Object>> jobs(Map<JobRunner.Job, Instant> last) {
        Instant now = clock.instant();
        return last.entrySet().stream().map(e -> {
            Map<String, Object> j = new LinkedHashMap<>();
            j.put("code", e.getKey().name());
            j.put("label", e.getKey().label());
            j.put("lastSuccess", e.getValue() == null ? null : Times.shortDateTime(e.getValue()));
            j.put("lastSuccessRel", e.getValue() == null ? null : Times.relative(e.getValue(), now));
            return j;
        }).toList();
    }

    private static Map<String, Object> signal(MetricsService.Signal s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", s.name());
        m.put("formula", s.formula());
        m.put("display", s.display());
        m.put("threshold", s.threshold());
        m.put("pass", s.pass());
        return m;
    }

    private static LocalDate parse(String s, LocalDate fallback) {
        try {
            return s == null || s.isBlank() ? fallback : LocalDate.parse(s);
        } catch (RuntimeException e) {
            return fallback;
        }
    }
}
