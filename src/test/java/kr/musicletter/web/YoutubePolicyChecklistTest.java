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
 * 쿼터 확장 신청 전에 고친 것(문서/참고/쿼터_신청_카드_설명.md 4절)도 여기서 고정한다: 공식 YouTube 아이콘 출처 표시,
 * 재생 표지 썸네일을 바꾸지 않기, 약관·처리방침의 YouTube 고지, 검색 API 토큰, oEmbed 폴백 없음.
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

    @Test
    void 유튜브_데이터를_보이는_곳에는_공식_YouTube_아이콘을_둔다() throws IOException {
        String icon = read("components/YoutubeIcon.tsx");
        // 공식 아이콘: 빨간 #FF0000 둥근 사각형과 흰 재생 삼각형. 색을 바꾸지 않는다.
        assertThat(icon).contains("fill=\"#FF0000\"").contains("fill=\"#FFFFFF\"");
        for (String file : List.of("pages/Send.tsx", "components/LetterModal.tsx", "components/Tiles.tsx", "pages/Letter.tsx",
                "pages/Inbox.tsx", "pages/Songs.tsx")) {
            assertThat(read(file)).as(file).contains("<YoutubeIcon");
        }
        // 검색 목록의 출처 표시는 YouTube 로 가는 링크다.
        assertThat(read("pages/Send.tsx")).contains("https://www.youtube.com/results?search_query=")
                .contains("YouTube가 아니라 Music Letter의 제한이에요");
    }

    @Test
    void 재생_표지의_썸네일은_흐리게_하거나_자르지_않는다() throws IOException {
        String css = read("styles.css");
        String rule = css.lines().filter(l -> l.startsWith(".player-frame .cover img {")).findFirst().orElseThrow();
        assertThat(rule).contains("object-fit: contain").doesNotContain("opacity");
    }

    @Test
    void 약관과_처리방침과_보내기_화면에_YouTube_약관과_Google_개인정보처리방침을_건다() throws IOException {
        String icon = read("components/YoutubeIcon.tsx");
        assertThat(icon).contains("https://www.youtube.com/t/terms").contains("https://policies.google.com/privacy");
        String policy = read("pages/Policy.tsx");
        assertThat(policy).contains("{YOUTUBE_TERMS_URL}").contains("{GOOGLE_PRIVACY_URL}").contains("YouTube API 서비스")
                .contains("YouTube 플레이어 쿠키").contains("7일 안에 처리");
        assertThat(read("pages/Send.tsx")).contains("<YoutubeTerms");
        assertThat(read("components/LetterModal.tsx")).contains("<YoutubeTerms");
    }

    @Test
    void 검색과_링크_확인은_보내기_화면의_토큰을_붙이고_oEmbed_로_대신하지_않는다() throws IOException {
        String send = read("pages/Send.tsx");
        assertThat(send).contains("&t=${encodeURIComponent(page!.searchToken)}").contains("token: page!.searchToken");
        Path main = Path.of("src", "main", "java", "kr", "musicletter");
        assertThat(main.resolve("infra/youtube/OembedClient.java")).doesNotExist();
        assertThat(Files.readString(main.resolve("app/music/YoutubeCatalog.java"))).doesNotContain("oembed.fetch");
    }
}
