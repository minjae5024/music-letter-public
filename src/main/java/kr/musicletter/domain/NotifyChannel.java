package kr.musicletter.domain;

/** 수신자 알림 채널. */
public enum NotifyChannel {
    NONE("받지 않음"),
    EMAIL("이메일"),
    KAKAO("카카오톡 나에게 보내기");

    private final String label;

    NotifyChannel(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
