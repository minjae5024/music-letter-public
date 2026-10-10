package kr.musicletter.flow;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import kr.musicletter.app.letter.SendLetterService.SendOutcome;
import kr.musicletter.app.letter.SenderNotifyService;
import kr.musicletter.app.ops.RetentionService;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** "열리면 알려 주기" 신청은 max(신청 + 90일, 박스가 열리는 날 + 7일)까지 둔다. */
class SubscriptionRetentionIntegrationTest extends IntegrationTest {

    @Autowired
    SenderNotifyService senderNotify;

    @Autowired
    RetentionService retention;

    private void subscribe(MusicBox box, String sender) {
        SendOutcome sent = fixtures.send(box, sender, "dQw4w9WgXcQ", "열리면 봐 줘");
        senderNotify.subscribe(sent.letterPublicId(), senderNotify.issueToken(sent.letterPublicId()),
                sender + "@example.com");
    }

    private int purge() {
        return retention.run().get("subscriptions_purged");
    }

    @Test
    void 일년_봉인_박스의_신청은_90일이_지나도_남고_열린_뒤_7일에_지운다() {
        Member owner = fixtures.member("owner");
        Instant sealUntil = clock.instant().plus(Duration.ofDays(365));
        MusicBox sealed = fixtures.sealedBox(owner, "일년 뒤에 열기", sealUntil);
        subscribe(sealed, "sender-1");
        assertThat(count("SELECT COUNT(*) FROM letter_notify_subscription")).isEqualTo(1);

        clock.advance(Duration.ofDays(91));
        assertThat(purge()).isZero();
        clock.set(sealUntil.plus(Duration.ofDays(6)));
        assertThat(purge()).isZero();
        assertThat(count("SELECT COUNT(*) FROM letter_notify_subscription")).isEqualTo(1);

        clock.set(sealUntil.plus(Duration.ofDays(7)).plusSeconds(1));
        assertThat(purge()).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM letter_notify_subscription")).isZero();
    }

    @Test
    void 봉인하지_않은_박스와_일찍_연_박스는_90일_규칙을_따른다() {
        Member owner = fixtures.member("owner");
        subscribe(fixtures.box(owner, "바로 열린 박스"), "sender-1");
        MusicBox early = fixtures.sealedBox(owner, "일찍 연 박스", clock.instant().plus(Duration.ofDays(300)));
        subscribe(early, "sender-2");
        // 주인이 10일째에 일찍 열었다(봉인 기한보다 이른 opened_at 이 열린 날이다).
        jdbc.update("UPDATE music_box SET opened_at = ? WHERE id = ?",
                Timestamp.from(clock.instant().plus(Duration.ofDays(10))), early.getId());

        clock.advance(Duration.ofDays(89));
        assertThat(purge()).isZero();
        clock.advance(Duration.ofDays(2));
        assertThat(purge()).isEqualTo(2);
    }

    @Test
    void 봉인_기한이_90일_안이면_신청_뒤_90일에_지운다() {
        Member owner = fixtures.member("owner");
        subscribe(fixtures.sealedBox(owner, "한 달 봉인", clock.instant().plus(Duration.ofDays(30))), "sender-1");

        clock.advance(Duration.ofDays(60));
        assertThat(purge()).isZero();
        clock.advance(Duration.ofDays(31));
        assertThat(purge()).isEqualTo(1);
    }
}
