package kr.musicletter.web.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import kr.musicletter.app.box.PublicBoxService;
import kr.musicletter.app.common.Exceptions.NotFoundException;
import kr.musicletter.app.common.Exceptions.RateLimitedException;
import kr.musicletter.app.common.Times;
import kr.musicletter.app.letter.SendLetterService;
import kr.musicletter.app.letter.SendLetterService.SendCommand;
import kr.musicletter.app.letter.SendLetterService.SendOutcome;
import kr.musicletter.app.letter.SenderNotifyService;
import kr.musicletter.app.music.YoutubeCatalog;
import kr.musicletter.app.ops.EventRecorder;
import kr.musicletter.app.ops.Utm;
import kr.musicletter.app.report.ReportService;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.EventType;
import kr.musicletter.domain.IdGenerator;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.LetterSource;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.domain.ReportReason;
import kr.musicletter.infra.crypto.Hashing;
import kr.musicletter.infra.redis.RateLimiter;
import kr.musicletter.web.auth.MemberPrincipal;
import kr.musicletter.web.support.ClientIp;
import kr.musicletter.web.support.SenderIdentityService;
import kr.musicletter.web.support.YoutubeAccess;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 로그인 없이 쓰는 공개 API: 박스(보내기 화면), 편지 보내기, 발신자 알림 신청, 공개된 노래 목록, 공개 편지,
 * 알림 신청 취소. 공개 신고(POST /api/report)만 로그인한 회원이 쓴다(SecurityConfig, 비회원은 401).
 */
@RestController
public class PublicApiController {

    static final String NOTIFY_DONE = "주인이 편지를 열면 한 번만 알려 드리고, 메일 주소는 바로 지워요.";
    static final String REPORT_DONE = "신고를 접수했어요. 운영자가 확인할게요. 알림용 이메일을 인증해 두셨다면 처리 결과를 그 주소로 알려 드려요.";
    /** 메일이 꺼져 있을 때(ML_MAIL_MODE=disabled): 결과 메일을 약속하지 않는다. */
    static final String REPORT_DONE_NO_MAIL = "신고를 접수했어요. 운영자가 확인할게요.";
    /**
     * 한 IP(IPv6 는 /64)가 1분에 보내기 화면을 열 수 있는 횟수와, 그중 방문 지표로 남기는 횟수.
     * 쓰기(Redis 키·event_log)는 지표 한도가 막으므로, 화면 한도는 통신사 NAT·학교망 뒤의 실제 사용자를 막지 않을 만큼
     * 높게 두고 순수한 반복 요청(초당 20번 넘게)만 끊는다.
     */
    static final int BOX_VIEWS_PER_IP_MINUTE = 1200;
    static final int RECORDED_VIEWS_PER_IP_MINUTE = 30;

    private final PublicBoxService publicBoxes;
    private final SendLetterService sendService;
    private final SenderNotifyService senderNotify;
    private final ReportService reports;
    private final YoutubeCatalog catalog;
    private final SenderIdentityService senders;
    private final EventRecorder events;
    private final Hashing hashing;
    private final IdGenerator ids;
    private final Clock clock;
    private final MusicLetterProperties props;
    private final LetterViews views;
    private final RateLimiter rateLimiter;
    private final YoutubeAccess youtubeAccess;

    public PublicApiController(PublicBoxService publicBoxes, SendLetterService sendService,
                               SenderNotifyService senderNotify, ReportService reports, YoutubeCatalog catalog,
                               SenderIdentityService senders, EventRecorder events, Hashing hashing, IdGenerator ids,
                               Clock clock, MusicLetterProperties props, LetterViews views, RateLimiter rateLimiter,
                               YoutubeAccess youtubeAccess) {
        this.rateLimiter = rateLimiter;
        this.youtubeAccess = youtubeAccess;
        this.publicBoxes = publicBoxes;
        this.sendService = sendService;
        this.senderNotify = senderNotify;
        this.reports = reports;
        this.catalog = catalog;
        this.senders = senders;
        this.events = events;
        this.hashing = hashing;
        this.ids = ids;
        this.clock = clock;
        this.props = props;
        this.views = views;
    }

