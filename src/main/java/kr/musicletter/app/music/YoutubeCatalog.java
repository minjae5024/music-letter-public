package kr.musicletter.app.music;

import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import kr.musicletter.app.common.Exceptions;
import kr.musicletter.app.common.Exceptions.UserFacingException;
import kr.musicletter.app.ops.EventRecorder;
import kr.musicletter.app.ops.MlMetrics;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.EventType;
import kr.musicletter.infra.Json;
import kr.musicletter.infra.crypto.Hashing;
import kr.musicletter.infra.discord.DiscordNotifier;
import kr.musicletter.infra.redis.RedisCounters;
import kr.musicletter.infra.redis.YoutubeQuota;
import kr.musicletter.infra.youtube.VideoInfo;
import kr.musicletter.infra.youtube.YoutubeApi;
import kr.musicletter.infra.youtube.YoutubeUrlParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;

/**
 * 유튜브 검색·영상 확인 + 캐시 + 쿼터 게이트.
 * <ul>
 *   <li>검색: 캐시(7일) → 당일 비활성 플래그 → IP별 한도(기본 15회) → 자체 한도(기본 95회) → search.list → videos.list로 임베드·연령·라이브 걸러냄</li>
 *   <li>영상 확인: 캐시 → videos.list(유닛 예산 안). 유닛이 없거나 API 가 실패하면 확인하지 않고 직접 적기로 안내한다</li>
 * </ul>
 * oEmbed 같은 문서에 없는 경로로 대신 확인하지 않는다(YouTube API 정책 III.D.7, 쿼터 확장 감사). videos.list 로 받은 값에는
 * 받은 시각(fetchedAt)을 붙여 캐시하므로, 캐시에서 꺼내 보낸 편지도 실제 조회 시각부터 30일 규칙을 센다.
 * 쿼터 확장이 승인되면 ML_YT_SEARCH_DAILY_LIMIT 만 올리면 된다.
 */
@Service
public class YoutubeCatalog {

    private static final Logger log = LoggerFactory.getLogger(YoutubeCatalog.class);
    private static final Duration CACHE_TTL = Duration.ofDays(7);
    private static final TypeReference<List<VideoInfo>> LIST_TYPE = new TypeReference<>() {
    };
    public static final String UNAVAILABLE_MESSAGE = "오늘은 검색을 쓸 수 없어요. 노래를 직접 적거나 링크를 붙여 넣어 주세요.";
    public static final String RESOLVE_UNAVAILABLE_MESSAGE = "오늘은 유튜브 영상을 확인할 수 없어요. 노래를 직접 적어 주세요.";

    private final YoutubeApi api;
    private final RedisCounters counters;
    private final YoutubeQuota quota;
    private final DiscordNotifier discord;
    private final MlMetrics metrics;
    private final EventRecorder events;
    private final Clock clock;
    private final MusicLetterProperties.Youtube props;

    public YoutubeCatalog(YoutubeApi api, RedisCounters counters, YoutubeQuota quota,
                          DiscordNotifier discord, MlMetrics metrics, EventRecorder events, Clock clock,
                          MusicLetterProperties props) {
        this.api = api;
        this.counters = counters;
        this.quota = quota;
        this.discord = discord;
        this.metrics = metrics;
        this.events = events;
        this.clock = clock;
        this.props = props.youtube();
    }

    public record SearchResult(String status, String source, List<VideoInfo> items) {

        public static SearchResult unavailable() {
            return new SearchResult("unavailable", "none", List.of());
        }
    }

    public boolean searchAvailable() {
        try {
            return !quota.searchDisabled(clock.instant());
        } catch (RuntimeException e) {
            return true;
        }
    }

