package kr.musicletter.infra.kakao;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import kr.musicletter.infra.Json;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;

/** 실제 카카오 API 호출. */
public class HttpKakaoApi implements KakaoApi {

    private final RestClient authClient;
    private final RestClient apiClient;
    private final String authBaseUrl;
    private final String clientId;
    private final String clientSecret;
    private final String adminKey;

    public HttpKakaoApi(RestClient authClient, RestClient apiClient, String authBaseUrl, String clientId,
                        String clientSecret) {
        this(authClient, apiClient, authBaseUrl, clientId, clientSecret, null);
    }

    /** adminKey: 어드민 키(ML_KAKAO_ADMIN_KEY). 토큰 없이 탈퇴 회원의 연결을 끊을 때만 쓴다. 없으면 그 호출만 실패한다. */
    public HttpKakaoApi(RestClient authClient, RestClient apiClient, String authBaseUrl, String clientId,
                        String clientSecret, String adminKey) {
        this.authClient = authClient;
        this.apiClient = apiClient;
        this.authBaseUrl = authBaseUrl;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.adminKey = adminKey;
    }

    @Override
    public String authorizeUrl(String redirectUri, String state, String scope) {
        return UriComponentsBuilder.fromUriString(authBaseUrl + "/oauth/authorize")
                .queryParam("client_id", clientId)
                .queryParam("redirect_uri", redirectUri)
                .queryParam("response_type", "code")
                .queryParam("scope", scope)
                .queryParam("state", state)
                .encode()
                .toUriString();
    }