    /** 보내기 화면이 처음 부른다. 방문 지표를 남기고 발신자 쿠키를 발급한다. */
    @GetMapping("/api/boxes/{slug}")
    public Dtos.SendPage box(@PathVariable String slug, @AuthenticationPrincipal MemberPrincipal me,
                             @RequestParam(name = "utm_source", required = false) String utmSource,
                             @RequestParam(name = "utm_campaign", required = false) String utmCampaign,
                             @RequestParam(name = "utm_content", required = false) String utmContent,
                             HttpServletRequest request, HttpServletResponse response) {
        // 쿠키 없이 되풀이하면 부를 때마다 새 발신자로 보여 Redis 키와 event_log 행이 하나씩 는다.
        // 통신사 NAT 뒤의 여러 사람이 한 IP 를 나눠 쓰므로 화면은 넉넉한 한도까지 주고, 지표는 더 낮은 한도까지만 남긴다.
        long viewsThisMinute = rateLimiter.countPerMinute("box-view", hashing.ip(ClientIp.resolve(request)), clock.instant());
        if (viewsThisMinute > BOX_VIEWS_PER_IP_MINUTE) {
            throw new RateLimitedException(RateLimiter.Rule.IP_BOX_VIEW_PER_MINUTE.name(),
                    RateLimiter.Rule.IP_BOX_VIEW_PER_MINUTE.message(BOX_VIEWS_PER_IP_MINUTE));
        }
        MusicBox box = publicBoxes.activeBox(slug);
        SenderIdentityService.Sender sender = senders.resolveOrIssue(request, response);
        boolean sealed = box.isSealed(clock.instant());
        // 주인이 자기 박스를 볼 때는 방문으로 세지 않는다. 박스(→ 주인)와 주인의 발신자 값이 한 행에 남으면
        // 주인이 다른 박스에 익명으로 보낸 편지와 이어질 수 있고, 방문자 지표도 부풀린다.
        if ((me == null || !box.isOwnedBy(me.memberId())) && viewsThisMinute <= RECORDED_VIEWS_PER_IP_MINUTE) {
            events.recordOncePerDay(EventType.BOX_VIEW, box.getId(), sender.tokenHash(), Map.of("sealed", sealed));
            events.record(EventType.SEND_PAGE_VIEW, box.getId(), null, sender.tokenHash());
            events.recordSource(Utm.Step.BOX, Utm.of(utmSource, utmCampaign, utmContent));
        }
        return new Dtos.SendPage(views.box(box, me), ids.uuid(), catalog.searchAvailable(),
                YoutubeCatalog.UNAVAILABLE_MESSAGE, !sealed && box.getPublishedCount() > 0, box.isPaused(),
                box.isPaused() ? SendLetterService.PAUSED_MESSAGE : null, youtubeAccess.issue(box.getId(), sender.tokenHash()));
    }

    @PostMapping("/api/boxes/{slug}/letters")
    public Dtos.Sent send(@PathVariable String slug, @RequestBody Dtos.SendRequest body, HttpServletRequest request,
                          HttpServletResponse response) {
        SenderIdentityService.Sender sender = senders.resolveOrIssue(request, response);
        String ip = ClientIp.resolve(request);
        SendOutcome outcome = sendService.send(new SendCommand(slug, body.submitKey(), parseSource(body.source()),
                body.songTitle(), body.songArtist(), body.videoId(), body.videoUrl(), body.message(),
                Dtos.flag(body.showNickname()), body.nickname(), sender.tokenHash(), hashing.ip(ip),
                request.getHeader("User-Agent"), ip, body.turnstileToken()));
        // 완료 화면이 "받은 사람에게는 이렇게 보여요"를 그리도록 방금 보낸 편지를 공개 화면용 타일로 준다.
        // 다시 조회하지 않는다: 차단된 발신자의 편지는 저장되지 않았고, 저장 뒤 주인이 박스를 닫아도 보내기는 성공이다.
        // 메일이 꺼져 있으면(ML_MAIL_MODE=disabled) 발신자 알림 신청 토큰을 주지 않는다(완료 화면이 신청 칸을 숨긴다).
        String notifyToken = props.mail().disabled() ? null : senderNotify.issueToken(outcome.letterPublicId());
        return new Dtos.Sent(slug, outcome.letterPublicId(), outcome.seq(), outcome.sealed(),
                outcome.sealUntil() == null ? null : Times.full(outcome.sealUntil()), outcome.boxTitle(),
                notifyToken, !outcome.sealed() && outcome.hasPublished(), views.tile(outcome.letter(), false, slug));
    }

