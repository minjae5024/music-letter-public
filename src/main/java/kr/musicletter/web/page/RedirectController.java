package kr.musicletter.web.page;

import jakarta.servlet.http.HttpSession;
import java.util.Set;
import kr.musicletter.app.account.NotificationSettingsService;
import kr.musicletter.app.common.Exceptions.UserFacingException;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.IdGenerator;
import kr.musicletter.web.auth.MemberPrincipal;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 메일·카카오에서 돌아오는 주소. 결과는 알림 설정 화면으로 보내며 ?notice=코드 또는 ?error=코드 로 알린다.
 * React 화면이 코드를 정해진 문구로 바꿔 토스트로 보여 주고(frontend/src/notices.ts), 표에 없는 코드는 무시한다.
 * 주소에 문장을 실어 보내면 누구나 공식 도메인 화면에 가짜 안내를 띄우는 링크를 만들 수 있다.
 */
@RestController
public class RedirectController {

    private static final String KAKAO_STATE = "ml.kakaoState";
    private static final String SETTINGS = "/me/settings/notifications";

    static final String EMAIL_VERIFIED = "EMAIL_VERIFIED";
    static final String KAKAO_LINKED = "KAKAO_LINKED";
    static final String KAKAO_CANCELLED = "KAKAO_CANCELLED";
    static final String KAKAO_EXPIRED = "KAKAO_EXPIRED";
    static final String FAILED = "FAILED";
    static final String MAIL_DISABLED = "MAIL_DISABLED";
    /** 화면이 문구를 가진 오류 코드. 그 밖의 오류는 FAILED 로 보낸다. */
    static final Set<String> ERROR_CODES = Set.of("INVALID_TOKEN", "EXPIRED_TOKEN", MAIL_DISABLED, "KAKAO_DISABLED",
            KAKAO_CANCELLED, KAKAO_EXPIRED, "KAKAO_FAILED", "KAKAO_SCOPE", FAILED);

    private final NotificationSettingsService settings;
    private final IdGenerator ids;
    private final MusicLetterProperties props;

    public RedirectController(NotificationSettingsService settings, IdGenerator ids, MusicLetterProperties props) {
        this.settings = settings;
        this.ids = ids;
        this.props = props;
    }

    /** 메일이 꺼져 있으면(ML_MAIL_MODE=disabled) 토큰을 보지 않고 설정 화면으로 돌려보낸다. */
    @GetMapping("/me/verify-email")
    public ResponseEntity<Void> verify(@AuthenticationPrincipal MemberPrincipal me,
                                       @RequestParam(required = false) String token) {
        if (props.mail().disabled()) {
            return redirect(SETTINGS, "error", MAIL_DISABLED);
        }
        try {
            settings.verifyEmail(me.memberId(), token);
            return redirect(SETTINGS, "notice", EMAIL_VERIFIED);
        } catch (UserFacingException e) {
            return redirect(SETTINGS, "error", errorCode(e));
        }
    }

    @GetMapping("/me/settings/kakao/link")
    public ResponseEntity<Void> kakaoLink(HttpSession session) {
        try {
            String state = ids.urlToken(16);
            session.setAttribute(KAKAO_STATE, state);
            return ResponseEntity.status(302).header(HttpHeaders.LOCATION, settings.kakaoAuthorizeUrl(state)).build();
        } catch (UserFacingException e) {
            return redirect(SETTINGS, "error", errorCode(e));
        }
    }

    @GetMapping("/me/settings/kakao/callback")
    public ResponseEntity<Void> kakaoCallback(@AuthenticationPrincipal MemberPrincipal me,
                                              @RequestParam(required = false) String code,
                                              @RequestParam(required = false) String state,
                                              @RequestParam(required = false) String error, HttpSession session) {
        Object expected = session.getAttribute(KAKAO_STATE);
        session.removeAttribute(KAKAO_STATE);
        if (error != null) {
            return redirect(SETTINGS, "error", KAKAO_CANCELLED);
        }
        if (expected == null || !expected.equals(state)) {
            return redirect(SETTINGS, "error", KAKAO_EXPIRED);
        }
        try {
            settings.completeKakaoLink(me.memberId(), code);
            return redirect(SETTINGS, "notice", KAKAO_LINKED);
        } catch (UserFacingException e) {
            return redirect(SETTINGS, "error", errorCode(e));
        }
    }

    static String errorCode(UserFacingException e) {
        return ERROR_CODES.contains(e.code()) ? e.code() : FAILED;
    }

    /** 코드는 영문 대문자·밑줄이라 따로 인코딩하지 않는다. */
    static ResponseEntity<Void> redirect(String path, String key, String code) {
        return ResponseEntity.status(302).header(HttpHeaders.LOCATION, path + "?" + key + "=" + code).build();
    }
}
