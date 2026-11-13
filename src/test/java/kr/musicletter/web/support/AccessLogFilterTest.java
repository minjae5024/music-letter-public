package kr.musicletter.web.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AccessLogFilterTest {

    @Test
    void 정적_파일과_헬스_요청은_접속_로그에_남기지_않는다() {
        assertThat(AccessLogFilter.quiet("/assets/index-abc123.js")).isTrue();
        assertThat(AccessLogFilter.quiet("/fonts/pretendard.woff2")).isTrue();
        assertThat(AccessLogFilter.quiet("/healthz")).isTrue();
    }

    /** 회귀: 알림 신청 취소 링크의 토큰이 접속 로그에 그대로 남아, 로그를 읽는 사람이 남의 신청을 취소할 수 있었다. */
    @Test
    void 알림_신청_취소_토큰은_접속_로그에서_가린다() {
        String token = "0123456789abcdef0123456789abcdef";

        assertThat(AccessLogFilter.masked("/n/unsubscribe/" + token)).isEqualTo("/n/unsubscribe/{token}");
        assertThat(AccessLogFilter.masked("/api/n/unsubscribe/" + token)).isEqualTo("/api/n/unsubscribe/{token}");
        assertThat(AccessLogFilter.masked("/b/abcdEFGH")).isEqualTo("/b/abcdEFGH");
        assertThat(AccessLogFilter.masked("/n/unsubscribe/")).isEqualTo("/n/unsubscribe/");
    }

    @Test
    void 화면과_API_카드_요청은_접속_로그에_남긴다() {
        assertThat(AccessLogFilter.quiet("/")).isFalse();
        assertThat(AccessLogFilter.quiet("/api/session")).isFalse();
        assertThat(AccessLogFilter.quiet("/cards/site.png")).isFalse();
    }
}