    @Override
    public TokenResponse exchangeCode(String code, String redirectUri) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("redirect_uri", redirectUri);
        form.add("code", code);
        return parseToken(postForm(authClient, "/oauth/token", form, null));
    }

    @Override
    public TokenResponse refresh(String refreshToken) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "refresh_token");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("refresh_token", refreshToken);
        return parseToken(postForm(authClient, "/oauth/token", form, null));
    }

    @Override
    public String fetchUserId(String accessToken) {
        String body = call(() -> apiClient.get().uri("/v2/user/me")
                .header("Authorization", "Bearer " + accessToken)
                .exchange((req, res) -> handle(res.getStatusCode().value(),
                        new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8))));
        String id = Json.tree(body).path("id").asString("");
        if (id.isEmpty()) {
            throw new ApiException("kakao user id missing");
        }
        return id;
    }

    @Override
    public void sendToMe(String accessToken, String text, String linkUrl, String buttonTitle) {
        Map<String, Object> link = new LinkedHashMap<>();
        link.put("web_url", linkUrl);
        link.put("mobile_web_url", linkUrl);
        Map<String, Object> template = new LinkedHashMap<>();
        template.put("object_type", "text");
        template.put("text", text.length() > 200 ? text.substring(0, 199) + "…" : text);
        template.put("link", link);
        template.put("button_title", buttonTitle);
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("template_object", Json.write(template));
        String body = postForm(apiClient, "/v2/api/talk/memo/default/send", form, accessToken);
        int resultCode = Json.tree(body).path("result_code").asInt(-1);
        if (resultCode != 0) {
            throw new ApiException("kakao memo result_code " + resultCode);
        }
    }

    @Override
    public void unlink(String accessToken) {
        postForm(apiClient, "/v1/user/unlink", new LinkedMultiValueMap<>(), "Bearer " + accessToken,
                (status, body) -> alreadyUnlinked(status, body) ? body : handle(status, body));
    }

    @Override
    public void unlinkByAdmin(String kakaoUserId) {
        if (!StringUtils.hasText(adminKey)) {
            throw new ConfigurationException("kakao admin key missing");
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("target_id_type", "user_id");
        form.add("target_id", kakaoUserId);
        postForm(apiClient, "/v1/user/unlink", form, "KakaoAK " + adminKey, (status, body) -> {
            if (alreadyUnlinked(status, body)) {
                return body;
            }
            // 어드민 키 요청의 401·403 은 회원 토큰이 아니라 키·앱 설정 문제다.
            if (status == 401 || status == 403) {
                throw new ConfigurationException("kakao admin key rejected (status " + status + ")" + errorCode(body));
            }
            return handle(status, body);
        });
    }

    @Override
    public void revokeScopes(String accessToken, List<String> scopes) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("scopes", Json.write(scopes));
        postForm(apiClient, "/v2/user/revoke/scopes", form, "Bearer " + accessToken,
                (status, body) -> alreadyUnlinked(status, body) ? body : handle(status, body));
    }

    /** 연결되지 않은 회원(-101)이거나 없는·휴면 계정(-103): 끊거나 거둘 것이 없다. */
    static boolean alreadyUnlinked(int status, String body) {
        if (status != 400) {
            return false;
        }
        String code = rawCode(body);
        return code.equals("-101") || code.equals("-103");
    }

    private String postForm(RestClient client, String path, MultiValueMap<String, String> form, String bearer) {
        return postForm(client, path, form, bearer == null ? null : "Bearer " + bearer, HttpKakaoApi::handle);
    }

    private String postForm(RestClient client, String path, MultiValueMap<String, String> form, String authorization,
                            BiFunction<Integer, String, String> handler) {
        return call(() -> {
            RestClient.RequestBodySpec spec = client.post().uri(path)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED);
            if (authorization != null) {
                spec = spec.header("Authorization", authorization);
            }
            return spec.body(form).exchange((req, res) -> handler.apply(res.getStatusCode().value(),
                    new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8)));
        });
    }

    private static String handle(int status, String body) {
        // 앱 키·Client Secret 이 틀리면(KOE010) 회원마다 401 이 나므로 회원 토큰 실패로 세지 않는다.
        if ((status == 400 || status == 401) && body.contains("invalid_client")) {
            throw new ConfigurationException("kakao invalid_client" + errorCode(body));
        }
        if (status == 401) {
            throw new UnauthorizedException("kakao 401");
        }
        if (status == 400 && body.contains("invalid_grant")) {
            throw new UnauthorizedException("kakao invalid_grant");
        }
        // 403: 앱에 talk_message 권한이 없거나(비즈 앱·동의 항목) 회원이 동의를 거둔 경우(-402).
        // 둘을 응답만으로 가를 수 없어 회원 연결은 끊지 않고, 경보에 카카오 오류 코드를 실어 운영자가 가른다.
        if (status == 403) {
            throw new ConfigurationException("kakao status 403" + errorCode(body));
        }
        if (status >= 400) {
            throw new ApiException("kakao status " + status);
        }
        return body;
    }

    /** 카카오 오류 응답의 코드(kapi 는 code, kauth 는 error_code). 경보 문구용이라 숫자·영문 코드만 넣는다. */
    static String errorCode(String body) {
        String code = rawCode(body);
        return code.isEmpty() ? "" : " (" + code + ")";
    }

    /** 오류 코드 그대로(숫자·영문 코드가 아니면 빈 값). */
    private static String rawCode(String body) {
        try {
            JsonNode n = Json.tree(body);
            String code = n.has("code") ? n.path("code").asString("") : n.path("error_code").asString("");
            return code.matches("-?[A-Za-z0-9]{1,12}") ? code : "";
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static String call(java.util.function.Supplier<String> request) {
        try {
            return request.get();
        } catch (UnauthorizedException | ApiException e) {
            throw e;
        } catch (RestClientException e) {
            if (e.getCause() instanceof UnauthorizedException u) {
                throw u;
            }
            if (e.getCause() instanceof ApiException a) {
                throw a;
            }
            throw new ApiException("kakao call failed: " + e.getClass().getSimpleName(), e);
        }
    }

    private static TokenResponse parseToken(String body) {
        JsonNode n = Json.tree(body);
        String access = n.path("access_token").asString("");
        if (access.isEmpty()) {
            throw new ApiException("kakao token response without access_token");
        }
        String refresh = n.path("refresh_token").asString("");
        Long refreshExpires = n.has("refresh_token_expires_in") ? n.path("refresh_token_expires_in").asLong() : null;
        return new TokenResponse(access, n.path("expires_in").asLong(21599), refresh.isEmpty() ? null : refresh,
                refreshExpires, n.path("scope").asString(""));
    }
}
