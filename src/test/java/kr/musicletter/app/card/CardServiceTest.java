package kr.musicletter.app.card;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import kr.musicletter.app.common.Times;
import org.junit.jupiter.api.Test;

class CardServiceTest {

    @Test
    void 여는_날이_12월_25일_0시인_박스만_크리스마스_카드다() {
        assertThat(CardService.christmasOpening(kst("2026-12-25T00:00"))).isTrue();
        // 해마다 같다.
        assertThat(CardService.christmasOpening(kst("2027-12-25T00:00"))).isTrue();

        assertThat(CardService.christmasOpening(kst("2026-12-24T23:59"))).isFalse();
        assertThat(CardService.christmasOpening(kst("2026-12-25T00:01"))).isFalse();
        assertThat(CardService.christmasOpening(kst("2026-12-25T00:00").plusSeconds(1))).isFalse();
        assertThat(CardService.christmasOpening(kst("2027-01-01T00:00"))).isFalse();
        // 기준은 한국 시간이다: UTC 12월 25일 0시는 한국 시간 9시.
        assertThat(CardService.christmasOpening(kst("2026-12-25T09:00"))).isFalse();
        assertThat(CardService.christmasOpening(null)).isFalse();
    }

    private static Instant kst(String localDateTime) {
        return LocalDateTime.parse(localDateTime).atZone(Times.KST).toInstant();
    }
}
