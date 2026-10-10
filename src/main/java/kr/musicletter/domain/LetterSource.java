package kr.musicletter.domain;

/** 발신자가 곡을 고른 방법. 기본은 직접 적기(TEXT), 검색·링크는 유튜브 영상을 고르는 보조 방법이다. */
public enum LetterSource {
    TEXT,
    SEARCH,
    URL
}
