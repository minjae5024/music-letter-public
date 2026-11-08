package kr.musicletter.infra.card;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
    void 그린_카드는_파일로_다시_쓰고_한_번만_그린다() {
        CardCache cache = new CardCache(dir, 1_000_000);
        AtomicInteger renders = new AtomicInteger();

        Path first = cache.getOrRender("letter-og", "01J0000000000000000000000A", "v1", () -> {
            renders.incrementAndGet();
            return tiny();
        });
        Path again = cache.getOrRender("letter-og", "01J0000000000000000000000A", "v1", () -> {
            renders.incrementAndGet();
            return tiny();
        });

        assertThat(renders).hasValue(1);
        assertThat(first).isEqualTo(again).isNotEmptyFile();
    }

    @Test
    void 같은_카드를_동시에_부르면_한_번만_그리고_모두_같은_파일을_받는다() throws Exception {
        CardCache cache = new CardCache(dir, 1_000_000);
        AtomicInteger renders = new AtomicInteger();
        CountDownLatch drawing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(20);
        try {
            List<Future<Path>> results = new ArrayList<>();
            results.add(pool.submit(() -> cache.getOrRender("letter-story", "01J0000000000000000000000A", "v1", () -> {
                renders.incrementAndGet();
                drawing.countDown();
                await(release);
                return tiny();
            })));
            drawing.await(5, TimeUnit.SECONDS);
            for (int i = 0; i < 19; i++) {
                results.add(pool.submit(() -> cache.getOrRender("letter-story", "01J0000000000000000000000A", "v1",
                        () -> {
                            renders.incrementAndGet();
                            return tiny();
                        })));
            }
            release.countDown();

            Set<Path> files = new HashSet<>();
            for (Future<Path> f : results) {
                files.add(f.get(5, TimeUnit.SECONDS));
            }
            assertThat(renders).hasValue(1);
            assertThat(files).singleElement().satisfies(p -> assertThat(p).isNotEmptyFile());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void 렌더_슬롯이_모두_차_있으면_기다리다_Busy_로_끝난다() throws Exception {
        CardCache cache = new CardCache(dir, 1_000_000, Duration.ofMillis(200), Duration.ofMillis(200));
        CountDownLatch busy = new CountDownLatch(CardCache.RENDER_SLOTS);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(CardCache.RENDER_SLOTS);
        try {
            for (int i = 0; i < CardCache.RENDER_SLOTS; i++) {
                String id = "01J000000000000000000000S" + i;
                pool.submit(() -> cache.getOrRender("letter-og", id, "v1", () -> {
                    busy.countDown();
                    await(release);
                    return tiny();
                }));
            }
            assertThat(busy.await(5, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> cache.getOrRender("letter-og", "01J0000000000000000000000A", "v1",
                    CardCacheTest::tiny)).isInstanceOf(CardCache.BusyException.class);
            // 실패한 카드는 다음 요청에서 다시 그린다(기다리던 자리가 남지 않는다).
            release.countDown();
            assertThat(cache.getOrRender("letter-og", "01J0000000000000000000000A", "v1", CardCacheTest::tiny))
                    .isNotEmptyFile();
        } finally {
            // 회귀: 기다리지 않고 끝내면 풀린 요청이 쓰는 카드와 @TempDir 지우기가 겹쳐 CI 에서 가끔 실패했다.
            release.countDown();
            pool.shutdown();
            pool.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    /** 회귀: 썸네일 받기까지 슬롯 안에서 하면 느린 i.ytimg.com 때문에 슬롯 4개가 묶여 다른 카드가 503 이 됐다. */
    @Test
    void 썸네일_받기가_느려도_슬롯을_잡지_않아_다른_카드는_바로_그린다() throws Exception {
        CardCache cache = new CardCache(dir, 1_000_000, Duration.ofMillis(200), Duration.ofMillis(200));
        CountDownLatch fetching = new CountDownLatch(CardCache.RENDER_SLOTS);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(CardCache.RENDER_SLOTS);
        try {
            List<Future<Path>> slow = new ArrayList<>();
            for (int i = 0; i < CardCache.RENDER_SLOTS; i++) {
                String id = "01J000000000000000000000S" + i;
                slow.add(pool.submit(() -> cache.getOrRender("letter-og", id, "v1", () -> {
                    fetching.countDown();
                    await(release);
                    return new byte[] {1};
                }, bytes -> tiny(), () -> true)));
            }
            assertThat(fetching.await(5, TimeUnit.SECONDS)).isTrue();

            assertThat(cache.getOrRender("letter-og", "01J0000000000000000000000A", "v1", () -> null, x -> tiny(),
                    () -> true)).isNotEmptyFile();
            release.countDown();
            for (Future<Path> f : slow) {
                assertThat(f.get(5, TimeUnit.SECONDS)).isNotEmptyFile();
            }
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void 받기_슬롯이_모두_차_있으면_처음_그리는_카드는_Busy_로_끝난다() throws Exception {
        CardCache cache = new CardCache(dir, 1_000_000, Duration.ofMillis(200), Duration.ofMillis(200));
        CountDownLatch fetching = new CountDownLatch(CardCache.FETCH_SLOTS);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(CardCache.FETCH_SLOTS);
        try {
            for (int i = 0; i < CardCache.FETCH_SLOTS; i++) {
                String id = "01J00000000000000000000F" + (char) ('A' + i);
                pool.submit(() -> cache.getOrRender("letter-og", id, "v1", () -> {
                    fetching.countDown();
                    await(release);
                    return new byte[] {1};
                }, bytes -> tiny(), () -> true));
            }
            assertThat(fetching.await(5, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> cache.getOrRender("letter-og", "01J0000000000000000000000A", "v1",
                    () -> new byte[] {1}, bytes -> tiny(), () -> true)).isInstanceOf(CardCache.BusyException.class);
        } finally {
            // 풀린 요청들이 임시 폴더에 다 쓰고 끝날 때까지 기다린다(그래야 @TempDir 를 지울 수 있다).
            release.countDown();
            pool.shutdown();
            pool.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    /** 회귀: evict 는 커밋 뒤에 돌아, 그리던 요청이 그 뒤에 쓴 카드(지운 편지의 메시지가 그려진)가 30일 남았다. */
    @Test
    void 그리는_사이_지워졌으면_쓴_카드를_지우고_Gone_으로_끝난다() {
        CardCache cache = new CardCache(dir, 1_000_000);

        assertThatThrownBy(() -> cache.getOrRender("letter-og", "01J0000000000000000000000A", "v1", () -> null,
                x -> tiny(), () -> false)).isInstanceOf(CardCache.GoneException.class);

        try (Stream<Path> files = Files.walk(dir)) {
            assertThat(files.filter(Files::isRegularFile).toList()).isEmpty();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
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
