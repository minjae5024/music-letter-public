package kr.musicletter.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.Map;
import kr.musicletter.app.account.AccountService;
import kr.musicletter.app.account.NotificationSettingsService;
import kr.musicletter.app.notify.OutboxWorker;
import kr.musicletter.app.ops.JobRunner;
import kr.musicletter.app.ops.JobRunner.Job;
import kr.musicletter.app.ops.OpsJobs;
import kr.musicletter.domain.KakaoUnlinkRetry;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.domain.NotifyChannel;
import kr.musicletter.infra.persistence.MemberRepository;
import kr.musicletter.support.IntegrationTest;
import kr.musicletter.support.ScriptedKakaoApi;
import kr.musicletter.support.TestInfra;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 탈퇴 때 카카오 연결 끊기(실패하면 재시도 표와 매시 잡), 알림 해제 때 talk_message 동의 철회,
 * 탈퇴 회원의 알림 기록 비우기. 가짜 카카오는 끊기·철회 호출을 기록한다(토큰 끊기 "token", 어드민 키 "admin:{번호}").
 */
class KakaoUnlinkIntegrationTest extends IntegrationTest {

    /** 알림 연결(가짜 카카오)이 돌려주는 카카오 회원번호. */
    private static final String LINKED_KAKAO_ID = "fake-kakao-user";

    @Autowired
    ScriptedKakaoApi kakao;

    @Autowired
    AccountService accounts;

    @Autowired
    NotificationSettingsService settings;

    @Autowired
    OpsJobs opsJobs;

    @Autowired
    OutboxWorker worker;

    @Autowired
    MemberRepository members;

    @BeforeEach
    void resetKakao() {
        kakao.reset();
    }

    private Member googleMemberWithKakaoNotify(String userId) {
        Member m = fixtures.memberWithEmail(userId, userId + "@example.com");
        settings.completeKakaoLink(m.getId(), "fake-code");
        return m;
    }

    private long retryRows() {
        return count("SELECT COUNT(*) FROM kakao_unlink_retry");
    }

    private boolean alerted(String key) {
        return Boolean.TRUE.equals(redis.hasKey("ml:alert:" + key));
    }

    @Test
    void 카카오_로그인_회원이_탈퇴하면_어드민_키로_연결을_끊고_재시도_행을_남기지_않는다() {
        Member m = fixtures.member("1001");

        accounts.deleteAccount(m.getId());

        assertThat(kakao.unlinkCalls()).containsExactly("admin:1001");
        assertThat(count("SELECT COUNT(*) FROM member")).isZero();
        assertThat(retryRows()).isZero();
    }

    @Test
    void 알림용_토큰이_있으면_그_토큰으로_끊고_로그인_계정이_다르면_둘_다_끊는다() {
        Member google = googleMemberWithKakaoNotify("g1");
        accounts.deleteAccount(google.getId());
        assertThat(kakao.unlinkCalls()).containsExactly("token");

        kakao.reset();
        Member kakaoLogin = fixtures.member("1002");
        settings.completeKakaoLink(kakaoLogin.getId(), "fake-code");
        accounts.deleteAccount(kakaoLogin.getId());
        assertThat(kakao.unlinkCalls()).containsExactly("admin:1002", "token");
        assertThat(retryRows()).isZero();
    }

    @Test
    void 저장된_토큰이_거절되면_어드민_키로_끊는다() {
        Member google = googleMemberWithKakaoNotify("g1");
        kakao.rejectTokenUnlink(true);

        accounts.deleteAccount(google.getId());

        assertThat(kakao.unlinkCalls()).containsExactly("admin:" + LINKED_KAKAO_ID);
        assertThat(retryRows()).isZero();
    }

    @Test
    void 같은_카카오_계정으로_알림을_받는_다른_회원이_있으면_끊지_않는다() {
        Member leaving = googleMemberWithKakaoNotify("g1");
        googleMemberWithKakaoNotify("g2");

        accounts.deleteAccount(leaving.getId());

        assertThat(kakao.unlinkCalls()).isEmpty();
        assertThat(retryRows()).isZero();
    }

