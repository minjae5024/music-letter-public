package kr.musicletter.app.box;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import kr.musicletter.domain.Letter;
import org.junit.jupiter.api.Test;

/** 신고로 가린 공개 편지의 주소에 보이는 문구(44조의2 2항 공시). */
class PublicBoxServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-05T03:00:00Z");

    private static Letter blocked(Instant until) {
        Letter l = Letter.receiveText("01J0000000000000000000000A", 1L, 1, "00000000-0000-0000-0000-000000000001",
                "노래", "가수", "메시지", null, "a".repeat(64), "b".repeat(64), "UA", NOW);
        l.publish(NOW);
        l.adminBlock(until);
        return l;
    }

    @Test
    void 임시조치는_기한을_알린다() {
        assertThat(PublicBoxService.takenDownMessage(blocked(NOW.plus(Duration.ofDays(30))), NOW))
                .isEqualTo("권리침해 신고로 임시조치된 편지예요. 2026년 11월 4일까지 가려 두고, 그 안에 복원하거나 삭제해요.");
    }

    @Test
    void 기한이_지나_결정을_기다리는_동안에는_지난_날짜를_보이지_않는다() {
        String message = PublicBoxService.takenDownMessage(blocked(NOW.minus(Duration.ofDays(1))), NOW);

        assertThat(message).startsWith("권리침해 신고로 임시조치된 편지예요.").doesNotContain("까지");
    }

    @Test
    void 무기한_숨김은_운영_정책으로_가렸다고만_알린다() {
        assertThat(PublicBoxService.takenDownMessage(blocked(null), NOW))
                .isEqualTo("신고를 받아 운영 정책에 따라 가려진 편지예요.");
    }
}
