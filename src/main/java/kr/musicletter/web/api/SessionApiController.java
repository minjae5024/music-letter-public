package kr.musicletter.web.api;

import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import kr.musicletter.app.ops.RetentionService;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.MemberTerms;
import kr.musicletter.web.auth.MemberPrincipal;
import kr.musicletter.web.auth.MlClientRegistrations;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 화면이 처음 뜰 때 한 번 부르는 세션 정보: 로그인한 회원, CSRF 토큰(바꾸는 요청의 X-XSRF-TOKEN 헤더),
 * 켜져 있는 로그인 제공자, 사이트 설정, 정책 글에 적는 보관 기간.
 */
@RestController
public class SessionApiController {

    private final MusicLetterProperties props;
    private final MlClientRegistrations registrations;

    public SessionApiController(MusicLetterProperties props, MlClientRegistrations registrations) {
        this.props = props;
        this.registrations = registrations;
    }

    @GetMapping("/api/session")
    public ResponseEntity<Map<String, Object>> session(HttpServletRequest request,
                                                       @AuthenticationPrincipal MemberPrincipal me) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (me == null) {
            body.put("me", null);
        } else {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("memberId", me.memberId());
            m.put("admin", me.admin());
            body.put("me", m);
        }
        // 토큰을 읽는 순간 쿠키 저장소가 ML_XSRF 쿠키를 응답에 싣는다.
        CsrfToken token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        body.put("csrfToken", token == null ? "" : token.getToken());
        body.put("providers", registrations.enabledProviders().stream().map(p -> {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("id", p.registrationId());
            o.put("label", p.label());
            return o;
        }).toList());
        Map<String, Object> site = new LinkedHashMap<>();
        site.put("baseUrl", props.baseUrl());
        site.put("contactEmail", blankToNull(props.contactEmail()));
        site.put("donationUrl", blankToNull(props.donationUrl()));
        site.put("gaId", blankToNull(props.analytics().gaMeasurementId()));
        site.put("devLogin", props.devLogin());
        // 봇 확인 위젯의 사이트 키(공개 값). 꺼져 있으면 null 이고 화면은 위젯을 그리지 않는다.
        site.put("turnstileSiteKey", props.turnstile().enabled() ? props.turnstile().siteKey() : null);
        // mailEnabled 는 메일이 실제로 나갈 때(ML_MAIL_MODE=smtp)만 true. log 는 완료 화면의 발신자 알림 신청 칸만 숨기고,
        // disabled 는 이메일 기능을 모두 숨긴다(화면은 mailMode 로 가른다).
        site.put("mailEnabled", props.mail().smtp());
        site.put("mailMode", props.mail().mailMode());
        site.put("operatorName", props.operatorName());
        site.put("termsVersion", MemberTerms.TERMS_VERSION);
        site.put("privacyVersion", MemberTerms.PRIVACY_VERSION);
        body.put("site", site);
        Map<String, Object> retention = new LinkedHashMap<>();
        retention.put("senderLogDays", RetentionService.SENDER_LOG.toDays());
        retention.put("deletedLetterDays", RetentionService.DELETED_LETTER.toDays());
        retention.put("reportDays", RetentionService.REPORT.toDays());
        retention.put("eventDays", RetentionService.EVENT_LOG.toDays());
        body.put("retention", retention);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
