package kr.musicletter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import kr.musicletter.config.SessionCookieConfig;
import kr.musicletter.support.IntegrationTest;
import org.junit.jupiter.api.Test;

/**
 * 로그인 전에 열려던 주소. 앱 안 브라우저(카카오톡 등)의 로그인 화면은 Google 로그인이 막히므로
 * 이 주소를 기본 브라우저로 넘긴다. 알림 링크로 들어온 주인이 이미 로그인된 브라우저의 수신함으로 간다.
 */
class LoginNextIntegrationTest extends IntegrationTest {

    @Test
    void 로그인_전에_열려던_주소를_꺼내지_않고_알려_준다() throws Exception {
        // 저장된 요청은 쿼리 문자열로 주소를 만들므로 param() 대신 주소에 적는다.
        Cookie session = mvc.perform(get("/me/boxes/5?tab=hidden"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"))
                .andReturn().getResponse().getCookie(SessionCookieConfig.COOKIE_NAME);
        assertThat(session).isNotNull();

        for (int i = 0; i < 2; i++) {
            mvc.perform(get("/api/login/next").cookie(session))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.next").value("/me/boxes/5?tab=hidden"));
        }
    }

    @Test
    void 열려던_주소가_없으면_null이고_세션을_만들지_않는다() throws Exception {
        mvc.perform(get("/api/login/next"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.next").isEmpty())
                .andExpect(cookie().doesNotExist(SessionCookieConfig.COOKIE_NAME));
        assertThat(redis.keys("ml:sess:*")).isEmpty();
    }
}
