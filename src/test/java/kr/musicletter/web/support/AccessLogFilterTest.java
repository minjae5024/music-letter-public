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

    @Test
    void 화면과_API_카드_요청은_접속_로그에_남긴다() {
        assertThat(AccessLogFilter.quiet("/")).isFalse();
        assertThat(AccessLogFilter.quiet("/api/session")).isFalse();
        assertThat(AccessLogFilter.quiet("/cards/site.png")).isFalse();
    }
}
