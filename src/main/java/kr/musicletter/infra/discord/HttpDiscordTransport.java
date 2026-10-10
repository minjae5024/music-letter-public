package kr.musicletter.infra.discord;

import java.util.List;
import java.util.Map;
import kr.musicletter.infra.Json;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/** 디스코드 웹훅 POST. 멘션은 막는다(allowed_mentions.parse=[]). */
public class HttpDiscordTransport implements DiscordTransport {

    private final RestClient client;
    private final String webhookUrl;

    public HttpDiscordTransport(RestClient client, String webhookUrl) {
        this.client = client;
        this.webhookUrl = webhookUrl;
    }

    @Override
    public void post(String content) {
        String body = Json.write(Map.of(
                "content", content.length() > 1900 ? content.substring(0, 1900) + "…" : content,
                "allowed_mentions", Map.of("parse", List.of())));
        client.post().uri(webhookUrl).contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toBodilessEntity();
    }
}
