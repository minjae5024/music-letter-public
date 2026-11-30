package kr.musicletter.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import kr.musicletter.app.account.LoginIdentity;
import kr.musicletter.app.account.NotificationSettingsService;
import kr.musicletter.app.box.InboxService;
import kr.musicletter.app.box.SealService;
import kr.musicletter.app.common.Exceptions.UserFacingException;
import kr.musicletter.app.letter.SendLetterService.SendOutcome;
import kr.musicletter.app.letter.SenderNotifyService;
import kr.musicletter.app.notify.DigestService;
import kr.musicletter.app.notify.OutboxWorker;
import kr.musicletter.app.ops.SummaryService;
import kr.musicletter.app.report.ReportService;
import kr.musicletter.domain.LetterNotifySubscription;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.domain.NotificationOutbox;
import kr.musicletter.domain.NotifyChannel;
import kr.musicletter.domain.OutboxEnums.OutboxChannel;
import kr.musicletter.domain.OutboxEnums.OutboxStatus;
import kr.musicletter.domain.OutboxEnums.OutboxType;
import kr.musicletter.domain.Provider;
import kr.musicletter.domain.ReportEnums.ReportAction;
import kr.musicletter.infra.mail.MailBudget;
import kr.musicletter.infra.persistence.LetterNotifySubscriptionRepository;
import kr.musicletter.infra.persistence.MemberRepository;
import kr.musicletter.infra.persistence.NotificationOutboxRepository;
import kr.musicletter.support.IntegrationTest;
import kr.musicletter.support.ScriptedKakaoApi;
import kr.musicletter.web.auth.LoginCompletion;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * ML_MAIL_MODE=disabled(Gmail 계정을 아직 쓸 수 없을 때의 운영). 이메일 기능은 화면에서 숨고 API 는 거절하며,
 * 메일을 끄기 전에 이메일 알림을 골라 둔 회원은 저장값(EMAIL)을 그대로 두고 실효 채널만 받지 않음으로 본다.
 * 모드가 다른 컨텍스트라 이 클래스 하나에 모은다(컨텍스트를 더 늘리지 않게).
 */
@SpringBootTest(properties = "ml.mail.mode=disabled")
class MailDisabledIntegrationTest extends IntegrationTest {

    private static final String SETTINGS = "/me/settings/notifications";

    @Autowired
    OutboxWorker worker;

    @Autowired
    NotificationSettingsService settings;

    @Autowired
    InboxService inbox;

    @Autowired
    SenderNotifyService senderNotify;

    @Autowired
    SealService seals;

    @Autowired
    ReportService reports;

    @Autowired
    DigestService digests;

    @Autowired
    MailBudget mailBudget;

    @Autowired
    NotificationOutboxRepository outbox;

    @Autowired
    LetterNotifySubscriptionRepository subscriptions;

    @Autowired
    MemberRepository members;

    @Autowired
    ScriptedKakaoApi kakao;

    @Autowired
    SummaryService summary;

    @Autowired
    @SuppressWarnings("rawtypes")
    SessionRepository sessions;

    /** 메일을 끄기 전에 인증된 이메일로 이메일 알림을 골라 둔 회원. 지금 모드에서는 서비스로 만들 수 없어 표를 고친다. */
    private Member emailMemberFromBefore(String userId, String email) {
        Member m = fixtures.member(userId);
        jdbc.update("UPDATE member SET email = ?, email_verified_at = ?, notify_channel = 'EMAIL' WHERE id = ?",
                email, Timestamp.from(clock.instant()), m.getId());
        return members.findById(m.getId()).orElseThrow();
    }

    private String storedChannel(Member m) {
        return jdbc.queryForObject("SELECT notify_channel FROM member WHERE id = ?", String.class, m.getId());
    }

    private long emailRows() {
        return count("SELECT COUNT(*) FROM notification_outbox WHERE channel = 'EMAIL'");
    }

    /** Redis 세션을 직접 만들어 쿠키로 붙인다(WebIntegrationTest 와 같은 방식). */
    @SuppressWarnings("unchecked")
    private Cookie sessionWith(String name, Object value) {
        Session s = sessions.createSession();
        s.setAttribute(name, value);
        sessions.save(s);
        return new Cookie("ML_SESSION", Base64.getEncoder().encodeToString(s.getId().getBytes(StandardCharsets.UTF_8)));
    }

