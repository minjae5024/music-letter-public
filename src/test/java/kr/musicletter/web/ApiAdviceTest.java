package kr.musicletter.web;

import static org.assertj.core.api.Assertions.assertThat;

import kr.musicletter.web.api.ApiAdvice;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

class ApiAdviceTest {

    @Test
    void 낡은_버전으로_쓰려던_요청은_500_대신_409로_다시_하게_한다() {
        var response = new ApiAdvice().staleWrite(new ObjectOptimisticLockingFailureException("MusicBox", 1L));

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody()).containsEntry("code", "CONFLICT")
                .containsEntry("message", "다른 곳에서 먼저 바뀌었어요. 새로고침한 뒤 다시 해 주세요.");
    }
}
