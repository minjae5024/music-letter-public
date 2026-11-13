package kr.musicletter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * 접속 로그(ACCESS, 90일)는 한 줄에 회원 ID와 발신자 값 중 하나만 쓰고,
 * 관리자 열람 기록(ADMIN, 1년)은 관리자 요청만 대상·동작과 함께 남기며 본문은 쓰지 않는다.
 */
@ExtendWith(OutputCaptureExtension.class)
class LogPrivacyIntegrationTest extends IntegrationTest {

    private static List<String> lines(CapturedOutput output, String logger) {
        return output.getAll().lines().filter(l -> l.contains(" " + logger + " - ")).toList();
    }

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
    void 접속_로그_한_줄에는_회원_ID와_발신자_값을_함께_쓰지_않는다(CapturedOutput output) throws Exception {
        Member owner = fixtures.member("owner");
        Member member = fixtures.member("member");
        MusicBox box = fixtures.box(owner, "받는 박스");

        // 로그인한 회원이 발신자 쿠키를 들고 남의 박스에 편지를 보낸다.
        Cookie sid = mvc.perform(get("/api/boxes/" + box.getSlug()).with(authentication(fixtures.auth(member))))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie("ml_sid");
        mvc.perform(post("/api/boxes/" + box.getSlug() + "/letters").with(browserCsrf())
                        .with(authentication(fixtures.auth(member))).cookie(sid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"submitKey\":\"" + UUID.randomUUID() + "\",\"source\":\"TEXT\",\"songTitle\":\"밤편지\","
                                + "\"songArtist\":\"아이유\",\"message\":\"들어 봐\",\"showNickname\":false}"))
                .andExpect(status().isOk());
        // 같은 브라우저로 자기 화면을 연다.
        mvc.perform(get("/api/me/boxes").with(authentication(fixtures.auth(member))).cookie(sid))
                .andExpect(status().isOk());

        List<String> access = lines(output, "ACCESS");
        String send = access.stream().filter(l -> l.contains("POST /api/boxes/")).findFirst().orElseThrow();
        String mine = access.stream().filter(l -> l.contains("GET /api/me/boxes")).findFirst().orElseThrow();
        // 보내는 쪽 주소는 발신자 값만, 회원 화면은 회원 ID만.
        assertThat(send).containsPattern("actor=[0-9a-f]{12} ").doesNotContain("member=");
        assertThat(mine).contains("member=" + member.getId() + " ").doesNotContain("actor=");
        assertThat(access).isNotEmpty().noneMatch(l -> l.contains("member=") && l.contains("actor="));
        assertThat(access).noneMatch(l -> l.contains("들어 봐"));
    }

    @Test
    void 관리자_요청만_관리자_열람_기록에_대상과_함께_남고_본문은_쓰지_않는다(CapturedOutput output) throws Exception {
        Member owner = fixtures.member("owner");
        Member member = fixtures.member("member");
        Member admin = fixtures.member("test-admin");
        MusicBox box = fixtures.box(owner, "괴롭힘 박스");
        String publicId = fixtures.send(box, "troll", "dQw4w9WgXcQ", "나쁜 편지").letterPublicId();
        Long letterId = fixtures.letter(publicId).getId();

        mvc.perform(get("/api/admin/dashboard").with(authentication(fixtures.auth(member))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/me/boxes").with(authentication(fixtures.auth(admin)))).andExpect(status().isOk());
        assertThat(lines(output, "ADMIN")).isEmpty();

        mvc.perform(get("/admin/letters/" + publicId).with(authentication(fixtures.auth(admin))))
                .andExpect(status().isOk());
        mvc.perform(get("/api/admin/letters/" + publicId).with(authentication(fixtures.auth(admin))))
                .andExpect(status().isOk());
        mvc.perform(post("/api/admin/letters/" + letterId + "/delete").with(browserCsrf())
                        .with(authentication(fixtures.auth(admin))).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"비밀 메모 01012345678\"}"))
                .andExpect(status().isOk());

        List<String> audit = lines(output, "ADMIN");
        assertThat(audit).hasSize(3);
        assertThat(audit.get(0)).contains("GET /admin/letters/{publicId} 200 admin=" + admin.getId()
                + " target=publicId:" + publicId + " ip=");
        assertThat(audit.get(1)).contains("GET /api/admin/letters/{publicId} 200 admin=" + admin.getId()
                + " target=publicId:" + publicId + " ip=");
        assertThat(audit.get(2)).contains("POST /api/admin/letters/{id}/delete 200 admin=" + admin.getId()
                + " target=id:" + letterId + " ip=");
        assertThat(audit).allMatch(l -> l.matches(".* ip=[0-9a-f]{12}$"))
                .noneMatch(l -> l.contains("비밀 메모") || l.contains("01012345678") || l.contains("나쁜 편지")
                        || l.contains("actor="));
    }

    @Test
    void 알림_신청_취소_링크의_토큰은_접속_로그에_남지_않는다(CapturedOutput output) throws Exception {
        String token = "0123456789abcdef0123456789abcdef";

        mvc.perform(get("/n/unsubscribe/" + token));
        mvc.perform(post("/api/n/unsubscribe/" + token).with(browserCsrf()));

        List<String> access = lines(output, "ACCESS");
        assertThat(access).anyMatch(l -> l.contains("GET /n/unsubscribe/{token} "))
                .anyMatch(l -> l.contains("POST /api/n/unsubscribe/{token} "))
                .noneMatch(l -> l.contains(token));
    }
}
