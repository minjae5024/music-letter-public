package kr.musicletter.app.ops;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class UtmTest {

    @Test
    void 소문자로_맞추고_허용한_글자_40자까지만_남긴다() {
        assertThat(Utm.of(" Threads ", "XMAS-2026", "th_13.a"))
                .containsEntry("utm_source", "threads")
                .containsEntry("utm_campaign", "xmas-2026")
                .containsEntry("utm_content", "th_13.a");
        assertThat(Utm.of("<script>", "한글", "x".repeat(41))).isEmpty();
        assertThat(Utm.of(null, "", "  ")).isEmpty();
        assertThat(Utm.of("instagram", null, null)).containsOnlyKeys("utm_source");
    }
}
