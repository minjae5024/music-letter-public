package kr.musicletter.infra.youtube;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 키 없이 로컬에서 돌리기 위한 가짜 YouTube API.
 * 영상 ID는 공개된 예시 영상을 쓰고(썸네일·임베드가 실제로 열린다), 제목은 샘플 문구다.
 * 임베드 불가·연령 제한·라이브·어린이용 예시를 하나씩 넣어 거르는 로직을 확인할 수 있게 했다.
 */
public class FakeYoutubeApi implements YoutubeApi {

    private final Map<String, VideoInfo> catalog = new LinkedHashMap<>();

    public FakeYoutubeApi() {
        add("dQw4w9WgXcQ", "샘플 곡 - 밤 산책", "샘플 아티스트 A", 213, true, false, false);
        add("9bZkp7q19f0", "샘플 곡 - 여름 드라이브", "샘플 아티스트 B", 252, true, false, false);
        add("kJQP7kiw5Fk", "샘플 곡 - 비 오는 날", "샘플 아티스트 C", 282, true, false, false);
        add("RgKAFK5djSk", "샘플 곡 - 졸업식 다음 날", "샘플 아티스트 D", 237, true, false, false);
        add("OPf0YbXqDm0", "샘플 곡 - 월요일 출근길", "샘플 아티스트 E", 270, true, false, false);
        add("fJ9rUzIMcZQ", "샘플 곡 - 오래된 편지", "샘플 아티스트 F", 367, true, false, false);
        add("JGwWNGJdvx8", "샘플 곡 - 새벽 세 시", "샘플 아티스트 G", 263, true, false, false);
        add("YQHsXMglC9A", "샘플 곡 - 다시 만난 날", "샘플 아티스트 H", 367, true, false, false);
        add("hTWKbfoikeg", "샘플 곡 - 임베드 불가 예시", "샘플 아티스트 I", 301, false, false, false);
        add("jNQXAC9IVRw", "샘플 곡 - 연령 제한 예시", "샘플 아티스트 J", 19, true, true, false);
        add("LiveSample1", "샘플 라이브 - 라이브 예시", "샘플 아티스트 K", 0, true, false, true);
        add("KidsSample1", "샘플 곡 - 어린이용 예시", "샘플 아티스트 L", 125, true, false, false, true);
    }

    private void add(String id, String title, String channel, int seconds, boolean embeddable, boolean age,
                     boolean live) {
        add(id, title, channel, seconds, embeddable, age, live, false);
    }

    private void add(String id, String title, String channel, int seconds, boolean embeddable, boolean age,
                     boolean live, boolean kids) {
        catalog.put(id, new VideoInfo(id, title, channel, "https://i.ytimg.com/vi/" + id + "/mqdefault.jpg",
                "https://i.ytimg.com/vi/" + id + "/maxresdefault.jpg", seconds, embeddable, age, live, kids, null));
    }

    @Override
    public List<VideoInfo> search(String query, int maxResults) {
        String q = query.toLowerCase(Locale.ROOT);
        List<VideoInfo> matched = new ArrayList<>();
        for (VideoInfo v : catalog.values()) {
            if (v.title().toLowerCase(Locale.ROOT).contains(q) || v.channel().toLowerCase(Locale.ROOT).contains(q)) {
                matched.add(snippetOnly(v));
            }
        }
        if (matched.isEmpty()) {
            catalog.values().forEach(v -> matched.add(snippetOnly(v)));
        }
        return matched.subList(0, Math.min(maxResults, matched.size()));
    }

    @Override
    public List<VideoInfo> videos(Collection<String> videoIds) {
        List<VideoInfo> out = new ArrayList<>();
        for (String id : videoIds) {
            VideoInfo v = catalog.get(id);
            if (v != null) {
                out.add(v);
            }
        }
        return out;
    }

    private static VideoInfo snippetOnly(VideoInfo v) {
        return new VideoInfo(v.videoId(), v.title(), v.channel(), v.thumbnailUrl(), null, null, null, false, v.live(),
                false, null);
    }
}
