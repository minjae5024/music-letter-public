package kr.musicletter.web.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.util.LinkedHashMap;
import java.util.Map;
import kr.musicletter.app.account.AccountService;
import kr.musicletter.app.account.LoginIdentity;
import kr.musicletter.app.common.Exceptions.NotFoundException;
import kr.musicletter.app.ops.EventRecorder;
import kr.musicletter.app.ops.Utm;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.Member;
import kr.musicletter.web.auth.LoginCompletion;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 가입 확인("만 14세 이상입니다"·약관·처리방침, 선택: 로그인 계정의 이메일로 알림 받기).
 * 소셜 로그인 뒤 처음 온 사람은 세션에 대기 정보가 있다.
 */
@RestController
public class AuthApiController {

    private final AccountService accounts;
    private final LoginCompletion completion;
    private final MusicLetterProperties props;
    private final EventRecorder events;

    public AuthApiController(AccountService accounts, LoginCompletion completion, MusicLetterProperties props,
                             EventRecorder events) {
        this.accounts = accounts;
        this.completion = completion;
        this.props = props;
        this.events = events;
    }

    /**
     * 가입 화면: 제공자 이름과, 선택 동의 칸에 보여 줄 로그인 계정의 이메일(없으면 null)·제공자 인증 여부.
     * 메일이 꺼져 있으면(ML_MAIL_MODE=disabled) 이메일을 주지 않아 화면이 선택 칸을 그리지 않는다.
     */
    @GetMapping("/api/signup/pending")
    public Map<String, Object> pending(HttpServletRequest request) {
        LoginIdentity pending = pendingIdentity(request);
        if (pending == null) {
            throw new NotFoundException("가입 대기 정보가 없어요. 다시 로그인해 주세요.");
        }
        String email = props.mail().disabled() ? null : pending.email();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("providerLabel", pending.provider().label());
        m.put("loginEmail", email);
        m.put("loginEmailVerified", email != null && pending.emailVerified());
        return m;
    }

    @PostMapping("/api/signup/confirm")
    public Dtos.Next confirm(@RequestBody Dtos.SignupRequest body, HttpServletRequest request,
                             HttpServletResponse response) {
        LoginIdentity pending = pendingIdentity(request);
        if (pending == null) {
            throw new NotFoundException("가입 대기 정보가 없어요. 다시 로그인해 주세요.");
        }
        boolean useLoginEmail = Dtos.flag(body.useLoginEmail()) && pending.email() != null;
        Member member = accounts.signUp(pending, Dtos.flag(body.ageOver14()), Dtos.flag(body.agreeTerms()),
                Dtos.flag(body.agreePrivacy()), useLoginEmail);
        completion.signIn(request, response, member);
        events.recordSource(Utm.Step.SIGNUP, Utm.of(body.utmSource(), body.utmCampaign(), body.utmContent()));
        // 막 가입해 박스가 없으니, 로그인 전에 열려던 주소가 없으면 박스 만들기로 보낸다.
        return new Dtos.Next(completion.redirectTarget(request, response, "/me/boxes/new"));
    }

    /**
     * 로그인 전에 열려던 주소(알림 링크의 수신함, 인증 메일 링크 등). 꺼내지 않고 보기만 한다.
     * 앱 안 브라우저에서는 Google 로그인이 막히므로, 로그인 화면이 이 주소를 기본 브라우저로 넘긴다.
     */
    @GetMapping("/api/login/next")
    public Dtos.Next loginNext(HttpServletRequest request, HttpServletResponse response) {
        return new Dtos.Next(completion.savedTarget(request, response));
    }

    /** 세션이 없는 방문(주소를 직접 친 경우)에 새 세션을 만들지 않는다. */
    private static LoginIdentity pendingIdentity(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        Object v = session == null ? null : session.getAttribute(LoginCompletion.PENDING_ATTR);
        return v instanceof LoginIdentity id ? id : null;
    }
}
