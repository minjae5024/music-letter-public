package kr.musicletter.web.support;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.time.Clock;
import kr.musicletter.app.account.AccountService;
import kr.musicletter.app.common.Times;
import kr.musicletter.infra.redis.MemberSessions;
import kr.musicletter.web.auth.MemberPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 로그인 회원의 하루 첫 요청에 재방문(MEMBER_RETURN)을 남긴다. 세션에 날짜를 둬서 DB는 하루 한 번만 건드린다.
 * 그때 회원이 없으면(다른 기기에서 탈퇴) 세션을 끝내고 401(API)이나 로그인 화면으로 보낸다.
 * 회원이 있으면 이 세션을 회원별 세션 목록에 다시 넣는다(세션은 쓸 때마다 30일 연장되는데 목록은 로그인 때만 넣으면
 * 오래 쓰는 세션이 목록 만료 뒤 빠져서 탈퇴 때 지워지지 않는다).
 */
public class MemberActivityInterceptor implements HandlerInterceptor {

    public static final String MEMBER_ATTR = "ml.memberId";
    /** 관리자 권한이면 TRUE(AdminAuditFilter 가 관리자 열람 기록을 남길지 정한다). */
    public static final String ADMIN_ATTR = "ml.admin";
    private static final String DAY_ATTR = "ml.lastSeenDay";

    private final AccountService accounts;
    private final MemberSessions memberSessions;
    private final Clock clock;

    public MemberActivityInterceptor(AccountService accounts, MemberSessions memberSessions, Clock clock) {
        this.accounts = accounts;
        this.memberSessions = memberSessions;
        this.clock = clock;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof MemberPrincipal p) {
            request.setAttribute(MEMBER_ATTR, p.memberId());
            request.setAttribute(ADMIN_ATTR, p.admin());
            HttpSession session = request.getSession(false);
            if (session != null) {
                String today = Times.dayKey(Times.kstDate(clock.instant()));
                if (!today.equals(session.getAttribute(DAY_ATTR))) {
                    session.setAttribute(DAY_ATTR, today);
                    boolean exists = true;
                    try {
                        exists = accounts.touch(p.memberId());
                    } catch (RuntimeException ignored) {
                        // 지표 기록 실패가 요청을 막지 않는다.
                    }
                    if (exists) {
                        memberSessions.register(p.memberId(), session.getId());
                    } else {
                        session.invalidate();
                        SecurityContextHolder.clearContext();
                        if (request.getRequestURI().startsWith("/api/")) {
                            response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
                        } else {
                            response.sendRedirect("/login");
                        }
                        return false;
                    }
                }
            }
        }
        return true;
    }
}
