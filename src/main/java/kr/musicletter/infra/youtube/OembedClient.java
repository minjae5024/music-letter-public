package kr.musicletter.infra.youtube;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import kr.musicletter.infra.Json;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

/**
 * YouTube oEmbed(키·쿼터 없음). videos.list 유닛이 바닥났을 때 대체로 쓴다.
 * 200이면 임베드 가능, 401/403이면 임베드 불가, 404·400이면 없는 영상.
 */
public class OembedClient {

    private final RestClient client;

    public OembedClient(RestClient client) {
        this.client = client;
    }

    public Optional<VideoInfo> fetch(String videoId) {
        String watchUrl = "https://www.youtube.com/watch?v=" + videoId;
        try {
            return client.get()
                    .uri(b -> b.queryParam("url", "{url}").queryParam("format", "json").build(Map.of("url", watchUrl)))
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (status == 401 || status == 403) {
                            return Optional.of(new VideoInfo(videoId, null, null, defaultThumb(videoId), null, null,
                                    Boolean.FALSE, false, false));
                        }
                        if (status == 404 || status == 400) {
                            return Optional.<VideoInfo>empty();
                        }
                        if (status >= 400) {
                            throw new YoutubeApi.UpstreamException("oembed status " + status);
                        }
                        String body = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
                        JsonNode node = Json.tree(body);
                        String thumb = node.path("thumbnail_url").asString("");
                        return Optional.of(new VideoInfo(videoId,
                                node.path("title").asString(""),
                                node.path("author_name").asString(""),
                                thumb.isEmpty() ? defaultThumb(videoId) : thumb,
                                null, null, Boolean.TRUE, false, false));
                    });
        } catch (YoutubeApi.UpstreamException e) {
            throw e;
        } catch (RestClientException e) {
            if (e.getCause() instanceof YoutubeApi.UpstreamException u) {
                throw u;
            }
            throw new YoutubeApi.UpstreamException("oembed call failed", e);
        } catch (RuntimeException e) {
            throw new YoutubeApi.UpstreamException("oembed call failed", e);
        }
    }

    private static String defaultThumb(String videoId) {
        return "https://i.ytimg.com/vi/" + videoId + "/mqdefault.jpg";
    }
}