    @Test
    void 연결_끊기가_실패해도_탈퇴는_끝나고_재시도_잡이_다시_끊어_행을_지운다() {
        Member m = fixtures.member("1003");
        kakao.failNextUnlinks(1);

        accounts.deleteAccount(m.getId());

        assertThat(count("SELECT COUNT(*) FROM member")).isZero();
        assertThat(kakao.unlinkCalls()).isEmpty();
        // 카카오 회원번호만 남기고 1시간 뒤 다시 끊는다.
        assertThat(count("SELECT COUNT(*) FROM kakao_unlink_retry WHERE kakao_user_id = '1003' AND attempts = 1 "
                + "AND next_attempt_at = ? AND last_error LIKE '%503%'",
                Timestamp.from(TestInfra.START.plus(Duration.ofHours(1))))).isEqualTo(1);

        // 차례가 오기 전에는 건드리지 않는다.
        assertThat(opsJobs.run(Job.KAKAO_UNLINK)).contains(Map.of("unlinked", 0, "skipped", 0, "failed", 0, "expired", 0));

        clock.advance(Duration.ofHours(1));
        assertThat(opsJobs.run(Job.KAKAO_UNLINK)).contains(Map.of("unlinked", 1, "skipped", 0, "failed", 0, "expired", 0));
        assertThat(kakao.unlinkCalls()).containsExactly("admin:1003");
        assertThat(retryRows()).isZero();
    }

    @Test
    void 어드민_키가_없으면_경보하고_잡을_실패로_올리며_행은_7일_뒤에_지운다() {
        Member m = fixtures.member("1004");
        kakao.rejectAdminKey(true);

        accounts.deleteAccount(m.getId());

        assertThat(count("SELECT COUNT(*) FROM member")).isZero();
        assertThat(alerted("kakao-unlink-config")).isTrue();
        assertThat(count("SELECT attempts FROM kakao_unlink_retry")).isEqualTo(1);

        clock.advance(Duration.ofHours(1));
        assertThatThrownBy(() -> opsJobs.run(Job.KAKAO_UNLINK))
                .isInstanceOf(JobRunner.JobFailedException.class)
                .hasMessageContaining("ML_KAKAO_ADMIN_KEY")
                .hasMessageNotContaining("1004");
        assertThat(alerted("job-KAKAO_UNLINK")).isTrue();
        assertThat(count("SELECT attempts FROM kakao_unlink_retry")).isEqualTo(2);

        clock.advance(KakaoUnlinkRetry.KEEP);
        assertThat(opsJobs.run(Job.KAKAO_UNLINK)).contains(Map.of("unlinked", 0, "skipped", 0, "failed", 0, "expired", 1));
        assertThat(retryRows()).isZero();
    }

    @Test
    void 여덟_번_모두_실패하면_재시도를_멈추고_행을_지운다() {
        Member m = fixtures.member("1005");
        kakao.failNextUnlinks(100);
        accounts.deleteAccount(m.getId());

        for (Duration wait : KakaoUnlinkRetry.BACKOFF) {
            assertThat(retryRows()).isEqualTo(1);
            clock.advance(wait);
            opsJobs.run(Job.KAKAO_UNLINK);
        }

        assertThat(retryRows()).isZero();
        assertThat(alerted("kakao-unlink-gave-up")).isTrue();
        // 첫 시도부터 마지막 시도까지 7일(보관 상한) 안이다.
        assertThat(KakaoUnlinkRetry.BACKOFF.stream().reduce(Duration.ZERO, Duration::plus))
                .isLessThan(KakaoUnlinkRetry.KEEP);
    }

