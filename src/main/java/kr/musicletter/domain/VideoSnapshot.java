package kr.musicletter.domain;

import java.time.Instant;

/** 편지에 남기는 유튜브 영상 정보(30일 규칙 안에서 갱신). fetchedAt 은 YouTube API 에서 받은 시각(모르면 null). */
public record VideoSnapshot(
        String videoId,
        String title,
        String channel,
        String thumbnailUrl,
        String thumbnailLargeUrl,
        Integer durationSeconds,
        Boolean embeddable,
        Instant fetchedAt) {
}
