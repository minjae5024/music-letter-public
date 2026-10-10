package kr.musicletter.web.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.time.Duration;
import java.util.Optional;
import kr.musicletter.app.account.AccountService;
import kr.musicletter.app.account.LoginIdentity;
import kr.musicletter.domain.Member;
import kr.musicletter.infra.redis.MemberSessions;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.savedrequest.RequestCache;
import org.springframework.security.web.savedrequest.SavedRequest;
import org.springframework.stereotype.Component;

/**
 * 소셜 로그인(또는 로컬 개발용 로그인) 뒤 공통 처리.
 * 가입한 회원이면 세션에 MemberPrincipal을 넣고, 처음이면 계정을 만들지 않은 채 "만 14세 이상·약관" 확인 화면으로 보낸다.
 */
@Component
public class LoginCompletion {

    public static final String PENDING_ATTR = "ml.pendingSignup";
    public static final Duration MEMBER_SESSION = Duration.ofDays(30);

    private final AccountService accounts;
    private final SecurityContextRepository contextRepository;
    private final MemberSessions memberSessions;
    private final RequestCache requestCache = new HttpSessionRequestCache();

    public LoginCompletion(AccountService accounts, SecurityContextRepository contextRepository,
                           MemberSessions memberSessions) {
        this.accounts = accounts;
        this.contextRepository = contextRepository;
        this.memberSessions = memberSessions;
    }

    public void complete(HttpServletRequest request, HttpServletResponse response, LoginIdentity identity)
            throws IOException {
        response.sendRedirect(completeTarget(request, response, identity));
    }

    /** 로그인 처리 뒤 가야 할 곳. 가입한 회원이면 저장된 요청(없으면 /me), 처음이면 가입 확인 화면. */
    public String completeTarget(HttpServletRequest request, HttpServletResponse response, LoginIdentity identity) {
        Optional<Member> member = accounts.login(identity);
        if (member.isPresent()) {
            signIn(request, response, member.get());
            return redirectTarget(request, response);
        }
        // 가입 확인 전: 인증 정보를 비우고 세션에 대기 정보만 둔다.
        SecurityContext empty = SecurityContextHolder.createEmptyContext();
        SecurityContextHolder.setContext(empty);
        contextRepository.saveContext(empty, request, response);
        request.getSession(true).setAttribute(PENDING_ATTR, identity);
        return "/signup/confirm";
    }

    /**
     * 세션 고정 방지를 위해 세션 ID를 바꾸고 인증 정보를 저장한다.
     * 익명 세션(가입 대기·완료 화면 플래시)은 기본 2시간, 로그인한 세션만 30일로 늘린다.
     * 바뀐 세션 ID 는 회원별 목록에 넣어 둔다(탈퇴하면 다른 기기의 세션까지 지운다).
     */
    public void signIn(HttpServletRequest request, HttpServletResponse response, Member member) {
        HttpSession session = request.getSession(true);
        session.removeAttribute(PENDING_ATTR);
        String sessionId = request.changeSessionId();
        request.getSession().setMaxInactiveInterval((int) MEMBER_SESSION.toSeconds());
        memberSessions.register(member.getId(), sessionId);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(MemberPrincipal.of(member).toAuthentication());
        SecurityContextHolder.setContext(context);
        contextRepository.saveContext(context, request, response);
    }

    public String redirectTarget(HttpServletRequest request, HttpServletResponse response) {
        return redirectTarget(request, response, "/me");
    }

    /** 저장된 요청(로그인 전에 열려던 /me/** 주소)이 있으면 꺼내서 그리로, 없으면 fallback 으로 보낸다. */
    public String redirectTarget(HttpServletRequest request, HttpServletResponse response, String fallback) {
        SavedRequest saved = requestCache.getRequest(request, response);
        if (saved == null) {
            return fallback;
        }
        requestCache.removeRequest(request, response);
        String path = pathOf(saved);
        return path == null ? fallback : path;
    }

    /**
     * 저장된 요청의 경로를 꺼내지 않고 본다(없으면 null). 앱 안 브라우저의 로그인 화면이 이 주소를 기본 브라우저로 넘긴다.
     * 세션이 없으면 만들지 않는다.
     */
    public String savedTarget(HttpServletRequest request, HttpServletResponse response) {
        SavedRequest saved = requestCache.getRequest(request, response);
        return saved == null ? null : pathOf(saved);
    }

    /** 같은 사이트의 화면 경로만 돌려준다. 로그인 화면·API 주소는 null. */
    private static String pathOf(SavedRequest saved) {
        String url = saved.getRedirectUrl();
        int pathStart = url.indexOf('/', url.indexOf("//") + 2);
        if (pathStart < 0) {
            return null;
        }
        String path = stripContinueParam(url.substring(pathStart));
        boolean page = path.startsWith("/") && !path.startsWith("//") && !path.startsWith("/api/") && !path.startsWith("/login");
        return page ? path : null;
    }

    /** 저장된 요청을 이미 꺼냈으므로 Spring Security 가 붙이는 "continue" 파라미터는 주소에서 뺀다. */
    static String stripContinueParam(String path) {
        int q = path.indexOf('?');
        if (q < 0) {
            return path;
        }
        String query = java.util.Arrays.stream(path.substring(q + 1).split("&"))
                .filter(p -> !p.isEmpty() && !p.equals("continue") && !p.startsWith("continue="))
                .collect(java.util.stream.Collectors.joining("&"));
        return query.isEmpty() ? path.substring(0, q) : path.substring(0, q) + "?" + query;
    }
}
