package kr.musicletter.infra.youtube;

import kr.musicletter.domain.VideoSnapshot;

/**
 * 유튜브 영상 정보. 검색 결과(snippet)에는 길이·연령 제한이 없고, videos.list 결과에는 모두 있다.
 * thumbnailLargeUrl 은 videos.list 가 maxres(1280×720)를 줄 때만 있다(카드용, 주소를 조립하지 않는다).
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
        boolean live) {

    public static final String REJECT_NOT_EMBEDDABLE = "NOT_EMBEDDABLE";
    public static final String REJECT_AGE_RESTRICTED = "AGE_RESTRICTED";
    public static final String REJECT_LIVE = "LIVE";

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
        return null;
    }

    public VideoSnapshot toSnapshot() {
        return new VideoSnapshot(videoId, truncate(title, 200), truncate(channel, 100), truncate(thumbnailUrl, 300),
                truncate(thumbnailLargeUrl, 300),
                durationSeconds, embeddable);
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
