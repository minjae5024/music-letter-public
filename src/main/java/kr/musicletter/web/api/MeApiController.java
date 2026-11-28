package kr.musicletter.web.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kr.musicletter.app.account.AccountService;
import kr.musicletter.app.account.NotificationSettingsService;
import kr.musicletter.app.box.BoxService;
import kr.musicletter.app.box.InboxService;
import kr.musicletter.app.common.Exceptions;
import kr.musicletter.app.common.Times;
import kr.musicletter.app.notify.NotificationService;
import kr.musicletter.app.ops.EventRecorder;
import kr.musicletter.app.ops.Utm;
import kr.musicletter.app.report.ReportService;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.domain.NotifyChannel;
import kr.musicletter.infra.crypto.Hashing;
import kr.musicletter.web.auth.MemberPrincipal;
import kr.musicletter.web.support.ClientIp;
import kr.musicletter.web.support.SenderIdentityService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 로그인한 회원의 API: 박스 목록·만들기·수신함·설정, 편지 조작, 알림 설정, 탈퇴. 보안 설정이 /api/me/** 를 회원에게만 연다. */
@RestController
@RequestMapping("/api/me")
public class MeApiController {

    private final AccountService accounts;
    private final BoxService boxes;
    private final InboxService inbox;
    private final ReportService reports;
    private final NotificationSettingsService settings;
    private final NotificationService notifications;
    private final SenderIdentityService senders;
    private final MusicLetterProperties props;
    private final LetterViews views;
    private final Hashing hashing;
    private final EventRecorder events;

    public MeApiController(AccountService accounts, BoxService boxes, InboxService inbox, ReportService reports,
                           NotificationSettingsService settings, NotificationService notifications,
                           SenderIdentityService senders, MusicLetterProperties props, LetterViews views,
                           Hashing hashing, EventRecorder events) {
        this.hashing = hashing;
        this.events = events;
        this.accounts = accounts;
        this.boxes = boxes;
        this.inbox = inbox;
        this.reports = reports;
        this.settings = settings;
        this.notifications = notifications;
        this.senders = senders;
        this.props = props;
        this.views = views;
    }

    // ── 박스 ──

    @GetMapping("/boxes")
    public Map<String, Object> myBoxes(@AuthenticationPrincipal MemberPrincipal me) {
        Member member = accounts.get(me.memberId());
        Map<String, Object> m = new LinkedHashMap<>();
        Map<String, Object> mem = new LinkedHashMap<>();
        mem.put("email", member.getEmail());
        // 실효 채널의 이름(이메일 알림을 골랐어도 메일이 꺼져 있으면 '받지 않음').
        mem.put("notifyChannelLabel", notifications.effectiveChannel(member).label());
        mem.put("notifyIssue", member.getNotifyIssue());
        m.put("member", mem);
        m.put("boxes", boxes.listMine(me.memberId()).stream().map(s -> {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("id", s.box().getId());
            b.put("slug", s.box().getSlug());
            b.put("title", s.box().getTitle());
            b.put("letterCount", s.box().getLetterCount());
            b.put("publishedCount", s.box().getPublishedCount());
            b.put("sealed", s.sealed());
            b.put("unread", s.unread());
            b.put("sealUntilText", s.sealed() ? Times.shortDateTime(s.box().getSealUntil()) : null);
            return b;
        }).toList());
        m.put("maxBoxes", BoxService.MAX_ACTIVE_BOXES);
        return m;
    }

    @PostMapping("/boxes")
    public Map<String, Object> create(@AuthenticationPrincipal MemberPrincipal me, @RequestBody Dtos.CreateBox body,
                                      HttpServletRequest request) {
        Instant sealUntil = null;
        if ("date".equals(body.sealMode())) {
            sealUntil = Times.parseInput(body.sealUntil());
            if (sealUntil == null) {
                throw Exceptions.badRequest("INVALID_SEAL", "여는 날짜와 시각을 골라 주세요.");
            }
        }
        String senderHash = senders.resolve(request).map(SenderIdentityService.Sender::tokenHash).orElse(null);
        MusicBox box = boxes.create(me.memberId(), body.title(), body.description(), sealUntil, senderHash);
        events.recordSource(Utm.Step.BOX_CREATED, Utm.of(body.utmSource(), body.utmCampaign(), body.utmContent()));
        return Map.of("id", box.getId(), "slug", box.getSlug());
    }

