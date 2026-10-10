package kr.musicletter.web.support;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import kr.musicletter.domain.IdGenerator;
import kr.musicletter.infra.crypto.Hashing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 요청 ID(MDC reqId, X-Request-Id)와 한 줄 접속 로그.
 * 로그에는 IP 해시 앞 12자·발신자 해시 앞 12자·회원 ID만 남긴다(IP·쿠키·본문 원값 없음).
 */
public class AccessLogFilter extends OncePerRequestFilter {

    private static final Logger access = LoggerFactory.getLogger("ACCESS");

    private final IdGenerator ids;
    private final Hashing hashing;
    private final SenderIdentityService senders;
    private final Clock clock;

    public AccessLogFilter(IdGenerator ids, Hashing hashing, SenderIdentityService senders, Clock clock) {
        this.ids = ids;
        this.hashing = hashing;
        this.senders = senders;
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String reqId = ids.ulid(clock.instant());
        MDC.put("reqId", reqId);
        response.setHeader("X-Request-Id", reqId);
        long start = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            String uri = request.getRequestURI();
            if (!quiet(uri)) {
                long ms = (System.nanoTime() - start) / 1_000_000;
                String ipHash = hashing.ip(ClientIp.resolve(request)).substring(0, 12);
                String actor = senders.resolve(request).map(s -> s.tokenHash().substring(0, 12)).orElse("-");
                Object member = request.getAttribute(MemberActivityInterceptor.MEMBER_ATTR);
                String ua = request.getHeader("User-Agent");
                ua = ua == null ? "-" : (ua.length() > 60 ? ua.substring(0, 60) : ua).replace(' ', '_');
                access.info("{} {} {} {}ms ip={} actor={} member={} ua={} req={}", request.getMethod(), uri,
                        response.getStatus(), ms, ipHash, actor, member == null ? "-" : member, ua, reqId);
            }
            MDC.remove("reqId");
        }
    }

    private static boolean quiet(String uri) {
        return uri.equals("/healthz") || uri.startsWith("/css/") || uri.startsWith("/js/") || uri.startsWith("/fonts/")
                || uri.startsWith("/img/") || uri.equals("/favicon.svg") || uri.equals("/favicon.ico");
    }
}
