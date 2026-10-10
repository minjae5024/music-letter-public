package kr.musicletter.infra.turnstile;

import kr.musicletter.infra.Json;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * siteverify 호출: POST(form) secret·response·remoteip → {"success":bool,"error-codes":[...]}.
 * 빈 토큰과 2048자를 넘는 토큰(문서의 최대 길이)은 묻지 않고 거절한다.
 * Cloudflare 에 닿지 못하거나 비밀 키가 거절되면 UNAVAILABLE 을 돌려주고, 막을지는 부르는 쪽이 정한다.
 */
public class HttpTurnstileVerifier implements TurnstileVerifier {

    private static final Logger log = LoggerFactory.getLogger(HttpTurnstileVerifier.class);
    static final int MAX_TOKEN_LENGTH = 2048;

    private final RestClient client;
    private final String verifyUrl;
    private final String secretKey;

    public HttpTurnstileVerifier(RestClient client, String verifyUrl, String secretKey) {
        this.client = client;
        this.verifyUrl = verifyUrl;
        this.secretKey = secretKey;
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public Result verify(String token, String remoteIp) {
        if (!StringUtils.hasText(token) || token.length() > MAX_TOKEN_LENGTH) {
            return Result.FAILED;
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("secret", secretKey);
        form.add("response", token);
        if (StringUtils.hasText(remoteIp)) {
            form.add("remoteip", remoteIp);
        }
        String body;
        try {
            body = client.post().uri(verifyUrl).contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form)
                    .retrieve().body(String.class);
        } catch (RestClientException e) {
            log.warn("turnstile siteverify unavailable: {}", e.getClass().getSimpleName());
            return Result.UNAVAILABLE;
        }
        JsonNode node;
        try {
            node = body == null ? null : Json.tree(body);
        } catch (JacksonException e) {
            node = null;
        }
        if (node == null || !node.path("success").isBoolean()) {
            log.warn("turnstile siteverify returned unexpected body");
            return Result.UNAVAILABLE;
        }
        if (node.path("success").booleanValue()) {
            return Result.PASSED;
        }
        JsonNode codes = node.path("error-codes");
        // 비밀 키가 틀린 것은 방문자 탓이 아니라 설정 문제라 묻지 못한 것으로 본다(토큰 쪽 오류는 흔해서 로그를 남기지 않는다).
        if (codes.toString().contains("input-secret")) {
            log.error("turnstile secret key rejected: {}", codes);
            return Result.UNAVAILABLE;
        }
        return Result.FAILED;
    }
}
