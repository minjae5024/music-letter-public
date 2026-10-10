package kr.musicletter.app.notify;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.mail.AuthenticationFailedException;
import kr.musicletter.infra.kakao.KakaoApi;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;

/** 설정 문제로 보이는 발송 실패는 재시도를 기다리지 않고 첫 번에 경보한다(OutboxWorker.configProblem). */
class OutboxWorkerConfigProblemTest {

    @Test
    void 메일_로그인_거절은_감싸져_있어도_설정_문제로_본다() {
        assertThat(OutboxWorker.configProblem(new MailAuthenticationException("535 bad credentials"))).isEqualTo("mail-auth");
        assertThat(OutboxWorker.configProblem(new MailSendException("send failed",
                new AuthenticationFailedException("535")))).isEqualTo("mail-auth");
    }

    @Test
    void 카카오_앱_설정_거절은_설정_문제이고_장애와_회원_토큰_거절은_아니다() {
        assertThat(OutboxWorker.configProblem(new KakaoApi.ConfigurationException("kakao status 403")))
                .isEqualTo("kakao-config");
        assertThat(OutboxWorker.configProblem(new KakaoApi.ApiException("kakao status 503"))).isNull();
        assertThat(OutboxWorker.configProblem(new KakaoApi.ApiException("kakao unauthorized after refresh"))).isNull();
        assertThat(OutboxWorker.configProblem(new MailSendException("connection refused"))).isNull();
    }
}
