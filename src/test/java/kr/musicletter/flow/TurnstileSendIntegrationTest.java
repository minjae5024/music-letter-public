package kr.musicletter.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import kr.musicletter.app.common.Exceptions.RateLimitedException;
import kr.musicletter.app.common.Exceptions.UserFacingException;
import kr.musicletter.app.letter.SendLetterService;
import kr.musicletter.app.letter.SendLetterService.SendCommand;
import kr.musicletter.app.letter.SendLetterService.SendOutcome;
import kr.musicletter.domain.LetterSource;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.infra.crypto.Hashing;
import kr.musicletter.support.IntegrationTest;
import kr.musicletter.support.ScriptedTurnstileVerifier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 봇 확인(Turnstile): 새 발신자 토큰·한도 근접·IP 제한일 때만 확인 토큰을 요구하고, 통과하면 IP 제한만 풀어 준다.
 * 키가 없으면(기본) 예전처럼 확인 없이 보낸다. Cloudflare 대신 ScriptedTurnstileVerifier 를 쓴다.
 */
class TurnstileSendIntegrationTest extends IntegrationTest {

    private static final String PASS = ScriptedTurnstileVerifier.PASS;

    @Autowired
    SendLetterService sender;

    @Autowired
    Hashing hashing;

    @Autowired
    ScriptedTurnstileVerifier turnstile;

    @BeforeEach
    @AfterEach
    void turnstileOff() {
        turnstile.reset();
    }

    private SendOutcome send(MusicBox box, String rawToken, String ip, String turnstileToken, String submitKey) {
        return sender.send(new SendCommand(box.getSlug(), submitKey, LetterSource.TEXT, "밤편지", "아이유", null, null,
                "보낸다 " + UUID.randomUUID().toString().substring(0, 8), false, null, hashing.senderToken(rawToken),
                hashing.ip(ip), "JUnit", ip, turnstileToken));
    }

    private SendOutcome send(MusicBox box, String rawToken, String ip, String turnstileToken) {
        return send(box, rawToken, ip, turnstileToken, UUID.randomUUID().toString());
    }

    private static void assertRequired(UserFacingException e) {
        assertThat(e.code()).isEqualTo("TURNSTILE_REQUIRED");
        assertThat(e.status()).isEqualTo(HttpStatus.PRECONDITION_REQUIRED);
    }

    /** 쿨다운(10초)은 Redis 만료라 시계를 밀어도 풀리지 않아 직접 지운다. */
    private void cooldownOver(String rawToken) {
        redis.delete("ml:rl:tok:" + hashing.senderToken(rawToken) + ":cd");
    }

    /** 확인이 꺼진 동안 같은 IP 에서 서로 다른 발신자로 n통 보낸다(IP 분당 10회를 넘지 않게 시계를 민다). */
    private void fillFromIp(MusicBox box, String ip, int n) {
        for (int i = 0; i < n; i++) {
            if (i > 0 && i % 9 == 0) {
                clock.advance(Duration.ofMinutes(1));
            }
            send(box, "filler-" + i, ip, null);
        }
        clock.advance(Duration.ofMinutes(1));
    }

    @Test
    void 키가_없으면_새_발신자도_확인_없이_보낸다() {
        MusicBox box = fixtures.box(fixtures.member("owner"), "박스");

        assertThat(send(box, "new-sender", "198.51.100.1", null).seq()).isEqualTo(1);
        assertThat(turnstile.calls()).isZero();
    }

