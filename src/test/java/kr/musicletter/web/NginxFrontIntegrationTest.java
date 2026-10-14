package kr.musicletter.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.Socket;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import kr.musicletter.infra.crypto.Hashing;
import kr.musicletter.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * 블루그린 앞단 nginx(deploy/nginx/musicletter.conf)가 보내는 그대로의 헤더로 내장 Tomcat 에 요청해,
 * 앱이 nginx 가 없을 때와 같이 판단하는지 본다. nginx 는 Host 를 포트까지 그대로 넘기고, X-Forwarded-For 끝에
 * 자기 연결 주소 127.0.0.1 을 덧붙이며, X-Forwarded-Proto 는 받은 값이 있을 때만 넘긴다(SSH 터널 요청에는 없다).
 * RealServerIntegrationTest 와 같은 설정이라 컨텍스트를 함께 쓴다.
 */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", "ml.oauth.google.client-id=test-google-id",
                "ml.oauth.google.client-secret=test-google-secret"})
class NginxFrontIntegrationTest extends IntegrationTest {

    /** SSH 터널(ssh -L 8083:127.0.0.1:8080)로 연 브라우저의 요청이 nginx 를 지난 모습. */
    private static final String[] TUNNEL = {"Host: localhost:8083", "X-Forwarded-For: 127.0.0.1"};

    /** 공개 도메인 요청이 cloudflared(https, 바깥 IP)와 nginx 를 지난 모습. */
    private static final String[] PUBLIC = {"Host: ml.example.com", "X-Forwarded-For: 203.0.113.5, 127.0.0.1",
            "X-Forwarded-Proto: https", "CF-Connecting-IP: 203.0.113.5"};

    @LocalServerPort
    int port;

    @Autowired
    Hashing hashing;

    /** HttpClient 는 Host 헤더를 바꿀 수 없어(제한 헤더) 소켓으로 보내고 응답 전체를 읽는다. */
    private String send(String path, String... headerLines) throws Exception {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(5000);
            StringBuilder request = new StringBuilder("GET " + path + " HTTP/1.1\r\n");
            for (String h : headerLines) {
                request.append(h).append("\r\n");
            }
            request.append("Connection: close\r\n\r\n");
            socket.getOutputStream().write(request.toString().getBytes(StandardCharsets.US_ASCII));
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static int status(String response) {
        assertThat(response).startsWith("HTTP/1.1 ");
        return Integer.parseInt(response.substring(9, 12));
    }

    private static String header(String response, String name) {
        return response.lines().filter(l -> l.regionMatches(true, 0, name + ":", 0, name.length() + 1))
                .map(l -> l.substring(name.length() + 1).strip()).findFirst()
                .orElseThrow(() -> new AssertionError(name + " 이 없다:\n" + response));
    }

    private static String redirectUri(String authorizationLocation) {
        return Arrays.stream(URI.create(authorizationLocation).getRawQuery().split("&"))
                .filter(p -> p.startsWith("redirect_uri="))
                .map(p -> URLDecoder.decode(p.substring("redirect_uri=".length()), StandardCharsets.UTF_8))
                .findFirst().orElseThrow();
    }

    @Test
    void SSH_터널의_요청은_nginx_가_붙인_127_0_0_1_을_벗겨_루프백으로_보고_관리_화면을_연다() throws Exception {
        // RemoteIpValve 가 X-Forwarded-For 의 127.0.0.1(내부 프록시)을 벗기므로 원격 주소는 루프백 그대로다 → 404 가 아니라 로그인.
        String admin = send("/admin", TUNNEL);
        assertThat(status(admin)).isEqualTo(302);
        assertThat(header(admin, "Location")).contains("/login");
        // OAuth 콜백은 터널 브라우저의 주소(http://localhost:8083)로 돌아온다. 제공자에 등록한 주소와 같아야 로그인이 된다.
        assertThat(redirectUri(header(send("/oauth2/authorization/google", TUNNEL), "Location")))
                .isEqualTo("http://localhost:8083/login/oauth2/code/google");
    }

    @Test
    void cloudflared_를_거친_요청은_바깥_IP_를_원격_주소로_보고_관리_화면을_404_로_숨긴다(CapturedOutput output)
            throws Exception {
        assertThat(status(send("/admin", PUBLIC))).isEqualTo(404);
        assertThat(redirectUri(header(send("/oauth2/authorization/google", PUBLIC), "Location")))
                .isEqualTo("https://ml.example.com/login/oauth2/code/google");
        // 접속 로그의 IP 해시는 nginx 의 127.0.0.1 이 아니라 바깥 IP 의 것이다(발신 제한·차단이 전과 같은 단위로 돈다).
        send("/p/terms", PUBLIC);
        String line = output.getAll().lines().filter(l -> l.contains("ACCESS") && l.contains("GET /p/terms"))
                .reduce((first, last) -> last).orElseThrow();
        assertThat(line).contains("ip=" + hashing.ip("203.0.113.5").substring(0, 12))
                .doesNotContain(hashing.ip("127.0.0.1").substring(0, 12));
    }

    @Test
    void 터널_요청이라도_CF_헤더가_있으면_관리_화면은_404() throws Exception {
        String[] replayed = Arrays.copyOf(TUNNEL, TUNNEL.length + 1);
        replayed[TUNNEL.length] = "CF-Connecting-IP: 203.0.113.5";
        assertThat(status(send("/admin", replayed))).isEqualTo(404);
    }
}
