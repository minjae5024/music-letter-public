package kr.musicletter.config;

import java.time.Clock;
import kr.musicletter.app.account.AccountService;
import kr.musicletter.domain.IdGenerator;
import kr.musicletter.infra.crypto.Hashing;
import kr.musicletter.infra.redis.MemberSessions;
import kr.musicletter.web.support.AdminAccessFilter;
import kr.musicletter.web.support.AdminAuditFilter;
import kr.musicletter.web.support.MemberActivityInterceptor;
import kr.musicletter.web.support.AccessLogFilter;
import kr.musicletter.web.support.SecurityHeadersFilter;
import kr.musicletter.web.support.SenderIdentityService;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 서블릿 필터 순서: 보안 헤더(-130) → 요청 ID·접속 로그(-120) → 관리자 열람 기록(-115) → 관리 화면 접근 제한(-110)
 * → Spring Security(-100).
 */
@Configuration(proxyBeanMethods = false)
public class WebConfig implements WebMvcConfigurer {

    private final AccountService accounts;
    private final MemberSessions memberSessions;
    private final Clock clock;

    public WebConfig(AccountService accounts, MemberSessions memberSessions, Clock clock) {
        this.accounts = accounts;
        this.memberSessions = memberSessions;
        this.clock = clock;
    }

    @Bean
    FilterRegistrationBean<SecurityHeadersFilter> securityHeadersFilter() {
        FilterRegistrationBean<SecurityHeadersFilter> reg = new FilterRegistrationBean<>(new SecurityHeadersFilter());
        reg.setOrder(-130);
        return reg;
    }

    @Bean
    FilterRegistrationBean<AccessLogFilter> accessLogFilter(IdGenerator ids, Hashing hashing,
                                                                     SenderIdentityService senders) {
        FilterRegistrationBean<AccessLogFilter> reg =
                new FilterRegistrationBean<>(new AccessLogFilter(ids, hashing, senders, clock));
        reg.setOrder(-120);
        return reg;
    }

    /** 관리자 열람 기록. 네트워크 제한(-110)보다 바깥이라 응답 코드까지 보고, 기록 여부는 관리자 권한으로 정한다. */
    @Bean
    FilterRegistrationBean<AdminAuditFilter> adminAuditFilter(Hashing hashing) {
        FilterRegistrationBean<AdminAuditFilter> reg = new FilterRegistrationBean<>(new AdminAuditFilter(hashing));
        reg.setOrder(-115);
        return reg;
    }

    @Bean
    FilterRegistrationBean<AdminAccessFilter> adminAccessFilter(MusicLetterProperties props) {
        FilterRegistrationBean<AdminAccessFilter> reg =
                new FilterRegistrationBean<>(new AdminAccessFilter(props.security().adminCidrs()));
        reg.setOrder(-110);
        return reg;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new MemberActivityInterceptor(accounts, memberSessions, clock))
                .excludePathPatterns("/assets/**", "/fonts/**", "/favicon.svg", "/apple-touch-icon.png", "/healthz", "/cards/**");
    }
}
