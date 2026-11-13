package kr.musicletter.infra.crypto;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * 발신자 토큰·IP 해시. 저장하는 값은 모두 페퍼를 섞은 SHA-256이다(원값은 어디에도 남기지 않는다).
 * 페퍼를 바꾸면 차단·제한 이력이 끊기므로 유출 때만 바꾼다.
 */
public class Hashing {

    private final byte[] pepper;

    public Hashing(String pepper) {
        if (pepper == null || pepper.length() < 32) {
            throw new IllegalArgumentException("ML_HASH_PEPPER must be at least 32 characters");
        }
        this.pepper = pepper.getBytes(StandardCharsets.UTF_8);
    }

    public String senderToken(String rawToken) {
        return peppered("sid:", rawToken);
    }

    /**
     * 지표(event_log)에만 쓰는 행위자 값. 발신자 토큰 해시를 용도 접두어("ev:")와 페퍼로 한 번 더 감싼다.
     * 편지·차단·제재 표의 sender_token_hash 와 값이 달라 DB 만으로는 지표 행과 편지를 이을 수 없다.
     * 날짜마다 키를 바꾸지 않는 것은 2주 검증 신호가 14일 범위의 고유 발신자·방문자를 세기 때문이다.
     */
    public String eventActor(String senderTokenHash) {
        return senderTokenHash == null ? null : peppered("ev:", senderTokenHash);
    }

    /** 이메일 주소 해시(받는 주소별 제한용). 대소문자·앞뒤 공백을 맞춘 뒤 감싼다. 주소 원값은 남기지 않는다. */
    public String email(String address) {
        return peppered("em:", address == null ? "" : address.strip().toLowerCase(Locale.ROOT));
    }

    /** IP 해시. IPv6 는 /64 앞부분만 쓴다(집·휴대폰 한 대가 보통 /64 하나를 통째로 받아 주소를 바꿔 가며 쓴다). */
    public String ip(String ip) {
        return peppered("ip:", networkKey(ip));
    }

    /**
     * 제한·발신 기록에 쓰는 네트워크 단위. IPv4 는 그대로, IPv6 는 앞 64비트("2001:db8:1:2::/64"),
     * IPv4 대응 IPv6(::ffff:1.2.3.4)는 IPv4 로 본다. 해석할 수 없는 값은 그대로 쓴다.
     * 이름 조회가 일어나지 않도록 InetAddress 를 쓰지 않고 직접 읽는다.
     */
    static String networkKey(String ip) {
        if (ip == null) {
            return "";
        }
        String s = ip.strip();
        if (s.startsWith("[") && s.endsWith("]")) {
            s = s.substring(1, s.length() - 1);
        }
        int zone = s.indexOf('%');
        if (zone >= 0) {
            s = s.substring(0, zone);
        }
        if (s.indexOf(':') < 0) {
            return s;
        }
        int[] h = ipv6Groups(s);
        if (h == null) {
            return s.toLowerCase(Locale.ROOT);
        }
        if (h[0] == 0 && h[1] == 0 && h[2] == 0 && h[3] == 0 && h[4] == 0 && h[5] == 0xffff) {
            return (h[6] >> 8) + "." + (h[6] & 0xff) + "." + (h[7] >> 8) + "." + (h[7] & 0xff);
        }
        return Integer.toHexString(h[0]) + ":" + Integer.toHexString(h[1]) + ":" + Integer.toHexString(h[2]) + ":"
                + Integer.toHexString(h[3]) + "::/64";
    }

    /** IPv6 문자열을 16비트 묶음 8개로 읽는다("::" 생략과 끝의 IPv4 표기 포함). 형식이 틀리면 null. */
    private static int[] ipv6Groups(String s) {
        int dbl = s.indexOf("::");
        if (dbl >= 0 && s.indexOf("::", dbl + 1) >= 0) {
            return null;
        }
        List<Integer> head = dbl >= 0 ? groups(s.substring(0, dbl)) : groups(s);
        List<Integer> tail = dbl >= 0 ? groups(s.substring(dbl + 2)) : List.of();
        if (head == null || tail == null) {
            return null;
        }
        int n = head.size() + tail.size();
        if (dbl >= 0 ? n > 7 : n != 8) {
            return null;
        }
        int[] out = new int[8];
        for (int i = 0; i < head.size(); i++) {
            out[i] = head.get(i);
        }
        for (int i = 0; i < tail.size(); i++) {
            out[8 - tail.size() + i] = tail.get(i);
        }
        return out;
    }

    private static List<Integer> groups(String part) {
        List<Integer> out = new ArrayList<>();
        if (part.isEmpty()) {
            return out;
        }
        String[] items = part.split(":", -1);
        for (int i = 0; i < items.length; i++) {
            String item = items[i];
            if (i == items.length - 1 && item.indexOf('.') >= 0) {
                int[] v4 = ipv4(item);
                if (v4 == null) {
                    return null;
                }
                out.add((v4[0] << 8) | v4[1]);
                out.add((v4[2] << 8) | v4[3]);
                continue;
            }
            if (item.isEmpty() || item.length() > 4 || !item.chars().allMatch(Hashing::isHex)) {
                return null;
            }
            out.add(Integer.parseInt(item, 16));
        }
        return out;
    }

    private static boolean isHex(int c) {
        return c >= '0' && c <= '9' || c >= 'a' && c <= 'f' || c >= 'A' && c <= 'F';
    }

    private static int[] ipv4(String s) {
        String[] parts = s.split("\\.", -1);
        if (parts.length != 4) {
            return null;
        }
        int[] out = new int[4];
        for (int i = 0; i < 4; i++) {
            if (parts[i].isEmpty() || parts[i].length() > 3 || !parts[i].chars().allMatch(c -> c >= '0' && c <= '9')) {
                return null;
            }
            out[i] = Integer.parseInt(parts[i]);
            if (out[i] > 255) {
                return null;
            }
        }
        return out;
    }

    /** 이메일 인증 토큰처럼 페퍼 없이 일방향이면 되는 값. */
    public static String sha256Hex(String value) {
        return HexFormat.of().formatHex(digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private String peppered(String prefix, String value) {
        byte[] v = (prefix + value).getBytes(StandardCharsets.UTF_8);
        byte[] all = new byte[v.length + pepper.length];
        System.arraycopy(v, 0, all, 0, v.length);
        System.arraycopy(pepper, 0, all, v.length, pepper.length);
        return HexFormat.of().formatHex(digest(all));
    }

    private static byte[] digest(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
