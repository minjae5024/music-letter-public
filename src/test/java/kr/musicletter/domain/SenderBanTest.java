package kr.musicletter.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import kr.musicletter.app.ops.RetentionService;
import org.junit.jupiter.api.Test;

class SenderBanTest {

    private static final Instant NOW = Instant.parse("2026-10-05T03:00:00Z");

    /** 처리방침 보관표는 관리자 발신자 차단 기간을 신고 보관 기간(reportDays)으로 적는다. */
    @Test
    void 차단_기간은_처리방침에_적은_신고_보관_기간과_같다() {
        assertThat(SenderBan.DURATION).isEqualTo(RetentionService.REPORT);
    }

    @Test
    void 기한까지만_막는다() {
        SenderBan ban = SenderBan.of("a".repeat(64), "01J0000000000000000000000A", "도배", 1L, NOW);

        assertThat(ban.getExpiresAt()).isEqualTo(NOW.plus(SenderBan.DURATION));
        assertThat(ban.activeAt(NOW.plus(Duration.ofDays(364)))).isTrue();
        assertThat(ban.activeAt(ban.getExpiresAt())).isFalse();
    }
}
