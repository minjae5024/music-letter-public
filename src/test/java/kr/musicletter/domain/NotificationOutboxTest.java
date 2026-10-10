package kr.musicletter.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import kr.musicletter.domain.OutboxEnums.OutboxChannel;
import kr.musicletter.domain.OutboxEnums.OutboxStatus;
import kr.musicletter.domain.OutboxEnums.OutboxType;
import org.junit.jupiter.api.Test;

class NotificationOutboxTest {

    private static final Instant NOW = Instant.parse("2026-10-05T03:00:00Z");

    private static NotificationOutbox newOutbox(Long memberId, String recipient) {
        return NotificationOutbox.create(OutboxChannel.EMAIL, OutboxType.SENDER_NOTIFY, memberId, recipient, "LETTER",
                7L, "{\"token\":\"secret\"}", NOW);
    }

    @Test
    void 실패하면_1분_5분_30분_2시간_6시간_뒤_다시_보내고_여섯_번째에_끝낸다() {
        NotificationOutbox o = newOutbox(null, "sender@example.com");
        List<Duration> waits = new ArrayList<>();
        Instant t = NOW;
        boolean last = false;
        while (!last) {
            last = o.markFailure("SMTP 421", t);
            if (!last) {
                waits.add(Duration.between(t, o.getNextAttemptAt()));
                t = o.getNextAttemptAt();
            }
        }

        assertThat(waits).containsExactly(Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(30),
                Duration.ofHours(2), Duration.ofHours(6));
        assertThat(o.getAttempts()).isEqualTo(6);
        assertThat(o.getStatus()).isEqualTo(OutboxStatus.FAILED);
        assertThat(o.getRecipient()).isNull();
    }

    @Test
    void 비회원_주소는_보낸_뒤나_취소한_뒤_남기지_않는다() {
        NotificationOutbox sent = newOutbox(null, "sender@example.com");
        sent.markSent(NOW);
        assertThat(sent.getRecipient()).isNull();

        NotificationOutbox cancelled = newOutbox(null, "sender@example.com");
        cancelled.cancel("no longer needed");
        assertThat(cancelled.getRecipient()).isNull();

        NotificationOutbox member = newOutbox(1L, null);
        member.markSent(NOW);
        assertThat(member.getStatus()).isEqualTo(OutboxStatus.SENT);
    }

    @Test
    void 같은_알림은_같은_중복_키를_가진다() {
        assertThat(newOutbox(null, "a@b.c").getDedupeKey()).isEqualTo("SENDER_NOTIFY:EMAIL:LETTER:7");
        NotificationOutbox o = newOutbox(null, "a@b.c");
        o.scrubPayload();
        assertThat(o.getPayload()).isEqualTo("{}");
    }

    @Test
    void 오류_메시지는_300자로_자르고_다시_보내기는_처음부터() {
        NotificationOutbox o = newOutbox(1L, null);
        o.markFailure("x".repeat(500), NOW);
        assertThat(o.getLastError()).hasSize(300);

        o.retryNow(NOW.plusSeconds(60));
        assertThat(o.getAttempts()).isZero();
        assertThat(o.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(o.getNextAttemptAt()).isEqualTo(NOW.plusSeconds(60));
    }

    @Test
    void 요약을_기다리던_알림만_요약에_묶였다고_표시한다() {
        NotificationOutbox o = NotificationOutbox.create(OutboxChannel.EMAIL, OutboxType.LETTER_RECEIVED, 1L, null,
                "LETTER", 9L, "{}", NOW);
        org.assertj.core.api.Assertions.assertThatThrownBy(o::markDigested).isInstanceOf(IllegalStateException.class);

        o.skipToDigest(NOW);
        o.markDigested();

        assertThat(o.getStatus()).isEqualTo(OutboxStatus.DIGESTED);
    }
}
