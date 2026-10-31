package kr.musicletter.infra.youtube;

import java.time.Instant;
import kr.musicletter.domain.VideoSnapshot;

/**
 * 유튜브 영상 정보. 검색 결과(snippet)에는 길이·연령 제한이 없고, videos.list 결과에는 모두 있다.
 * thumbnailLargeUrl 은 videos.list 가 maxres(1280×720)를 줄 때만 있다(카드용, 주소를 조립하지 않는다).
 * madeForKids 는 videos.list 의 status.madeForKids(검색 결과에는 없어 false). fetchedAt 은 이 값을 YouTube API 에서 받은 시각이다.
 * 캐시에서 꺼낸 값도 처음 받은 시각을 그대로 가져 편지 스냅샷의 30일 규칙이 실제 조회 시각에서 센다(YoutubeCatalog 가 채운다).
 */
public record VideoInfo(
        String videoId,
        String title,
        String channel,
        String thumbnailUrl,
        String thumbnailLargeUrl,
        Integer durationSeconds,
        Boolean embeddable,
        boolean ageRestricted,
        boolean live,
        boolean madeForKids,
        Instant fetchedAt) {

    public static final String REJECT_NOT_EMBEDDABLE = "NOT_EMBEDDABLE";
    public static final String REJECT_AGE_RESTRICTED = "AGE_RESTRICTED";
    public static final String REJECT_LIVE = "LIVE";
    public static final String REJECT_MADE_FOR_KIDS = "MADE_FOR_KIDS";

    /** 보내기 단계에서 거를 영상이면 사유 코드, 괜찮으면 null. */
    public String rejectionCode() {
        if (Boolean.FALSE.equals(embeddable)) {
            return REJECT_NOT_EMBEDDABLE;
        }
        if (ageRestricted) {
            return REJECT_AGE_RESTRICTED;
        }
        if (live) {
            return REJECT_LIVE;
        }
        // 어린이용(MFK) 영상은 임베드 재생에 추가 의무(광고·분석 끄기)가 붙는다. 이 서비스는 보내기에서 받지 않는다.
        if (madeForKids) {
            return REJECT_MADE_FOR_KIDS;
        }
        return null;
    }

    /** API 에서 받은 시각을 붙인다(캐시에 넣기 전에). */
    public VideoInfo withFetchedAt(Instant at) {
        return new VideoInfo(videoId, title, channel, thumbnailUrl, thumbnailLargeUrl, durationSeconds, embeddable,
                ageRestricted, live, madeForKids, at);
    }

    public VideoSnapshot toSnapshot() {
        return new VideoSnapshot(videoId, truncate(title, 200), truncate(channel, 100), truncate(thumbnailUrl, 300),
                truncate(thumbnailLargeUrl, 300),
                durationSeconds, embeddable, fetchedAt);
    }

    public String thumbnailOrDefault() {
        return thumbnailUrl != null ? thumbnailUrl : "https://i.ytimg.com/vi/" + videoId + "/mqdefault.jpg";
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
