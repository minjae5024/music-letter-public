package kr.musicletter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import kr.musicletter.domain.EmailVerification;
import kr.musicletter.domain.Member;
import kr.musicletter.infra.crypto.Hashing;
import kr.musicletter.infra.persistence.EmailVerificationRepository;
import kr.musicletter.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 메일·카카오에서 돌아오는 리다이렉트는 ?notice=·?error= 에 코드만 싣는다. 문장(이메일 주소 포함)은 주소에 넣지 않고,
 * 화면이 코드를 정해진 문구로 바꾼다(frontend/src/notices.ts).
 */
class RedirectIntegrationTest extends IntegrationTest {

    private static final String SETTINGS = "/me/settings/notifications";

    @Autowired
    EmailVerificationRepository verifications;

    @Test
    void 이메일_인증_결과는_코드로_알리고_주소에_이메일을_싣지_않는다() throws Exception {
        Member member = fixtures.member("verify-redirect");
        verifications.save(EmailVerification.issue(member.getId(), "me@example.com", Hashing.sha256Hex("raw-token-1"),
                clock.instant()));

        mvc.perform(get("/me/verify-email").param("token", "wrong").with(authentication(fixtures.auth(member))))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl(SETTINGS + "?error=INVALID_TOKEN"));
        MvcResult ok = mvc.perform(get("/me/verify-email").param("token", "raw-token-1")
                        .with(authentication(fixtures.auth(member))))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl(SETTINGS + "?notice=EMAIL_VERIFIED"))
                .andReturn();
        assertThat(ok.getResponse().getHeader(HttpHeaders.LOCATION)).doesNotContain("example.com");
        // 같은 링크를 다시 열면 만료된 링크로 본다.
        mvc.perform(get("/me/verify-email").param("token", "raw-token-1").with(authentication(fixtures.auth(member))))
                .andExpect(redirectedUrl(SETTINGS + "?error=EXPIRED_TOKEN"));
    }

    @Test
    void 카카오_연결_콜백의_실패도_코드로만_알린다() throws Exception {
        Member member = fixtures.member("kakao-redirect");

        mvc.perform(get("/me/settings/kakao/callback").param("error", "access_denied")
                        .with(authentication(fixtures.auth(member))))
                .andExpect(redirectedUrl(SETTINGS + "?error=KAKAO_CANCELLED"));
        // 세션에 state 가 없으면(만료·다른 브라우저) 연결 요청이 만료된 것으로 본다.
        mvc.perform(get("/me/settings/kakao/callback").param("code", "c").param("state", "s")
                        .with(authentication(fixtures.auth(member))))
                .andExpect(redirectedUrl(SETTINGS + "?error=KAKAO_EXPIRED"));
    }
}
