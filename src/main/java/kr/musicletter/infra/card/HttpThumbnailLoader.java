package kr.musicletter.infra.card;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 유튜브 썸네일을 받는다. 주소는 YouTube Data API가 준 것만 쓰고(maxres 가 있으면 그것, 없으면 medium),
 * 영상 ID로 주소를 조립하거나 위아래 띠를 잘라 내지 않는다. 이미지는 카드 렌더링에만 쓰고 따로 저장하지 않는다.
 */
public class HttpThumbnailLoader implements ThumbnailLoader {

    private static final Logger log = LoggerFactory.getLogger(HttpThumbnailLoader.class);

    /** 유튜브 썸네일(maxres 1280x720 JPEG)은 수백 KB 다. 이보다 크면 썸네일이 아니라고 보고 버린다. */
    static final int MAX_BYTES = 2 * 1024 * 1024;

    /**
     * 리다이렉트는 따라가지 않는다. 따라가면 처음 주소만 유튜브 이미지 서버인지 보고 다른 호스트(내부 주소 포함)로 요청이
     * 갈 수 있다. 썸네일은 API 가 준 주소에서 바로 200 으로 오므로, 리다이렉트가 오면 썸네일 없이 카드를 그린다.
     */
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    @Override
    public byte[] fetch(String url) {
        if (!isYoutubeImage(url)) {
            return null;
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(3)).GET().build();
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                if (response.statusCode() != 200
                        || response.headers().firstValueAsLong("Content-Length").orElse(0) > MAX_BYTES) {
                    return null;
                }
                return readLimited(body, MAX_BYTES);
            }
        } catch (IOException | IllegalArgumentException e) {
            log.debug("thumbnail fetch failed: {}", e.getClass().getSimpleName());
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    /** limit 바이트까지만 읽는다. 더 있으면(길이 헤더 없이 큰 응답) null. 메모리에 limit + 1 바이트 넘게 올리지 않는다. */
    static byte[] readLimited(InputStream in, int limit) throws IOException {
        byte[] bytes = in.readNBytes(limit + 1);
        return bytes.length > limit ? null : bytes;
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
