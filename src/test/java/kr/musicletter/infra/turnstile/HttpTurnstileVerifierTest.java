package kr.musicletter.infra.turnstile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import kr.musicletter.infra.turnstile.TurnstileVerifier.Result;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

/**
 * siteverify 어댑터를 가짜 HTTP 서버로 확인한다. 요청·응답 모양은 Cloudflare 문서(서버 쪽 확인)의 예시를 따랐다.
 */
class HttpTurnstileVerifierTest {

    private static final String URL = "https://challenges.cloudflare.com/turnstile/v0/siteverify";

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final HttpTurnstileVerifier verifier = new HttpTurnstileVerifier(builder.build(), URL, "secret-key");

    @Test
    void 비밀_키_토큰_방문자_IP를_폼으로_보내고_success면_통과한다() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("secret", "secret-key");
        form.add("response", "token-abc");
        form.add("remoteip", "203.0.113.7");
        server.expect(requestTo(URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().formData(form))
                .andRespond(withSuccess("""
                        {"success":true,"challenge_ts":"2026-10-11T03:00:00.000Z","hostname":"musicletter.kr",
                         "error-codes":[],"action":"","cdata":""}""", MediaType.APPLICATION_JSON));

        assertThat(verifier.verify("token-abc", "203.0.113.7")).isEqualTo(Result.PASSED);
        server.verify();
    }

    @Test
    void 이미_쓴_토큰이나_잘못된_토큰은_거절한다() {
        server.expect(requestTo(URL))
                .andExpect(content().formData(form("secret-key", "used-token")))
                .andRespond(withSuccess("{\"success\":false,\"error-codes\":[\"timeout-or-duplicate\"]}",
                        MediaType.APPLICATION_JSON));

        assertThat(verifier.verify("used-token", null)).isEqualTo(Result.FAILED);
        server.verify();
    }

    @Test
    void 빈_토큰과_너무_긴_토큰은_묻지_않고_거절한다() {
        assertThat(verifier.verify("", "203.0.113.7")).isEqualTo(Result.FAILED);
        assertThat(verifier.verify(null, "203.0.113.7")).isEqualTo(Result.FAILED);
        assertThat(verifier.verify("x".repeat(HttpTurnstileVerifier.MAX_TOKEN_LENGTH + 1), null))
                .isEqualTo(Result.FAILED);
        server.verify();
    }

    @Test
    void 비밀_키가_거절되거나_Cloudflare가_실패하면_묻지_못한_것으로_본다() {
        server.expect(requestTo(URL))
                .andRespond(withSuccess("{\"success\":false,\"error-codes\":[\"invalid-input-secret\"]}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(URL)).andRespond(withServerError());
        server.expect(requestTo(URL)).andRespond(withSuccess("<html>oops</html>", MediaType.TEXT_HTML));

        assertThat(verifier.verify("token-1", null)).isEqualTo(Result.UNAVAILABLE);
        assertThat(verifier.verify("token-2", null)).isEqualTo(Result.UNAVAILABLE);
        assertThat(verifier.verify("token-3", null)).isEqualTo(Result.UNAVAILABLE);
        server.verify();
    }

    private static MultiValueMap<String, String> form(String secret, String response) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("secret", secret);
        form.add("response", response);
        return form;
    }
}
