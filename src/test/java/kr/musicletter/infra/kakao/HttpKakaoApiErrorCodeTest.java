package kr.musicletter.infra.kakao;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 설정 거절 경보에 싣는 카카오 오류 코드(HttpKakaoApi.errorCode). 응답 본문은 그대로 싣지 않는다. */
class HttpKakaoApiErrorCodeTest {

    @Test
    void kapi_와_kauth_의_오류_코드를_읽는다() {
        assertThat(HttpKakaoApi.errorCode("{\"code\":-402,\"msg\":\"insufficient scopes\"}")).isEqualTo(" (-402)");
        assertThat(HttpKakaoApi.errorCode("{\"error\":\"invalid_client\",\"error_code\":\"KOE010\"}"))
                .isEqualTo(" (KOE010)");
    }

    @Test
    void 코드가_없거나_모양이_다르면_싣지_않는다() {
        assertThat(HttpKakaoApi.errorCode("<html>forbidden</html>")).isEmpty();
        assertThat(HttpKakaoApi.errorCode("")).isEmpty();
        assertThat(HttpKakaoApi.errorCode("{\"error_code\":\"<b>long text here</b>\"}")).isEmpty();
    }
}
