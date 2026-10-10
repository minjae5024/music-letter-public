package kr.musicletter.infra.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class CryptoTest {

    private static final String KEY = "test-only-key-material-0123456789abcdef";
    private static final String OTHER_KEY = "test-only-other-key-material-0123456789";
    private static final Instant NOW = Instant.parse("2026-10-05T03:00:00Z");

    @Test
    void 토큰_암호화는_되돌릴_수_있고_매번_다른_암호문() {
        TokenCipher cipher = new TokenCipher(KEY);

        byte[] a = cipher.encrypt("kakao-access-token-값");
        byte[] b = cipher.encrypt("kakao-access-token-값");

        assertThat(cipher.decrypt(a)).isEqualTo("kakao-access-token-값");
        assertThat(a).isNotEqualTo(b);
    }

    @Test
    void 다른_키나_변조된_암호문은_풀지_못한다() {
        byte[] stored = new TokenCipher(KEY).encrypt("secret");

        assertThatThrownBy(() -> new TokenCipher(OTHER_KEY).decrypt(stored)).isInstanceOf(IllegalStateException.class);
        byte[] tampered = Arrays.copyOf(stored, stored.length);
        tampered[tampered.length - 1] ^= 1;
        assertThatThrownBy(() -> new TokenCipher(KEY).decrypt(tampered)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new TokenCipher(KEY).decrypt(new byte[5]))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 짧은_키는_거부한다() {
        assertThatThrownBy(() -> new TokenCipher("short")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SignedValueCodec(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Hashing("x".repeat(31))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 발신자_쿠키는_서명을_검증한다() {
        SignedValueCodec codec = new SignedValueCodec(KEY);
        SignedValueCodec.SenderToken token = codec.issueSenderToken();

        assertThat(codec.verifySenderToken(token.cookieValue())).contains(token.rawToken());
        assertThat(token.cookieValue().length()).isLessThanOrEqualTo(64);

        String forged = token.rawToken() + "." + "AAAAAAAAAAAAAAAAAAAAAA";
        assertThat(codec.verifySenderToken(forged)).isEmpty();
        assertThat(new SignedValueCodec(OTHER_KEY).verifySenderToken(token.cookieValue())).isEmpty();
        assertThat(codec.verifySenderToken(null)).isEmpty();
        assertThat(codec.verifySenderToken("no-dot")).isEmpty();
        assertThat(codec.verifySenderToken(".abc")).isEmpty();
        assertThat(codec.verifySenderToken("abc.")).isEmpty();
        assertThat(codec.verifySenderToken("abc.%%%")).isEmpty();
    }

    @Test
    void 만료_서명_토큰() {
        SignedValueCodec codec = new SignedValueCodec(KEY);
        String token = codec.signWithExpiry("notify", "01J000LETTER", NOW.plus(Duration.ofMinutes(10)));

        assertThat(codec.verifyWithExpiry("notify", token, NOW)).contains("01J000LETTER");
        assertThat(codec.verifyWithExpiry("notify", token, NOW.plus(Duration.ofMinutes(10)))).isPresent();
        assertThat(codec.verifyWithExpiry("notify", token, NOW.plus(Duration.ofMinutes(11)))).isEmpty();
        assertThat(codec.verifyWithExpiry("other", token, NOW)).isEmpty();
        assertThat(new SignedValueCodec(OTHER_KEY).verifyWithExpiry("notify", token, NOW)).isEmpty();
        assertThat(codec.verifyWithExpiry("notify", "garbage", NOW)).isEmpty();
        assertThat(codec.verifyWithExpiry("notify", token.replace('.', 'x'), NOW)).isEmpty();
    }

    @Test
    void 해시는_페퍼와_용도에_따라_다르다() {
        Hashing h = new Hashing(KEY);
        Hashing other = new Hashing(OTHER_KEY);

        assertThat(h.ip("1.2.3.4")).hasSize(64).isEqualTo(h.ip("1.2.3.4"));
        assertThat(h.ip("1.2.3.4")).isNotEqualTo(other.ip("1.2.3.4"));
        assertThat(h.ip("abc")).isNotEqualTo(h.senderToken("abc"));
        // 지표용 행위자 값은 발신자 해시와 다르다(event_log 와 편지·차단 표가 이어지지 않게).
        String sender = h.senderToken("abc");
        assertThat(h.eventActor(sender)).hasSize(64).isEqualTo(h.eventActor(sender)).isNotEqualTo(sender);
        assertThat(h.eventActor(null)).isNull();
        assertThat(h.ip(null)).hasSize(64);
        assertThat(Hashing.sha256Hex("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void IPv6_해시는_64비트_앞부분_단위다() {
        Hashing h = new Hashing(KEY);

        // 같은 /64 안에서 주소를 바꿔도 같은 해시(발신 제한을 주소 바꾸기로 피할 수 없다).
        assertThat(h.ip("2001:db8:1:2::1")).isEqualTo(h.ip("2001:0db8:0001:0002:ffff:aaaa:bbbb:cccc"))
                .isEqualTo(h.ip("[2001:DB8:1:2:0:0:0:9]")).isEqualTo(h.ip("2001:db8:1:2::5%eth0"));
        assertThat(h.ip("2001:db8:1:3::1")).isNotEqualTo(h.ip("2001:db8:1:2::1"));
        // IPv4 는 주소 하나 단위이고, IPv4 대응 IPv6 는 IPv4 로 본다.
        assertThat(h.ip("::ffff:203.0.113.7")).isEqualTo(h.ip("203.0.113.7"));
        assertThat(h.ip("203.0.113.8")).isNotEqualTo(h.ip("203.0.113.7"));

        assertThat(Hashing.networkKey("2001:db8:1:2::1")).isEqualTo("2001:db8:1:2::/64");
        assertThat(Hashing.networkKey("::1")).isEqualTo("0:0:0:0::/64");
        assertThat(Hashing.networkKey("0:0:0:0:0:0:0:1")).isEqualTo("0:0:0:0::/64");
        assertThat(Hashing.networkKey(" 198.51.100.7 ")).isEqualTo("198.51.100.7");
        // 형식이 틀린 값은 그대로(소문자) 쓴다.
        assertThat(Hashing.networkKey("1:::2")).isEqualTo("1:::2");
        assertThat(Hashing.networkKey("G::1")).isEqualTo("g::1");
        assertThat(Hashing.networkKey("1:2:3:4:5:6:7:8:9")).isEqualTo("1:2:3:4:5:6:7:8:9");
    }
}
