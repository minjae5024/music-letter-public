package kr.musicletter.web.support;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.util.List;
import kr.musicletter.domain.IdGenerator;
import kr.musicletter.infra.crypto.Hashing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 요청 ID(MDC reqId, X-Request-Id)와 한 줄 접속 로그.
 * 로그에는 IP 해시 앞 12자와, 회원 ID·발신자 해시 앞 12자 중 하나만 남긴다(IP·쿠키·본문 원값 없음).
 * 경로의 알림 신청 취소 토큰은 {token} 으로 가린다(masked).
 * 한 줄에 둘을 함께 쓰면 그 회원이 익명으로 보낸 편지(sender_token_hash)와 이어지므로 쓰지 않는다:
 * 보내는 쪽 주소(공개 박스·보내기·노래 찾기·신고·비콘)는 로그인했더라도 발신자 값만, 그 밖은 회원이면 회원 ID만 쓴다.
 */
public class AccessLogFilter extends OncePerRequestFilter {

    private static final Logger access = LoggerFactory.getLogger("ACCESS");
    /** 마지막 자리가 비밀 토큰인 경로(masked). */
    private static final List<String> TOKEN_PATHS = List.of("/n/unsubscribe/", "/api/n/unsubscribe/");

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
                String who = who(request, uri);
                String ua = request.getHeader("User-Agent");
                ua = ua == null ? "-" : (ua.length() > 60 ? ua.substring(0, 60) : ua).replace(' ', '_');
                access.info("{} {} {} {}ms ip={} {} ua={} req={}", request.getMethod(), masked(uri),
                        response.getStatus(), ms, ipHash, who, ua, reqId);
            }
            MDC.remove("reqId");
        }
    }

    /** "member=회원ID" 나 "actor=발신자 해시 앞 12자" 중 하나. 둘 다 없으면 "actor=-". */
    String who(HttpServletRequest request, String uri) {
        Object member = request.getAttribute(MemberActivityInterceptor.MEMBER_ATTR);
        if (member != null && !senderSide(uri)) {
            return "member=" + member;
        }
        return "actor=" + senders.resolve(request).map(s -> s.tokenHash().substring(0, 12)).orElse("-");
    }

    /** 익명 발신자로 쓰는 주소. 여기서는 로그인했더라도 회원 ID를 쓰지 않는다. */
    static boolean senderSide(String uri) {
        return uri.startsWith("/api/boxes/") || uri.startsWith("/b/") || uri.startsWith("/api/yt/")
                || uri.equals("/api/events") || uri.startsWith("/api/report") || uri.equals("/report")
                || uri.startsWith("/cards/") || uri.startsWith("/api/n/");
    }

    /**
     * 경로에 든 비밀 토큰을 가린다. 지금은 알림 신청 취소 링크(/n/unsubscribe/{토큰}, /api/n/unsubscribe/{토큰})뿐이다.
     * 로그를 읽을 수 있는 사람이 남의 신청을 취소하지 못하게 한다. 쿼리 문자열은 처음부터 남기지 않는다(getRequestURI).
     */
    static String masked(String uri) {
        for (String prefix : TOKEN_PATHS) {
            if (uri.startsWith(prefix) && uri.length() > prefix.length()) {
                return prefix + "{token}";
            }
        }
        return uri;
    }

    static boolean quiet(String uri) {
        return uri.equals("/healthz") || uri.startsWith("/assets/") || uri.startsWith("/css/") || uri.startsWith("/js/") || uri.startsWith("/fonts/")
                || uri.startsWith("/img/") || uri.equals("/favicon.svg") || uri.equals("/favicon.ico")
                || uri.equals("/apple-touch-icon.png");
    }
}
