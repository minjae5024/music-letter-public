package kr.musicletter.app.ops;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 링크에 붙은 utm 값(어느 채널·캠페인·게시물에서 왔는지). 사람을 가리키는 값이 아니어서 개인정보가 아니다.
 * 소문자·숫자·`_.-` 40자까지만 받고, 그 밖의 값은 버린다(링크를 고쳐 아무 글이나 쌓지 못하게).
 */
public final class Utm {

    private static final Pattern VALUE = Pattern.compile("[a-z0-9_.-]{1,40}");

    /** 유입 단계. event_log 의 SOURCE_HIT meta.step 에 이 값을 남긴다. */
    public enum Step {
        LANDING("landing"), BOX("box"), SIGNUP("signup"), BOX_CREATED("box_created");

        private final String key;

        Step(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }
    }

    private Utm() {
    }

    /** 받아들일 수 있는 값만 담은 meta. 셋 다 없으면 빈 맵이다. */
    public static Map<String, String> of(String source, String campaign, String content) {
        Map<String, String> m = new LinkedHashMap<>();
        put(m, "utm_source", source);
        put(m, "utm_campaign", campaign);
        put(m, "utm_content", content);
        return m;
    }

    static String clean(String value) {
        if (value == null) {
            return null;
        }
        String v = value.strip().toLowerCase(Locale.ROOT);
        return VALUE.matcher(v).matches() ? v : null;
    }

    private static void put(Map<String, String> m, String key, String value) {
        String v = clean(value);
        if (v != null) {
            m.put(key, v);
        }
    }
}
