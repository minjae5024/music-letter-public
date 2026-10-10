package kr.musicletter.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * 유튜브 정책 점검(정적 검사): 음원을 따로 내려받거나 재생하지 않고, 임베드는 youtube-nocookie 플레이어로,
 * 플레이어는 200px 이상, 곡이 보이는 화면에는 유튜브로 가는 링크를 둔다. 화면 코드는 frontend/src 에 있다.
 */
class YoutubePolicyChecklistTest {

    private static final Path FRONT = Path.of("frontend", "src");

    private static String read(String relative) throws IOException {
        return Files.readString(FRONT.resolve(relative));
    }

    private static List<Path> sources() throws IOException {
        try (Stream<Path> s = Files.walk(FRONT)) {
            return s.filter(p -> p.toString().endsWith(".tsx")).toList();
        }
    }

    @Test
    void 플레이어는_youtube_nocookie_임베드만_쓴다() throws IOException {
        for (String file : List.of("components/LetterModal.tsx", "pages/Send.tsx")) {
            String src = read(file);
            assertThat(src).as(file).contains("https://www.youtube-nocookie.com/embed/");
            assertThat(src).as(file).doesNotContain("www.youtube.com/embed/");
        }
    }

    @Test
    void 음원_파일을_직접_재생하지_않는다() throws IOException {
        for (Path p : sources()) {
            assertThat(Files.readString(p)).as(p.toString()).doesNotContain("<audio").doesNotContain("<video");
        }
    }

    @Test
    void 플레이어_영역은_200px_이상_16대9() throws IOException {
        String css = read("styles.css");
        String rule = css.lines().filter(l -> l.startsWith(".player-frame {")).findFirst().orElseThrow();
        assertThat(rule).contains("aspect-ratio: 16 / 9").contains("min-height: 200px").contains("width: 100%");
    }

    @Test
    void 곡이_보이는_화면에는_유튜브로_가는_링크가_있다() throws IOException {
        // Letter.youtubeUrl(): 영상 편지는 watch 주소, 직접 적은 노래는 유튜브 검색 주소(LetterLifecycleTest).
        // 서버가 타일의 yt 로 내려 주고(LetterViews), 화면은 모달·편지 화면의 링크에 쓴다.
        assertThat(Files.readString(Path.of("src", "main", "java", "kr", "musicletter", "web", "api", "LetterViews.java")))
                .contains("l.youtubeUrl()");
        for (String page : List.of("pages/Songs.tsx", "pages/Inbox.tsx", "pages/Letter.tsx")) {
            assertThat(read(page)).as(page).contains(".yt}");
        }
        assertThat(read("components/LetterModal.tsx")).contains("YouTube에서 보기");
    }
}
