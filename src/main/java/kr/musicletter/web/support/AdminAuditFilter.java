package kr.musicletter.web.support;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.StringJoiner;
import kr.musicletter.infra.crypto.Hashing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

/**
 * 관리자 열람·조치 기록(ADMIN 로거, 운영은 admin.log 에 1년 보관). 일반 접속 로그(90일)와 따로 둔다.
 * 관리자 권한으로 관리 화면·API 를 쓴 요청만 남긴다(권한 없는 회원·네트워크에서 막힌 요청은 접속 로그에만 있다).
 * 한 줄에 IP 해시 앞 12자·관리자 회원 ID·대상(경로 변수: 편지 publicId, 박스 slug, 신고·차단 id)·동작(메서드와
 * 경로 틀)·응답 코드만 쓴다. 요청 본문·쿼리 문자열·쿠키·발신자 값은 쓰지 않는다.
 */
public class AdminAuditFilter extends OncePerRequestFilter {

    private static final Logger admin = LoggerFactory.getLogger("ADMIN");

    private final Hashing hashing;

    public AdminAuditFilter(Hashing hashing) {
        this.hashing = hashing;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !AdminAccessFilter.targetsAdmin(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            chain.doFilter(request, response);
        } finally {
            // MemberActivityInterceptor 가 남긴 값. 보안 필터를 통과해 컨트롤러까지 간 관리자 요청에만 있다.
            Object memberId = request.getAttribute(MemberActivityInterceptor.MEMBER_ATTR);
            if (memberId != null && Boolean.TRUE.equals(request.getAttribute(MemberActivityInterceptor.ADMIN_ATTR))) {
                String ipHash = hashing.ip(ClientIp.resolve(request)).substring(0, 12);
                admin.info("{} {} admin={} target={} ip={}", action(request), response.getStatus(), memberId,
                        target(request), ipHash);
            }
        }
    }

    /** "POST /api/admin/letters/{id}/delete" 처럼 메서드와 경로 틀. 틀을 모르면 실제 경로. */
    static String action(HttpServletRequest request) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        String path = pattern instanceof String p && !p.contains("*") ? p : request.getRequestURI();
        return request.getMethod() + " " + clean(path, 120);
    }

    /** 경로 변수 "이름:값" (여럿이면 쉼표). 없으면 "-". */
    static String target(HttpServletRequest request) {
        Object vars = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (!(vars instanceof Map<?, ?> map) || map.isEmpty()) {
            return "-";
        }
        StringJoiner out = new StringJoiner(",");
        map.forEach((k, v) -> out.add(clean(String.valueOf(k), 20) + ":" + clean(String.valueOf(v), 40)));
        return out.toString();
    }

    /** 로그 줄을 깨거나 꾸밀 수 없게 영숫자와 몇 가지 기호만 남기고 길이를 자른다. */
    private static String clean(String s, int max) {
        String t = s.replaceAll("[^A-Za-z0-9_./{}-]", "_");
        return t.length() > max ? t.substring(0, max) : t;
    }
}
