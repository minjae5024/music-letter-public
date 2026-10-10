package kr.musicletter.web.support;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 클라이언트 IP. 앱은 cloudflared(로컬)와 Tailscale에서만 요청을 받는다.
 * 운영에서는 Tomcat RemoteIpValve(server.forward-headers-strategy=native, 신뢰 프록시는 localhost뿐)가
 * X-Forwarded-For 로 원격 주소를 바깥 주소로 바꿔 둔다. 그 헤더가 없을 때를 대비해
 * 직접 연결이 루프백이면 CF-Connecting-IP 를 쓴다. IP 원값은 해시로만 저장한다.
 */
public final class ClientIp {

    public static final String CF_HEADER = "CF-Connecting-IP";

    private ClientIp() {
    }

    public static String resolve(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        String cf = request.getHeader(CF_HEADER);
        if (cf != null && !cf.isBlank() && isLoopback(remote)) {
            return cf.strip();
        }
        return remote;
    }

    public static boolean isLoopback(String addr) {
        return "127.0.0.1".equals(addr) || "0:0:0:0:0:0:0:1".equals(addr) || "::1".equals(addr);
    }
}
