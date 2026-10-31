package kr.musicletter.infra.youtube;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import kr.musicletter.infra.Json;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.HtmlUtils;
import org.springframework.web.util.UriBuilder;
import tools.jackson.databind.JsonNode;

/** 실제 YouTube Data API v3 호출. 키는 쿼리에 붙으므로 URL을 로그에 남기지 않는다. */
public class HttpYoutubeApi implements YoutubeApi {

    private final RestClient client;
    private final String apiKey;

    public HttpYoutubeApi(RestClient client, String apiKey) {
        this.client = client;
        this.apiKey = apiKey;
    }

    @Override
    public List<VideoInfo> search(String query, int maxResults) {
        String body = get(b -> b.path("/search")
                .queryParam("part", "snippet")
                .queryParam("type", "video")
                .queryParam("videoEmbeddable", "true")
                .queryParam("videoSyndicated", "true")
                .queryParam("regionCode", "KR")
                .queryParam("relevanceLanguage", "ko")
                .queryParam("safeSearch", "moderate")
                .queryParam("maxResults", String.valueOf(Math.min(maxResults, 25)))
                .queryParam("q", "{q}")
                .queryParam("key", "{key}")
                .build(Map.of("q", query, "key", apiKey)));
        JsonNode root = Json.tree(body);
        List<VideoInfo> out = new ArrayList<>();
        for (JsonNode item : root.path("items").values()) {
            String id = item.path("id").path("videoId").asString("");
            if (id.length() != 11) {
                continue;
            }
            JsonNode snippet = item.path("snippet");
            boolean live = !"none".equals(snippet.path("liveBroadcastContent").asString("none"));
            out.add(new VideoInfo(id,
                    HtmlUtils.htmlUnescape(snippet.path("title").asString("")),
                    HtmlUtils.htmlUnescape(snippet.path("channelTitle").asString("")),
                    thumbnail(snippet.path("thumbnails")),
                    null,
                    null, null, false, live, false, null));
        }
        return out;
    }

    @Override
    public List<VideoInfo> videos(Collection<String> videoIds) {
        if (videoIds.isEmpty()) {
            return List.of();
        }
        String ids = String.join(",", videoIds);
        String body = get(b -> b.path("/videos")
                .queryParam("part", "snippet,contentDetails,status")
                .queryParam("id", "{ids}")
                .queryParam("key", "{key}")
                .build(Map.of("ids", ids, "key", apiKey)));
        JsonNode root = Json.tree(body);
        List<VideoInfo> out = new ArrayList<>();
        for (JsonNode item : root.path("items").values()) {
            String id = item.path("id").asString("");
            JsonNode snippet = item.path("snippet");
            JsonNode details = item.path("contentDetails");
            JsonNode status = item.path("status");
            boolean ageRestricted = "ytAgeRestricted".equals(details.path("contentRating").path("ytRating").asString(""));
            boolean live = !"none".equals(snippet.path("liveBroadcastContent").asString("none"));
            boolean embeddable = status.path("embeddable").asBoolean(true)
                    && !"private".equals(status.path("privacyStatus").asString("public"));
            boolean madeForKids = status.path("madeForKids").asBoolean(false);
            out.add(new VideoInfo(id,
                    snippet.path("title").asString(""),
                    snippet.path("channelTitle").asString(""),
                    thumbnail(snippet.path("thumbnails")),
                    largeThumbnail(snippet.path("thumbnails")),
                    parseDuration(details.path("duration").asString("")),
                    embeddable, ageRestricted, live, madeForKids, null));
        }
        return out;
    }

    static Integer parseDuration(String iso) {
        if (iso == null || iso.isBlank()) {
            return null;
        }
        try {
            long seconds = Duration.parse(iso).toSeconds();
            return seconds > Integer.MAX_VALUE ? null : (int) seconds;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 카드용 큰 썸네일. API가 maxres 를 줄 때만 쓰고, 없으면 null(작은 medium 을 그대로 키워 쓴다). */
    static String largeThumbnail(JsonNode thumbs) {
        String url = thumbs.path("maxres").path("url").asString("");
        return url.isEmpty() ? null : url;
    }

    private static String thumbnail(JsonNode thumbs) {
        for (String size : new String[] {"medium", "high", "default"}) {
            String url = thumbs.path(size).path("url").asString("");
            if (!url.isEmpty()) {
                return url;
            }
        }
        return null;
    }

    private String get(Function<UriBuilder, URI> uri) {
        try {
            return client.get().uri(uri).exchange((request, response) -> {
                int status = response.getStatusCode().value();
                String body = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
                if (status == 403 && (body.contains("quotaExceeded") || body.contains("dailyLimitExceeded"))) {
                    throw new QuotaExceededException();
                }
                if (status >= 400) {
                    throw new UpstreamException("youtube status " + status);
                }
                return body;
            });
        } catch (QuotaExceededException | UpstreamException e) {
            throw e;
        } catch (RestClientException e) {
            Throwable cause = e.getCause();
            if (cause instanceof QuotaExceededException q) {
                throw q;
            }
            if (cause instanceof UpstreamException u) {
                throw u;
            }
            throw new UpstreamException("youtube call failed: " + e.getClass().getSimpleName(), e);
        } catch (RuntimeException e) {
            throw new UpstreamException("youtube call failed: " + e.getClass().getSimpleName(), e);
        }
    }

    @SuppressWarnings("unused")
    private static String readBody(java.io.InputStream in) throws IOException {
        return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
}
