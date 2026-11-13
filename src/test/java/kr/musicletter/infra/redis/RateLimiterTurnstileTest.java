package kr.musicletter.infra.redis;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import kr.musicletter.config.MusicLetterProperties.RateLimit;
import kr.musicletter.infra.redis.RateLimiter.Rule;
import kr.musicletter.infra.redis.RateLimiter.SendCheck;
import kr.musicletter.infra.redis.RateLimiterEmergencyStopTest.MemoryCounters;
import org.junit.jupiter.api.Test;

/**
 * 봇 확인(Turnstile)을 요구할 때 쓰는 발신 제한 판단: 한도 근접, IP 제한만 풀 수 있음, 확인 통과 기억.
 * 한도: 발신자→박스 5, IP→박스 20, 박스 300, IP 분당 10, 전체 분당 120.
 */
class RateLimiterTurnstileTest {

    private static final Instant NOW = Instant.parse("2026-10-11T03:00:00Z");

    private final MemoryCounters counters = new MemoryCounters();
    private final RateLimiter limiter = new RateLimiter(counters, new RateLimit(5, 20, 300, 10, 10, 20, 120, 10), null);

    private void sent(String token, String ip, int times) {
        for (int i = 0; i < times; i++) {
            assertThat(limiter.reserveSend(token + i, ip, 1L, NOW, "submit", true).rule()).isEmpty();
        }
        counters.values.keySet().removeIf(k -> k.endsWith(":cd"));
    }

    /** 같은 발신자가 쿨다운을 지나 times 통 보냈다. */
    private void sentBySameSender(String token, String ip, int times) {
        for (int i = 0; i < times; i++) {
            assertThat(limiter.reserveSend(token, ip, 1L, NOW, "submit-" + i, true).rule()).isEmpty();
            counters.values.keySet().removeIf(k -> k.endsWith(":cd"));
        }
    }

    @Test
    void 처음_보내는_사람은_한도_근접이_아니다() {
        SendCheck check = limiter.inspectSend("tok", "ip", 1L, NOW, true);

        assertThat(check.rule()).isEmpty();
        assertThat(check.nearLimit()).isFalse();
    }

    @Test
    void IP_박스_하루_한도의_절반부터_한도_근접이다() {
        sent("other", "ip", 9);
        assertThat(limiter.inspectSend("tok", "ip", 1L, NOW, true).nearLimit()).isFalse();

        sent("more", "ip", 1);
        assertThat(limiter.inspectSend("tok", "ip", 1L, NOW, true).nearLimit()).isTrue();
    }

    @Test
    void 박스_하루_한도의_80퍼센트부터_모든_사람에게_한도_근접이다() {
        // 서로 다른 IP 에서 240통(300 의 80%). 전체 분당 한도(120)보다 많아 카운터를 직접 채운다.
        counters.values.put("ml:rl:box:1:" + RateLimiter.day(NOW), 240L);
        counters.values.put(RateLimiter.globalKey(NOW), 240L);

        assertThat(limiter.inspectSend("new", "fresh-ip", 1L, NOW, true).nearLimit()).isTrue();
        assertThat(limiter.inspectSend("new", "fresh-ip", 2L, NOW, true).nearLimit()).isTrue(); // 전체 분당 240 ≥ 96
    }

    @Test
    void 봇_확인이_켜져_있으면_풀_수_없는_제한을_IP_제한보다_먼저_알려_준다() {
        sent("other", "ip", 20); // IP→박스 하루 20 에 닿음
        sentBySameSender("tok", "elsewhere", 5); // 이 발신자도 박스당 5통에 닿음

        assertThat(limiter.inspectSend("tok", "ip", 1L, NOW, false).rule()).contains(Rule.SENDER_BOX_DAILY);
        assertThat(limiter.inspectSend("tok", "ip", 1L, NOW, true).rule()).contains(Rule.SENDER_BOX_DAILY);
        // IP 제한만 걸린 발신자에게는 IP 규칙을 돌려준다(확인을 통과하면 풀린다).
        assertThat(limiter.inspectSend("fresh", "ip", 1L, NOW, true).rule()).contains(Rule.IP_BOX_DAILY);
        assertThat(Rule.IP_BOX_DAILY.ipRule()).isTrue();
        assertThat(Rule.IP_PER_MINUTE.ipRule()).isTrue();
        assertThat(Rule.SENDER_BOX_DAILY.ipRule()).isFalse();
        assertThat(Rule.SENDER_COOLDOWN.ipRule()).isFalse();
    }

    @Test
    void 봇_확인이_꺼져_있으면_원래_순서대로_첫_규칙이다() {
        for (int i = 0; i < 11; i++) {
            limiter.inspectSend("tok", "ip", 1L, NOW, false);
        }
        sentBySameSender("tok", "elsewhere", 5);

        // IP 분당이 발신자 하루보다 앞선다(기존 동작).
        assertThat(limiter.checkSend("tok", "ip", 1L, NOW)).contains(Rule.IP_PER_MINUTE);
        assertThat(limiter.inspectSend("tok", "ip", 1L, NOW, true).rule()).contains(Rule.SENDER_BOX_DAILY);
    }

    @Test
    void 확인을_통과한_발신자_토큰을_기억한다() {
        assertThat(limiter.humanPassed("tok")).isFalse();
        assertThat(limiter.humanPassed(null)).isFalse();

        limiter.rememberHuman("tok");

        assertThat(limiter.humanPassed("tok")).isTrue();
        assertThat(limiter.humanPassed("other")).isFalse();
    }

    /** 회귀: Redis 가 죽으면 발신 제한과 함께 봇 확인까지 꺼져(통과 기록이 있다고 봐서) 막을 것이 남지 않았다. */
    @Test
    void Redis가_죽으면_제한은_건너뛰지만_봇_확인은_모두에게_요구한다() {
        RateLimiter broken = new RateLimiter(new MemoryCounters() {
            @Override
            public boolean exists(String key) {
                throw new IllegalStateException("redis down");
            }
        }, new RateLimit(5, 20, 300, 10, 10, 20, 120, 10), null);

        assertThat(broken.humanPassed("tok")).isFalse();
        assertThat(broken.inspectSend("tok", "ip", 1L, NOW, true)).isEqualTo(new SendCheck(java.util.Optional.empty(), false));
    }
}
