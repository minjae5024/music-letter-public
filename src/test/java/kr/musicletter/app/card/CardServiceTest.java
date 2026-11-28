package kr.musicletter.app.card;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import kr.musicletter.app.common.Times;
import org.junit.jupiter.api.Test;

class CardServiceTest {

    @Test
    void 여는_날이_12월_24일이나_25일인_박스가_크리스마스_카드다() {
        assertThat(CardService.christmasOpening(kst("2026-12-24T00:00"))).isTrue();
        assertThat(CardService.christmasOpening(kst("2026-12-24T20:00"))).isTrue();
        assertThat(CardService.christmasOpening(kst("2026-12-25T00:00"))).isTrue();
        assertThat(CardService.christmasOpening(kst("2026-12-25T23:59"))).isTrue();
        // 해마다 같다.
        assertThat(CardService.christmasOpening(kst("2027-12-24T19:30"))).isTrue();

        assertThat(CardService.christmasOpening(kst("2026-12-23T23:59"))).isFalse();
        assertThat(CardService.christmasOpening(kst("2026-12-26T00:00"))).isFalse();
        assertThat(CardService.christmasOpening(kst("2027-01-01T00:00"))).isFalse();
        // 기준은 한국 시간이다: UTC 12월 25일 15시는 한국 시간 26일 0시, UTC 23일 15시는 한국 시간 24일 0시.
        assertThat(CardService.christmasOpening(Instant.parse("2026-12-25T15:00:00Z"))).isFalse();
        assertThat(CardService.christmasOpening(Instant.parse("2026-12-23T15:00:00Z"))).isTrue();
        assertThat(CardService.christmasOpening(null)).isFalse();
    }

    @Test
    void 카드에_적는_여는_시각은_말로_하는_한국_시각이다() {
        assertThat(Times.spokenTime(kst("2026-12-25T00:00"))).isEqualTo("0시");
        assertThat(Times.spokenTime(kst("2026-12-25T02:00"))).isEqualTo("새벽 2시");
        assertThat(Times.spokenTime(kst("2026-12-25T09:00"))).isEqualTo("오전 9시");
        assertThat(Times.spokenTime(kst("2026-12-25T12:00"))).isEqualTo("낮 12시");
        assertThat(Times.spokenTime(kst("2026-12-25T15:00"))).isEqualTo("오후 3시");
        assertThat(Times.spokenTime(kst("2026-12-24T20:00"))).isEqualTo("저녁 8시");
        assertThat(Times.spokenTime(kst("2026-12-24T23:30"))).isEqualTo("밤 11시 30분");
        assertThat(Times.spokenTime(null)).isEmpty();
    }

    private static Instant kst(String localDateTime) {
        return LocalDateTime.parse(localDateTime).atZone(Times.KST).toInstant();
    }
}
