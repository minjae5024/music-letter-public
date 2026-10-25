package kr.musicletter.domain;

import java.time.Duration;
import java.time.Instant;

/** 봉인 날짜 규칙: 지금 + 1시간 이후, 박스 생성일 + 365일 이전. */
public final class BoxSealPolicy {

    public static final Duration MIN_AHEAD = Duration.ofHours(1);
    public static final Duration MAX_FROM_CREATION = Duration.ofDays(365);

    private BoxSealPolicy() {
    }

    public static void validate(Instant sealUntil, Instant now, Instant createdAt) {
        if (sealUntil == null) {
            throw new InvalidTransitionException("여는 날을 정해 주세요.");
        }
        if (sealUntil.isBefore(now.plus(MIN_AHEAD))) {
            throw new InvalidTransitionException("여는 날은 지금부터 1시간 뒤 이후로만 정할 수 있어요.");
        }
        if (sealUntil.isAfter(createdAt.plus(MAX_FROM_CREATION))) {
            throw new InvalidTransitionException("여는 날은 박스를 만든 날부터 1년 안으로만 정할 수 있어요.");
        }
    }
}
