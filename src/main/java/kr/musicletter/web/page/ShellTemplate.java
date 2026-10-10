package kr.musicletter.web.page;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.infra.card.CardRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

/**
 * React 앱의 뼈대 HTML(Vite 가 만든 index.html)에 화면별 메타(제목·설명·OG 이미지·canonical·noindex)와
 * 오류 상태를 끼워 넣는다. 링크 미리보기 봇은 자바스크립트를 돌리지 않으므로 OG 는 서버가 채워야 한다.
 */
@Component
public class ShellTemplate {

    private static final Logger log = LoggerFactory.getLogger(ShellTemplate.class);
    private static final String HEAD_SLOT = "<!--ml:head-->";
    private static final Pattern TITLE = Pattern.compile("<title>.*?</title>", Pattern.DOTALL);
    private static final String ROOT = "<div id=\"root\"></div>";
    private static final MediaType HTML_UTF8 = new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8);
    static final String DEFAULT_DESCRIPTION = "링크를 받은 사람이 노래 한 곡과 짧은 편지를 익명으로 보내요.";
    /** 빌드된 화면 파일이 없을 때(개발 중) 쓰는 최소 뼈대. */
    static final String FALLBACK = "<!doctype html><html lang=\"ko\"><head><meta charset=\"UTF-8\">"
            + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><title>Music Letter</title>"
            + HEAD_SLOT + "</head><body>" + ROOT
            + "<p style=\"font-family:sans-serif;padding:24px\">화면 파일이 아직 없어요. frontend 폴더에서 npm run build 를 실행해 주세요.</p>"
            + "</body></html>";

    public record Page(String title, String description, String image, String canonical, boolean noindex, int status,
                       String message) {

        public static Page of(String title, boolean noindex) {
            return new Page(title, null, null, null, noindex, 200, null);
        }

        public static Page error(int status, String title, String message) {
            return new Page(title, null, null, null, true, status, message);
        }
    }

    private final ResourceLoader loader;
    private final String[] locations;
    private final MusicLetterProperties props;
    private volatile String cached;

    public ShellTemplate(ResourceLoader loader, MusicLetterProperties props,
                         @Value("${spring.web.resources.static-locations:classpath:/META-INF/resources/,classpath:/resources/,classpath:/static/,classpath:/public/}")
                         String[] locations) {
        this.loader = loader;
        this.props = props;
        this.locations = locations;
    }

    public ResponseEntity<String> render(Page page) {
        return ResponseEntity.status(page.status()).contentType(HTML_UTF8).cacheControl(CacheControl.noStore())
                .body(html(page));
    }

    String html(Page page) {
        String fullTitle = page.title() == null ? "Music Letter" : page.title() + " · Music Letter";
        String description = page.description() == null ? DEFAULT_DESCRIPTION : page.description();
        // 기본 카드는 그림 판(LAYOUT)을 주소에 붙여, 카드를 다시 그리면 카카오톡·인스타그램도 새 이미지를 받게 한다.
        String image = page.image() == null ? props.absoluteUrl("/cards/site.png?v=" + CardRenderer.LAYOUT)
                : page.image();
        String canonical = page.canonical() == null ? props.baseUrl() : page.canonical();
        StringBuilder head = new StringBuilder();
        meta(head, "name", "description", description);
        if (page.noindex()) {
            meta(head, "name", "robots", "noindex, nofollow");
        }
        meta(head, "property", "og:type", "website");
        meta(head, "property", "og:site_name", "Music Letter");
        meta(head, "property", "og:locale", "ko_KR");
        meta(head, "property", "og:title", page.title() == null ? "Music Letter" : page.title());
        meta(head, "property", "og:description", description);
        meta(head, "property", "og:image", image);
        meta(head, "property", "og:image:width", "1200");
        meta(head, "property", "og:image:height", "600");
        meta(head, "property", "og:url", canonical);
        meta(head, "name", "twitter:card", "summary_large_image");
        if (!page.noindex()) {
            head.append("<link rel=\"canonical\" href=\"").append(esc(canonical)).append("\">\n");
        }
        if (page.status() >= 400) {
            meta(head, "name", "ml-status", String.valueOf(page.status()));
            meta(head, "name", "ml-message", page.message() == null ? "" : page.message());
        }
        String out = template().replace(HEAD_SLOT, head.toString());
        out = TITLE.matcher(out).replaceFirst(Matcher.quoteReplacement("<title>" + esc(fullTitle) + "</title>"));
        if (page.status() >= 400) {
            // 스크립트가 돌기 전(또는 봇)에도 무슨 오류인지 보이도록 뼈대 안에 제목을 적어 둔다.
            String fallback = "<div id=\"root\"><main style=\"padding:32px 20px;font-family:sans-serif\"><h1>"
                    + esc(page.title() == null ? "" : page.title()) + "</h1>"
                    + (page.message() == null ? "" : "<p>" + esc(page.message()) + "</p>")
                    + "</main></div>";
            out = out.replace(ROOT, fallback);
        }
        return out;
    }

    /** 문서가 UTF-8 이므로 한글·가운뎃점은 그대로 두고 <>&"' 만 이스케이프한다. */
    private static String esc(String s) {
        return HtmlUtils.htmlEscape(s, StandardCharsets.UTF_8.name());
    }

    private static void meta(StringBuilder sb, String attr, String key, String content) {
        sb.append("<meta ").append(attr).append("=\"").append(key).append("\" content=\"").append(esc(content))
                .append("\">\n");
    }

    /** 정적 자원 위치에서 index.html 을 찾는다. 파일(file:)이면 매번 다시 읽고, jar 안이면 한 번만 읽는다. */
    private String template() {
        String c = cached;
        if (c != null) {
            return c;
        }
        for (String location : locations) {
            String base = location.endsWith("/") ? location : location + "/";
            try {
                Resource r = loader.getResource(base + "index.html");
                if (r.exists()) {
                    String html = r.getContentAsString(StandardCharsets.UTF_8);
                    if (!html.contains(HEAD_SLOT)) {
                        html = html.replace("</head>", HEAD_SLOT + "</head>");
                    }
                    if (!r.isFile()) {
                        cached = html;
                    }
                    return html;
                }
            } catch (IOException | RuntimeException e) {
                log.debug("index.html not readable at {}: {}", location, e.toString());
            }
        }
        return FALLBACK;
    }

    static HttpStatus statusOf(int code) {
        HttpStatus s = HttpStatus.resolve(code);
        return s == null ? HttpStatus.INTERNAL_SERVER_ERROR : s;
    }
}
