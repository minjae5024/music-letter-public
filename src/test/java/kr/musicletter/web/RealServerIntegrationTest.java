package kr.musicletter.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.Socket;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.app.box.BoxService;
import kr.musicletter.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * 내장 Tomcat 을 실제로 띄워 MockMvc 로는 볼 수 없는 것을 확인한다:
 * cloudflared 뒤(X-Forwarded-*)의 원격 주소·리다이렉트, OAuth 콜백 주소, 세션 쿠키 속성, 컨테이너 오류 화면.
 * Google 키는 가짜 값이다(인가 요청 주소만 보고 제공자에는 가지 않는다).
 */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", "ml.oauth.google.client-id=test-google-id",
                "ml.oauth.google.client-secret=test-google-secret"})
class RealServerIntegrationTest extends IntegrationTest {

    @LocalServerPort
    int port;

    @Autowired
    BoxService boxService;

    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private HttpResponse<String> get(String path, String... headers) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET();
        for (int i = 0; i + 1 < headers.length; i += 2) {
            b.header(headers[i], headers[i + 1]);
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** HttpClient 는 Host 헤더를 바꿀 수 없어(제한 헤더) 소켓으로 보내고 Location 만 읽는다. */
    private String location(String path, String... headerLines) throws Exception {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(5000);
            StringBuilder request = new StringBuilder("GET " + path + " HTTP/1.1\r\n");
            for (String h : headerLines) {
                request.append(h).append("\r\n");
            }
            request.append("Connection: close\r\n\r\n");
            socket.getOutputStream().write(request.toString().getBytes(StandardCharsets.US_ASCII));
            String response = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            return response.lines().filter(l -> l.regionMatches(true, 0, "Location:", 0, 9))
                    .map(l -> l.substring(9).strip()).findFirst()
                    .orElseThrow(() -> new AssertionError("Location 이 없다:\n" + response));
        }
    }

    private static String redirectUri(String authorizationLocation) {
        return Arrays.stream(URI.create(authorizationLocation).getRawQuery().split("&"))
                .filter(p -> p.startsWith("redirect_uri="))
                .map(p -> URLDecoder.decode(p.substring("redirect_uri=".length()), StandardCharsets.UTF_8))
                .findFirst().orElseThrow();
    }

    @Test
    void OAuth_콜백은_로그인을_시작한_주소로_돌아온다() throws Exception {
        // 관리자가 SSH 터널로 연 localhost: 그 주소로 돌아와야 인가 요청을 둔 세션에서 로그인이 끝난다.
        assertThat(redirectUri(location("/oauth2/authorization/google", "Host: localhost:8083")))
                .isEqualTo("http://localhost:8083/login/oauth2/code/google");
        // 공개 도메인: cloudflared 가 원래 Host 와 X-Forwarded-Proto 를 넘긴다.
        String[] tunnel = {"Host: ml.example.com", "X-Forwarded-Proto: https", "X-Forwarded-For: 203.0.113.5",
                "CF-Connecting-IP: 203.0.113.5"};
        assertThat(redirectUri(location("/oauth2/authorization/google", tunnel)))
                .isEqualTo("https://ml.example.com/login/oauth2/code/google");
        // 이용자가 터널 너머로 넣은 X-Forwarded-Host·Port 는 콜백 주소에 들어가지 않는다.
        String[] spoofed = Arrays.copyOf(tunnel, tunnel.length + 2);
        spoofed[tunnel.length] = "X-Forwarded-Host: evil.example";
        spoofed[tunnel.length + 1] = "X-Forwarded-Port: 8443";
        assertThat(redirectUri(location("/oauth2/authorization/google", spoofed)))
                .isEqualTo("https://ml.example.com/login/oauth2/code/google");
    }

    @Test
    void 로그인이_필요한_화면은_상대_주소로_보내고_세션_쿠키를_안전하게_건다() throws Exception {
        HttpResponse<String> r = get("/me/boxes/new", "X-Forwarded-Proto", "https", "X-Forwarded-For", "203.0.113.5");

        assertThat(r.statusCode()).isEqualTo(302);
        assertThat(r.headers().firstValue("Location")).contains("/login");
        List<String> cookies = r.headers().allValues("Set-Cookie");
        assertThat(cookies).anySatisfy(c -> assertThat(c).startsWith("ML_SESSION=").contains("HttpOnly")
                .contains("SameSite=Lax").contains("Path=/"));
    }

