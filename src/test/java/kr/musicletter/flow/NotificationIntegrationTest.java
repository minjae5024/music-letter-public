package kr.musicletter.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.mail.internet.MimeMessage;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import kr.musicletter.app.account.NotificationSettingsService;
import kr.musicletter.app.box.BoxService;
import kr.musicletter.app.box.InboxService;
import kr.musicletter.app.common.Times;
import kr.musicletter.app.common.Exceptions.RateLimitedException;
import kr.musicletter.app.common.Exceptions.UserFacingException;
import kr.musicletter.app.letter.SendLetterService.SendOutcome;
import kr.musicletter.app.letter.SenderNotifyService;
import kr.musicletter.app.notify.NotificationService;
import kr.musicletter.app.notify.OutboxWorker;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.domain.NotifyChannel;
import kr.musicletter.domain.OutboxEnums.OutboxStatus;
import kr.musicletter.infra.kakao.FakeKakaoApi;
import kr.musicletter.infra.kakao.KakaoApi;
import kr.musicletter.infra.persistence.MemberRepository;
import kr.musicletter.infra.persistence.NotificationOutboxRepository;
import kr.musicletter.infra.redis.RateLimiter;
import kr.musicletter.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class NotificationIntegrationTest extends IntegrationTest {

    @Autowired
    OutboxWorker worker;

    @Autowired
    NotificationSettingsService settings;

    @Autowired
    RateLimiter rateLimiter;

    @Autowired
    InboxService inbox;

    @Autowired
    SenderNotifyService senderNotify;

    @Autowired
    KakaoApi kakaoApi;

    @Autowired
    NotificationOutboxRepository outbox;

    @Autowired
    MemberRepository members;

    @Autowired
    BoxService boxService;

    private static String text(MimeMessage m) throws Exception {
        return String.valueOf(m.getContent());
    }

    @Test
    void 새_편지는_인증된_이메일로_곡_정보만_알린다() throws Exception {
        Member owner = fixtures.memberWithEmail("owner", "owner@example.com");
        MusicBox box = fixtures.box(owner, "출근길");
        fixtures.send(box, "a", "dQw4w9WgXcQ", "이건 비밀 메시지");

        assertThat(worker.processDue()).isEqualTo(1);

        MimeMessage[] mails = MAIL.getReceivedMessages();
        assertThat(mails).hasSize(1);
        assertThat(mails[0].getSubject()).isEqualTo("[출근길] 새 노래 편지가 도착했어요");
        assertThat(mails[0].getAllRecipients()[0].toString()).isEqualTo("owner@example.com");
        // 보내는 사람은 서비스 이름으로 보이고, 답장은 문의 메일함(ML_CONTACT_EMAIL)으로 간다.
        assertThat(mails[0].getFrom()[0].toString()).isEqualTo("Music Letter <noreply@test.local>");
        assertThat(mails[0].getHeader("Reply-To")).containsExactly("report@test.local");
        assertThat(text(mails[0])).contains("/me/boxes/" + box.getId()).doesNotContain("이건 비밀 메시지");
        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE status = 'SENT'")).isEqualTo(1);
        // 이미 보낸 알림은 다시 처리하지 않는다.
        assertThat(worker.processDue()).isZero();
    }

    @Test
    void 새_편지_알림에는_곡명과_가수를_넣지_않는다() throws Exception {
        Member owner = fixtures.memberWithEmail("owner", "owner@example.com");
        fixtures.sendText(fixtures.box(owner, "잠들기 전"), "a", "밤편지", "아이유", "비밀");

        worker.processDue();

        MimeMessage mail = MAIL.getReceivedMessages()[0];
        // 유튜브 영상 정보(YouTube API 데이터)를 메일로 내보내지 않으므로, 직접 적은 노래도 같은 모양으로 곡 정보를 뺀다.
        assertThat(mail.getSubject()).isEqualTo("[잠들기 전] 새 노래 편지가 도착했어요");
        assertThat(text(mail)).contains("수신함에서 노래와 편지를 확인해 보세요").doesNotContain("밤편지").doesNotContain("아이유")
                .doesNotContain("비밀");
    }

    @Test
    void 봉인된_박스는_몇_통째인지만_알린다() throws Exception {
        Member owner = fixtures.memberWithEmail("owner", "owner@example.com");
        MusicBox box = fixtures.sealedBox(owner, "봉인", clock.instant().plus(Duration.ofDays(2)));
        fixtures.send(box, "a", "dQw4w9WgXcQ", "봉인 메시지");

        worker.processDue();

        MimeMessage mail = MAIL.getReceivedMessages()[0];
        assertThat(mail.getSubject()).isEqualTo("[봉인] 1통째 편지가 도착했어요");
        assertThat(text(mail)).doesNotContain("샘플 곡").doesNotContain("봉인 메시지");
    }

    @Test
    void 같은_박스에_이어서_온_편지는_모아서_20분마다_한_번_알린다() throws Exception {
        Member owner = fixtures.memberWithEmail("owner", "owner@example.com");
        MusicBox box = fixtures.box(owner, "인기 박스");
        fixtures.send(box, "a", "dQw4w9WgXcQ", "하나");
        fixtures.send(box, "b", "9bZkp7q19f0", "둘");
        fixtures.send(box, "c", "kJQP7kiw5Fk", "셋");

        // 첫 통은 바로, 나머지는 모아서 20분 뒤에.
        assertThat(worker.processDue()).isEqualTo(1);
        assertThat(MAIL.getReceivedMessages()).singleElement()
                .satisfies(m -> assertThat(m.getSubject()).isEqualTo("[인기 박스] 새 노래 편지가 도착했어요"));
        assertThat(count("SELECT COUNT(*) FROM notification_outbox")).isEqualTo(2);

        clock.advance(Duration.ofMinutes(20).plusSeconds(1));
        assertThat(worker.processDue()).isEqualTo(1);
        MimeMessage batch = MAIL.getReceivedMessages()[1];
        assertThat(batch.getSubject()).isEqualTo("[인기 박스] 편지 2통이 더 도착했어요");
        assertThat(text(batch)).doesNotContain("둘").doesNotContain("셋").contains("/me/boxes/" + box.getId());

        // 편지가 계속 오면 다음 20분 묶음으로 간다.
        clock.advance(Duration.ofMinutes(5));
        fixtures.send(box, "d", "dQw4w9WgXcQ", "넷");
        assertThat(worker.processDue()).isZero();
        clock.advance(Duration.ofMinutes(15).plusSeconds(1));
        assertThat(worker.processDue()).isEqualTo(1);
        assertThat(MAIL.getReceivedMessages()[2].getSubject()).isEqualTo("[인기 박스] 편지 1통이 더 도착했어요");

        // 한동안 조용했다면 다시 바로 알린다.
        clock.advance(Duration.ofHours(1));
        fixtures.send(box, "e", "9bZkp7q19f0", "다섯");
        assertThat(worker.processDue()).isEqualTo(1);
        assertThat(MAIL.getReceivedMessages()[3].getSubject()).isEqualTo("[인기 박스] 새 노래 편지가 도착했어요");
    }

    @Test
    void 박스마다_하루_알림은_20번까지이고_마지막_알림에_알린다() throws Exception {
        Member owner = fixtures.memberWithEmail("owner", "owner@example.com");
        MusicBox box = fixtures.box(owner, "넘치는 박스");
        String capKey = "ml:notify:box:" + box.getId() + ":" + Times.dayKey(Times.kstDate(clock.instant()));
        redis.opsForValue().set(capKey, "19");

        fixtures.send(box, "a", "dQw4w9WgXcQ", "스무 번째");
        clock.advance(Duration.ofHours(1));
        fixtures.send(box, "b", "9bZkp7q19f0", "상한 넘음");
        worker.processDue();

        assertThat(count("SELECT COUNT(*) FROM notification_outbox")).isEqualTo(1);
        assertThat(MAIL.getReceivedMessages()).singleElement()
                .satisfies(m -> assertThat(text(m)).contains("오늘은 이 박스 알림을 더 보내지 않아요"));
        // 편지는 그대로 받는다.
        assertThat(count("SELECT COUNT(*) FROM letter WHERE box_id = ?", box.getId())).isEqualTo(2);
    }

    @Test
    void 봉인이_열리면_모아_두던_봉인_중_알림은_보내지_않는다() throws Exception {
        Member owner = fixtures.memberWithEmail("owner", "owner@example.com");
        MusicBox box = fixtures.sealedBox(owner, "생일 박스", clock.instant().plus(Duration.ofDays(2)));
        fixtures.send(box, "a", "dQw4w9WgXcQ", "하나");
        fixtures.send(box, "b", "9bZkp7q19f0", "둘");
        worker.processDue();
        assertThat(MAIL.getReceivedMessages()).singleElement()
                .satisfies(m -> assertThat(m.getSubject()).isEqualTo("[생일 박스] 1통째 편지가 도착했어요"));

        boxService.openEarly(owner.getId(), box.getId());
        clock.advance(Duration.ofMinutes(21));
        worker.processDue();

        assertThat(MAIL.getReceivedMessages()).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT status FROM notification_outbox WHERE type = 'LETTER_BATCH'", String.class))
                .isEqualTo("CANCELLED");
        // 연 뒤의 첫 편지는 바로 알린다.
        fixtures.send(box, "c", "kJQP7kiw5Fk", "셋");
        assertThat(worker.processDue()).isEqualTo(1);
    }

    /**
     * 보내기의 시각(now)은 영상 확인 전에 잡혀서, 거의 동시에 온 두 발신은 박스 잠금을 얻는 순서와 now 순서가 다를 수 있다.
     * 바로 보낸 알림 뒤의 모아 알림은 그래도 BATCH_WINDOW 뒤다(곧바로 두 번 울리지 않는다).
     */
    @Test
    void 거의_동시에_온_편지는_바로_알림_뒤에_곧바로_또_울리지_않는다() throws Exception {
        Member owner = fixtures.memberWithEmail("owner", "owner@example.com");
        MusicBox box = fixtures.box(owner, "인기 박스");
        Instant t = clock.instant();
        fixtures.send(box, "a", "dQw4w9WgXcQ", "하나");
        clock.set(t.minusSeconds(2));
        fixtures.send(box, "b", "9bZkp7q19f0", "둘");

        clock.set(t.plusSeconds(30));
        assertThat(worker.processDue()).isEqualTo(1);
        clock.set(t.plus(NotificationService.BATCH_WINDOW).plusSeconds(1));
        assertThat(worker.processDue()).isEqualTo(1);
        assertThat(MAIL.getReceivedMessages()[1].getSubject()).isEqualTo("[인기 박스] 편지 1통이 더 도착했어요");
    }

    /** 워커가 집어 보내는 중인(리스가 걸린) 모아 알림에 더하면 그 통이 알림에서 빠진다. 그때는 새로 모은다. */
    @Test
    void 워커가_보내는_중인_모아_알림에는_더하지_않는다() {
        Member owner = fixtures.memberWithEmail("owner", "owner@example.com");
        MusicBox box = fixtures.box(owner, "인기 박스");
        Instant t = clock.instant();
        fixtures.send(box, "a", "dQw4w9WgXcQ", "하나");
        clock.advance(Duration.ofMinutes(1));
        fixtures.send(box, "b", "9bZkp7q19f0", "둘");
        // 워커가 막 집어 리스(5분)를 건 상태. 보내는 쪽 시각은 예약 시각보다 조금 앞서 있다.
        jdbc.update("UPDATE notification_outbox SET next_attempt_at = ? WHERE type = 'LETTER_BATCH'",
                Timestamp.from(t.plus(NotificationService.BATCH_WINDOW).plus(Duration.ofMinutes(5))));
        clock.set(t.plus(NotificationService.BATCH_WINDOW).minusSeconds(1));
        fixtures.send(box, "c", "kJQP7kiw5Fk", "셋");

        assertThat(jdbc.queryForList("SELECT CAST(JSON_EXTRACT(payload, '$.count') AS UNSIGNED) FROM notification_outbox "
                + "WHERE type = 'LETTER_BATCH' ORDER BY id", Long.class)).containsExactly(1L, 1L);
    }

    @Test
    void 박스를_지우면_모아_두던_알림은_보내지_않는다() {
        Member owner = fixtures.memberWithEmail("owner", "owner@example.com");
        MusicBox box = fixtures.box(owner, "지울 박스");
        fixtures.send(box, "a", "dQw4w9WgXcQ", "하나");
        fixtures.send(box, "b", "9bZkp7q19f0", "둘");
        worker.processDue();

        boxService.delete(owner.getId(), box.getId());
        clock.advance(Duration.ofMinutes(21));

        assertThat(worker.processDue()).isZero();
        assertThat(MAIL.getReceivedMessages()).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT status FROM notification_outbox WHERE type = 'LETTER_BATCH'", String.class))
                .isEqualTo("CANCELLED");
    }

    @Test
    void 알림을_끈_회원에게는_아무것도_쌓지_않는다() {
        Member owner = fixtures.member("quiet");
        fixtures.send(fixtures.box(owner, "조용한 박스"), "a", "dQw4w9WgXcQ", "안녕");

        assertThat(count("SELECT COUNT(*) FROM notification_outbox")).isZero();
    }

    @Test
    void 이메일_인증_메일의_링크로_인증하고_토큰은_발송_뒤_지운다() throws Exception {
        Member member = fixtures.member("verify-me");
        settings.requestEmailVerification(member.getId(), " me@example.com ", "ip-hash");
        worker.processDue();

        MimeMessage mail = MAIL.getReceivedMessages()[0];
        assertThat(mail.getSubject()).isEqualTo("Music Letter 이메일 확인");
        Matcher m = Pattern.compile("token=([A-Za-z0-9_-]+)").matcher(text(mail));
        assertThat(m.find()).isTrue();
        String token = m.group(1);
        assertThat(jdbc.queryForObject("SELECT payload FROM notification_outbox", String.class)).doesNotContain(token);

        Member other = fixtures.member("someone-else");
        assertThatThrownBy(() -> settings.verifyEmail(other.getId(), token)).isInstanceOf(UserFacingException.class);

        assertThat(settings.verifyEmail(member.getId(), token)).isEqualTo("me@example.com");
        Member verified = members.findById(member.getId()).orElseThrow();
        assertThat(verified.hasVerifiedEmail()).isTrue();
        assertThatThrownBy(() -> settings.verifyEmail(member.getId(), token))
                .isInstanceOf(UserFacingException.class);

        settings.changeChannel(member.getId(), NotifyChannel.EMAIL);
        assertThat(members.findById(member.getId()).orElseThrow().getNotifyChannel()).isEqualTo(NotifyChannel.EMAIL);
    }

    @Test
    void 이메일을_지우면_주소와_인증_요청을_비우고_이메일_알림을_끈다() {
        Member owner = fixtures.memberWithEmail("leaving-email", "owner@example.com");
        settings.requestEmailVerification(owner.getId(), "new@example.com", "ip-hash");
        assertThat(count("SELECT COUNT(*) FROM email_verification WHERE member_id = ?", owner.getId())).isEqualTo(1);

        settings.removeEmail(owner.getId());

        Member m = members.findById(owner.getId()).orElseThrow();
        assertThat(m.getEmail()).isNull();
        assertThat(m.getEmailVerifiedAt()).isNull();
        assertThat(m.getNotifyChannel()).isEqualTo(NotifyChannel.NONE);
        assertThat(count("SELECT COUNT(*) FROM email_verification WHERE member_id = ?", owner.getId())).isZero();
        // 아직 보내지 않은 인증 메일은 취소하고 받는 주소도 비운다(지운 주소로 메일이 가지 않는다).
        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE type = 'EMAIL_VERIFY' AND status = 'CANCELLED'"
                + " AND recipient IS NULL AND member_id = ?", owner.getId())).isEqualTo(1);
        // 지운 뒤 온 편지는 알림을 쌓지 않는다.
        fixtures.send(fixtures.box(owner, "박스"), "a", "dQw4w9WgXcQ", "안녕");
        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE type = 'LETTER_RECEIVED'")).isZero();
        worker.processDue();
        assertThat(MAIL.getReceivedMessages()).isEmpty();
    }

    @Test
    void 인증_메일은_하루_5번까지() {
        Member member = fixtures.member("spammy");
        for (int i = 0; i < 5; i++) {
            settings.requestEmailVerification(member.getId(), "me" + i + "@example.com", "ip-hash");
        }
        assertThatThrownBy(() -> settings.requestEmailVerification(member.getId(), "me6@example.com", "ip-hash"))
                .isInstanceOf(UserFacingException.class).hasMessageContaining("5번");
    }

    /** 회귀: 제한이 회원당뿐이라 계정 여러 개로 남의 주소에 인증 메일을 계속 보낼 수 있었다. */
    @Test
    void 인증_메일은_받는_주소당_하루_3번_IP당_하루_10번까지() {
        // 같은 주소는 계정이 달라도(대소문자·공백을 바꿔도) 하루 3번.
        for (int i = 0; i < 3; i++) {
            settings.requestEmailVerification(fixtures.member("victim-" + i).getId(),
                    i == 0 ? "victim@example.com" : " Victim@Example.com ", "ip-" + i);
        }
        assertThatThrownBy(() -> settings.requestEmailVerification(fixtures.member("victim-x").getId(),
                "victim@example.com", "ip-x"))
                .isInstanceOf(UserFacingException.class).hasMessageContaining("이 주소로는");

        // 한 네트워크에서는 계정·주소가 달라도 하루 10번.
        for (int i = 0; i < 10; i++) {
            settings.requestEmailVerification(fixtures.member("same-ip-" + i).getId(), "user" + i + "@example.com",
                    "shared-ip");
        }
        assertThatThrownBy(() -> settings.requestEmailVerification(fixtures.member("same-ip-x").getId(),
                "other@example.com", "shared-ip"))
                .isInstanceOf(UserFacingException.class).hasMessageContaining("이 네트워크에서는");
        // 받는 주소 원값은 Redis 에 남지 않는다(해시로만 센다).
        assertThat(redis.keys("ml:rl:verify-to:*")).noneMatch(k -> k.contains("example.com"));
    }

    @Test
    void 인증하지_않은_이메일이나_연결하지_않은_카카오로는_바꿀_수_없다() {
        Member member = fixtures.member("nothing-linked");
        assertThatThrownBy(() -> settings.changeChannel(member.getId(), NotifyChannel.EMAIL))
                .isInstanceOf(UserFacingException.class);
        assertThatThrownBy(() -> settings.changeChannel(member.getId(), NotifyChannel.KAKAO))
                .isInstanceOf(UserFacingException.class);
    }

    @Test
    void 카카오를_연결하면_나에게_보내기로_알린다() {
        FakeKakaoApi fake = (FakeKakaoApi) kakaoApi;
        int before = fake.sentMessages().size();
        Member owner = fixtures.member("kakao-owner");
        settings.completeKakaoLink(owner.getId(), "fake-code");
        assertThat(members.findById(owner.getId()).orElseThrow().getNotifyChannel()).isEqualTo(NotifyChannel.KAKAO);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM kakao_token WHERE member_id = ?", Long.class,
                owner.getId())).isEqualTo(1);
        // 토큰은 암호화해서 저장한다(평문이 그대로 들어가지 않는다).
        assertThat(jdbc.queryForObject("SELECT HEX(access_token_enc) FROM kakao_token", String.class))
                .doesNotContain("66616B652D616363657373");

        fixtures.send(fixtures.box(owner, "카톡 박스"), "a", "dQw4w9WgXcQ", "안녕");
        worker.processDue();

        assertThat(fake.sentMessages()).hasSize(before + 1);
        assertThat(fake.sentMessages().get(before)).contains("[카톡 박스] 새 노래 편지가 도착했어요")
                .doesNotContain("샘플 곡");
        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE channel = 'KAKAO' AND status = 'SENT'"))
                .isEqualTo(1);

        settings.unlinkKakao(owner.getId());
        assertThat(members.findById(owner.getId()).orElseThrow().getNotifyChannel()).isEqualTo(NotifyChannel.NONE);
    }

    @Test
    void 발신자_알림은_주인이_처음_열_때_한_번_보내고_주소를_지운다() throws Exception {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "열어 볼 박스");
        SendOutcome sent = fixtures.send(box, "sender", "dQw4w9WgXcQ", "들어 봐");
        String token = senderNotify.issueToken(sent.letterPublicId());

        senderNotify.subscribe(sent.letterPublicId(), token, "sender@example.com", "ip-hash");
        senderNotify.subscribe(sent.letterPublicId(), token, "sender@example.com", "ip-hash");
        assertThat(count("SELECT COUNT(*) FROM letter_notify_subscription")).isEqualTo(1);

        Long letterId = fixtures.letter(sent.letterPublicId()).getId();
        inbox.markRead(owner.getId(), letterId);
        inbox.markRead(owner.getId(), letterId);
        worker.processDue();

        MimeMessage[] mails = MAIL.getReceivedMessages();
        assertThat(mails).hasSize(1);
        assertThat(mails[0].getSubject()).isEqualTo("보낸 노래를 주인이 열어 봤어요");
        assertThat(text(mails[0])).contains("[열어 볼 박스]");
        assertThat(count("SELECT COUNT(*) FROM letter_notify_subscription")).isZero();
        // 회원이 아닌 수신 주소는 보낸 뒤 아웃박스에도 남기지 않는다.
        assertThat(jdbc.queryForObject("SELECT recipient FROM notification_outbox", String.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT status FROM notification_outbox", String.class)).isEqualTo("SENT");
    }

    /** 회귀: 주소를 인증하지 않는 신청이라 자기 박스에 보내고 열기를 되풀이하면 남의 주소로 메일을 수백 통 보낼 수 있었다. */
    @Test
    void 발신자_알림은_받는_주소마다_하루_5번_네트워크마다_30번까지_신청한다() {
        MusicBox box = fixtures.box(fixtures.member("owner"), "박스");
        for (int i = 0; i < SenderNotifyService.RECIPIENT_PER_DAY; i++) {
            SendOutcome sent = fixtures.send(box, "sender-" + i, "dQw4w9WgXcQ", null);
            senderNotify.subscribe(sent.letterPublicId(), senderNotify.issueToken(sent.letterPublicId()),
                    "Victim@Example.com", "ip-" + i);
        }
        SendOutcome over = fixtures.send(box, "sender-over", "dQw4w9WgXcQ", null);
        String overToken = senderNotify.issueToken(over.letterPublicId());
        // 대소문자만 바꾼 같은 주소도 같은 한도다.
        assertThatThrownBy(() -> senderNotify.subscribe(over.letterPublicId(), overToken, "victim@example.com", "ip-x"))
                .isInstanceOf(RateLimitedException.class).hasMessageContaining("이 주소로는");
        assertThat(count("SELECT COUNT(*) FROM letter_notify_subscription")).isEqualTo(SenderNotifyService.RECIPIENT_PER_DAY);

        // 한 네트워크는 주소를 바꿔 가며 신청해도 30번까지다.
        for (int i = 0; i < SenderNotifyService.IP_PER_DAY; i++) {
            rateLimiter.tryAcquireDaily("notify-ip", "shared-ip", SenderNotifyService.IP_PER_DAY, clock.instant());
        }
        assertThatThrownBy(() -> senderNotify.subscribe(over.letterPublicId(), overToken, "other@example.com", "shared-ip"))
                .isInstanceOf(RateLimitedException.class).hasMessageContaining("이 네트워크");

        // 하루가 지나면 다시 신청할 수 있다.
        clock.advance(Duration.ofDays(1));
        SendOutcome next = fixtures.send(box, "sender-next", "dQw4w9WgXcQ", null);
        senderNotify.subscribe(next.letterPublicId(), senderNotify.issueToken(next.letterPublicId()),
                "victim@example.com", "ip-next");
        assertThat(count("SELECT COUNT(*) FROM letter_notify_subscription"))
                .isEqualTo(SenderNotifyService.RECIPIENT_PER_DAY + 1);
    }

    @Test
    void 발신자_알림_신청은_10분_안에만() {
        MusicBox box = fixtures.box(fixtures.member("owner"), "박스");
        SendOutcome sent = fixtures.send(box, "sender", "dQw4w9WgXcQ", null);
        String token = senderNotify.issueToken(sent.letterPublicId());

        clock.advance(Duration.ofMinutes(11));

        assertThatThrownBy(() -> senderNotify.subscribe(sent.letterPublicId(), token, "sender@example.com", "ip-hash"))
                .isInstanceOf(UserFacingException.class).hasMessageContaining("10분");
        assertThatThrownBy(() -> senderNotify.subscribe(sent.letterPublicId(), "forged.token", "a@b.co", "ip-hash"))
                .isInstanceOf(UserFacingException.class);
    }

    @Test
    void 탈퇴한_회원의_대기_알림은_보내지_않고_취소한다() {
        Member owner = fixtures.memberWithEmail("leaving", "leaving@example.com");
        fixtures.send(fixtures.box(owner, "곧 사라질 박스"), "a", "dQw4w9WgXcQ", "안녕");
        jdbc.update("DELETE FROM member WHERE id = ?", owner.getId());

        worker.processDue();

        assertThat(MAIL.getReceivedMessages()).isEmpty();
        assertThat(outbox.findAll()).singleElement()
                .satisfies(o -> assertThat(o.getStatus()).isEqualTo(OutboxStatus.CANCELLED));
    }
}