    public static String normalizeQuery(String raw) {
        if (raw == null) {
            return "";
        }
        String s = Normalizer.normalize(raw, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
        s = s.replaceAll("\\s+", " ");
        return s.length() > 80 ? s.substring(0, 80) : s;
    }

    public SearchResult search(String rawQuery, String actorHash, String ipHash) {
        String q = normalizeQuery(rawQuery);
        if (q.codePointCount(0, q.length()) < 2) {
            throw Exceptions.badRequest("QUERY_TOO_SHORT", "두 글자 이상 입력해 주세요.");
        }
        String cacheKey = "ml:yt:q:" + Hashing.sha256Hex(q);
        Optional<List<VideoInfo>> cached = readCache(cacheKey, LIST_TYPE);
        if (cached.isPresent()) {
            metrics.search("hit");
            events.record(EventType.SEARCH, null, null, actorHash, Map.of("result", "hit"));
            return new SearchResult("ok", "cache", cached.get());
        }
        Instant now = clock.instant();
        long used;
        try {
            if (quota.searchDisabled(now)) {
                return unavailable(now, actorHash);
            }
            // IP 하나가 하루 검색 쿼터를 다 쓰지 못하게 한다. 이 IP 의 검색만 막고 다른 사람의 검색은 그대로 둔다.
            if (quota.incrementIpSearch(ipHash, now) > props.ipSearchDailyLimit()) {
                metrics.search("ip_limited");
                events.record(EventType.SEARCH, null, null, actorHash, Map.of("result", "ip_limited"));
                return SearchResult.unavailable();
            }
            used = quota.incrementSearch(now);
        } catch (RuntimeException e) {
            // Redis 가 죽어 검색 수를 셀 수 없다. 세지 않고 검색하면 쿼터가 바닥나므로 직접 적기로 안내한다(500 대신).
            log.warn("youtube search not counted (redis unavailable): {}", e.getClass().getSimpleName());
            metrics.search("quota_unknown");
            return SearchResult.unavailable();
        }
        int limit = props.searchDailyLimit();
        if (used > limit) {
            quota.disableSearch(now);
            discord.alert("yt-search-100", "유튜브 검색 자체 한도(" + limit + "회)에 도달했어요. 오늘은 URL 붙여넣기만 열려 있어요.");
            return unavailable(now, actorHash);
        }
        if (used == Math.max(1, Math.round(limit * 0.8))) {
            discord.alert("yt-search-80", "유튜브 검색 쿼터 80% 사용(" + used + "/" + limit + ").");
        }
        List<VideoInfo> snippets;
        try {
            snippets = metrics.external("youtube_search", () -> api.search(q, 10));
        } catch (YoutubeApi.QuotaExceededException e) {
            quota.disableSearch(now);
            discord.alert("yt-quota-exceeded", "유튜브 검색 쿼터가 구글 쪽에서 소진됐어요(403 quotaExceeded).");
            return unavailable(now, actorHash);
        } catch (YoutubeApi.UpstreamException e) {
            log.warn("youtube search failed: {}", e.getMessage());
            throw new UserFacingException(HttpStatus.BAD_GATEWAY, "UPSTREAM",
                    "지금은 검색이 안 돼요. 노래를 직접 적거나 링크를 붙여 넣어 주세요.");
        }
        List<VideoInfo> enriched = enrich(snippets, now);
        List<VideoInfo> acceptable = enriched.stream().filter(v -> v.rejectionCode() == null).toList();
        writeCache(cacheKey, acceptable);
        metrics.search("miss");
        events.record(EventType.SEARCH, null, null, actorHash, Map.of("result", "miss"));
        return new SearchResult("ok", "api", acceptable);
    }

    private SearchResult unavailable(Instant now, String actorHash) {
        quota.incrementBlocked(now);
        metrics.search("unavailable");
        events.record(EventType.SEARCH, null, null, actorHash, Map.of("result", "unavailable"));
        return SearchResult.unavailable();
    }

    /** 검색 결과에 길이·임베드·연령 제한을 채운다(videos.list 1유닛). 유닛이 없으면 검색 결과 그대로. */
    private List<VideoInfo> enrich(List<VideoInfo> snippets, Instant now) {
        if (snippets.isEmpty() || !tryUnits(now, 1)) {
            return snippets;
        }
        List<String> ids = snippets.stream().map(VideoInfo::videoId).toList();
        List<VideoInfo> details;
        try {
            details = metrics.external("youtube_videos", () -> api.videos(ids));
        } catch (RuntimeException e) {
            log.warn("youtube videos failed during search: {}", e.getClass().getSimpleName());
            return snippets;
        }
        Map<String, VideoInfo> byId = new LinkedHashMap<>();
        for (VideoInfo raw : details) {
            VideoInfo d = raw.withFetchedAt(now);
            byId.put(d.videoId(), d);
            writeCache("ml:yt:v:" + d.videoId(), d);
        }
        List<VideoInfo> out = new ArrayList<>();
        for (VideoInfo s : snippets) {
            VideoInfo d = byId.get(s.videoId());
            if (d != null) {
                out.add(d);
            }
        }
        return out;
    }

    public VideoInfo resolveUrl(String url) {
        String id = YoutubeUrlParser.parse(url).orElseThrow(() -> Exceptions.badRequest("INVALID_URL",
                "유튜브 링크가 아니에요. youtube.com 또는 youtu.be 링크를 붙여 주세요."));
        return resolveVideoId(id);
    }

    public VideoInfo resolveVideoId(String videoId) {
        if (!YoutubeUrlParser.isVideoId(videoId)) {
            throw Exceptions.badRequest("INVALID_URL", "영상을 다시 골라 주세요.");
        }
        // 받은 시각이 없는 캐시(이 판 이전에 넣은 값)는 쓰지 않고 다시 받는다.
        Optional<VideoInfo> cached = readCache("ml:yt:v:" + videoId, VideoInfo.class).filter(v -> v.fetchedAt() != null);
        if (cached.isPresent()) {
            return cached.get();
        }
        Instant now = clock.instant();
        if (!tryUnits(now, 1)) {
            throw new UserFacingException(HttpStatus.SERVICE_UNAVAILABLE, "YT_UNAVAILABLE", RESOLVE_UNAVAILABLE_MESSAGE);
        }
        List<VideoInfo> found;
        try {
            found = metrics.external("youtube_videos", () -> api.videos(List.of(videoId)));
        } catch (YoutubeApi.QuotaExceededException e) {
            discord.alert("yt-quota-exceeded", "유튜브 videos.list 쿼터가 구글 쪽에서 소진됐어요(403 quotaExceeded).");
            throw new UserFacingException(HttpStatus.SERVICE_UNAVAILABLE, "YT_UNAVAILABLE", RESOLVE_UNAVAILABLE_MESSAGE);
        } catch (RuntimeException e) {
            log.warn("youtube videos failed: {}", e.getClass().getSimpleName());
            throw new UserFacingException(HttpStatus.BAD_GATEWAY, "UPSTREAM",
                    "지금 유튜브 확인이 안 돼요. 잠시 뒤에 다시 시도하거나 노래를 직접 적어 주세요.");
        }
        if (found.isEmpty()) {
            // 지워졌거나 비공개인 영상, 잘못 적은 ID.
            throw Exceptions.badRequest("NOT_FOUND", "영상을 찾지 못했어요. 링크를 다시 확인해 주세요.");
        }
        VideoInfo v = found.get(0).withFetchedAt(now);
        writeCache("ml:yt:v:" + videoId, v);
        return v;
    }

    /** 보낼 수 없는 영상이면 사유와 함께 막는다. */
    public VideoInfo requireSendable(VideoInfo v) {
        String code = v.rejectionCode();
        if (code == null) {
            return v;
        }
        throw Exceptions.badRequest(code, switch (code) {
            case VideoInfo.REJECT_NOT_EMBEDDABLE -> "이 영상은 다른 곳에서 재생할 수 없게 막혀 있어요. 다른 영상을 골라 주세요.";
            case VideoInfo.REJECT_AGE_RESTRICTED -> "연령 제한 영상은 보낼 수 없어요.";
            case VideoInfo.REJECT_LIVE -> "라이브 방송은 보낼 수 없어요. 노래 영상을 골라 주세요.";
            case VideoInfo.REJECT_MADE_FOR_KIDS -> "어린이용으로 지정된 영상은 보낼 수 없어요. 다른 영상을 골라 주세요.";
            default -> "이 영상은 보낼 수 없어요.";
        });
    }

    /**
     * videos.list 유닛 예산(기본 하루 9,000). 넘으면 false. Redis 가 죽어 쓴 양을 셀 수 없으면 쓰지 않는다(false):
     * 세지 않고 부르면 구글 쪽 실제 쿼터(10,000)가 바닥나 다음 날까지 링크 확인이 모두 막힌다. 그동안은 직접 적기로 안내한다.
     */
    public boolean tryUnits(Instant now, int units) {
        try {
            long used = quota.incrementUnits(now, units);
            if (used > props.unitsDailyLimit()) {
                discord.alert("yt-units-100", "유튜브 videos.list 유닛 자체 한도(" + props.unitsDailyLimit() + ") 도달.");
                return false;
            }
            return true;
        } catch (RuntimeException e) {
            log.warn("youtube units not counted (redis unavailable): {}", e.getClass().getSimpleName());
            return false;
        }
    }

    private <T> Optional<T> readCache(String key, Class<T> type) {
        try {
            String v = counters.getString(key);
            return v == null ? Optional.empty() : Optional.of(Json.read(v, type));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private <T> Optional<T> readCache(String key, TypeReference<T> type) {
        try {
            String v = counters.getString(key);
            return v == null ? Optional.empty() : Optional.of(Json.read(v, type));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private void writeCache(String key, Object value) {
        try {
            counters.set(key, Json.write(value), CACHE_TTL);
        } catch (RuntimeException e) {
            log.debug("youtube cache write skipped: {}", e.getClass().getSimpleName());
        }
    }
}
