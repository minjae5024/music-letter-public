package kr.musicletter.web.api;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kr.musicletter.app.common.Exceptions.RateLimitedException;
import kr.musicletter.app.common.Exceptions.UserFacingException;
import kr.musicletter.app.common.Times;
import kr.musicletter.app.music.YoutubeCatalog;
import kr.musicletter.app.ops.EventRecorder;
import kr.musicletter.domain.EventType;
import kr.musicletter.infra.crypto.Hashing;
import kr.musicletter.infra.redis.RateLimiter;
import kr.musicletter.infra.youtube.VideoInfo;
import kr.musicletter.web.support.ClientIp;
import kr.musicletter.web.support.SenderIdentityService;
import kr.musicletter.web.support.YoutubeAccess;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 보내기 화면의 유튜브 검색·링크 확인(JSON). 보내기 화면이 준 토큰(YoutubeAccess)과 같은 발신자 쿠키가 있어야 하고, IP당 분당 20회.
 * 쿼터를 쓰는 검색은 IP당 하루 한도도 따로 있다(YoutubeCatalog).
 */
@RestController
@RequestMapping("/api/yt")
public class YoutubeApiController {

    private final YoutubeCatalog catalog;
    private final RateLimiter rateLimiter;
    private final Hashing hashing;
    private final SenderIdentityService senders;
    private final EventRecorder events;
    private final YoutubeAccess access;
    private final Clock clock;

    public YoutubeApiController(YoutubeCatalog catalog, RateLimiter rateLimiter, Hashing hashing,
                                SenderIdentityService senders, EventRecorder events, YoutubeAccess access, Clock clock) {
        this.catalog = catalog;
        this.rateLimiter = rateLimiter;
        this.hashing = hashing;
        this.senders = senders;
        this.events = events;
        this.access = access;
        this.clock = clock;
    }

    @GetMapping("/search")
    public Map<String, Object> search(@RequestParam("q") String q, @RequestParam(value = "t", required = false) String token,
                                      HttpServletRequest request) {
        access.require(request, token);
        String ipHash = limit(request);
        String actor = senders.resolve(request).map(SenderIdentityService.Sender::tokenHash).orElse(null);
        YoutubeCatalog.SearchResult result = catalog.search(q, actor, ipHash);
        Map<String, Object> body = new LinkedHashMap<>();
        if ("unavailable".equals(result.status())) {
            body.put("status", "unavailable");
            body.put("reason", "quota");
            body.put("message", YoutubeCatalog.UNAVAILABLE_MESSAGE);
            return body;
        }
        body.put("status", "ok");
        body.put("source", result.source());
        body.put("items", result.items().stream().map(YoutubeApiController::item).toList());
        return body;
    }

    @PostMapping("/resolve")
    public Map<String, Object> resolve(@RequestBody Map<String, String> payload, HttpServletRequest request) {
        access.require(request, payload == null ? null : payload.get("token"));
        limit(request);
        String actor = senders.resolve(request).map(SenderIdentityService.Sender::tokenHash).orElse(null);
        try {
            VideoInfo v = catalog.requireSendable(catalog.resolveUrl(payload == null ? null : payload.get("url")));
            events.record(EventType.URL_RESOLVE, null, null, actor, Map.of("ok", true));
            return Map.of("status", "ok", "item", item(v));
        } catch (UserFacingException e) {
            events.record(EventType.URL_RESOLVE, null, null, actor, Map.of("ok", false, "code", e.code()));
            throw e;
        }
    }

    /** IP 분당 한도를 세고 그 IP 의 해시를 돌려준다. */
    private String limit(HttpServletRequest request) {
        String ipHash = hashing.ip(ClientIp.resolve(request));
        int perMinute = rateLimiter.limits().ipSearchPerMin();
        if (!rateLimiter.tryAcquirePerMinute("ip-search", ipHash, perMinute, clock.instant())) {
            throw new RateLimitedException(RateLimiter.Rule.IP_SEARCH_PER_MINUTE.name(),
                    RateLimiter.Rule.IP_SEARCH_PER_MINUTE.message(perMinute));
        }
        return ipHash;
    }

    static Map<String, Object> item(VideoInfo v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("videoId", v.videoId());
        m.put("title", v.title());
        m.put("channel", v.channel());
        m.put("thumbnailUrl", v.thumbnailOrDefault());
        m.put("durationSeconds", v.durationSeconds());
        m.put("duration", Times.duration(v.durationSeconds()));
        m.put("embeddable", v.embeddable());
        return m;
    }

    @SuppressWarnings("unused")
    private static List<Object> none() {
        return List.of();
    }
}
