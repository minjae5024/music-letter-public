package kr.musicletter.infra.card;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import javax.imageio.ImageIO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 유튜브 썸네일을 받는다. 주소는 YouTube Data API가 준 것만 쓰고(maxres 가 있으면 그것, 없으면 medium),
 * 영상 ID로 주소를 조립하거나 위아래 띠를 잘라 내지 않는다. 이미지는 카드 렌더링에만 쓰고 따로 저장하지 않는다.
 */
public class HttpThumbnailLoader implements ThumbnailLoader {

    private static final Logger log = LoggerFactory.getLogger(HttpThumbnailLoader.class);

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    @Override
    public BufferedImage load(String url) {
        if (!isYoutubeImage(url)) {
            return null;
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(3)).GET().build();
            HttpResponse<byte[]> response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() != 200) {
                return null;
            }
            return ImageIO.read(new ByteArrayInputStream(response.body()));
        } catch (IOException | IllegalArgumentException e) {
            log.debug("thumbnail fetch failed: {}", e.getClass().getSimpleName());
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    /** 저장된 주소가 유튜브 이미지 서버인지(다른 곳으로 요청을 보내지 않게). */
    static boolean isYoutubeImage(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(url);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            return "https".equals(uri.getScheme()) && (host.equals("i.ytimg.com") || host.endsWith(".ytimg.com"));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