    @Test
    void 새_발신자_토큰은_확인을_요구하고_통과하면_같은_제출_키로_한_통만_저장한다() {
        MusicBox box = fixtures.box(fixtures.member("owner"), "박스");
        turnstile.enable();
        String key = UUID.randomUUID().toString();

        assertThatThrownBy(() -> send(box, "new-sender", "198.51.100.1", null, key))
                .isInstanceOfSatisfying(UserFacingException.class, TurnstileSendIntegrationTest::assertRequired);
        assertThat(count("SELECT COUNT(*) FROM letter")).isZero();

        SendOutcome first = send(box, "new-sender", "198.51.100.1", PASS + "-1", key);
        assertThat(first.seq()).isEqualTo(1);
        assertThat(turnstile.remoteIps()).containsExactly("198.51.100.1");
        // 같은 제출 키를 다시 보내면(응답을 못 받은 재시도) 확인 없이 같은 편지를 돌려준다.
        assertThat(send(box, "new-sender", "198.51.100.1", null, key).letterPublicId()).isEqualTo(first.letterPublicId());

        // 한 번 통과한 발신자는 다음부터 묻지 않는다.
        cooldownOver("new-sender");
        assertThat(send(box, "new-sender", "198.51.100.1", null).seq()).isEqualTo(2);
        assertThat(turnstile.calls()).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM letter")).isEqualTo(2);
    }

    @Test
    void 거절된_토큰과_이미_쓴_토큰은_TURNSTILE_FAILED다() {
        MusicBox box = fixtures.box(fixtures.member("owner"), "박스");
        turnstile.enable();
        send(box, "first", "198.51.100.1", PASS + "-once");

        assertThatThrownBy(() -> send(box, "second", "198.51.100.2", "forged"))
                .isInstanceOfSatisfying(UserFacingException.class, e -> {
                    assertThat(e.code()).isEqualTo("TURNSTILE_FAILED");
                    assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
                });
        assertThatThrownBy(() -> send(box, "second", "198.51.100.2", PASS + "-once"))
                .isInstanceOfSatisfying(UserFacingException.class, e -> assertThat(e.code()).isEqualTo("TURNSTILE_FAILED"));
        assertThat(count("SELECT COUNT(*) FROM letter")).isEqualTo(1);
    }

    @Test
    void IP_제한에_걸려도_확인을_통과하면_보내고_보낼_때마다_다시_확인한다() {
        MusicBox box = fixtures.box(fixtures.member("owner"), "박스");
        fillFromIp(box, "203.0.113.9", 20); // IP→박스 하루 20통
        assertThatThrownBy(() -> send(box, "cafe-guest", "203.0.113.9", null))
                .isInstanceOf(RateLimitedException.class); // 확인이 꺼져 있으면 예전처럼 429

        turnstile.enable();
        assertThatThrownBy(() -> send(box, "cafe-guest", "203.0.113.9", null))
                .isInstanceOfSatisfying(UserFacingException.class, TurnstileSendIntegrationTest::assertRequired);
        assertThat(send(box, "cafe-guest", "203.0.113.9", PASS + "-a").seq()).isEqualTo(21);

        // 확인을 통과한 적 있는 발신자라도 IP 제한에 걸린 동안은 보낼 때마다 확인한다.
        cooldownOver("cafe-guest");
        assertThatThrownBy(() -> send(box, "cafe-guest", "203.0.113.9", null))
                .isInstanceOfSatisfying(UserFacingException.class, TurnstileSendIntegrationTest::assertRequired);
        assertThat(send(box, "cafe-guest", "203.0.113.9", PASS + "-b").seq()).isEqualTo(22);
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'RATE_LIMITED' AND meta->>'$.turnstile' = 'required'"))
                .isEqualTo(2);

        // Cloudflare 에 묻지 못하면 IP 제한은 풀지 않는다(확인이 없던 때와 같다).
        cooldownOver("cafe-guest");
        assertThatThrownBy(() -> send(box, "cafe-guest", "203.0.113.9", ScriptedTurnstileVerifier.UNAVAILABLE_TOKEN))
                .isInstanceOfSatisfying(RateLimitedException.class, e -> assertThat(e.rule()).isEqualTo("IP_BOX_DAILY"));
    }

    @Test
    void Cloudflare에_묻지_못하면_새_발신자는_확인_없이_보낸다() {
        MusicBox box = fixtures.box(fixtures.member("owner"), "박스");
        turnstile.enable();

        assertThat(send(box, "new-sender", "198.51.100.1", ScriptedTurnstileVerifier.UNAVAILABLE_TOKEN).seq()).isEqualTo(1);
        // 통과한 것은 아니므로 기억하지 않는다.
        cooldownOver("new-sender");
        assertThatThrownBy(() -> send(box, "new-sender", "198.51.100.1", null))
                .isInstanceOfSatisfying(UserFacingException.class, TurnstileSendIntegrationTest::assertRequired);
    }

