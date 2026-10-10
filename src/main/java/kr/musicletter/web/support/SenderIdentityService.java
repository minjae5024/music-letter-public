package kr.musicletter.web.support;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.Optional;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.infra.crypto.Hashing;
import kr.musicletter.infra.crypto.SignedValueCodec;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * 가입 없는 발신자를 구분하는 서명 쿠키(ml_sid, 1년, HttpOnly·Secure·SameSite=Lax).
 * 저장·차단·제한에는 원값이 아니라 페퍼를 섞은 해시만 쓴다.
 */
@Component
public class SenderIdentityService {

    public static final String COOKIE = "ml_sid";
    private static final String ATTR = "ml.sender";
    private static final Duration MAX_AGE = Duration.ofDays(365);

    private final SignedValueCodec codec;
    private final Hashing hashing;
    private final boolean secure;

    public SenderIdentityService(SignedValueCodec codec, Hashing hashing, MusicLetterProperties props) {
        this.codec = codec;
        this.hashing = hashing;
        this.secure = props.security().secureCookies();
    }

    public record Sender(String tokenHash, boolean issued) {
    }

    /** 쿠키가 있으면 검증해 돌려준다. 없거나 위조면 빈 값. */
    public Optional<Sender> resolve(HttpServletRequest request) {
        Object cached = request.getAttribute(ATTR);
        if (cached instanceof Sender s) {
            return Optional.of(s);
        }
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        for (Cookie c : cookies) {
            if (COOKIE.equals(c.getName())) {
                Optional<Sender> s = codec.verifySenderToken(c.getValue())
                        .map(raw -> new Sender(hashing.senderToken(raw), false));
                s.ifPresent(v -> request.setAttribute(ATTR, v));
                return s;
            }
        }
        return Optional.empty();
    }

    /** 쿠키가 없거나 위조면 새로 발급한다. */
    public Sender resolveOrIssue(HttpServletRequest request, HttpServletResponse response) {
        Optional<Sender> existing = resolve(request);
        if (existing.isPresent()) {
            return existing.get();
        }
        SignedValueCodec.SenderToken token = codec.issueSenderToken();
        ResponseCookie cookie = ResponseCookie.from(COOKIE, token.cookieValue())
                .httpOnly(true)
                .secure(secure)
                .sameSite("Lax")
                .path("/")
                .maxAge(MAX_AGE)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
        Sender sender = new Sender(hashing.senderToken(token.rawToken()), true);
        request.setAttribute(ATTR, sender);
        return sender;
    }
}
