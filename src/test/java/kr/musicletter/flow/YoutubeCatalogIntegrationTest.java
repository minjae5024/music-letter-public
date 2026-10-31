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
    @Test
    void 어린이용_영상은_검색에서_빼고_링크로도_보낼_수_없다() {
        assertThat(catalog.search("어린이용", null).items()).extracting(VideoInfo::videoId).doesNotContain("KidsSample1");
        VideoInfo kids = catalog.resolveUrl("https://youtu.be/KidsSample1");
        assertThat(kids.madeForKids()).isTrue();
        assertThatThrownBy(() -> catalog.requireSendable(kids)).isInstanceOf(UserFacingException.class)
                .hasMessageContaining("어린이용");
    }

    /** oEmbed 같은 문서에 없는 경로로 대신 확인하지 않는다. 유닛이 없으면 직접 적기로 안내한다. */
    @Test
    void 링크_확인은_videos_list_로만_하고_유닛이_없으면_막는다() {
        assertThatThrownBy(() -> catalog.resolveUrl("https://youtu.be/NotInFake01")).isInstanceOf(UserFacingException.class)
                .hasMessageContaining("영상을 찾지 못했어요");

        redis.opsForValue().set("ml:yt:quota:units:" + pacificDay(), "9000");
        assertThatThrownBy(() -> catalog.resolveUrl("https://youtu.be/9bZkp7q19f0")).isInstanceOf(UserFacingException.class)
                .hasMessage(YoutubeCatalog.RESOLVE_UNAVAILABLE_MESSAGE)
                .satisfies(e -> assertThat(((UserFacingException) e).code()).isEqualTo("YT_UNAVAILABLE"));
    }

    /** 캐시에서 꺼낸 영상 정보도 처음 API 에서 받은 시각을 그대로 가진다(편지 30일 규칙이 그 시각부터 센다). */
    @Test
    void 영상_정보는_API_에서_받은_시각을_캐시해도_그대로_가진다() {
        java.time.Instant fetched = clock.instant();
        assertThat(catalog.resolveUrl("https://youtu.be/kJQP7kiw5Fk").fetchedAt()).isEqualTo(fetched);

        clock.advance(java.time.Duration.ofDays(3));
        VideoInfo cached = catalog.resolveUrl("https://youtu.be/kJQP7kiw5Fk");
        assertThat(cached.fetchedAt()).isEqualTo(fetched);
        assertThat(cached.toSnapshot().fetchedAt()).isEqualTo(fetched);
        // 검색으로 채운 영상도 받은 시각을 갖는다.
        assertThat(catalog.search("밤 산책", null).items().get(0).fetchedAt()).isEqualTo(clock.instant());
    }
}
