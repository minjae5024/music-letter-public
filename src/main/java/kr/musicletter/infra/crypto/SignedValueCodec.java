package kr.musicletter.infra.crypto;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * HMAC 서명 값.
 * <ul>
 *   <li>발신자 쿠키 ml_sid: base64url(16바이트 난수) "." base64url(HMAC 앞 16바이트)</li>
 *   <li>완료 화면의 알림 신청 토큰: 편지 ID와 만료 시각을 서명(10분)</li>
 * </ul>
 */
public class SignedValueCodec {

    private static final Base64.Encoder ENC = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DEC = Base64.getUrlDecoder();

    private final byte[] key;
    private final SecureRandom random = new SecureRandom();

    public SignedValueCodec(String keyMaterial) {
        if (keyMaterial == null || keyMaterial.length() < 32) {
            throw new IllegalArgumentException("ML_SENDER_COOKIE_KEY must be at least 32 characters");
        }
        this.key = keyMaterial.getBytes(StandardCharsets.UTF_8);
    }

    /** 새 발신자 토큰. 반환값 = 쿠키 값, rawToken = 해시에 넣을 원값(쿠키의 앞부분). */
    public SenderToken issueSenderToken() {
        byte[] raw = new byte[16];
        random.nextBytes(raw);
        String rawToken = ENC.encodeToString(raw);
        return new SenderToken(rawToken, rawToken + "." + ENC.encodeToString(Arrays.copyOf(hmac("sid:" + rawToken), 16)));
    }

    /** 쿠키 값을 검증하고 원값을 돌려준다. 위조·형식 오류면 빈 값. */
    public Optional<String> verifySenderToken(String cookieValue) {
        if (cookieValue == null) {
            return Optional.empty();
        }
        int dot = cookieValue.indexOf('.');
        if (dot <= 0 || dot == cookieValue.length() - 1 || cookieValue.length() > 64) {
            return Optional.empty();
        }
        String rawToken = cookieValue.substring(0, dot);
        byte[] given;
        try {
            given = DEC.decode(cookieValue.substring(dot + 1));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        byte[] expected = Arrays.copyOf(hmac("sid:" + rawToken), 16);
        return MessageDigest.isEqual(expected, given) ? Optional.of(rawToken) : Optional.empty();
    }

    /** 만료 시각이 들어간 서명 토큰(예: 알림 신청 10분). */
    public String signWithExpiry(String purpose, String value, Instant expiresAt) {
        String body = purpose + "|" + value + "|" + expiresAt.getEpochSecond();
        return ENC.encodeToString(body.getBytes(StandardCharsets.UTF_8)) + "." + ENC.encodeToString(hmac(body));
    }

    public Optional<String> verifyWithExpiry(String purpose, String token, Instant now) {
        if (token == null) {
            return Optional.empty();
        }
        int dot = token.indexOf('.');
        if (dot <= 0) {
            return Optional.empty();
        }
        try {
            String body = new String(DEC.decode(token.substring(0, dot)), StandardCharsets.UTF_8);
            byte[] sig = DEC.decode(token.substring(dot + 1));
            if (!MessageDigest.isEqual(hmac(body), sig)) {
                return Optional.empty();
            }
            String[] parts = body.split("\\|");
            if (parts.length != 3 || !parts[0].equals(purpose)) {
                return Optional.empty();
            }
            if (now.getEpochSecond() > Long.parseLong(parts[2])) {
                return Optional.empty();
            }
            return Optional.of(parts[1]);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private byte[] hmac(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public record SenderToken(String rawToken, String cookieValue) {
    }
}
