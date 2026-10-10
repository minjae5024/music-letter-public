package kr.musicletter.web.auth;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.Provider;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.oidc.IdTokenClaimNames;

/**
 * 키가 있는 제공자만 등록한다(비어 있을 수도 있다 — 그때는 로컬 개발용 로그인만 쓴다).
 * 리다이렉트 URI는 로그인을 시작한 주소({baseUrl})를 따른다. 공개 도메인(터널)에서는 https://도메인,
 * 관리자가 SSH 터널로 연 http://localhost:8083 에서는 그 주소로 돌아온다. ML_BASE_URL 로 고정하면
 * localhost 에서 시작한 로그인이 공개 도메인으로 돌아가 세션이 달라 실패한다.
 * {baseUrl} 은 X-Forwarded-Proto 와 Host 로 정해지고 X-Forwarded-Host·Port 는 믿지 않는다(application.yml).
 * 제공자 콘솔에 등록한 주소가 아니면 제공자가 거절하므로, 이 값으로 다른 곳에 코드가 가지는 않는다.
 */
public class MlClientRegistrations implements ClientRegistrationRepository, Iterable<ClientRegistration> {

    static final String REDIRECT_URI = "{baseUrl}/login/oauth2/code/{registrationId}";

    private final Map<String, ClientRegistration> registrations = new LinkedHashMap<>();

    public MlClientRegistrations(MusicLetterProperties props) {
        MusicLetterProperties.OAuth oauth = props.oauth();
        if (oauth.kakao().enabled()) {
            add(ClientRegistration.withRegistrationId("kakao")
                    .clientId(oauth.kakao().clientId())
                    .clientSecret(oauth.kakao().clientSecret())
                    .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_POST)
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .redirectUri(REDIRECT_URI)
                    .scope("account_email")
                    .authorizationUri("https://kauth.kakao.com/oauth/authorize")
                    .tokenUri("https://kauth.kakao.com/oauth/token")
                    .userInfoUri("https://kapi.kakao.com/v2/user/me")
                    .userNameAttributeName("id")
                    .clientName("카카오")
                    .build());
        }
        if (oauth.naver().enabled()) {
            add(ClientRegistration.withRegistrationId("naver")
                    .clientId(oauth.naver().clientId())
                    .clientSecret(oauth.naver().clientSecret())
                    .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_POST)
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .redirectUri(REDIRECT_URI)
                    .authorizationUri("https://nid.naver.com/oauth2.0/authorize")
                    .tokenUri("https://nid.naver.com/oauth2.0/token")
                    .userInfoUri("https://openapi.naver.com/v1/nid/me")
                    .userNameAttributeName("response")
                    .clientName("네이버")
                    .build());
        }
        if (oauth.google().enabled()) {
            add(ClientRegistration.withRegistrationId("google")
                    .clientId(oauth.google().clientId())
                    .clientSecret(oauth.google().clientSecret())
                    .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .redirectUri(REDIRECT_URI)
                    .scope("openid", "email")
                    .authorizationUri("https://accounts.google.com/o/oauth2/v2/auth")
                    .tokenUri("https://www.googleapis.com/oauth2/v4/token")
                    .jwkSetUri("https://www.googleapis.com/oauth2/v3/certs")
                    .issuerUri("https://accounts.google.com")
                    .userInfoUri("https://www.googleapis.com/oauth2/v3/userinfo")
                    .userNameAttributeName(IdTokenClaimNames.SUB)
                    .clientName("Google")
                    .build());
        }
    }

    private void add(ClientRegistration r) {
        registrations.put(r.getRegistrationId(), r);
    }

    @Override
    public ClientRegistration findByRegistrationId(String registrationId) {
        return registrations.get(registrationId);
    }

    @Override
    public Iterator<ClientRegistration> iterator() {
        return registrations.values().iterator();
    }

    public boolean isEmpty() {
        return registrations.isEmpty();
    }

    /** 로그인 화면에 보여 줄 순서: 카카오, 네이버, Google. */
    public List<Provider> enabledProviders() {
        return List.of(Provider.KAKAO, Provider.NAVER, Provider.GOOGLE).stream()
                .filter(p -> registrations.containsKey(p.registrationId()))
                .toList();
    }
}
