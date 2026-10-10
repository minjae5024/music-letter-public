package kr.musicletter.web.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import kr.musicletter.app.account.LoginIdentity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;

/** 소셜 로그인 성공 → 우리 회원 인증으로 바꾼다(제공자 토큰·프로필은 세션에 남기지 않는다). */
public class OAuthLoginSuccessHandler implements AuthenticationSuccessHandler {

    private final LoginCompletion completion;

    public OAuthLoginSuccessHandler(LoginCompletion completion) {
        this.completion = completion;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
                                        Authentication authentication) throws IOException {
        if (!(authentication instanceof OAuth2AuthenticationToken token)) {
            response.sendRedirect("/login?error");
            return;
        }
        LoginIdentity identity = OAuthIdentities.from(token.getAuthorizedClientRegistrationId(), token.getPrincipal());
        completion.complete(request, response, identity);
    }
}
