package kr.musicletter.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class MusicBoxTest {

    private static final Instant NOW = Instant.parse("2026-10-05T03:00:00Z");

    @Test
    void 공개_곡_수의_변화는_공개로_들어가고_나올_때만() {
        assertThat(MusicBox.publishedDelta(LetterStatus.RECEIVED, LetterStatus.PUBLISHED)).isEqualTo(1);
        assertThat(MusicBox.publishedDelta(LetterStatus.PUBLISHED, LetterStatus.HIDDEN)).isEqualTo(-1);
        assertThat(MusicBox.publishedDelta(LetterStatus.PUBLISHED, LetterStatus.ADMIN_BLOCKED)).isEqualTo(-1);
        assertThat(MusicBox.publishedDelta(LetterStatus.PUBLISHED, LetterStatus.DELETED)).isEqualTo(-1);
        assertThat(MusicBox.publishedDelta(LetterStatus.RECEIVED, LetterStatus.HIDDEN)).isZero();
        assertThat(MusicBox.publishedDelta(LetterStatus.ADMIN_BLOCKED, LetterStatus.RECEIVED)).isZero();
    }

    @Test
    void 받기_멈춤과_관리자_정지는_따로_켜고_끈다() {
        MusicBox box = MusicBox.create(1L, "abcdEFGH", "박스", null, NOW.plus(Duration.ofDays(3)), NOW);
        assertThat(box.isPublic()).isTrue();

        // 봉인 중에도 받기를 멈출 수 있다.
        box.pause(NOW);
        assertThat(box.isPaused()).isTrue();
        assertThat(box.isSealed(NOW)).isTrue();
        assertThat(box.isPublic()).isTrue();

        box.suspend(NOW);
        assertThat(box.isSuspended()).isTrue();
        assertThat(box.isPublic()).isFalse();
        assertThat(box.isActive()).isTrue();

        box.resume(NOW);
        box.unsuspend(NOW);
        assertThat(box.isPaused()).isFalse();
        assertThat(box.isPublic()).isTrue();
    }

    @Test
    void 알림_묶음_자리는_봉인이_열리면_비운다() {
        MusicBox box = MusicBox.create(1L, "abcdEFGH", "박스", null, null, NOW);
        box.recordNotify(NOW.plus(Duration.ofMinutes(20)), 7L);
        assertThat(box.getNotifyBatchId()).isEqualTo(7L);

        box.clearNotifyBatch();

        assertThat(box.getNotifyLastAt()).isNull();
        assertThat(box.getNotifyBatchId()).isNull();
    }
}
