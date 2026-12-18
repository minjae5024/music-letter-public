package kr.musicletter.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import kr.musicletter.app.account.AccountService;
import kr.musicletter.app.account.LoginIdentity;
import kr.musicletter.app.common.Times;
import kr.musicletter.app.ops.MetricsService;
import kr.musicletter.app.ops.SummaryService;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.domain.Provider;
import kr.musicletter.support.IntegrationTest;
import kr.musicletter.web.auth.LoginCompletion;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * 유입 경로(SOURCE_HIT): 첫 화면·박스 방문·가입·박스 만들기에 링크의 utm 을 단계별로 남기고,
 * 회원·박스·행위자와는 잇지 않는다. 박스 주인의 링크 복사·공유는 BOX_SHARED 로 센다.
 */
class SourceTrackingIntegrationTest extends IntegrationTest {

    @Autowired
    MetricsService metrics;

    @Autowired
    SummaryService summary;

    @Autowired
    AccountService accounts;

    @Autowired
    @SuppressWarnings("rawtypes")
    SessionRepository sessions;

    @Test
    void 첫_화면부터_박스_만들기까지_utm_을_단계별로_남기고_회원과_잇지_않는다() throws Exception {
        MusicBox box = fixtures.box(fixtures.member("owner"), "받는 박스");

        mvc.perform(post("/api/events").param("type", "SOURCE_HIT").param("kind", "landing")
                .param("utm_source", "threads").param("utm_campaign", "xmas").param("utm_content", "th13"))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/boxes/" + box.getSlug()).param("utm_source", "threads").param("utm_campaign", "xmas")
                .param("utm_content", "th13")).andExpect(status().isOk());

        LoginIdentity identity = new LoginIdentity(Provider.KAKAO, "from-threads", null, false);
        mvc.perform(post("/api/signup/confirm").with(browserCsrf()).cookie(sessionWith(LoginCompletion.PENDING_ATTR, identity))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ageOver14\":true,\"agreeTerms\":true,\"agreePrivacy\":true,"
                                + "\"utmSource\":\"threads\",\"utmCampaign\":\"xmas\",\"utmContent\":\"th13\"}"))
                .andExpect(status().isOk());
        Long memberId = jdbc.queryForObject("SELECT id FROM member WHERE provider_user_id = 'from-threads'", Long.class);
        Member member = accounts.get(memberId);
        mvc.perform(post("/api/me/boxes").with(browserCsrf()).with(authentication(fixtures.auth(member)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"크리스마스에 들을 노래\",\"sealMode\":\"none\","
                                + "\"utmSource\":\"threads\",\"utmCampaign\":\"xmas\",\"utmContent\":\"th13\"}"))
                .andExpect(status().isOk());

        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'SOURCE_HIT'")).isEqualTo(4);
        // 가입·박스 만들기 단계도 회원·박스·행위자 값 없이 남는다(유입 경로가 사람과 이어지지 않게).
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'SOURCE_HIT' "
                + "AND (member_id IS NOT NULL OR box_id IS NOT NULL OR actor_hash IS NOT NULL)")).isZero();

        LocalDate today = Times.kstDate(clock.instant());
        List<MetricsService.SourceRow> rows = metrics.sources(today, today);
        assertThat(rows).containsExactly(new MetricsService.SourceRow("threads", "xmas", "th13", 1, 1, 1, 1));

        Member admin = fixtures.member("test-admin");
        mvc.perform(get("/api/admin/metrics").with(authentication(fixtures.auth(admin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sources[0].source").value("threads"))
                .andExpect(jsonPath("$.sources[0].boxCreated").value(1));

        clock.advance(Duration.ofDays(1));
        assertThat(summary.dailySummary())
                .contains("**유입** 첫 화면 1 → 박스 방문 1 → 가입 1 → 박스 만들기 1")
                .contains("- threads/th13 가입 1 · 박스 1");
    }

    @Test
    void 링크_표시가_없거나_맞지_않는_값은_빈_경로로_센다() throws Exception {
        MusicBox box = fixtures.box(fixtures.member("owner"), "받는 박스");
        mvc.perform(get("/api/boxes/" + box.getSlug())).andExpect(status().isOk());
        mvc.perform(post("/api/events").param("type", "SOURCE_HIT").param("kind", "landing")
                .param("utm_source", "<script>").param("utm_content", "x".repeat(41))).andExpect(status().isNoContent());

        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'SOURCE_HIT' AND meta LIKE '%utm_%'")).isZero();
        LocalDate today = Times.kstDate(clock.instant());
        assertThat(metrics.sources(today, today)).containsExactly(new MetricsService.SourceRow("", "", "", 1, 1, 0, 0));
    }

    @Test
    void 비콘은_첫_화면_단계와_정한_공유_종류만_받는다() throws Exception {
        mvc.perform(post("/api/events").param("type", "SOURCE_HIT").param("kind", "signup"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/events").param("type", "BOX_SHARED").param("kind", "story"))
                .andExpect(status().isBadRequest());
        assertThat(count("SELECT COUNT(*) FROM event_log")).isZero();
    }

    @Test
    void 박스_주인의_링크_복사_공유_카드_저장을_센다() throws Exception {
        MusicBox box = fixtures.box(fixtures.member("owner"), "내 박스");
        mvc.perform(post("/api/events").param("type", "BOX_SHARED").param("box", box.getSlug()).param("kind", "copy"))
                .andExpect(status().isNoContent());
        mvc.perform(post("/api/events").param("type", "BOX_SHARED").param("box", box.getSlug()).param("kind", "share"))
                .andExpect(status().isNoContent());
        mvc.perform(post("/api/events").param("type", "CARD_SAVED").param("box", box.getSlug()).param("kind", "box")
                .param("format", "story")).andExpect(status().isNoContent());

        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'BOX_SHARED' AND box_id = ? AND actor_hash IS NULL",
                box.getId())).isEqualTo(2);
        LocalDate today = Times.kstDate(clock.instant());
        assertThat(metrics.shares(today, today))
                .containsEntry("link_copied", 1L).containsEntry("link_shared", 1L).containsEntry("box_cards_saved", 1L);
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
}
