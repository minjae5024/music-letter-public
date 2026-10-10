package kr.musicletter.infra.youtube;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class YoutubeUrlParserTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "https://youtu.be/dQw4w9WgXcQ",
            "https://youtu.be/dQw4w9WgXcQ?si=abcdef",
            "youtu.be/dQw4w9WgXcQ",
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://www.youtube.com/watch?list=PL123&v=dQw4w9WgXcQ&t=42s",
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://music.youtube.com/watch?v=dQw4w9WgXcQ&feature=share",
            "https://www.youtube.com/shorts/dQw4w9WgXcQ",
            "https://www.youtube.com/embed/dQw4w9WgXcQ",
            "https://www.youtube.com/live/dQw4w9WgXcQ?feature=shared",
            "https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ",
            "  https://YOUTU.BE/dQw4w9WgXcQ  ",
            "http://youtube.com/watch?v=dQw4w9WgXcQ"})
    void 여러_형태의_링크에서_영상_ID를_꺼낸다(String url) {
        assertThat(YoutubeUrlParser.parse(url)).contains("dQw4w9WgXcQ");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "   ",
            "https://vimeo.com/123456",
            "https://youtube.com.evil.example/watch?v=dQw4w9WgXcQ",
            "https://evil.example/youtu.be/dQw4w9WgXcQ",
            "https://www.youtube.com/watch?v=short",
            "https://www.youtube.com/channel/UCabcdefghijk",
            "https://www.youtube.com/playlist?list=PL123",
            "javascript:alert(1)",
            "ftp://youtu.be/dQw4w9WgXcQ",
            "https://youtu.be/",
            "https://youtu.be/dQw4w9WgXc!"})
    void 유튜브_영상이_아니면_빈_값(String url) {
        assertThat(YoutubeUrlParser.parse(url)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"dQw4w9WgXcQ", "a_b-c_d-e_f"})
    void 영상_ID_형식(String id) {
        assertThat(YoutubeUrlParser.isVideoId(id)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"dQw4w9WgXc", "dQw4w9WgXcQQ", "dQw4w9WgXc!"})
    void 영상_ID_형식이_아니다(String id) {
        assertThat(YoutubeUrlParser.isVideoId(id)).isFalse();
    }

    @org.junit.jupiter.api.Test
    void null_과_너무_긴_입력() {
        assertThat(YoutubeUrlParser.parse(null)).isEmpty();
        assertThat(YoutubeUrlParser.parse("https://youtu.be/dQw4w9WgXcQ?x=" + "a".repeat(600))).isEmpty();
    }
}
