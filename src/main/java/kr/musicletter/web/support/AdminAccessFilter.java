package kr.musicletter.web.support;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

/**
 * 관리 화면·Actuator는 Tailscale 대역(기본 100.64.0.0/10)과 로컬에서만 연다.
 * Cloudflare 터널을 거친 요청(CF-Connecting-IP 헤더)은 무조건 404로 숨긴다.
 */
public class AdminAccessFilter extends OncePerRequestFilter {

    /** 퍼센트 인코딩을 풀고 ;매개변수와 겹친 슬래시를 지운 경로. */
    private static final UrlPathHelper DECODED = new UrlPathHelper();

    private final List<IpAddressMatcher> allowed;

    public AdminAccessFilter(List<String> cidrs) {
        this.allowed = cidrs.stream().filter(c -> c != null && !c.isBlank()).map(c -> new IpAddressMatcher(c.strip()))
                .toList();
    }

    /**
     * 관리 경로인지는 디코딩·정리한 경로로도 본다. 원래 주소(/api/%61dmin, /admin;x=1/..)만 보면
     * Spring Security 는 /api/admin 으로 읽어 역할 검사를 하는데 이 필터는 건너뛰게 된다.
     * 서블릿 경로는 Tomcat 이 "/x/../" 까지 풀어 둔 값이라 함께 본다(이 필터는 Spring Security 방화벽보다 먼저 돈다).
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !targetsAdmin(request);
    }

    /** 원래 주소·디코딩한 경로·서블릿 경로 중 하나라도 관리 경로면 true. */
    static boolean targetsAdmin(HttpServletRequest request) {
        String servletPath = request.getServletPath() + (request.getPathInfo() == null ? "" : request.getPathInfo());
        return isAdminPath(request.getRequestURI()) || isAdminPath(DECODED.getPathWithinApplication(request))
                || isAdminPath(servletPath);
    }

    static boolean isAdminPath(String path) {
        if (path == null) {
            return false;
        }
        return path.equals("/admin") || path.startsWith("/admin/") || path.startsWith("/api/admin")
                || path.startsWith("/actuator");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!permitted(request)) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        chain.doFilter(request, response);
    }

    boolean permitted(HttpServletRequest request) {
        if (request.getHeader(ClientIp.CF_HEADER) != null) {
            return false;
        }
        String remote = request.getRemoteAddr();
        if (ClientIp.isLoopback(remote)) {
            return true;
        }
        for (IpAddressMatcher m : allowed) {
            try {
                if (m.matches(remote)) {
                    return true;
                }
            } catch (IllegalArgumentException ignored) {
                // 형식이 다른 주소(IPv6 ↔ IPv4)는 건너뛴다.
            }
        }
        return false;
    }
}
