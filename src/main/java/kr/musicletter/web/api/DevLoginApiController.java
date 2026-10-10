package kr.musicletter.web.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import kr.musicletter.app.account.LoginIdentity;
import kr.musicletter.app.common.Exceptions;
import kr.musicletter.domain.Provider;
import kr.musicletter.web.auth.LoginCompletion;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 로컬 개발용 로그인(키 없이 가입·로그인 흐름 확인). local 프로필 + ml.dev-login=true 일 때만 빈이 뜬다.
 * 운영 프로필에서는 ProdConfigurationValidator가 dev-login 을 거부한다.
 */
@RestController
@Profile("local")
@ConditionalOnProperty(name = "ml.dev-login", havingValue = "true")
public class DevLoginApiController {

    private final LoginCompletion completion;

    public DevLoginApiController(LoginCompletion completion) {
        this.completion = completion;
    }

    @PostMapping("/api/dev/login")
    public Dtos.Next login(@RequestBody Dtos.DevLoginRequest body, HttpServletRequest request,
                           HttpServletResponse response) {
        Provider provider;
        try {
            provider = Provider.valueOf(body.provider());
        } catch (RuntimeException e) {
            throw Exceptions.badRequest("INVALID_PROVIDER", "제공자를 골라 주세요.");
        }
        String id = body.userId() == null || body.userId().isBlank() ? "dev-user" : body.userId().strip();
        String mail = body.email() == null || body.email().isBlank() ? null : body.email().strip();
        return new Dtos.Next(completion.completeTarget(request, response,
                new LoginIdentity(provider, id, mail, Dtos.flag(body.emailVerified()) && mail != null)));
    }
}
