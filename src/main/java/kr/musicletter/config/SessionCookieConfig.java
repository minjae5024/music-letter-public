package kr.musicletter.config;

import java.time.Duration;
import org.springframework.boot.session.autoconfigure.DefaultCookieSerializerCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 세션 쿠키(ML_SESSION). Boot 4 는 server.servlet.session.cookie.* 를 내장 서버로 띄울 때만 적용하므로
 * 테스트(MockMvc)·배포 형태와 관계없이 같은 쿠키가 나가도록 여기서 정한다.
 * 세션 자체의 수명은 익명 2시간, 로그인 30일(LoginCompletion)이고 쿠키는 30일 동안 남는다.
 */
@Configuration(proxyBeanMethods = false)
public class SessionCookieConfig {

    public static final String COOKIE_NAME = "ML_SESSION";
    static final Duration COOKIE_MAX_AGE = Duration.ofDays(30);

    @Bean
    DefaultCookieSerializerCustomizer sessionCookieCustomizer(MusicLetterProperties props) {
        return serializer -> {
            serializer.setCookieName(COOKIE_NAME);
            serializer.setCookiePath("/");
            serializer.setUseHttpOnlyCookie(true);
            serializer.setSameSite("Lax");
            serializer.setUseSecureCookie(props.security().secureCookies());
            serializer.setCookieMaxAge((int) COOKIE_MAX_AGE.toSeconds());
        };
    }
}
