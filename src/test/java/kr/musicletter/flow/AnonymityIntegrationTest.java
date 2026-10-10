package kr.musicletter.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import kr.musicletter.app.box.BoxService;
import kr.musicletter.app.common.Times;
import kr.musicletter.app.ops.MetricsService;
import kr.musicletter.app.ops.RetentionService;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisCallback;

/**
 * 회원과 익명 발신자가 지표 기록(event_log)으로 이어지지 않는다:
 * 박스 생성 이벤트에는 "편지를 보낸 적 있음" 참·거짓만, 행위자 값은 편지의 발신자 해시와 다른 지표 전용 값,
 * 그 값도 90일 뒤 비운다. 2주 검증 신호(고유 발신자·발신자 → 박스 생성)는 그대로 계산된다.
 */
class AnonymityIntegrationTest extends IntegrationTest {

    @Autowired
    BoxService boxService;

    @Autowired
    MetricsService metrics;

    @Autowired
    RetentionService retention;

    @Test
    void 박스_생성_이벤트에는_발신자_해시를_남기지_않고_발신자_박스_생성_신호는_계산된다() {
        MusicBox box = fixtures.box(fixtures.member("owner"), "받는 박스");
        fixtures.send(box, "sender-1", "dQw4w9WgXcQ", "잘 지내?");
        fixtures.send(box, "sender-2", "9bZkp7q19f0", "안녕");
        // sender-1 브라우저로 로그인한 회원이 박스를 만든다(발신자 → 박스 생성).
        Member converted = fixtures.member("converted");
        boxService.create(converted.getId(), "내 박스", null, null, fixtures.tokenHash("sender-1"));

        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'BOX_CREATED'")).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'BOX_CREATED' AND actor_hash IS NOT NULL"))
                .isZero();
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'BOX_CREATED' AND member_id = ? "
                + "AND JSON_UNQUOTE(JSON_EXTRACT(meta, '$.from_letter')) = 'true'", converted.getId())).isEqualTo(1);
        // 회원 ID와 행위자 값이 함께 있는 행은 하나도 없다.
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE member_id IS NOT NULL AND actor_hash IS NOT NULL"))
                .isZero();

        LocalDate today = Times.kstDate(clock.instant());
        Map<String, Long> day = metrics.countDay(today);
        assertThat(day.get("boxes_created_from_letter")).isEqualTo(1);
        assertThat(day.get("senders_unique")).isEqualTo(2);
        MetricsService.Signal signal = metrics.signals(today.minusDays(13), today).stream()
                .filter(s -> s.name().equals("발신자 → 박스 생성")).findFirst().orElseThrow();
        assertThat(signal.numerator()).isEqualTo(1);
        assertThat(signal.denominator()).isEqualTo(2);
    }

    @Test
    void 이벤트의_행위자_값은_편지의_발신자_해시와_다르고_며칠에_걸쳐도_같은_사람은_한_번_센다() {
        Member owner = fixtures.member("owner");
        MusicBox first = fixtures.box(owner, "첫 박스");
        MusicBox second = fixtures.box(owner, "둘째 박스");
        fixtures.send(first, "sender-1", "dQw4w9WgXcQ", "월요일 편지");
        clock.advance(Duration.ofDays(4));
        // 발신 제한 키의 만료는 실제 시간이라 시계만 넘겨서는 풀리지 않는다.
        redis.execute((RedisCallback<Void>) connection -> {
            connection.serverCommands().flushDb();
            return null;
        });
        fixtures.send(second, "sender-1", "9bZkp7q19f0", "금요일 편지");

        List<String> actors = jdbc.queryForList(
                "SELECT DISTINCT actor_hash FROM event_log WHERE type = 'LETTER_SENT'", String.class);
        assertThat(actors).hasSize(1);
        assertThat(actors.getFirst()).hasSize(64).isNotEqualTo(fixtures.tokenHash("sender-1"));
        // 편지·차단 표의 발신자 해시로는 지표 행을 찾을 수 없다.
        assertThat(count("SELECT COUNT(*) FROM event_log e JOIN letter l ON l.sender_token_hash = e.actor_hash"))
                .isZero();

        // 날짜마다 바뀌는 값이면 2주 신호의 고유 발신자가 2로 부풀어 오른다.
        LocalDate today = Times.kstDate(clock.instant());
        Map<String, Long> twoWeeks = metrics.count(Times.startOfKstDay(today.minusDays(13)),
                Times.startOfKstDay(today.plusDays(1)));
        assertThat(twoWeeks.get("letters_sent")).isEqualTo(2);
        assertThat(twoWeeks.get("senders_unique")).isEqualTo(1);
    }

    @Test
    void 행위자_값은_90일이_지나면_비우고_이벤트_행은_남긴다() {
        MusicBox box = fixtures.box(fixtures.member("owner"), "박스");
        fixtures.send(box, "sender-1", "dQw4w9WgXcQ", "오래된 편지");
        long events = count("SELECT COUNT(*) FROM event_log");
        long withActor = count("SELECT COUNT(*) FROM event_log WHERE actor_hash IS NOT NULL");
        assertThat(withActor).isPositive();

        clock.advance(Duration.ofDays(89));
        fixtures.send(fixtures.box(fixtures.member("owner-2"), "새 박스"), "sender-2", "9bZkp7q19f0", "새 편지");
        assertThat(retention.run().get("event_actors_cleared")).isZero();

        clock.advance(Duration.ofDays(2));
        assertThat(retention.run().get("event_actors_cleared")).isEqualTo((int) withActor);
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE created_at < ? AND actor_hash IS NOT NULL",
                java.sql.Timestamp.from(clock.instant().minus(Duration.ofDays(90))))).isZero();
        // 90일 안의 편지(sender-2)는 그대로, 행 자체는 1년 보관이라 지우지 않는다.
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'LETTER_SENT' AND actor_hash IS NOT NULL"))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM event_log")).isGreaterThan(events);
    }

    @Test
    void 주인이_자기_박스를_볼_때와_카드_저장_비콘에는_행위자_값을_남기지_않는다() throws Exception {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "내 박스");

        // 주인이 자기 박스 보내기 화면을 연다: 방문으로 세지 않는다.
        Cookie sid = mvc.perform(get("/api/boxes/" + box.getSlug()).with(authentication(fixtures.auth(owner))))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie("ml_sid");
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type IN ('BOX_VIEW', 'SEND_PAGE_VIEW')")).isZero();

        // 같은 브라우저로 카드 저장: 박스(→ 주인)와 발신자 값이 한 행에 남지 않는다.
        mvc.perform(post("/api/events").param("type", "CARD_SAVED").param("box", box.getSlug()).param("kind", "letter")
                .cookie(sid)).andExpect(status().isNoContent());
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'CARD_SAVED' AND box_id = ? AND actor_hash IS NULL",
                box.getId())).isEqualTo(1);

        // 다른 방문자는 그대로 센다.
        mvc.perform(get("/api/boxes/" + box.getSlug())).andExpect(status().isOk());
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'BOX_VIEW' AND actor_hash IS NOT NULL"))
                .isEqualTo(1);
    }
}