    @GetMapping("/boxes/{id}")
    public Map<String, Object> inbox(@AuthenticationPrincipal MemberPrincipal me, @PathVariable Long id,
                                     @RequestParam(defaultValue = "all") String tab,
                                     @RequestParam(defaultValue = "0") int page) {
        InboxService.InboxView view = inbox.view(me.memberId(), id, InboxService.Tab.parse(tab), page);
        MusicBox box = view.box();
        Member member = accounts.get(me.memberId());
        Map<String, Object> m = new LinkedHashMap<>();
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("id", box.getId());
        b.put("slug", box.getSlug());
        b.put("title", box.getTitle());
        b.put("description", box.getDescription());
        b.put("letterCount", box.getLetterCount());
        b.put("publishedCount", box.getPublishedCount());
        b.put("sealUntilText", box.getSealUntil() == null ? null : Times.full(box.getSealUntil()));
        b.put("sealInput", box.getSealUntil() == null ? null : Times.toInputValue(box.getSealUntil()));
        b.put("remaining", view.sealed() ? views.remaining(box.getSealUntil()) : null);
        b.put("paused", box.isPaused());
        b.put("suspended", box.isSuspended());
        m.put("box", b);
        m.put("sealed", view.sealed());
        m.put("justOpened", view.justOpened());
        m.put("tab", view.tab().param());
        m.put("tiles", views.tiles(view.letters().getContent(), true, box.getSlug()));
        m.put("page", view.letters().getNumber());
        m.put("totalPages", view.letters().getTotalPages());
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("all", view.countAll());
        counts.put("published", view.countPublished());
        counts.put("hidden", view.countHidden());
        counts.put("unread", view.unread());
        m.put("counts", counts);
        m.put("lastArrival", view.arrivals().isEmpty() ? null : views.rel(view.arrivals().get(0)));
        m.put("shareUrl", props.absoluteUrl("/b/" + box.getSlug()));
        m.put("notifyIssue", member.getNotifyIssue());
        m.put("reasons", views.reasons());
        return m;
    }

    @PostMapping("/boxes/{id}/settings")
    public Dtos.Notice settings(@AuthenticationPrincipal MemberPrincipal me, @PathVariable Long id,
                                @RequestBody Dtos.BoxSettings body) {
        boxes.update(me.memberId(), id, body.title(), body.description());
        return new Dtos.Notice("박스 정보를 바꿨어요.");
    }

    @PostMapping("/boxes/{id}/seal")
    public Dtos.Notice seal(@AuthenticationPrincipal MemberPrincipal me, @PathVariable Long id,
                            @RequestBody Dtos.SealRequest body) {
        Instant t = Times.parseInput(body.sealUntil());
        if (t == null) {
            throw Exceptions.badRequest("INVALID_SEAL", "날짜와 시각을 골라 주세요.");
        }
        boxes.changeSeal(me.memberId(), id, t);
        return new Dtos.Notice("여는 날을 바꿨어요.");
    }

    @PostMapping("/boxes/{id}/open")
    public Dtos.Notice open(@AuthenticationPrincipal MemberPrincipal me, @PathVariable Long id) {
        boxes.openEarly(me.memberId(), id);
        return new Dtos.Notice("박스를 열었어요.");
    }

    /** 편지 받기 잠시 멈춤·다시 받기(봉인 중에도 된다). */
    @PostMapping("/boxes/{id}/pause")
    public Dtos.Notice pause(@AuthenticationPrincipal MemberPrincipal me, @PathVariable Long id,
                             @RequestBody Dtos.PauseRequest body) {
        boolean paused = Dtos.flag(body.paused());
        boxes.setPaused(me.memberId(), id, paused);
        return new Dtos.Notice(paused ? "편지 받기를 멈췄어요. 보내는 사람에게는 잠시 멈췄다는 안내가 보여요."
                : "다시 편지를 받아요.");
    }

