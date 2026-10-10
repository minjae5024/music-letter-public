package kr.musicletter.web.page;

import java.time.Duration;
import kr.musicletter.config.MusicLetterProperties;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * robots.txt 와 sitemap.xml. 박스·편지 페이지는 링크 미리보기를 위해 수집을 막지 않되,
 * 사이트맵에는 넣지 않는다(박스는 주인이 공유한 링크로만 퍼진다). 사이트맵은 첫 화면과 정책 페이지뿐이다.
 */
@RestController
public class CrawlerController {

    static final String[] SITEMAP_PATHS = {"/", "/p/terms", "/p/privacy", "/p/report"};

    private final MusicLetterProperties props;

    public CrawlerController(MusicLetterProperties props) {
        this.props = props;
    }

    @GetMapping(value = "/robots.txt", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> robots() {
        String body = String.join("\n",
                "User-agent: *",
                "Allow: /",
                "Allow: /b/",
                "Disallow: /me",
                "Disallow: /admin",
                "Disallow: /api/",
                "Disallow: /dev/",
                "Disallow: /signup/",
                "Disallow: /login",
                "Disallow: /n/",
                "Disallow: /report",
                "",
                "Sitemap: " + props.absoluteUrl("/sitemap.xml"),
                "");
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePublic()).body(body);
    }

    @GetMapping(value = "/sitemap.xml", produces = MediaType.APPLICATION_XML_VALUE)
    public ResponseEntity<String> sitemap() {
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
                .append("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");
        for (String path : SITEMAP_PATHS) {
            sb.append("  <url><loc>").append(xml(props.absoluteUrl(path))).append("</loc></url>\n");
        }
        sb.append("</urlset>\n");
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePublic())
                .body(sb.toString());
    }

    private static String xml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
