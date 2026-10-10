package kr.musicletter.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.format.DateTimeFormatter;
import kr.musicletter.app.common.Exceptions.UserFacingException;
import kr.musicletter.app.music.YoutubeCatalog;
import kr.musicletter.app.music.YoutubeCatalog.SearchResult;
import kr.musicletter.infra.redis.YoutubeQuota;
import kr.musicletter.infra.youtube.VideoInfo;
import kr.musicletter.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class YoutubeCatalogIntegrationTest extends IntegrationTest {

    @Autowired
    YoutubeCatalog catalog;

    private String pacificDay() {
        return YoutubeQuota.pacificDate(clock.instant()).format(DateTimeFormatter.BASIC_ISO_DATE);
    }

    @Test
    void 검색_결과는_7일_캐시하고_같은_검색은_쿼터를_쓰지_않는다() {
        SearchResult first = catalog.search("  밤   산책 ", "actor");
        SearchResult second = catalog.search("밤 산책", "actor");

        assertThat(first.source()).isEqualTo("api");
        assertThat(first.items()).extracting(VideoInfo::videoId).containsExactly("dQw4w9WgXcQ");
        assertThat(first.items().get(0).durationSeconds()).isEqualTo(213);
        assertThat(second.source()).isEqualTo("cache");
        assertThat(redis.opsForValue().get("ml:yt:quota:search:" + pacificDay())).isEqualTo("1");
        Long ttl = redis.getExpire("ml:yt:q:" + kr.musicletter.infra.crypto.Hashing.sha256Hex("밤 산책"));
        assertThat(ttl).isBetween(6L * 24 * 3600, 7L * 24 * 3600);
    }

    @Test
    void 보낼_수_없는_영상은_검색_결과에서_뺀다() {
        SearchResult result = catalog.search("예시", null);

        assertThat(result.items()).isEmpty();
    }

    @Test
    void 하루_검색_한도를_넘으면_검색을_끄고_링크_붙여넣기만_연다() {
        catalog.search("밤 산책", null);
        redis.opsForValue().set("ml:yt:quota:search:" + pacificDay(), "95");

        SearchResult over = catalog.search("여름 드라이브", null);

        assertThat(over.status()).isEqualTo("unavailable");
        assertThat(catalog.searchAvailable()).isFalse();
        assertThat(catalog.search("비 오는 날", null).status()).isEqualTo("unavailable");
        // 캐시된 검색과 링크 확인은 계속 된다.
        assertThat(catalog.search("밤 산책", null).source()).isEqualTo("cache");
        assertThat(catalog.resolveUrl("https://youtu.be/kJQP7kiw5Fk").title()).isEqualTo("샘플 곡 - 비 오는 날");
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'SEARCH' AND meta->>'$.result' = 'unavailable'"))
                .isEqualTo(2);
    }

    @Test
    void 짧은_검색어와_유튜브가_아닌_링크는_거절한다() {
        assertThatThrownBy(() -> catalog.search(" a ", null)).isInstanceOf(UserFacingException.class)
                .hasMessageContaining("두 글자");
        assertThatThrownBy(() -> catalog.resolveUrl("https://vimeo.com/123")).isInstanceOf(UserFacingException.class)
                .hasMessageContaining("유튜브 링크가 아니에요");
        assertThatThrownBy(() -> catalog.requireSendable(catalog.resolveUrl("https://www.youtube.com/watch?v=hTWKbfoikeg")))
                .isInstanceOf(UserFacingException.class);
    }
}
