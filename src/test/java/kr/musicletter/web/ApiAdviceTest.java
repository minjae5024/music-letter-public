package kr.musicletter.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import kr.musicletter.app.ops.InfraFailureMonitor;
import kr.musicletter.infra.discord.DiscordNotifier;
import kr.musicletter.support.MutableClock;
import kr.musicletter.web.api.ApiAdvice;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

class ApiAdviceTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-10-11T00:00:00Z"));
    private final List<String> posted = new CopyOnWriteArrayList<>();
    private final ApiAdvice advice = new ApiAdvice(new InfraFailureMonitor(
            new DiscordNotifier(posted::add, null, false, clock), null, null, clock));

    @Test
    void 낡은_버전으로_쓰려던_요청은_500_대신_409로_다시_하게_한다() {
        var response = advice.staleWrite(new ObjectOptimisticLockingFailureException("MusicBox", 1L));

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody()).containsEntry("code", "CONFLICT")
                .containsEntry("message", "다른 곳에서 먼저 바뀌었어요. 새로고침한 뒤 다시 해 주세요.");
    }

    @Test
    void DB_연결_실패로_난_500이_이어지면_장애로_알린다() {
        for (int i = 0; i < 5; i++) {
            assertThat(advice.unexpected(new CannotGetJdbcConnectionException("pool")).getStatusCode().value())
                    .isEqualTo(500);
            clock.advance(Duration.ofSeconds(1));
        }
        advice.unexpected(new IllegalStateException("bug"));

        assertThat(posted).singleElement().asString().startsWith("[경고] DB(MySQL) 장애");
    }
}
