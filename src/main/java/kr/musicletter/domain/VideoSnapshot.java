package kr.musicletter.domain;

/** 편지에 남기는 유튜브 영상 정보(30일 규칙 안에서 갱신). */
public record VideoSnapshot(
        String videoId,
        String title,
        String channel,
        String thumbnailUrl,
        String thumbnailLargeUrl,
        Integer durationSeconds,
        Boolean embeddable) {
}
