package kr.musicletter.web.support;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 보안 헤더. 유튜브 임베드는 youtube-nocookie.com, 썸네일은 i.ytimg.com, 분석은 GA4만 허용한다.
 * GA4 호스트는 구글 안내(태그 관리자 CSP)의 script·img·connect 목록을 따른다.
 * 봇 확인(Cloudflare Turnstile)은 Cloudflare 안내대로 script-src·frame-src 에 challenges.cloudflare.com 을 둔다.
 * 인라인 스크립트는 쓰지 않는다(GA 초기화도 /js/ga.js).
 */
public class SecurityHeadersFilter extends OncePerRequestFilter {

    static final String CSP = String.join("; ",
            "default-src 'self'",
            "script-src 'self' https://*.googletagmanager.com https://challenges.cloudflare.com",
            "frame-src https://www.youtube-nocookie.com https://www.youtube.com https://challenges.cloudflare.com",
            "img-src 'self' https://i.ytimg.com https://*.ytimg.com https://*.google-analytics.com https://*.googletagmanager.com data:",
            "connect-src 'self' https://*.google-analytics.com https://*.analytics.google.com https://*.googletagmanager.com",
            "style-src 'self' 'unsafe-inline'",
            "font-src 'self'",
            "media-src 'none'",
            "object-src 'none'",
            "base-uri 'self'",
            "form-action 'self' https://nid.naver.com https://kauth.kakao.com https://accounts.google.com",
            "frame-ancestors 'none'");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("Content-Security-Policy", CSP);
        response.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=(), payment=()");
        chain.doFilter(request, response);
    }
}