    @PostMapping("/api/boxes/{slug}/letters/{publicId}/notify")
    public Map<String, String> notify(@PathVariable String slug, @PathVariable String publicId,
                                      @RequestBody Dtos.NotifyRequest body, HttpServletRequest request) {
        publicBoxes.activeBox(slug);
        senderNotify.subscribe(publicId, body.token(), body.email(), hashing.ip(ClientIp.resolve(request)));
        return Map.of("message", NOTIFY_DONE);
    }

    /** 주인이 공개한 노래 목록. */
    @GetMapping("/api/boxes/{slug}/songs")
    public Dtos.SongsPage songs(@PathVariable String slug, @RequestParam(defaultValue = "0") int page,
                                @AuthenticationPrincipal MemberPrincipal me) {
        PublicBoxService.PublicBoxView view = publicBoxes.view(slug, page);
        return new Dtos.SongsPage(views.box(view.box(), me), views.tiles(view.published().getContent(), false, slug),
                view.published().getNumber(), view.published().getTotalPages(), views.reasons());
    }

    @GetMapping("/api/boxes/{slug}/letters/{publicId}")
    public Dtos.PublicLetter letter(@PathVariable String slug, @PathVariable String publicId,
                                    @AuthenticationPrincipal MemberPrincipal me) {
        MusicBox box = publicBoxes.activeBox(slug);
        if (box.isSealed(clock.instant())) {
            throw new NotFoundException("편지를 찾을 수 없어요.");
        }
        Letter letter = publicBoxes.publishedLetter(box, publicId);
        return new Dtos.PublicLetter(views.box(box, me), views.tile(letter, false, slug),
                props.absoluteUrl("/b/" + slug + "/l/" + publicId), views.reasons());
    }

    @GetMapping("/api/report/reasons")
    public Map<String, Object> reasons() {
        return Map.of("reasons", views.reasons());
    }

    /** 공개된 편지 신고(편지 주소 또는 공개 ID). 로그인한 회원만(SecurityConfig). */
    @PostMapping("/api/report")
    public Dtos.Notice report(@RequestBody Dtos.ReportRequest body, @AuthenticationPrincipal MemberPrincipal me) {
        reports.reportByPublic(me.memberId(), body.letterRef(), parseReason(body.reason()), body.detail());
        return new Dtos.Notice(props.mail().disabled() ? REPORT_DONE_NO_MAIL : REPORT_DONE);
    }

    @PostMapping("/api/n/unsubscribe/{token}")
    public Map<String, String> unsubscribe(@PathVariable String token) {
        boolean removed = senderNotify.unsubscribe(token);
        Map<String, String> m = new LinkedHashMap<>();
        m.put("title", removed ? "알림 신청을 취소했어요" : "이미 처리된 신청이에요");
        m.put("message", removed ? "메일 주소를 지웠어요. 더 보내지 않아요." : "보낼 알림이 남아 있지 않아요.");
        return m;
    }

    static ResponseEntity<Void> noContent() {
        return ResponseEntity.noContent().build();
    }

    /** 노래 고르는 방법. 모르는 값은 직접 적기로 본다. */
    static LetterSource parseSource(String raw) {
        if ("SEARCH".equalsIgnoreCase(raw)) {
            return LetterSource.SEARCH;
        }
        if ("URL".equalsIgnoreCase(raw)) {
            return LetterSource.URL;
        }
        return LetterSource.TEXT;
    }

    static ReportReason parseReason(String reason) {
        try {
            return ReportReason.valueOf(reason);
        } catch (RuntimeException e) {
            return ReportReason.OTHER;
        }
    }
}
