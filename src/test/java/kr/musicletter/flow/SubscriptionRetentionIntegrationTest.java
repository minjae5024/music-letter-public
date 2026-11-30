package kr.musicletter.flow;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import kr.musicletter.app.box.BoxService;
import kr.musicletter.app.box.InboxService;
import kr.musicletter.app.letter.SendLetterService.SendOutcome;
import kr.musicletter.app.letter.SenderNotifyService;
import kr.musicletter.app.notify.OutboxWorker;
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

    @Autowired
    InboxService inbox;

    @Autowired
    BoxService boxService;

    @Autowired
    OutboxWorker worker;

    /** 편지를 보내고 "열면 알림"을 신청한다. 신청한 편지의 id. */
    private Long subscribe(MusicBox box, String sender) {
        SendOutcome sent = fixtures.send(box, sender, "dQw4w9WgXcQ", "열리면 봐 줘");
        senderNotify.subscribe(sent.letterPublicId(), senderNotify.issueToken(sent.letterPublicId()),
                sender + "@example.com", sender + "-ip");
        return fixtures.letter(sent.letterPublicId()).getId();
    }

    /** 회귀: 지운 편지의 발신자 이메일이 90일 정리 잡이 돌 때까지 남았다("메일 주소는 바로 지워요"와 어긋났다). */
    @Test
    void 주인이_편지나_박스를_지우면_발신자_이메일도_바로_지운다() {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "편지 하나 지울 박스");
        Long letterId = subscribe(box, "sender-1");
        subscribe(box, "sender-2");

        inbox.delete(owner.getId(), letterId);
        assertThat(count("SELECT COUNT(*) FROM letter_notify_subscription WHERE letter_id = ?", letterId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM letter_notify_subscription")).isEqualTo(1);

        boxService.delete(owner.getId(), box.getId());
        assertThat(count("SELECT COUNT(*) FROM letter_notify_subscription")).isZero();
    }

    @Test
    void 주인이_연_뒤_지운_편지의_발신자_알림은_보내지_않고_받는_주소를_비운다() {
        Member owner = fixtures.member("owner");
        Long letterId = subscribe(fixtures.box(owner, "열고 바로 지운 박스"), "sender-1");
        inbox.markRead(owner.getId(), letterId);
        inbox.delete(owner.getId(), letterId);

        worker.processDue();

        assertThat(jdbc.queryForObject("SELECT CONCAT(status, '/', recipient IS NULL) FROM notification_outbox "
                + "WHERE type = 'SENDER_NOTIFY'", String.class)).isEqualTo("CANCELLED/1");
        assertThat(MAIL.getReceivedMessages()).isEmpty();
    }

    @Test
    void 이미_남아_있던_지운_편지의_신청은_보관_정리가_기간과_상관없이_지운다() {
        Member owner = fixtures.member("owner");
        Long letterId = subscribe(fixtures.box(owner, "예전에 지운 편지"), "sender-1");
        jdbc.update("UPDATE letter SET status = 'DELETED' WHERE id = ?", letterId);

        assertThat(purge()).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM letter_notify_subscription")).isZero();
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
