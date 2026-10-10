package kr.musicletter.infra.card;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CardCacheTest {

    @TempDir
    Path dir;

    private static BufferedImage tiny() {
        return new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
    }

    @Test
    void 그린_카드는_find_로_다시_쓰고_한_번만_그린다() {
        CardCache cache = new CardCache(dir, 1_000_000);
        AtomicInteger renders = new AtomicInteger();

        assertThat(cache.find("letter-og", "01J0000000000000000000000A", "v1")).isNull();
        byte[] first = cache.getOrRender("letter-og", "01J0000000000000000000000A", "v1", () -> {
            renders.incrementAndGet();
            return tiny();
        });
        byte[] again = cache.getOrRender("letter-og", "01J0000000000000000000000A", "v1", () -> {
            renders.incrementAndGet();
            return tiny();
        });

        assertThat(renders).hasValue(1);
        assertThat(cache.find("letter-og", "01J0000000000000000000000A", "v1")).isEqualTo(first).isEqualTo(again);
    }

    @Test
    void 지운_편지의_카드는_모든_버전을_바로_지우고_다른_편지는_남긴다() throws Exception {
        CardCache cache = new CardCache(dir, 1_000_000);
        cache.getOrRender("letter-og", "01J0000000000000000000000A", "v1", CardCacheTest::tiny);
        cache.getOrRender("letter-story", "01J0000000000000000000000A", "v1", CardCacheTest::tiny);
        cache.getOrRender("letter-og", "01J0000000000000000000000B", "v1", CardCacheTest::tiny);
        // 옛 레이아웃 판 파일이 남아 있어도 같이 지운다.
        Files.write(dir.resolve("letter-og").resolve("01J0000000000000000000000A-v0-r1.png"), new byte[] {1});

        assertThat(cache.evict("letter-og", "01J0000000000000000000000A")).isEqualTo(2);
        assertThat(cache.evict("letter-story", "01J0000000000000000000000A")).isEqualTo(1);
        assertThat(cache.evict("box-og", "abcdEFGH")).isZero();

        try (Stream<Path> files = Files.walk(dir)) {
            assertThat(files.filter(Files::isRegularFile).map(p -> p.getFileName().toString()).toList())
                    .singleElement().satisfies(name -> assertThat(name).startsWith("01J0000000000000000000000B-"));
        }
    }

    @Test
    void 여러_편지의_카드를_한_번에_지운다() throws Exception {
        CardCache cache = new CardCache(dir, 1_000_000);
        cache.getOrRender("letter-og", "01J0000000000000000000000A", "v1", CardCacheTest::tiny);
        cache.getOrRender("letter-og", "01J0000000000000000000000B", "v2", CardCacheTest::tiny);
        cache.getOrRender("letter-og", "01J0000000000000000000000C", "v1", CardCacheTest::tiny);

        assertThat(cache.evict("letter-og", List.of("01J0000000000000000000000A", "01J0000000000000000000000B",
                "01J0000000000000000000000Z"))).isEqualTo(2);
        assertThat(cache.evict("letter-og", List.of())).isZero();

        try (Stream<Path> files = Files.walk(dir)) {
            assertThat(files.filter(Files::isRegularFile).map(p -> p.getFileName().toString()).toList())
                    .singleElement().satisfies(name -> assertThat(name).startsWith("01J0000000000000000000000C-"));
        }
    }
}
