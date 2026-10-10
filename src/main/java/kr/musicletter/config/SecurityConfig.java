package kr.musicletter.config;

import kr.musicletter.web.auth.LoginCompletion;
import kr.musicletter.web.auth.MlClientRegistrations;
import kr.musicletter.web.auth.NoopAuthorizedClientRepository;
import kr.musicletter.web.auth.OAuthLoginSuccessHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.DelegatingAuthenticationEntryPoint;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler;
import org.springframework.security.web.context.DelegatingSecurityContextRepository;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;

/**
 * 인증: 네이버·카카오·Google OAuth(키가 있는 것만) + 로컬 개발용 로그인.
 * /me/**·/api/me/**·공개 신고(POST /api/report)는 회원, /admin/**·/api/admin/** 는 관리자(+ AdminAccessFilter의 네트워크 제한).
 * 나머지는 공개.
 * 화면 주소는 로그인 화면으로 보내고, /api/** 는 401 로 답한다(React 화면이 로그인으로 보낸다).
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new DelegatingSecurityContextRepository(new RequestAttributeSecurityContextRepository(),
                new HttpSessionSecurityContextRepository());
    }

    @Bean
    MlClientRegistrations clientRegistrationRepository(MusicLetterProperties props) {
        return new MlClientRegistrations(props);
    }

    /**
     * CSRF 토큰은 세션이 아니라 쿠키(ML_XSRF, HttpOnly)에 둔다. 레이아웃이 모든 화면에서 토큰을 읽기 때문에
     * 세션 저장소를 쓰면 익명 방문·크롤러·링크 미리보기 봇마다 Redis 세션이 생긴다.
     * 화면에는 마스킹된 토큰(meta·hidden)을 내려 주므로 쿠키를 자바스크립트가 읽을 필요는 없다.
     */
    @Bean
    CookieCsrfTokenRepository csrfTokenRepository(MusicLetterProperties props) {
        CookieCsrfTokenRepository repository = new CookieCsrfTokenRepository();
        repository.setCookieName("ML_XSRF");
        repository.setCookieCustomizer(c -> c.secure(props.security().secureCookies()).sameSite("Lax").path("/"));
        return repository;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, MlClientRegistrations registrations,
                                            LoginCompletion completion, SecurityContextRepository contextRepository,
                                            CookieCsrfTokenRepository csrfTokenRepository)
            throws Exception {
        http.securityContext(c -> c.securityContextRepository(contextRepository));
        http.authorizeHttpRequests(a -> a
                .requestMatchers("/admin", "/admin/**", "/api/admin/**").hasRole("ADMIN")
                .requestMatchers("/me", "/me/**", "/api/me/**").hasRole("MEMBER")
                .requestMatchers(HttpMethod.POST, "/api/report").hasRole("MEMBER")
                .anyRequest().permitAll());
        http.csrf(c -> c.csrfTokenRepository(csrfTokenRepository).ignoringRequestMatchers("/api/events"));
        LoginUrlAuthenticationEntryPoint loginPage = new LoginUrlAuthenticationEntryPoint("/login");
        loginPage.setFavorRelativeUris(true);
        AuthenticationEntryPoint entryPoint = DelegatingAuthenticationEntryPoint.builder()
                .addEntryPointFor(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                        PathPatternRequestMatcher.withDefaults().matcher("/api/**"))
                .defaultEntryPoint(loginPage)
                .build();
        http.exceptionHandling(e -> e.authenticationEntryPoint(entryPoint));
        if (!registrations.isEmpty()) {
            http.oauth2Login(o -> o
                    .loginPage("/login")
                    .clientRegistrationRepository(registrations)
                    .authorizedClientRepository(new NoopAuthorizedClientRepository())
                    .successHandler(new OAuthLoginSuccessHandler(completion))
                    .failureHandler(new SimpleUrlAuthenticationFailureHandler("/login?error")));
        }
        http.logout(l -> l.logoutUrl("/logout").logoutSuccessUrl("/?bye").deleteCookies(SessionCookieConfig.COOKIE_NAME));
        http.headers(h -> h.frameOptions(f -> f.deny()));
        return http.build();
    }
}