    @Test
    void 같은_카카오_계정으로_다시_가입했으면_끊지_않고_행만_지운다() {
        Member m = fixtures.member("1006");
        kakao.failNextUnlinks(1);
        accounts.deleteAccount(m.getId());
        fixtures.member("1006");

        clock.advance(Duration.ofHours(1));
        assertThat(opsJobs.run(Job.KAKAO_UNLINK)).contains(Map.of("unlinked", 0, "skipped", 1, "failed", 0, "expired", 0));
        assertThat(kakao.unlinkCalls()).isEmpty();
        assertThat(retryRows()).isZero();
    }

    @Test
    void 카카오_알림을_해제하면_talk_message_동의를_철회한다() {
        Member m = googleMemberWithKakaoNotify("g1");

        settings.unlinkKakao(m.getId());

        assertThat(kakao.unlinkCalls()).containsExactly("revoke:" + NotificationSettingsService.KAKAO_SCOPE);
        assertThat(count("SELECT COUNT(*) FROM kakao_token")).isZero();
        assertThat(members.findById(m.getId()).orElseThrow().getNotifyChannel()).isEqualTo(NotifyChannel.EMAIL);
    }

    @Test
    void 동의_철회가_실패해도_알림_해제는_끝난다() {
        Member m = googleMemberWithKakaoNotify("g1");
        kakao.failRevoke(true);

        settings.unlinkKakao(m.getId());

        assertThat(count("SELECT COUNT(*) FROM kakao_token")).isZero();
        assertThat(members.findById(m.getId()).orElseThrow().getNotifyChannel()).isEqualTo(NotifyChannel.EMAIL);
    }

    @Test
    void 같은_카카오_계정으로_알림을_받는_다른_회원이_있으면_동의를_철회하지_않는다() {
        Member m = googleMemberWithKakaoNotify("g1");
        googleMemberWithKakaoNotify("g2");

        settings.unlinkKakao(m.getId());

        assertThat(kakao.unlinkCalls()).isEmpty();
        assertThat(count("SELECT COUNT(*) FROM kakao_token")).isEqualTo(1);
    }

    @Test
    void 탈퇴하면_그_회원의_알림_기록에서_받는_주소와_내용을_비우고_남은_알림을_취소한다() throws Exception {
        Member owner = fixtures.memberWithEmail("leaving", "leaving@example.com");
        MusicBox box = fixtures.box(owner, "떠나는 박스");
        fixtures.send(box, "a", "dQw4w9WgXcQ", "첫 편지");
        assertThat(worker.processDue()).isEqualTo(1);
        fixtures.send(box, "b", "9bZkp7q19f0", "이어서 온 편지");
        settings.requestEmailVerification(owner.getId(), "new@example.com", "ip-hash");
        // 메일 한도로 저녁 요약을 기다리는 알림.
        jdbc.update("UPDATE notification_outbox SET status = 'SKIPPED_DIGEST' WHERE member_id = ? AND status = 'PENDING' "
                + "AND type <> 'EMAIL_VERIFY'", owner.getId());
        Member other = fixtures.memberWithEmail("staying", "staying@example.com");
        fixtures.send(fixtures.box(other, "남는 박스"), "c", "dQw4w9WgXcQ", "남는 편지");
        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE member_id = ?", owner.getId())).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE member_id = ? AND recipient IS NOT NULL",
                owner.getId())).isEqualTo(1);

        accounts.deleteAccount(owner.getId());

        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE member_id = ? "
                + "AND (recipient IS NOT NULL OR JSON_LENGTH(payload) > 0)", owner.getId())).isZero();
        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE member_id = ? "
                + "AND status IN ('PENDING', 'SKIPPED_DIGEST')", owner.getId())).isZero();
        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE member_id = ? AND status = 'SENT'",
                owner.getId())).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE member_id = ? AND JSON_LENGTH(payload) > 0",
                other.getId())).isEqualTo(1);

        int mailsBefore = MAIL.getReceivedMessages().length;
        worker.processDue();
        assertThat(MAIL.getReceivedMessages()).hasSize(mailsBefore + 1);
        assertThat(MAIL.getReceivedMessages()[mailsBefore].getAllRecipients()[0].toString())
                .isEqualTo("staying@example.com");
    }
}
