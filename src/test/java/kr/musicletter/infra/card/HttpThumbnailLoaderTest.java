package kr.musicletter.infra.card;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import org.junit.jupiter.api.Test;

/** 썸네일 받기: 유튜브 이미지 서버만, 크기 상한. */
class HttpThumbnailLoaderTest {

    @Test
    void 유튜브_이미지_서버의_https_주소만_받는다() {
        assertThat(HttpThumbnailLoader.isYoutubeImage("https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg")).isTrue();
        assertThat(HttpThumbnailLoader.isYoutubeImage("https://i9.ytimg.com/vi/x/maxresdefault.jpg")).isTrue();
        assertThat(HttpThumbnailLoader.isYoutubeImage("http://i.ytimg.com/vi/x/mqdefault.jpg")).isFalse();
        assertThat(HttpThumbnailLoader.isYoutubeImage("https://ytimg.com.evil.example/x.jpg")).isFalse();
        assertThat(HttpThumbnailLoader.isYoutubeImage("https://evil.example/?h=i.ytimg.com")).isFalse();
        assertThat(HttpThumbnailLoader.isYoutubeImage("https://127.0.0.1/x.jpg")).isFalse();
        assertThat(HttpThumbnailLoader.isYoutubeImage(null)).isFalse();
    }

    /** 회귀: 길이 헤더 없이 큰 응답이 오면 전부 힙에 올렸다. */
    @Test
    void 상한까지만_받고_넘으면_버린다() throws IOException {
        assertThat(HttpThumbnailLoader.readLimited(new ByteArrayInputStream(new byte[10]), 10)).hasSize(10);
        assertThat(HttpThumbnailLoader.readLimited(new ByteArrayInputStream(new byte[11]), 10)).isNull();
        assertThat(HttpThumbnailLoader.readLimited(new ByteArrayInputStream(new byte[0]), 10)).isEmpty();
    }
}