    /** 오늘 들어온 편지 모두 숨기기(봉인 중에도 된다). */
    @PostMapping("/boxes/{id}/hide-today")
    public Dtos.Notice hideToday(@AuthenticationPrincipal MemberPrincipal me, @PathVariable Long id) {
        int hidden = inbox.hideArrivedToday(me.memberId(), id);
        return new Dtos.Notice(hidden == 0 ? "오늘 들어온 편지 중 숨길 편지가 없어요."
                : "오늘 들어온 편지 " + hidden + "통을 숨겼어요. '숨김' 탭에서 다시 꺼낼 수 있어요.");
    }

    @PostMapping("/boxes/{id}/delete")
    public Dtos.Notice deleteBox(@AuthenticationPrincipal MemberPrincipal me, @PathVariable Long id) {
        boxes.delete(me.memberId(), id);
        return new Dtos.Notice("뮤직박스를 지웠어요.");
    }

    // ── 편지 ──

    @PostMapping("/letters/{id}/read")
    public ResponseEntity<Void> read(@AuthenticationPrincipal MemberPrincipal me, @PathVariable Long id) {
        inbox.markRead(me.memberId(), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/letters/{id}/publish")
    public Dtos.Notice publish(@AuthenticationPrincipal MemberPrincipal me, @PathVariable Long id) {
        inbox.publish(me.memberId(), id);
        return new Dtos.Notice("박스 페이지에 공개했어요.");
    }

    @PostMapping("/letters/{id}/unpublish")
    public Dtos.Notice unpublish(@AuthenticationPrincipal MemberPrincipal me, @PathVariable Long id) {
        inbox.unpublish(me.memberId(), id);
        return new Dtos.Notice("공개를 취소했어요.");
    }

    @PostMapping("/letters/{id}/hide")
    public Dtos.Notice hide(@AuthenticationPrincipal MemberPrincipal me, @PathVariable Long id) {
        inbox.hide(me.memberId(), id);
        return new Dtos.Notice("숨겼어요. '숨김' 탭에서 다시 볼 수 있어요.");
    }

    @PostMapping("/letters/{id}/unhide")
    public Dtos.Notice unhide(@AuthenticationPrincipal MemberPrincipal me, @PathVariable Long id) {
        inbox.unhide(me.memberId(), id);
        return new Dtos.Notice("다시 꺼냈어요.");
    }

    @PostMapping("/letters/{id}/delete")
    public Dtos.Notice deleteLetter(@AuthenticationPrincipal MemberPrincipal me, @PathVariable Long id) {
        inbox.delete(me.memberId(), id);
        return new Dtos.Notice("편지를 지웠어요.");
    }

    /** 신고(편지는 바로 숨김). alsoBlock 이면 보낸 사람도 차단하고 그 사람의 다른 편지도 숨긴다. */
    @PostMapping("/letters/{id}/report")
    public Dtos.Notice report(@AuthenticationPrincipal MemberPrincipal me, @PathVariable Long id,
                              @RequestBody Dtos.ReportRequest body) {
        reports.reportByMember(me.memberId(), id, PublicApiController.parseReason(body.reason()), body.detail());
        if (Dtos.flag(body.alsoBlock())) {
            inbox.blockSender(me.memberId(), id, true);
            return new Dtos.Notice("신고하고 보낸 사람을 차단했어요. 편지는 숨겼고, 운영자가 확인할게요.");
        }
        return new Dtos.Notice("신고했어요. 편지는 숨겼고, 운영자가 확인할게요.");
    }

    @PostMapping("/letters/{id}/block-sender")
    public Dtos.Notice block(@AuthenticationPrincipal MemberPrincipal me, @PathVariable Long id,
                             @RequestBody(required = false) Dtos.BlockRequest body) {
        int hidden = inbox.blockSender(me.memberId(), id, body != null && Dtos.flag(body.hideOthers()));
        // 차단은 보낸 사람의 브라우저 쿠키 기준이라 다른 앱·브라우저에서 보내면 걸리지 않는다. 그만큼만 알린다.
        return new Dtos.Notice("보낸 사람을 차단했어요. 그 사람이 같은 브라우저에서 보내는 편지는 더 받지 않아요."
                + (hidden > 0 ? " (편지 " + hidden + "통 숨김)" : ""));
    }

    // ── 알림 설정 ──

    @GetMapping("/settings/notifications")
    public Map<String, Object> notifications(@AuthenticationPrincipal MemberPrincipal me) {
        NotificationSettingsService.SettingsView view = settings.view(me.memberId());
        Map<String, Object> m = new LinkedHashMap<>();
        // channel 은 실효 채널. email·emailVerified 는 메일이 꺼져 있어도 내린다(지우기 버튼이 동작해야 한다).
        m.put("channel", view.channel().name());
        m.put("email", view.member().getEmail());
        m.put("emailVerified", view.member().hasVerifiedEmail());
        m.put("emailAvailable", view.emailAvailable());
        m.put("kakaoAvailable", view.kakaoAvailable());
        m.put("kakaoLinked", view.kakaoLinked());
        m.put("kakaoFake", view.kakaoFake());
        m.put("notifyIssue", view.member().getNotifyIssue());
        return m;
    }

    @PostMapping("/settings/notifications")
    public Dtos.Notice changeChannel(@AuthenticationPrincipal MemberPrincipal me, @RequestBody Dtos.ChannelRequest body) {
        NotifyChannel channel;
        try {
            channel = NotifyChannel.valueOf(body.channel());
        } catch (RuntimeException e) {
            throw Exceptions.badRequest("INVALID_CHANNEL", "알림 방법을 골라 주세요.");
        }
        settings.changeChannel(me.memberId(), channel);
        return new Dtos.Notice("알림 받는 방법을 바꿨어요.");
    }

    @PostMapping("/settings/email")
    public Dtos.Notice requestEmail(@AuthenticationPrincipal MemberPrincipal me, @RequestBody Dtos.EmailRequest body,
                                    HttpServletRequest request) {
        settings.requestEmailVerification(me.memberId(), body.email(), hashing.ip(ClientIp.resolve(request)));
        return new Dtos.Notice("인증 메일을 보냈어요. 24시간 안에 메일의 링크를 열어 주세요.");
    }

    @PostMapping("/settings/email/remove")
    public Dtos.Notice removeEmail(@AuthenticationPrincipal MemberPrincipal me) {
        settings.removeEmail(me.memberId());
        return new Dtos.Notice("알림 받을 이메일을 지웠어요.");
    }

    @PostMapping("/settings/kakao/unlink")
    public Dtos.Notice kakaoUnlink(@AuthenticationPrincipal MemberPrincipal me) {
        settings.unlinkKakao(me.memberId());
        return new Dtos.Notice("카카오 연결을 끊었어요.");
    }

    @PostMapping("/settings/issue/dismiss")
    public ResponseEntity<Void> dismiss(@AuthenticationPrincipal MemberPrincipal me) {
        settings.dismissIssue(me.memberId());
        return ResponseEntity.noContent().build();
    }

    // ── 탈퇴 ──

    @PostMapping("/account/delete")
    public Dtos.Next deleteAccount(@AuthenticationPrincipal MemberPrincipal me, @RequestBody Dtos.ConfirmRequest body,
                                   HttpServletRequest request, HttpServletResponse response) {
        if (!"탈퇴".equals(body.confirm() == null ? null : body.confirm().strip())) {
            throw Exceptions.badRequest("CONFIRM", "확인 칸에 '탈퇴'라고 적어 주세요.");
        }
        accounts.deleteAccount(me.memberId());
        new SecurityContextLogoutHandler().logout(request, response, SecurityContextHolder.getContext().getAuthentication());
        return new Dtos.Next("/");
    }

    static List<String> none() {
        return List.of();
    }
}
