package kr.musicletter.infra.redis;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import kr.musicletter.config.MusicLetterProperties.RateLimit;
import kr.musicletter.infra.redis.RateLimiter.Rule;
import kr.musicletter.infra.redis.RateLimiterEmergencyStopTest.MemoryCounters;
import org.junit.jupiter.api.Test;

/**
 * 저장 직전의 자리 잡기(reserveSend). 검사(inspectSend)는 읽기만 해서 같은 순간의 요청이 모두 통과할 수 있으므로,
 * 한도는 여기서 원자적으로 확인하고 센다. 실제 Redis 의 Lua 는 SendLetterIntegrationTest 가 동시 요청으로 본다.
 */
class RateLimiterReserveTest {

    private static final Instant NOW = Instant.parse("2026-11-02T03:00:00Z");

    private final MemoryCounters counters = new MemoryCounters();
    private final RateLimiter limiter = new RateLimiter(counters, new RateLimit(5, 20, 300, 10, 10, 20, 120, 10), null);

    @Test
    void 같은_발신자의_다른_보내기는_쿨다운에_걸리고_아무것도_세지_않는다() {
        assertThat(limiter.reserveSend("tok", "ip", 1L, NOW, "submit-1", true)).isEqualTo(RateLimiter.Reservation.RESERVED);
        assertThat(limiter.reserveSend("tok", "ip", 1L, NOW, "submit-2", true).rule()).contains(Rule.SENDER_COOLDOWN);

        assertThat(counters.get("ml:rl:box:1:" + RateLimiter.day(NOW))).isEqualTo(1);
        assertThat(counters.get(RateLimiter.globalKey(NOW))).isEqualTo(1);
    }

    @Test
    void 같은_제출_키로_다시_오면_한도에_걸리지_않고_다시_보내기로_알려_준다() {
        limiter.reserveSend("tok", "ip", 1L, NOW, "submit-1", true);

        RateLimiter.Reservation again = limiter.reserveSend("tok", "ip", 1L, NOW, "submit-1", true);

        assertThat(again.resend()).isTrue();
        assertThat(again.rule()).isEmpty();
        assertThat(counters.get("ml:rl:box:1:" + RateLimiter.day(NOW))).isEqualTo(1);
    }

    @Test
    void 박스_하루_한도에_닿으면_다음_요청은_세지_않고_막힌다() {
        counters.values.put("ml:rl:box:1:" + RateLimiter.day(NOW), 299L);

        assertThat(limiter.reserveSend("a", "ip-a", 1L, NOW, "s-a", true).rule()).isEmpty();
        assertThat(limiter.reserveSend("b", "ip-b", 1L, NOW, "s-b", true).rule()).contains(Rule.BOX_DAILY);
        assertThat(counters.get("ml:rl:box:1:" + RateLimiter.day(NOW))).isEqualTo(300);
        // 막힌 요청은 쿨다운 자리도 남기지 않는다.
        assertThat(limiter.reserveSend("b", "ip-b", 2L, NOW, "s-b2", true).rule()).isEmpty();
    }

    @Test
    void 봇_확인으로_IP_제한을_풀면_IP_박스_하루_한도는_세기만_한다() {
        counters.values.put("ml:rl:ip:ip:box:1:" + RateLimiter.day(NOW), 20L);

        assertThat(limiter.reserveSend("a", "ip", 1L, NOW, "s-a", true).rule()).contains(Rule.IP_BOX_DAILY);
        assertThat(limiter.reserveSend("a", "ip", 1L, NOW, "s-a", false).rule()).isEmpty();
        assertThat(counters.get("ml:rl:ip:ip:box:1:" + RateLimiter.day(NOW))).isEqualTo(21);
    }

    @Test
    void 저장에_실패해_되돌리면_같은_발신자가_바로_다시_보낼_수_있다() {
        assertThat(limiter.reserveSend("tok", "ip", 1L, NOW, "submit-1", true).rule()).isEmpty();

        limiter.releaseSend("tok", "ip", 1L, NOW, "submit-1");

        assertThat(counters.get("ml:rl:box:1:" + RateLimiter.day(NOW))).isZero();
        assertThat(counters.get("ml:rl:tok:tok:box:1:" + RateLimiter.day(NOW))).isZero();
        assertThat(limiter.reserveSend("tok", "ip", 1L, NOW, "submit-1", true)).isEqualTo(RateLimiter.Reservation.RESERVED);
    }

    @Test
    void Redis가_죽으면_막지_않는다() {
        RateLimiter broken = new RateLimiter(new MemoryCounters() {
            @Override
            public synchronized long reserve(String holdKey, String holder, java.time.Duration holdTtl,
                                             java.util.List<Bounded> list) {
                throw new IllegalStateException("redis down");
            }
        }, new RateLimit(5, 20, 300, 10, 10, 20, 120, 10), null);

        assertThat(broken.reserveSend("tok", "ip", 1L, NOW, "submit", true)).isEqualTo(RateLimiter.Reservation.RESERVED);
    }
}
