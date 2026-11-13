package kr.musicletter.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import kr.musicletter.app.account.NotificationSettingsService;
import kr.musicletter.app.common.Times;
import kr.musicletter.app.notify.DigestService;
import kr.musicletter.app.notify.KakaoTokenService;
import kr.musicletter.app.notify.OutboxWorker;
import kr.musicletter.app.ops.JobRunner;
import kr.musicletter.app.ops.JobRunner.Job;
import kr.musicletter.app.ops.OpsJobs;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.domain.NotificationOutbox;
import kr.musicletter.domain.NotifyChannel;
import kr.musicletter.infra.mail.MailBudget;
import kr.musicletter.infra.persistence.MemberRepository;
import kr.musicletter.support.IntegrationTest;
import kr.musicletter.support.ScriptedKakaoApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class NotificationResilienceIntegrationTest extends IntegrationTest {

    @Autowired
    ScriptedKakaoApi kakao;

    @Autowired
    NotificationSettingsService settings;

    @Autowired
    KakaoTokenService kakaoTokens;

    @Autowired
    OutboxWorker worker;

    @Autowired
    DigestService digests;

    @Autowired
    MemberRepository members;

    @Autowired
    OpsJobs opsJobs;

    @Autowired
    MailBudget mailBudget;

    @BeforeEach
    void resetKakao() {
        kakao.reset();
    }

    private Member kakaoMember(String userId) {
        Member m = fixtures.member(userId);
        settings.completeKakaoLink(m.getId(), "fake-code");
        return m;
    }

    private boolean alerted(String key) {
        return Boolean.TRUE.equals(redis.hasKey("ml:alert:" + key));
    }

    private String budgetKey() {
        return MailBudget.bucketKey(clock.instant());
    }

    /** 오늘(KST) hh:mm 으로 시계를 옮긴다. */
    private void kstTime(int hour, int minute) {
        clock.set(Times.startOfKstDay(Times.kstDate(clock.instant())).plus(Duration.ofHours(hour).plusMinutes(minute)));
    }

    private String outboxState() {
        return jdbc.queryForObject("SELECT CONCAT(status, '/', attempts) FROM notification_outbox ORDER BY id DESC LIMIT 1",
                String.class);
    }

    @Test
    void 액세스_토큰이_만료됐으면_갱신한_뒤_보낸다() {
        Member owner = kakaoMember("expired");
        MusicBox box = fixtures.box(owner, "카톡 박스");
        clock.advance(Duration.ofHours(7));
        fixtures.send(box, "a", "dQw4w9WgXcQ", "안녕");

        worker.processDue();

        assertThat(kakao.refreshCalls()).isEqualTo(1);
        assertThat(outboxState()).isEqualTo("SENT/0");
        assertThat(jdbc.queryForObject("SELECT last_refresh_at IS NOT NULL FROM kakao_token", Boolean.class)).isTrue();
    }

    @Test
    void 보내기가_401이면_한_번_갱신해서_다시_보낸다() {
        Member owner = kakaoMember("unauthorized-once");
        fixtures.send(fixtures.box(owner, "카톡 박스"), "a", "dQw4w9WgXcQ", "안녕");
        kakao.rejectNextSends(1);

        worker.processDue();

        assertThat(kakao.refreshCalls()).isEqualTo(1);
        assertThat(outboxState()).isEqualTo("SENT/0");
    }

    @Test
    void 갱신까지_거절되면_백오프로_재시도하고_세_번째에_연결을_끊는다() {
        Member owner = kakaoMember("revoked");
        fixtures.send(fixtures.box(owner, "카톡 박스"), "a", "dQw4w9WgXcQ", "안녕");
        kakao.rejectNextSends(100);
        kakao.rejectRefresh(true);

        worker.processDue();
        assertThat(outboxState()).isEqualTo("PENDING/1");
        assertThat(worker.processDue()).isZero();

        clock.advance(Duration.ofMinutes(1).plusSeconds(1));
        worker.processDue();
        assertThat(outboxState()).isEqualTo("PENDING/2");

        clock.advance(Duration.ofMinutes(5).plusSeconds(1));
        worker.processDue();

        assertThat(outboxState()).startsWith("CANCELLED");
        assertThat(count("SELECT COUNT(*) FROM kakao_token")).isZero();
        Member after = members.findById(owner.getId()).orElseThrow();
        assertThat(after.getNotifyChannel()).isEqualTo(NotifyChannel.NONE);
        assertThat(after.getNotifyIssue()).isEqualTo(Member.ISSUE_KAKAO_DISCONNECTED);
    }

    @Test
    void 카카오_연결이_끊기면_인증된_이메일이_있는_회원은_이메일_알림으로_내린다() {
        Member owner = fixtures.memberWithEmail("revoked-email", "revoked@example.com");
        settings.completeKakaoLink(owner.getId(), "fake-code");
        fixtures.send(fixtures.box(owner, "카톡 박스"), "a", "dQw4w9WgXcQ", "안녕");
        kakao.rejectNextSends(100);
        kakao.rejectRefresh(true);

        worker.processDue();
        clock.advance(Duration.ofMinutes(1).plusSeconds(1));
        worker.processDue();
        clock.advance(Duration.ofMinutes(5).plusSeconds(1));
        worker.processDue();

        assertThat(count("SELECT COUNT(*) FROM kakao_token")).isZero();
        Member after = members.findById(owner.getId()).orElseThrow();
        assertThat(after.getNotifyChannel()).isEqualTo(NotifyChannel.EMAIL);
        assertThat(after.getNotifyIssue()).isEqualTo(Member.ISSUE_KAKAO_DISCONNECTED);
    }

    @Test
    void 리프레시_토큰은_만료_30일_전부터_매일_잡이_갱신한다() {
        kakaoMember("refresh-job");

        assertThat(kakaoTokens.refreshExpiring()).isZero();
        clock.advance(Duration.ofDays(31));
        assertThat(kakaoTokens.refreshExpiring()).isEqualTo(1);
        assertThat(kakao.refreshCalls()).isEqualTo(1);
    }

    @Test
    void 토큰_갱신을_카카오가_앱_설정_문제로_거절하면_잡을_실패로_알리고_회원_연결은_그대로_둔다() {
        kakaoMember("refresh-config");
        clock.advance(Duration.ofDays(31));
        kakao.rejectRefreshAsConfig(true);

        assertThatThrownBy(() -> opsJobs.run(Job.KAKAO_REFRESH))
                .isInstanceOf(JobRunner.JobFailedException.class)
                .hasMessageContaining("KOE010");

        assertThat(alerted("job-KAKAO_REFRESH")).isTrue();
        assertThat(count("SELECT COUNT(*) FROM kakao_token")).isEqualTo(1);
        assertThat(count("SELECT fail_count FROM kakao_token")).isZero();

        kakao.rejectRefreshAsConfig(false);
        assertThat(opsJobs.run(Job.KAKAO_REFRESH)).contains(1);
    }

    @Test
    void 새_편지_알림_몫을_다_써도_인증_메일은_남겨_둔_몫으로_보낸다() throws Exception {
        Member owner = fixtures.memberWithEmail("reserved", "reserved@example.com");
        Member newcomer = fixtures.member("newcomer");
        redis.opsForValue().set(budgetKey(), String.valueOf(mailBudget.bulkLimit()));

        fixtures.send(fixtures.box(owner, "붐비는 박스"), "a", "dQw4w9WgXcQ", "하나");
        settings.requestEmailVerification(newcomer.getId(), "newcomer@example.com", "ip-hash");
        worker.processDue();

        // 새 편지 알림은 요약으로 넘어가고, 인증 메일은 남겨 둔 몫으로 바로 나간다.
        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE type = 'LETTER_RECEIVED' AND status = 'SKIPPED_DIGEST'"))
                .isEqualTo(1);
        assertThat(MAIL.getReceivedMessages()).singleElement()
                .satisfies(m -> assertThat(m.getAllRecipients()[0].toString()).isEqualTo("newcomer@example.com"));
        assertThat(alerted("mail-450")).isTrue();
    }

    /** 회귀: 예산이 차면 인증·발신자 알림·신고 결과 메일이 재시도 횟수를 다 써 영구 실패(FAILED)로 끝났다. */
    @Test
    void 예산이_모두_차면_인증_메일은_실패로_세지_않고_다음_정각에_다시_보낸다() throws Exception {
        Member newcomer = fixtures.member("waiting");
        String full = budgetKey();
        redis.opsForValue().set(full, String.valueOf(mailBudget.dailyLimit()));
        settings.requestEmailVerification(newcomer.getId(), "waiting@example.com", "ip-hash");

        worker.processDue();
        assertThat(outboxState()).isEqualTo("PENDING/0");
        assertThat(alerted("mail-full")).isTrue();
        assertThat(worker.processDue()).isZero();

        // 다음 정각을 지나도 그 묶음이 창에 남아 있으면 다시 미룬다. 묶음이 빠지면(여기서는 지워서 흉내 낸다) 보낸다.
        clock.set(MailBudget.nextSlot(clock.instant()).plusSeconds(1));
        worker.processDue();
        assertThat(outboxState()).isEqualTo("PENDING/0");
        redis.delete(full);
        clock.set(MailBudget.nextSlot(clock.instant()).plusSeconds(1));
        worker.processDue();

        assertThat(outboxState()).isEqualTo("SENT/0");
        assertThat(MAIL.getReceivedMessages()).hasSize(1);
    }

    @Test
    void 예산을_기다리다_인증_링크가_만료되면_보내지_않고_취소한다() {
        Member newcomer = fixtures.member("too-late");
        redis.opsForValue().set(budgetKey(), String.valueOf(mailBudget.dailyLimit()));
        settings.requestEmailVerification(newcomer.getId(), "late@example.com", "ip-hash");
        worker.processDue();

        clock.advance(Duration.ofHours(25));
        worker.processDue();

        assertThat(outboxState()).isEqualTo("CANCELLED/0");
        assertThat(jdbc.queryForObject("SELECT payload FROM notification_outbox ORDER BY id DESC LIMIT 1", String.class))
                .isEqualTo("{}");
        assertThat(MAIL.getReceivedMessages()).isEmpty();
    }

    @Test
    void 메일_하루_예산을_넘으면_저녁_요약으로_묶어_한_통만_보낸다() throws Exception {
        Member owner = fixtures.memberWithEmail("busy", "busy@example.com");
        MusicBox morning = fixtures.box(owner, "아침 박스");
        MusicBox night = fixtures.box(owner, "밤 박스");
        String budgetKey = budgetKey();
        redis.opsForValue().set(budgetKey, "450");

        fixtures.send(morning, "a", "dQw4w9WgXcQ", "하나");
        fixtures.send(morning, "b", "9bZkp7q19f0", "둘");
        fixtures.send(night, "c", "kJQP7kiw5Fk", "셋");
        worker.processDue();
        // 아침 박스의 둘째 통은 20분 뒤 모아 알림으로 가고, 그것도 예산이 없어 요약으로 넘어간다.
        clock.advance(Duration.ofMinutes(21));
        worker.processDue();

        assertThat(MAIL.getReceivedMessages()).isEmpty();
        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE status = 'SKIPPED_DIGEST'")).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE type = 'LETTER_BATCH'")).isEqualTo(1);

        // 저녁 21시 요약: 다음 날 예산이 아니라 같은 날 저녁에 한 통으로 묶는다. 예산이 남아 있어야 보낸다.
        clock.set(Times.startOfKstDay(Times.kstDate(clock.instant())).plus(Duration.ofHours(21)));
        redis.delete(budgetKey);
        assertThat(digests.buildDigests()).isEqualTo(1);
        // 묶은 알림은 DIGESTED 로 바뀌어 다시 묶이지 않는다.
        assertThat(digests.buildDigests()).isZero();
        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE status = 'DIGESTED'")).isEqualTo(3);
        worker.processDue();

        assertThat(MAIL.getReceivedMessages()).singleElement().satisfies(m -> {
            assertThat(m.getSubject()).isEqualTo("오늘 도착한 편지 3통");
            assertThat(String.valueOf(m.getContent())).contains("아침 박스: 2통").contains("밤 박스: 1통");
        });
    }

    @Test
    void 요약을_21시_전에_한_번_돌려도_21시_요약이_그_뒤에_쌓인_알림을_보낸다() throws Exception {
        Member owner = fixtures.memberWithEmail("early", "early@example.com");
        MusicBox first = fixtures.box(owner, "첫 박스");
        MusicBox second = fixtures.box(owner, "둘째 박스");
        String full = budgetKey();
        redis.opsForValue().set(full, "450");
        fixtures.send(first, "a", "dQw4w9WgXcQ", "하나");
        worker.processDue();

        kstTime(18, 0);
        assertThat(digests.buildDigests()).isEqualTo(1);
        fixtures.send(second, "b", "9bZkp7q19f0", "둘");
        worker.processDue();
        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE status = 'SKIPPED_DIGEST'")).isEqualTo(1);

        // 예전에는 같은 날짜 키 때문에 21시 요약이 건너뛰어져 둘째 알림이 사라졌다.
        kstTime(21, 0);
        redis.delete(full);
        assertThat(digests.buildDigests()).isEqualTo(1);
        worker.processDue();

        assertThat(MAIL.getReceivedMessages()).hasSize(2);
        String bodies = String.valueOf(MAIL.getReceivedMessages()[0].getContent())
                + String.valueOf(MAIL.getReceivedMessages()[1].getContent());
        assertThat(bodies).contains("첫 박스: 1통").contains("둘째 박스: 1통");
        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE type = 'DIGEST' AND status = 'SENT'"))
                .isEqualTo(2);
    }

    @Test
    void 재시작으로_21시를_놓친_날의_알림도_다음_요약에_들어간다() throws Exception {
        Member owner = fixtures.memberWithEmail("missed", "missed@example.com");
        redis.opsForValue().set(budgetKey(), "450");
        fixtures.send(fixtures.box(owner, "놓친 박스"), "a", "dQw4w9WgXcQ", "하나");
        worker.processDue();

        // 그날 21시 요약은 돌지 않았다(재시작). 다음 날 21시 요약이 전날 것까지 묶는다.
        clock.advance(Duration.ofDays(1));
        kstTime(21, 0);
        assertThat(digests.buildDigests()).isEqualTo(1);
        worker.processDue();

        assertThat(MAIL.getReceivedMessages()).singleElement()
                .satisfies(m -> assertThat(String.valueOf(m.getContent())).contains("놓친 박스: 1통"));
    }

    @Test
    void 기동할_때_오늘_21시_요약을_놓쳤는지_안다() {
        kstTime(20, 59);
        assertThat(opsJobs.digestMissed()).isFalse();

        kstTime(21, 30);
        assertThat(opsJobs.digestMissed()).isTrue();
        opsJobs.run(Job.DIGEST);
        assertThat(opsJobs.digestMissed()).isFalse();

        clock.advance(Duration.ofDays(1));
        assertThat(opsJobs.digestMissed()).isTrue();
    }

    @Test
    void 알림이_1시간에_10번_실패하면_최종_실패_전에_경보한다() {
        Member owner = kakaoMember("flaky");
        for (int i = 0; i < 9; i++) {
            fixtures.send(fixtures.box(owner, "박스 " + i), "s" + i, "dQw4w9WgXcQ", "안녕");
        }
        kakao.failNextSends(100);

        assertThat(worker.processDue()).isEqualTo(9);
        assertThat(alerted("outbox-failed")).isFalse();

        fixtures.send(fixtures.box(owner, "박스 9"), "s9", "dQw4w9WgXcQ", "안녕");
        worker.processDue();

        assertThat(alerted("outbox-failed")).isTrue();
        // 아직 한 건도 최종 실패가 아니다. 예전 기준(최근 1시간에 만든 FAILED 10건)으로는 울릴 수 없었다.
        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE status = 'FAILED'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE status = 'PENDING' AND attempts = 1"))
                .isEqualTo(10);
        // 카카오 장애는 회원 토큰 문제가 아니라 연결 실패로 세지 않는다.
        assertThat(count("SELECT fail_count FROM kakao_token")).isZero();
    }

    @Test
    void 카카오가_앱_설정을_거절하면_첫_번에_경보하고_회원_연결은_그대로_둔다() {
        Member owner = kakaoMember("config");
        fixtures.send(fixtures.box(owner, "카톡 박스"), "a", "dQw4w9WgXcQ", "안녕");
        kakao.forbidNextSends(1);

        worker.processDue();

        assertThat(alerted("kakao-config")).isTrue();
        assertThat(outboxState()).isEqualTo("PENDING/1");
        assertThat(count("SELECT fail_count FROM kakao_token")).isZero();

        clock.advance(Duration.ofMinutes(1).plusSeconds(1));
        worker.processDue();
        assertThat(outboxState()).isEqualTo("SENT/1");
    }

    @Test
    void 여섯_번_모두_실패하면_FAILED로_멈추고_경보한다() {
        Member owner = kakaoMember("down");
        fixtures.send(fixtures.box(owner, "카톡 박스"), "a", "dQw4w9WgXcQ", "안녕");
        kakao.failNextSends(100);

        worker.processDue();
        for (Duration backoff : NotificationOutbox.BACKOFF) {
            assertThat(alerted("outbox-final")).isFalse();
            clock.advance(backoff.plusSeconds(1));
            worker.processDue();
        }

        assertThat(outboxState()).isEqualTo("FAILED/" + NotificationOutbox.MAX_ATTEMPTS);
        assertThat(alerted("outbox-final")).isTrue();
        // 한 건이 8시간에 걸쳐 6번 실패한 것은 1시간 10번 기준에 닿지 않는다.
        assertThat(alerted("outbox-failed")).isFalse();
    }
}