    /** 브라우저처럼 /api/session 의 CSRF 쿠키와 토큰을 붙인다(WebIntegrationTest 와 같은 방식). */
    private RequestPostProcessor browserCsrf() throws Exception {
        MvcResult session = mvc.perform(get("/api/session")).andReturn();
        Cookie cookie = session.getResponse().getCookie("ML_XSRF");
        Matcher m = Pattern.compile("\"csrfToken\":\"([^\"]+)\"").matcher(session.getResponse().getContentAsString());
        if (cookie == null || !m.find()) {
            throw new IllegalStateException("CSRF 쿠키나 토큰을 찾지 못했어요.");
        }
        String token = m.group(1);
        return request -> {
            List<Cookie> cookies = new ArrayList<>();
            if (request.getCookies() != null) {
                cookies.addAll(List.of(request.getCookies()));
            }
            cookies.add(cookie);
            request.setCookies(cookies.toArray(Cookie[]::new));
            request.addHeader("X-XSRF-TOKEN", token);
            return request;
        };
    }

    @Test
    void 세션과_관리_대시보드가_메일이_꺼진_것을_알린다() throws Exception {
        mvc.perform(get("/api/session"))
                .andExpect(jsonPath("$.site.mailEnabled").value(false))
                .andExpect(jsonPath("$.site.mailMode").value("disabled"));
        Member admin = fixtures.member("test-admin");
        mvc.perform(get("/api/admin/dashboard").with(authentication(fixtures.auth(admin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mailMode").value("disabled"));
    }

    @Test
    void 가입할_때_로그인_이메일을_보여_주지_않고_골라_보내도_저장하지_않는다() throws Exception {
        Cookie pending = sessionWith(LoginCompletion.PENDING_ATTR,
                new LoginIdentity(Provider.GOOGLE, "g-opt", "opt@example.com", true));
        mvc.perform(get("/api/signup/pending").cookie(pending))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.loginEmail").isEmpty())
                .andExpect(jsonPath("$.loginEmailVerified").value(false));
        // 화면을 거치지 않고 선택 동의를 보내도 서버가 무시한다.
        mvc.perform(post("/api/signup/confirm").with(browserCsrf()).cookie(pending)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ageOver14\":true,\"agreeTerms\":true,\"agreePrivacy\":true,\"useLoginEmail\":true}"))
                .andExpect(status().isOk());
        assertThat(count("SELECT COUNT(*) FROM member WHERE provider_user_id = 'g-opt' AND email IS NULL"
                + " AND email_verified_at IS NULL AND notify_channel = 'NONE'")).isEqualTo(1);
    }

    @Test
    void 이메일_알림을_골라_둔_회원은_받지_않음으로_보이고_이메일_등록_인증은_거절하되_지우기는_된다() throws Exception {
        Member m = emailMemberFromBefore("before", "before@example.com");

        mvc.perform(get("/api/me/settings/notifications").with(authentication(fixtures.auth(m))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.channel").value("NONE"))
                .andExpect(jsonPath("$.emailAvailable").value(false))
                .andExpect(jsonPath("$.email").value("before@example.com"))
                .andExpect(jsonPath("$.emailVerified").value(true));
        mvc.perform(get("/api/me/boxes").with(authentication(fixtures.auth(m))))
                .andExpect(jsonPath("$.member.notifyChannelLabel").value(NotifyChannel.NONE.label()));

        mvc.perform(post("/api/me/settings/email").with(browserCsrf()).with(authentication(fixtures.auth(m)))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"new@example.com\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MAIL_DISABLED"));
        mvc.perform(post("/api/me/settings/notifications").with(browserCsrf()).with(authentication(fixtures.auth(m)))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"channel\":\"EMAIL\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MAIL_DISABLED"));
        mvc.perform(get("/me/verify-email").param("token", "any-token").with(authentication(fixtures.auth(m))))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl(SETTINGS + "?error=MAIL_DISABLED"));
        assertThat(count("SELECT COUNT(*) FROM email_verification")).isZero();
        // 화면이 보여 주는 실효 채널(받지 않음) 그대로 저장을 눌러도 저장값은 지우지 않는다(메일을 다시 켜면 돌아온다).
        mvc.perform(post("/api/me/settings/notifications").with(browserCsrf()).with(authentication(fixtures.auth(m)))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"channel\":\"NONE\"}"))
                .andExpect(status().isOk());
        assertThat(storedChannel(m)).isEqualTo("EMAIL");

        // 저장된 주소는 스스로 지울 수 있다.
        mvc.perform(post("/api/me/settings/email/remove").with(browserCsrf()).with(authentication(fixtures.auth(m))))
                .andExpect(status().isOk());
        assertThat(count("SELECT COUNT(*) FROM member WHERE id = ? AND email IS NULL AND notify_channel = 'NONE'",
                m.getId())).isEqualTo(1);
    }

    @Test
    void 새_편지_봉인_열림_신고_결과_요약은_이메일_알림을_만들지_않는다() throws Exception {
        Member owner = emailMemberFromBefore("owner", "owner@example.com");
        MusicBox box = fixtures.box(owner, "박스");
        SendOutcome sent = fixtures.send(box, "a", "dQw4w9WgXcQ", "안녕");
        MusicBox sealed = fixtures.sealedBox(owner, "일주일 뒤", clock.instant().plus(Duration.ofDays(7)));
        fixtures.send(sealed, "b", "dQw4w9WgXcQ", "열리면 들어 봐");
        clock.advance(Duration.ofDays(8));
        seals.openDue();

        // 공개된 편지를 이메일 알림을 골라 둔 다른 회원이 신고하고, 관리자가 처리한다.
        inbox.publish(owner.getId(), fixtures.letter(sent.letterPublicId()).getId());
        Member reporter = emailMemberFromBefore("reporter", "reporter@example.com");
        mvc.perform(post("/api/report").with(browserCsrf()).with(authentication(fixtures.auth(reporter)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"letterRef\":\"" + sent.letterPublicId() + "\",\"reason\":\"SPAM\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notice", not(containsString("이메일"))));
        Long reportId = jdbc.queryForObject("SELECT id FROM report", Long.class);
        reports.resolve(reportId, ReportAction.HIDE, null);

        assertThat(digests.buildDigests()).isZero();
        worker.processDue();

        assertThat(emailRows()).isZero();
        assertThat(MAIL.getReceivedMessages()).isEmpty();
        assertThat(storedChannel(owner)).isEqualTo("EMAIL");
    }

    @Test
    void 메일을_끄기_전에_남은_이메일_알림은_보내지_않고_취소하며_다시_보내기도_거절한다() throws Exception {
        Member m = emailMemberFromBefore("before", "before@example.com");
        NotificationOutbox left = outbox.save(NotificationOutbox.create(OutboxChannel.EMAIL, OutboxType.LETTER_RECEIVED,
                m.getId(), null, "BOX", 1L, "{}", clock.instant()));

        // 막 생긴 행은 모드를 바꾸는 배포 동안 아직 메일을 보내는 슬롯이 보낼 수 있게 취소하지 않고 미룬다.
        worker.processDue();
        NotificationOutbox young = outbox.findById(left.getId()).orElseThrow();
        assertThat(young.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(young.getAttempts()).isZero();
        assertThat(young.getNextAttemptAt()).isAfter(clock.instant());

        clock.advance(OutboxWorker.MAIL_SWITCH_GRACE.plusSeconds(1));
        worker.processDue();

        NotificationOutbox after = outbox.findById(left.getId()).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(OutboxStatus.CANCELLED);
        assertThat(after.getLastError()).isEqualTo("mail disabled");
        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE status = 'FAILED'")).isZero();
        assertThat(mailBudget.used(clock.instant())).isZero();
        assertThat(MAIL.getReceivedMessages()).isEmpty();

        Member admin = fixtures.member("test-admin");
        mvc.perform(post("/api/admin/outbox/" + left.getId() + "/retry").with(browserCsrf())
                        .with(authentication(fixtures.auth(admin))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MAIL_DISABLED"));
        assertThat(outbox.findById(left.getId()).orElseThrow().getStatus()).isEqualTo(OutboxStatus.CANCELLED);
    }

    @Test
    void 보낸_사람에게_알림_신청_토큰을_주지_않고_신청과_남은_신청은_보관하지_않는다() throws Exception {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "박스");
        MvcResult page = mvc.perform(get("/api/boxes/" + box.getSlug())).andExpect(status().isOk()).andReturn();
        Cookie sid = page.getResponse().getCookie("ml_sid");
        mvc.perform(post("/api/boxes/" + box.getSlug() + "/letters").with(browserCsrf()).cookie(sid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"submitKey\":\"" + UUID.randomUUID() + "\",\"source\":\"SEARCH\","
                                + "\"videoId\":\"dQw4w9WgXcQ\",\"songTitle\":\"\",\"songArtist\":\"\",\"videoUrl\":\"\","
                                + "\"message\":\"들어 봐\",\"showNickname\":false,\"nickname\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notifyToken").isEmpty());

        SendOutcome sent = fixtures.send(box, "sender", "dQw4w9WgXcQ", null);
        String token = senderNotify.issueToken(sent.letterPublicId());
        assertThatThrownBy(() -> senderNotify.subscribe(sent.letterPublicId(), token, "sender@example.com", "ip-hash"))
                .isInstanceOf(UserFacingException.class).hasMessageContaining("이메일 알림");

        // 메일을 끄기 전에 받아 둔 신청은 주인이 열 때 보내지 않고 지운다.
        Long letterId = fixtures.letter(sent.letterPublicId()).getId();
        subscriptions.save(new LetterNotifySubscription(letterId, "sender@example.com", "unsub-token-1",
                clock.instant()));
        inbox.markRead(owner.getId(), letterId);
        worker.processDue();

        assertThat(count("SELECT COUNT(*) FROM letter_notify_subscription")).isZero();
        assertThat(emailRows()).isZero();
        assertThat(MAIL.getReceivedMessages()).isEmpty();
    }

    @Test
    void 카카오_알림을_해제하면_인증된_이메일이_있어도_받지_않음으로_내린다() {
        kakao.reset();
        Member m = emailMemberFromBefore("g1", "g1@example.com");
        settings.completeKakaoLink(m.getId(), "fake-code");
        assertThat(storedChannel(m)).isEqualTo("KAKAO");

        settings.unlinkKakao(m.getId());

        assertThat(storedChannel(m)).isEqualTo("NONE");
    }

    @Test
    void 카카오_토큰이_세_번_실패해_연결이_끊겨도_인증된_이메일로_내리지_않는다() {
        kakao.reset();
        Member m = emailMemberFromBefore("k3", "k3@example.com");
        settings.completeKakaoLink(m.getId(), "fake-code");
        fixtures.send(fixtures.box(m, "카톡 박스"), "a", "dQw4w9WgXcQ", "안녕");
        kakao.rejectNextSends(100);
        kakao.rejectRefresh(true);

        worker.processDue();
        clock.advance(Duration.ofMinutes(1).plusSeconds(1));
        worker.processDue();
        clock.advance(Duration.ofMinutes(5).plusSeconds(1));
        worker.processDue();

        assertThat(count("SELECT COUNT(*) FROM kakao_token")).isZero();
        assertThat(storedChannel(m)).isEqualTo("NONE");
        assertThat(members.findById(m.getId()).orElseThrow().getNotifyIssue()).isEqualTo(Member.ISSUE_KAKAO_DISCONNECTED);
    }

    @Test
    void 끄기_전에_요약을_기다리던_메일은_취소해_다시_켠_날_지난_편지가_오늘_것으로_나가지_않는다() {
        Member m = emailMemberFromBefore("budget", "budget@example.com");
        NotificationOutbox skipped = NotificationOutbox.create(OutboxChannel.EMAIL, OutboxType.LETTER_RECEIVED,
                m.getId(), null, "BOX", 1L, "{\"boxTitle\":\"박스\"}", clock.instant());
        skipped.skipToDigest(clock.instant());
        Long id = outbox.save(skipped).getId();

        assertThat(digests.buildDigests()).isZero();

        NotificationOutbox after = outbox.findById(id).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(OutboxStatus.CANCELLED);
        assertThat(after.getLastError()).isEqualTo("mail disabled");
        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE type = 'DIGEST'")).isZero();
    }

    @Test
    void 끄기_전에_만든_발신자_알림을_취소하면_발신자_이메일도_지운다() {
        Member owner = fixtures.member("owner");
        SendOutcome sent = fixtures.send(fixtures.box(owner, "박스"), "sender", "dQw4w9WgXcQ", null);
        LetterNotifySubscription sub = new LetterNotifySubscription(fixtures.letter(sent.letterPublicId()).getId(),
                "sender@example.com", "unsub-token-2", clock.instant());
        sub.markNotified(clock.instant());
        sub = subscriptions.save(sub);
        // 주인이 메일이 켜져 있을 때 열어 만든 알림(회원이 아닌 받는 주소)이 메일을 끈 뒤까지 남았다.
        NotificationOutbox row = outbox.save(NotificationOutbox.create(OutboxChannel.EMAIL, OutboxType.SENDER_NOTIFY,
                null, "sender@example.com", "LETTER", 1L, "{\"subscriptionId\":" + sub.getId() + "}", clock.instant()));
        clock.advance(OutboxWorker.MAIL_SWITCH_GRACE.plusSeconds(1));

        worker.processDue();

        NotificationOutbox after = outbox.findById(row.getId()).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(OutboxStatus.CANCELLED);
        assertThat(after.getRecipient()).isNull();
        assertThat(count("SELECT COUNT(*) FROM letter_notify_subscription")).isZero();
        assertThat(MAIL.getReceivedMessages()).isEmpty();
    }

    @Test
    void 디스코드_일일_요약은_메일_예산_대신_메일이_꺼진_것을_알린다() {
        assertThat(summary.dailySummary()).contains("메일 꺼짐").doesNotContain("최근 24시간 메일");
    }
}