    @Test
    void IP_박스_한도의_절반에_닿으면_확인을_통과한_발신자에게도_다시_묻는다() {
        MusicBox box = fixtures.box(fixtures.member("owner"), "박스");
        turnstile.enable();
        send(box, "regular", "203.0.113.9", PASS + "-0");
        turnstile.reset();
        fillFromIp(box, "203.0.113.9", 9); // 이 IP 에서 10통
        turnstile.enable();
        cooldownOver("regular");

        assertThatThrownBy(() -> send(box, "regular", "203.0.113.9", null))
                .isInstanceOfSatisfying(UserFacingException.class, TurnstileSendIntegrationTest::assertRequired);
        assertThat(send(box, "regular", "203.0.113.9", PASS + "-1").seq()).isEqualTo(11);
        // 다른 IP 에서는 묻지 않는다.
        cooldownOver("regular");
        assertThat(send(box, "regular", "198.51.100.1", null).seq()).isEqualTo(12);
    }

    @Test
    void 쿠키_기준_발신자_한도는_확인을_통과해도_풀리지_않고_확인을_묻지도_않는다() {
        MusicBox box = fixtures.box(fixtures.member("owner"), "박스");
        for (int i = 0; i < 5; i++) {
            send(box, "heavy", "198.51.100." + (10 + i), null);
            cooldownOver("heavy");
        }
        turnstile.enable();

        assertThatThrownBy(() -> send(box, "heavy", "198.51.100.99", PASS + "-x"))
                .isInstanceOfSatisfying(RateLimitedException.class, e -> assertThat(e.rule()).isEqualTo("SENDER_BOX_DAILY"));
        assertThat(turnstile.calls()).isZero();
    }

    @Test
    void 화면_API는_428과_코드를_돌려주고_토큰을_실어_다시_보내면_저장한다() throws Exception {
        MusicBox box = fixtures.box(fixtures.member("owner"), "박스");
        turnstile.enable();
        MvcResult session = mvc.perform(get("/api/session"))
                .andExpect(content().string(containsString("\"turnstileSiteKey\":null"))) // 키가 없는 설정
                .andReturn();
        Cookie xsrf = session.getResponse().getCookie("ML_XSRF");
        Matcher m = Pattern.compile("\"csrfToken\":\"([^\"]+)\"").matcher(session.getResponse().getContentAsString());
        assertThat(m.find()).isTrue();
        Cookie sid = mvc.perform(get("/api/boxes/" + box.getSlug())).andReturn().getResponse().getCookie("ml_sid");
        String key = UUID.randomUUID().toString();
        String body = "{\"submitKey\":\"" + key + "\",\"source\":\"TEXT\",\"songTitle\":\"밤편지\",\"songArtist\":\"아이유\","
                + "\"message\":\"자기 전에 들어 봐\",\"showNickname\":false,\"turnstileToken\":\"%s\"}";

        mvc.perform(post("/api/boxes/" + box.getSlug() + "/letters").cookie(sid, xsrf).header("X-XSRF-TOKEN", m.group(1))
                        .contentType(MediaType.APPLICATION_JSON).content(body.formatted("")))
                .andExpect(status().is(428))
                .andExpect(jsonPath("$.code").value("TURNSTILE_REQUIRED"))
                .andExpect(jsonPath("$.message").value(SendLetterService.TURNSTILE_REQUIRED_MESSAGE));
        mvc.perform(post("/api/boxes/" + box.getSlug() + "/letters").cookie(sid, xsrf).header("X-XSRF-TOKEN", m.group(1))
                        .contentType(MediaType.APPLICATION_JSON).content(body.formatted(PASS + "-web")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seq").value(1));
        assertThat(turnstile.remoteIps()).containsExactly("127.0.0.1");
        assertThat(count("SELECT COUNT(*) FROM letter")).isEqualTo(1);
    }
}
