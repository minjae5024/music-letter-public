package kr.musicletter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import kr.musicletter.app.box.InboxService;
import kr.musicletter.app.card.CardService;
import kr.musicletter.app.common.Exceptions.RateLimitedException;
import kr.musicletter.app.common.Exceptions.UserFacingException;
import kr.musicletter.app.notify.OutboxWorker;
import kr.musicletter.app.report.ReportService;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.LetterStatus;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.domain.Report;
import kr.musicletter.domain.ReportEnums.ReportAction;
import kr.musicletter.domain.ReportReason;
import kr.musicletter.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * 공개 신고는 로그인한 회원만 한다. 신고만으로 공개를 멈추지 않고 운영자가 확인해 정한다.
 */
class PublicReportIntegrationTest extends IntegrationTest {

    @Autowired
    ReportService reports;

    @Autowired
    InboxService inbox;

    @Autowired
    CardService cards;

    @Autowired
    OutboxWorker worker;

    /** 브라우저처럼 /api/session 의 CSRF 쿠키와 토큰을 붙인다. */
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

    private static String reportJson(String letterRef, String reason) {
        return "{\"letterRef\":\"" + letterRef + "\",\"reason\":\"" + reason + "\",\"detail\":\"\"}";
    }

    private Letter publishedLetter(Member owner, MusicBox box, String senderToken, String message) {
        Letter letter = fixtures.letter(fixtures.sendText(box, senderToken, "노래 " + senderToken, null, message)
                .letterPublicId());
        inbox.publish(owner.getId(), letter.getId());
        return fixtures.letter(letter.getPublicId());
    }

    private static long cardFiles(String publicId) throws Exception {
        Path dir = Path.of("build", "test-cards");
        if (!Files.isDirectory(dir)) {
            return 0;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            return files.filter(p -> p.getFileName().toString().startsWith(publicId + "-")).count();
        }
    }

    @Test
    void 로그인하지_않으면_공개_신고는_401이고_아무것도_남기지_않는다() throws Exception {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "공개 박스");
        Letter letter = publishedLetter(owner, box, "a", "공개된 편지");

        mvc.perform(post("/api/report").with(browserCsrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(reportJson(letter.getPublicId(), "PRIVACY")))
                .andExpect(status().isUnauthorized());

        assertThat(count("SELECT COUNT(*) FROM report")).isZero();
        assertThat(fixtures.letter(letter.getPublicId()).getStatus()).isEqualTo(LetterStatus.PUBLISHED);
    }

