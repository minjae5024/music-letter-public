package kr.musicletter.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class MemberNotifyChannelTest {

    private static final Instant NOW = Instant.parse("2026-10-29T00:00:00Z");

    private static Member kakaoMemberWithVerifiedEmail() {
        Member m = Member.signUp(Provider.GOOGLE, "g1", "g1@example.com", true, Role.MEMBER, NOW);
        m.changeNotifyChannel(NotifyChannel.KAKAO, NOW);
        return m;
    }

    @Test
    void 카카오가_끊기면_인증된_이메일로_내리되_메일이_꺼져_있으면_받지_않음으로_내린다() {
        Member mailOn = kakaoMemberWithVerifiedEmail();
        mailOn.downgradeNotifyChannel(Member.ISSUE_KAKAO_DISCONNECTED, NOW, true);
        assertThat(mailOn.getNotifyChannel()).isEqualTo(NotifyChannel.EMAIL);

        Member mailOff = kakaoMemberWithVerifiedEmail();
        mailOff.downgradeNotifyChannel(Member.ISSUE_KAKAO_DISCONNECTED, NOW, false);
        assertThat(mailOff.getNotifyChannel()).isEqualTo(NotifyChannel.NONE);
        assertThat(mailOff.getNotifyIssue()).isEqualTo(Member.ISSUE_KAKAO_DISCONNECTED);
        // 주소는 지우지 않는다(메일을 다시 켜거나 본인이 알림 설정에서 지운다).
        assertThat(mailOff.getEmail()).isEqualTo("g1@example.com");
    }
}
