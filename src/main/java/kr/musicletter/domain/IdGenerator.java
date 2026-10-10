package kr.musicletter.domain;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

/** 외부에 노출하는 ID 생성기: 박스 slug(8자 base62), 편지 ULID, 무작위 토큰. */
public class IdGenerator {

    private static final char[] BASE62 =
            "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz".toCharArray();
    private static final char[] CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray();

    private final SecureRandom random = new SecureRandom();

    public String slug() {
        char[] out = new char[8];
        for (int i = 0; i < out.length; i++) {
            out[i] = BASE62[random.nextInt(BASE62.length)];
        }
        return new String(out);
    }

    /** 26자 ULID(시간 48비트 + 무작위 80비트, Crockford base32). */
    public String ulid(Instant now) {
        char[] out = new char[26];
        long time = now.toEpochMilli();
        for (int i = 9; i >= 0; i--) {
            out[i] = CROCKFORD[(int) (time & 31)];
            time >>>= 5;
        }
        for (int i = 10; i < 26; i++) {
            out[i] = CROCKFORD[random.nextInt(32)];
        }
        return new String(out);
    }

    /** URL에 넣을 수 있는 무작위 토큰(base64url, 패딩 없음). */
    public String urlToken(int bytes) {
        byte[] b = new byte[bytes];
        random.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    /** 16진 무작위 토큰(길이 = bytes * 2). */
    public String hexToken(int bytes) {
        byte[] b = new byte[bytes];
        random.nextBytes(b);
        return HexFormat.of().formatHex(b);
    }

    public String uuid() {
        return UUID.randomUUID().toString();
    }

    public static boolean isUlid(String s) {
        if (s == null || s.length() != 26) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (new String(CROCKFORD).indexOf(s.charAt(i)) < 0) {
                return false;
            }
        }
        return true;
    }

    public static boolean isSlug(String s) {
        if (s == null || s.length() != 8) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z'))) {
                return false;
            }
        }
        return true;
    }

    public static boolean isUuid(String s) {
        if (s == null || s.length() != 36) {
            return false;
        }
        try {
            UUID.fromString(s);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
