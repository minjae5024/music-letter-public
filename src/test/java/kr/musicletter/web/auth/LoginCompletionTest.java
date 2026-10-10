package kr.musicletter.web.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;

class LoginCompletionTest {

    private final LoginCompletion completion = new LoginCompletion(null, null, null);

    @Test
    void 저장된_요청_주소에서_continue_파라미터를_뺀다() {
        assertThat(LoginCompletion.stripContinueParam("/admin?continue")).isEqualTo("/admin");
        assertThat(LoginCompletion.stripContinueParam("/me/boxes/new?continue")).isEqualTo("/me/boxes/new");
        assertThat(LoginCompletion.stripContinueParam("/me/boxes/1?tab=hidden&continue")).isEqualTo("/me/boxes/1?tab=hidden");
        assertThat(LoginCompletion.stripContinueParam("/me/boxes/1?continue=&tab=all")).isEqualTo("/me/boxes/1?tab=all");
        assertThat(LoginCompletion.stripContinueParam("/me?continued=1")).isEqualTo("/me?continued=1");
        assertThat(LoginCompletion.stripContinueParam("/me")).isEqualTo("/me");
    }

    @Test
    void 저장된_요청이_없으면_정한_곳으로_보낸다() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/login/oauth2/code/kakao");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(completion.redirectTarget(request, response)).isEqualTo("/me");
        assertThat(completion.redirectTarget(request, response, "/me/boxes/new")).isEqualTo("/me/boxes/new");
    }

    @Test
    void 저장된_요청이_있으면_정한_곳보다_먼저_그리로_보낸다() {
        MockHttpServletRequest saved = new MockHttpServletRequest("GET", "/me/boxes/7");
        MockHttpServletResponse response = new MockHttpServletResponse();
        new HttpSessionRequestCache().saveRequest(saved, response);
        MockHttpServletRequest callback = new MockHttpServletRequest("POST", "/api/signup/confirm");
        callback.setSession(saved.getSession());

        assertThat(completion.redirectTarget(callback, response, "/me/boxes/new")).isEqualTo("/me/boxes/7");
        // 한 번 꺼내면 지운다.
        assertThat(completion.redirectTarget(callback, response, "/me/boxes/new")).isEqualTo("/me/boxes/new");
    }

    @Test
    void 저장된_요청이_로그인_화면이나_API면_정한_곳으로_보낸다() {
        for (String path : new String[] {"/login", "/api/me/boxes"}) {
            MockHttpServletRequest saved = new MockHttpServletRequest("GET", path);
            MockHttpServletResponse response = new MockHttpServletResponse();
            new HttpSessionRequestCache().saveRequest(saved, response);

            assertThat(completion.redirectTarget(saved, response, "/me/boxes/new")).as(path).isEqualTo("/me/boxes/new");
        }
    }
}
