package kr.musicletter.domain;

import java.util.Locale;

/** 소셜 로그인 제공자. 제공자별로 계정이 따로 생긴다(자동 통합 없음). */
public enum Provider {
    NAVER("네이버"),
    KAKAO("카카오"),
    GOOGLE("Google");

    private final String label;

    Provider(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public String registrationId() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Provider fromRegistrationId(String registrationId) {
        return Provider.valueOf(registrationId.toUpperCase(Locale.ROOT));
    }
}
