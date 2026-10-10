package kr.musicletter.web.auth;

import java.util.Map;
import kr.musicletter.app.account.LoginIdentity;
import kr.musicletter.domain.Provider;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.core.user.OAuth2User;

/**
 * 제공자별 사용자 정보에서 식별자·이메일만 꺼낸다(이름·사진은 쓰지 않는다).
 * <ul>
 *   <li>카카오: id, kakao_account.email(선택 동의)</li>
 *   <li>네이버: response.id, response.email(선택 동의)</li>
 *   <li>Google(OIDC): sub, email, email_verified — 인증된 이메일이면 바로 인증 처리</li>
 * </ul>
 */
public final class OAuthIdentities {

    private OAuthIdentities() {
    }

    @SuppressWarnings("unchecked")
    public static LoginIdentity from(String registrationId, OAuth2User user) {
        Provider provider = Provider.fromRegistrationId(registrationId);
        Map<String, Object> attrs = user.getAttributes();
        return switch (provider) {
            case KAKAO -> {
                Object id = attrs.get("id");
                String email = null;
                if (attrs.get("kakao_account") instanceof Map<?, ?> account) {
                    Object e = account.get("email");
                    email = e == null ? null : e.toString();
                }
                yield new LoginIdentity(Provider.KAKAO, String.valueOf(id), blankToNull(email), false);
            }
            case NAVER -> {
                Map<String, Object> response = (Map<String, Object>) attrs.getOrDefault("response", Map.of());
                Object id = response.get("id");
                Object email = response.get("email");
                yield new LoginIdentity(Provider.NAVER, String.valueOf(id), email == null ? null : blankToNull(email.toString()),
                        false);
            }
            case GOOGLE -> {
                if (user instanceof OidcUser oidc) {
                    yield new LoginIdentity(Provider.GOOGLE, oidc.getSubject(), blankToNull(oidc.getEmail()),
                            Boolean.TRUE.equals(oidc.getEmailVerified()));
                }
                Object sub = attrs.get("sub");
                Object email = attrs.get("email");
                yield new LoginIdentity(Provider.GOOGLE, String.valueOf(sub), email == null ? null : email.toString(),
                        Boolean.TRUE.equals(attrs.get("email_verified")));
            }
        };
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
