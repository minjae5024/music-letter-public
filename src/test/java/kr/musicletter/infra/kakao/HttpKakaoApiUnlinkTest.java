package kr.musicletter.infra.kakao;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * 카카오 연결 끊기·동의 철회 어댑터를 가짜 HTTP 서버로 확인한다.
 * 요청 모양은 카카오 로그인 REST API 문서(연결 끊기: Bearer 토큰 또는 KakaoAK 어드민 키 + target_id_type=user_id)와
 * SDK 의 동의 철회(scopes 에 JSON 배열)를 따랐다.
 */
class HttpKakaoApiUnlinkTest {

    private final RestClient.Builder authBuilder = RestClient.builder().baseUrl("https://kauth.kakao.com");
    private final RestClient.Builder apiBuilder = RestClient.builder().baseUrl("https://kapi.kakao.com");
    private final MockRestServiceServer kapi = MockRestServiceServer.bindTo(apiBuilder).build();

    private HttpKakaoApi api(String adminKey) {
        return new HttpKakaoApi(authBuilder.build(), apiBuilder.build(), "https://kauth.kakao.com", "client-id",
                "client-secret", adminKey);
    }

    @Test
    void 회원_토큰으로_연결을_끊고_이미_끊긴_회원은_성공으로_본다() {
        kapi.expect(requestTo("https://kapi.kakao.com/v1/user/unlink"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer acc"))
                .andRespond(withSuccess("{\"id\":1234567890}", MediaType.APPLICATION_JSON));
        kapi.expect(requestTo("https://kapi.kakao.com/v1/user/unlink"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"msg\":\"NotRegisteredUserException\",\"code\":-101}"));
        kapi.expect(requestTo("https://kapi.kakao.com/v1/user/unlink"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("{\"code\":-401}"));

        HttpKakaoApi api = api(null);
        api.unlink("acc");
        assertThatCode(() -> api.unlink("acc")).doesNotThrowAnyException();
        // 토큰 만료는 회원 토큰 실패라 서비스가 어드민 키로 다시 끊는다.
        assertThatThrownBy(() -> api.unlink("acc")).isInstanceOf(KakaoApi.UnauthorizedException.class);
        kapi.verify();
    }

    @Test
    void 어드민_키로_회원번호를_지정해_끊는다() {
        kapi.expect(requestTo("https://kapi.kakao.com/v1/user/unlink"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "KakaoAK admin-key"))
                .andExpect(content().formDataContains(Map.of("target_id_type", "user_id", "target_id", "1234567890")))
                .andRespond(withSuccess("{\"id\":1234567890}", MediaType.APPLICATION_JSON));
        kapi.expect(requestTo("https://kapi.kakao.com/v1/user/unlink"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).body("{\"msg\":\"not exist\",\"code\":-103}"));
        kapi.expect(requestTo("https://kapi.kakao.com/v1/user/unlink"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("{\"msg\":\"wrong appKey\",\"code\":-401}"));
        kapi.expect(requestTo("https://kapi.kakao.com/v1/user/unlink"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR).body("{}"));

        HttpKakaoApi api = api("admin-key");
        api.unlinkByAdmin("1234567890");
        assertThatCode(() -> api.unlinkByAdmin("1234567890")).doesNotThrowAnyException();
        // 어드민 키의 401 은 키 문제(설정)라 경보로 올린다.
        assertThatThrownBy(() -> api.unlinkByAdmin("1234567890"))
                .isInstanceOf(KakaoApi.ConfigurationException.class).hasMessageContaining("(-401)");
        assertThatThrownBy(() -> api.unlinkByAdmin("1234567890"))
                .isInstanceOf(KakaoApi.ApiException.class).isNotInstanceOf(KakaoApi.ConfigurationException.class);
        kapi.verify();
    }

    @Test
    void 어드민_키가_없으면_부르지_않고_설정_문제로_올린다() {
        assertThatThrownBy(() -> api(" ").unlinkByAdmin("1234567890"))
                .isInstanceOf(KakaoApi.ConfigurationException.class).hasMessageContaining("admin key missing");
        assertThatThrownBy(() -> api(null).unlinkByAdmin("1234567890"))
                .isInstanceOf(KakaoApi.ConfigurationException.class);
        kapi.verify();
    }

    @Test
    void 동의_철회는_scopes_에_JSON_배열을_보낸다() {
        kapi.expect(requestTo("https://kapi.kakao.com/v2/user/revoke/scopes"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer acc"))
                .andExpect(content().formDataContains(Map.of("scopes", "[\"talk_message\"]")))
                .andRespond(withSuccess("{\"id\":1234567890,\"scopes\":[]}", MediaType.APPLICATION_JSON));
        kapi.expect(requestTo("https://kapi.kakao.com/v2/user/revoke/scopes"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).body("{\"msg\":\"invalid scope\",\"code\":-2}"));

        HttpKakaoApi api = api(null);
        api.revokeScopes("acc", List.of("talk_message"));
        assertThatThrownBy(() -> api.revokeScopes("acc", List.of("talk_message")))
                .isInstanceOf(KakaoApi.ApiException.class);
        kapi.verify();
    }
}
