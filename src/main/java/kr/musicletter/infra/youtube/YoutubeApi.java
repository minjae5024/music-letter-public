package kr.musicletter.infra.youtube;

import java.util.Collection;
import java.util.List;

/** YouTube Data API v3 중 쓰는 두 메서드. 쿼터·캐시는 이 인터페이스 바깥(YoutubeCatalog)에서 다룬다. */
public interface YoutubeApi {

    /** search.list(별도 버킷, 기본 하루 100회). 결과는 snippet 수준(길이·연령 제한 없음). */
    List<VideoInfo> search(String query, int maxResults);

    /** videos.list(1유닛, 최대 50개). 없는 ID는 결과에 빠진다. */
    List<VideoInfo> videos(Collection<String> videoIds);

    /** 쿼터 소진(403 quotaExceeded). */
    class QuotaExceededException extends RuntimeException {

        public QuotaExceededException() {
            super("youtube quota exceeded");
        }
    }

    /** 그 밖의 실패(네트워크·5xx·4xx). */
    class UpstreamException extends RuntimeException {

        public UpstreamException(String message) {
            super(message);
        }

        public UpstreamException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
