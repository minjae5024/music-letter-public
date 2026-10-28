package kr.musicletter.infra.mail;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class DisabledMailGatewayTest {

    @Test
    void 불리면_보낸_것처럼_끝내지_않고_던진다() {
        // OutboxWorker 가 EMAIL 행을 먼저 취소하므로 불리지 않아야 한다. 불리면 조용히 SENT 가 되는 대신 실패로 드러난다.
        assertThatThrownBy(() -> new DisabledMailGateway().send("a@example.com", "제목", "본문"))
                .isInstanceOf(IllegalStateException.class).hasMessage("mail disabled");
    }
}
