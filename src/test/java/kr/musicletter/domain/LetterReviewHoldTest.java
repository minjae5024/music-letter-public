package kr.musicletter.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** 공개 신고로 공개가 자동 취소된 편지('검토 중')의 상태 규칙. */
class LetterReviewHoldTest {

    private static final Instant NOW = Instant.parse("2026-10-05T03:00:00Z");

    private static Letter published() {
        Letter l = Letter.receiveText("01J0000000000000000000000A", 1L, 1, "00000000-0000-0000-0000-000000000001",
                "노래", null, "메시지", null, "a".repeat(64), "b".repeat(64), "UA", NOW);
        l.publish(NOW);
        return l;
    }

    @Test
    void 공개를_멈추면_받은_상태가_되고_검토가_끝날_때까지_다시_공개할_수_없다() {
        Letter l = published();

        l.holdForReview(NOW);

        assertThat(l.getStatus()).isEqualTo(LetterStatus.RECEIVED);
        assertThat(l.getPublishedAt()).isNull();
        assertThat(l.isUnderReview()).isTrue();
        assertThatThrownBy(() -> l.publish(NOW)).isInstanceOf(InvalidTransitionException.class);
        // 숨겼다 꺼내도 표시는 남는다.
        l.hide(NOW);
        l.unhide();
        assertThatThrownBy(() -> l.publish(NOW)).isInstanceOf(InvalidTransitionException.class);

        l.releaseReviewHold();
        l.publish(NOW);
        assertThat(l.getStatus()).isEqualTo(LetterStatus.PUBLISHED);
    }

    @Test
    void 공개되지_않은_편지는_멈출_것이_없다() {
        Letter l = published();
        l.unpublish();

        assertThatThrownBy(() -> l.holdForReview(NOW)).isInstanceOf(InvalidTransitionException.class);
        assertThat(l.isUnderReview()).isFalse();
    }

    @Test
    void 관리자_조치나_삭제는_검토_중_표시를_끝낸다() {
        Letter blocked = published();
        blocked.holdForReview(NOW);
        blocked.adminBlock(null);
        assertThat(blocked.isUnderReview()).isFalse();
        blocked.adminRestore();
        blocked.publish(NOW);
        assertThat(blocked.getStatus()).isEqualTo(LetterStatus.PUBLISHED);

        Letter deleted = published();
        deleted.holdForReview(NOW);
        deleted.delete(NOW);
        assertThat(deleted.isUnderReview()).isFalse();
    }
}