    @Test
    void 회원의_공개_신고는_신고한_회원을_남기고_이메일은_받지_않는다() throws Exception {
        Member owner = fixtures.member("owner");
        Member reporter = fixtures.member("reporter");
        MusicBox box = fixtures.box(owner, "공개 박스");
        Letter letter = publishedLetter(owner, box, "a", "광고 같은 편지");

        // 예전 화면이 보내던 email 칸이 있어도 무시한다.
        mvc.perform(post("/api/report").with(browserCsrf()).with(authentication(fixtures.auth(reporter)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"letterRef\":\"" + letter.getPublicId() + "\",\"reason\":\"SPAM\",\"detail\":\"\","
                                + "\"email\":\"old@example.com\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notice").value(containsString("운영자가 확인")));

        assertThat(jdbc.queryForMap("SELECT reporter_type, reporter_member_id, contact_email FROM report"))
                .containsEntry("reporter_type", "PUBLIC")
                .containsEntry("contact_email", null)
                .satisfies(row -> assertThat(((Number) row.get("reporter_member_id")).longValue())
                        .isEqualTo(reporter.getId()));
        // 스팸 신고 한 건은 공개를 멈추지 않는다.
        assertThat(fixtures.letter(letter.getPublicId()).getStatus()).isEqualTo(LetterStatus.PUBLISHED);
    }

    @Test
    void 개인정보_신고도_공개를_유지하고_운영자가_숨기면_공개_목록과_카드에서_빠진다() throws Exception {
        Member owner = fixtures.member("owner");
        Member reporter = fixtures.member("reporter");
        MusicBox box = fixtures.box(owner, "공개 박스");
        Letter letter = publishedLetter(owner, box, "a", "전화번호가 적힌 편지");
        cards.publicLetterCard(letter.getPublicId(), CardService.LetterFormat.OG);

        mvc.perform(post("/api/report").with(browserCsrf()).with(authentication(fixtures.auth(reporter)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reportJson(letter.getPublicId(), "PRIVACY")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notice").value(containsString("운영자가 확인")));

        Letter kept = fixtures.letter(letter.getPublicId());
        assertThat(kept.getStatus()).isEqualTo(LetterStatus.PUBLISHED);
        assertThat(fixtures.reload(box).getPublishedCount()).isEqualTo(1);
        assertThat(cardFiles(letter.getPublicId())).isEqualTo(1);
        mvc.perform(get("/api/boxes/" + box.getSlug() + "/songs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.tiles.length()").value(1));

        Long reportId = jdbc.queryForObject("SELECT id FROM report", Long.class);
        reports.resolve(reportId, ReportAction.HIDE, null);

        assertThat(fixtures.letter(letter.getPublicId()).getStatus()).isEqualTo(LetterStatus.ADMIN_BLOCKED);
        assertThat(fixtures.reload(box).getPublishedCount()).isZero();
        assertThat(cardFiles(letter.getPublicId())).isZero();
        mvc.perform(get("/api/boxes/" + box.getSlug() + "/songs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.tiles.length()").value(0));
        mvc.perform(get("/cards/letter/" + letter.getPublicId() + ".png")).andExpect(status().isNotFound());
        // 운영자가 가린 편지는 주인이 다시 공개할 수 없다.
        assertThatThrownBy(() -> inbox.publish(owner.getId(), letter.getId())).isInstanceOf(UserFacingException.class);
    }

    @Test
    void 여러_회원이_신고해도_공개를_유지하고_같은_회원의_거듭된_신고는_막는다() {
        Member owner = fixtures.member("owner");
        Member first = fixtures.member("first");
        MusicBox box = fixtures.box(owner, "공개 박스");
        Letter letter = publishedLetter(owner, box, "a", "기분 나쁜 편지");

        reports.reportByPublic(first.getId(), letter.getPublicId(), ReportReason.SEXUAL, null);
        assertThatThrownBy(() -> reports.reportByPublic(first.getId(), letter.getPublicId(), ReportReason.HARASSMENT,
                null)).isInstanceOf(UserFacingException.class).hasMessageContaining("이미 신고한");
        reports.reportByPublic(fixtures.member("second").getId(), letter.getPublicId(), ReportReason.PRIVACY, null);
        reports.reportByPublic(fixtures.member("third").getId(), letter.getPublicId(), ReportReason.OTHER, null);

        Letter kept = fixtures.letter(letter.getPublicId());
        assertThat(kept.getStatus()).isEqualTo(LetterStatus.PUBLISHED);
        assertThat(fixtures.reload(box).getPublishedCount()).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM report")).isEqualTo(3);
    }

    @Test
    void 운영자가_신고를_기각하면_공개를_그대로_유지한다() {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "공개 박스");
        Letter letter = publishedLetter(owner, box, "a", "괜찮은 편지");
        Report one = reports.reportByPublic(fixtures.member("first").getId(), letter.getPublicId(),
                ReportReason.HARASSMENT, null);
        Report two = reports.reportByPublic(fixtures.member("second").getId(), letter.getPublicId(),
                ReportReason.PRIVACY, null);

        reports.resolve(one.getId(), ReportAction.NONE, "문제없음");
        reports.resolve(two.getId(), ReportAction.NONE, "문제없음");

        assertThat(fixtures.letter(letter.getPublicId()).getStatus()).isEqualTo(LetterStatus.PUBLISHED);
        assertThat(fixtures.reload(box).getPublishedCount()).isEqualTo(1);
    }

    @Test
    void 운영자가_임시조치한_편지를_복원하면_주인이_다시_공개를_정한다() {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "공개 박스");
        Letter letter = publishedLetter(owner, box, "a", "성적인 편지");
        Report report = reports.reportByPublic(fixtures.member("reporter").getId(), letter.getPublicId(),
                ReportReason.SEXUAL, null);

        reports.resolve(report.getId(), ReportAction.TEMP_BLOCK, null);
        Letter blocked = fixtures.letter(letter.getPublicId());
        assertThat(blocked.getStatus()).isEqualTo(LetterStatus.ADMIN_BLOCKED);
        assertThat(fixtures.reload(box).getPublishedCount()).isZero();

        reports.restore(letter.getId(), null);
        assertThat(fixtures.letter(letter.getPublicId()).getStatus()).isEqualTo(LetterStatus.RECEIVED);
        inbox.publish(owner.getId(), letter.getId());
        assertThat(fixtures.letter(letter.getPublicId()).getStatus()).isEqualTo(LetterStatus.PUBLISHED);
    }

    @Test
    void 회원당_하루_신고_수를_넘으면_429이고_다음_날_다시_할_수_있다() throws Exception {
        Member owner = fixtures.member("owner");
        Member reporter = fixtures.member("reporter");
        MusicBox box = fixtures.box(owner, "공개 박스");
        List<Letter> published = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            published.add(publishedLetter(owner, box, "sender-" + i, "편지 " + i));
            clock.advance(Duration.ofSeconds(11));
        }

        for (int i = 0; i < 10; i++) {
            // 분당 3건 제한에 걸리지 않게 1분씩 띄운다.
            clock.advance(Duration.ofMinutes(1));
            reports.reportByPublic(reporter.getId(), published.get(i).getPublicId(), ReportReason.SPAM, null);
        }
        clock.advance(Duration.ofMinutes(1));
        mvc.perform(post("/api/report").with(browserCsrf()).with(authentication(fixtures.auth(reporter)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reportJson(published.get(10).getPublicId(), "SPAM")))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message").value(containsString("하루 10건")));
        assertThat(count("SELECT COUNT(*) FROM report")).isEqualTo(10);
        // 다른 회원은 막히지 않는다.
        reports.reportByPublic(fixtures.member("other").getId(), published.get(10).getPublicId(), ReportReason.SPAM,
                null);

        clock.advance(Duration.ofDays(1));
        reports.reportByPublic(reporter.getId(), published.get(11).getPublicId(), ReportReason.SPAM, null);
        assertThat(count("SELECT COUNT(*) FROM report WHERE reporter_member_id = ?", reporter.getId())).isEqualTo(11);
    }

    @Test
    void 분당_신고는_회원마다_3건까지() {
        Member owner = fixtures.member("owner");
        Member reporter = fixtures.member("reporter");
        MusicBox box = fixtures.box(owner, "공개 박스");
        List<Letter> published = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            published.add(publishedLetter(owner, box, "sender-" + i, "편지 " + i));
            clock.advance(Duration.ofSeconds(11));
        }
        clock.advance(Duration.ofMinutes(1));
        for (int i = 0; i < 3; i++) {
            reports.reportByPublic(reporter.getId(), published.get(i).getPublicId(), ReportReason.SPAM, null);
        }

        assertThatThrownBy(() -> reports.reportByPublic(reporter.getId(), published.get(3).getPublicId(),
                ReportReason.SPAM, null)).isInstanceOf(RateLimitedException.class);
    }

    @Test
    void 처리_결과는_신고한_회원의_인증된_이메일로_보내고_이메일이_없으면_보내지_않는다() throws Exception {
        Member owner = fixtures.member("owner");
        Member withEmail = fixtures.memberWithEmail("with-email", "reporter@example.com");
        Member withoutEmail = fixtures.member("without-email");
        MusicBox box = fixtures.box(owner, "공개 박스");
        Letter a = publishedLetter(owner, box, "a", "편지 하나");
        clock.advance(Duration.ofSeconds(11));
        Letter b = publishedLetter(owner, box, "b", "편지 둘");
        Report first = reports.reportByPublic(withEmail.getId(), a.getPublicId(), ReportReason.SPAM, null);
        Report second = reports.reportByPublic(withoutEmail.getId(), b.getPublicId(), ReportReason.SPAM, null);
        MAIL.purgeEmailFromAllMailboxes();

        reports.resolve(first.getId(), ReportAction.HIDE, null);
        reports.resolve(second.getId(), ReportAction.NONE, null);
        worker.processDue();

        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE type = 'REPORT_RESULT'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE type = 'REPORT_RESULT' AND member_id = ?"
                + " AND recipient IS NULL", withEmail.getId())).isEqualTo(1);
        assertThat(MAIL.getReceivedMessages()).singleElement().satisfies(m -> {
            assertThat(m.getAllRecipients()[0].toString()).isEqualTo("reporter@example.com");
            assertThat(m.getSubject()).isEqualTo("Music Letter 신고 처리 결과");
            assertThat(String.valueOf(m.getContent())).contains("숨김(무기한)");
        });
    }
}