    @Test
    void 관리_화면은_터널로_온_요청과_바깥_주소에_404() throws Exception {
        assertThat(get("/admin", "CF-Connecting-IP", "203.0.113.5", "X-Forwarded-For", "203.0.113.5",
                "X-Forwarded-Proto", "https").statusCode()).isEqualTo(404);
        // localhost(cloudflared)가 넘긴 X-Forwarded-For 는 원격 주소가 되므로 CF 헤더가 없어도 막힌다.
        assertThat(get("/admin", "X-Forwarded-For", "203.0.113.5").statusCode()).isEqualTo(404);
        assertThat(get("/actuator/health").statusCode()).isEqualTo(404);
        // 로컬 직접 접속은 통과해 로그인 화면으로 간다.
        HttpResponse<String> local = get("/admin");
        assertThat(local.statusCode()).isEqualTo(302);
        assertThat(local.headers().firstValue("Location")).contains("/login");
    }

    @Test
    void 컨테이너_오류_화면도_서비스_디자인으로_그린다() throws Exception {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "닫을 박스");
        boxService.delete(owner.getId(), box.getId());

        // 브라우저처럼 HTML 을 원하면 오류 화면을, 그 밖에는 JSON 을 준다(스택 추적 없음).
        HttpResponse<String> missing = get("/no-such-page", "Accept", "text/html");
        assertThat(missing.statusCode()).isEqualTo(404);
        assertThat(missing.body()).contains("페이지를 찾을 수 없어요").contains("Music Letter");

        assertThat(get("/no-such-page").body()).contains("\"status\":404").doesNotContain("trace");

        HttpResponse<String> gone = get("/b/" + box.getSlug(), "Accept", "text/html");
        assertThat(gone.statusCode()).isEqualTo(410);
        assertThat(gone.body()).contains("닫힌 뮤직박스");

        HttpResponse<String> bad = get("/b/..%2f..%2fetc");
        assertThat(bad.statusCode()).isEqualTo(400);
    }

    @Test
    void 접속_로그에는_IP_원값_대신_해시만_남긴다(CapturedOutput output) throws Exception {
        get("/p/terms", "X-Forwarded-For", "203.0.113.77", "CF-Connecting-IP", "203.0.113.77");

        String line = awaitLine(output, l -> l.contains("ACCESS") && l.contains("GET /p/terms"));
        assertThat(line).containsPattern("ip=[0-9a-f]{12} ").doesNotContain("203.0.113.77");
    }

    /**
     * AccessLogFilter 는 응답을 보낸 뒤(finally) 한 줄을 쓴다. 메시지 변환기가 본문을 flush 하면 클라이언트는 Content-Length 만큼
     * 받는 즉시 돌아오므로(keep-alive) 테스트 스레드가 서버 스레드보다 먼저 출력을 읽을 수 있다. 그 줄이 나올 때까지 잠깐 기다린다.
     * 소켓에 Connection: close 로 보내고 EOF 까지 읽는 테스트(NginxFront·DockerFront)는 연결이 요청 처리 뒤에 닫혀 기다릴 필요가 없다.
     */
    private static String awaitLine(CapturedOutput output, Predicate<String> match) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (true) {
            Optional<String> line = output.getAll().lines().filter(match).findFirst();
            if (line.isPresent()) {
                return line.get();
            }
            if (System.nanoTime() > deadline) {
                throw new AssertionError("5초 안에 접속 로그 줄이 나오지 않았다:\n" + output.getAll());
            }
            Thread.sleep(20);
        }
    }

    @Test
    void 정적_파일은_버전_주소와_긴_캐시() throws Exception {
        // 뼈대(index.html)는 캐시하지 않고, Vite 가 이름에 해시를 넣은 /assets/* 만 오래 캐시한다.
        HttpResponse<String> home = get("/");
        assertThat(home.statusCode()).isEqualTo(200);
        assertThat(home.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("/assets/[A-Za-z0-9_.-]+\\.css").matcher(home.body());
        assertThat(m.find()).as("빌드된 화면(frontend)의 스타일 주소").isTrue();

        HttpResponse<String> css = get(m.group());
        assertThat(css.statusCode()).isEqualTo(200);
        assertThat(css.headers().firstValue("Cache-Control").orElse("")).contains("max-age");
    }
}
