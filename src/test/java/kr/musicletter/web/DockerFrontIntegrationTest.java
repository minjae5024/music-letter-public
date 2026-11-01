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
import org.springframework.test.context.ActiveProfiles;

/**
 * 컨테이너 운영(docker 프로필, deploy/docker/compose.yml)에서 ml-nginx 가 보내는 그대로의 헤더로 내장 Tomcat 에 요청해,
 * 앱이 관리 터널은 열고 cloudflared 를 거친 요청은 바깥 IP 로 보아 관리 화면을 숨기는지 본다.
 * 브리지 네트워크에서는 호스트에서 들어온 요청(cloudflared, SSH 터널)이 모두 게이트웨이 172.31.240.1 에서 오므로
 * nginx 가 X-Forwarded-For 끝에 붙이는 주소가 127.0.0.1 이 아니라 게이트웨이다. 직접 연결은 nginx 컨테이너(172.31.240.10)인데,
 * 이 테스트에서는 루프백이다. 둘 다 신뢰 프록시라 판단은 같다.
 * 실제 Docker 가 출발지를 게이트웨이로 바꾸는지는 deploy/test/docker-stack-test.sh(Linux Docker)가 본다.
 */
@ExtendWith(OutputCaptureExtension.class)
@ActiveProfiles({"test", "docker"})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", "ml.oauth.google.client-id=test-google-id",
                "ml.oauth.google.client-secret=test-google-secret"})
class DockerFrontIntegrationTest extends IntegrationTest {

    private static final String GATEWAY = "172.31.240.1";

    /** SSH 터널(ssh -L 8083:127.0.0.1:8080)로 연 브라우저의 요청이 게이트웨이와 ml-nginx 를 지난 모습. */
    private static final String[] TUNNEL = {"Host: localhost:8083", "X-Forwarded-For: " + GATEWAY};

    /** 공개 도메인 요청이 cloudflared(https, 바깥 IP), 게이트웨이, ml-nginx 를 지난 모습. */
    private static final String[] PUBLIC = {"Host: ml.example.com", "X-Forwarded-For: 203.0.113.5, " + GATEWAY,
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
    void SSH_터널의_요청은_게이트웨이를_원격_주소로_보고_관리_허용_대역이라_관리_화면을_연다() throws Exception {
        // XFF 가 게이트웨이(신뢰 프록시)뿐이라 원격 주소는 게이트웨이다. docker 프로필이 관리 대역에 게이트웨이를 더했다 → 404 가 아니라 로그인.
        String admin = send("/admin", TUNNEL);
        assertThat(status(admin)).isEqualTo(302);
        assertThat(header(admin, "Location")).contains("/login");
        assertThat(redirectUri(header(send("/oauth2/authorization/google", TUNNEL), "Location")))
                .isEqualTo("http://localhost:8083/login/oauth2/code/google");
    }

    @Test
    void cloudflared_를_거친_요청은_바깥_IP_를_원격_주소로_보고_관리_화면을_404_로_숨긴다(CapturedOutput output)
            throws Exception {
        assertThat(status(send("/admin", PUBLIC))).isEqualTo(404);
        assertThat(redirectUri(header(send("/oauth2/authorization/google", PUBLIC), "Location")))
                .isEqualTo("https://ml.example.com/login/oauth2/code/google");
        // 접속 로그의 IP 해시는 게이트웨이가 아니라 바깥 IP 의 것이다(모든 이용자가 한 IP 로 합쳐지지 않는다).
        send("/p/terms", PUBLIC);
        String line = output.getAll().lines().filter(l -> l.contains("ACCESS") && l.contains("GET /p/terms"))
                .reduce((first, last) -> last).orElseThrow();
        assertThat(line).contains("ip=" + hashing.ip("203.0.113.5").substring(0, 12))
                .doesNotContain(hashing.ip(GATEWAY).substring(0, 12));
    }

    @Test
    void 바깥_IP_가_게이트웨이를_사칭해도_관리_화면은_404() throws Exception {
        // 이용자가 X-Forwarded-For 에 게이트웨이를 적어 보내도 cloudflared 가 그 뒤에 진짜 주소를, 터널이 CF 헤더를 붙인다.
        String[] spoofed = {"Host: ml.example.com", "X-Forwarded-For: " + GATEWAY + ", 203.0.113.5, " + GATEWAY,
                "X-Forwarded-Proto: https", "CF-Connecting-IP: 203.0.113.5"};
        assertThat(status(send("/admin", spoofed))).isEqualTo(404);
    }

    @Test
    void 터널_요청이라도_CF_헤더가_있으면_관리_화면은_404() throws Exception {
        String[] replayed = Arrays.copyOf(TUNNEL, TUNNEL.length + 1);
        replayed[TUNNEL.length] = "CF-Connecting-IP: 203.0.113.5";
        assertThat(status(send("/admin", replayed))).isEqualTo(404);
    }
}
