package kr.musicletter.web.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class SecurityHeadersFilterTest {

    @Test
    void CSP는_유튜브_임베드_썸네일_GA_봇_확인만_허용하고_인라인_스크립트를_막는다() throws Exception {
        MockHttpServletResponse res = new MockHttpServletResponse();
        new SecurityHeadersFilter().doFilter(new MockHttpServletRequest("GET", "/"), res, new MockFilterChain());

        String csp = res.getHeader("Content-Security-Policy");
        assertThat(csp).contains("default-src 'self'")
                .contains("frame-src https://www.youtube-nocookie.com https://www.youtube.com")
                .contains("img-src 'self' https://i.ytimg.com")
                .contains("https://*.google-analytics.com")
                .contains("object-src 'none'")
                .contains("frame-ancestors 'none'");
        String scriptSrc = csp.split("; ")[1];
        assertThat(scriptSrc).startsWith("script-src").doesNotContain("unsafe-inline").doesNotContain("unsafe-eval")
                .contains("https://challenges.cloudflare.com");
        assertThat(csp.split("; ")[2]).startsWith("frame-src").contains("https://challenges.cloudflare.com");
        assertThat(res.getHeader("Referrer-Policy")).isEqualTo("strict-origin-when-cross-origin");
        assertThat(res.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(res.getHeader("Permissions-Policy")).contains("camera=()");
    }
}
