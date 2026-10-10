package kr.musicletter.domain;

public enum Role {
    MEMBER,
    ADMIN;

    public String authority() {
        return "ROLE_" + name();
    }
}
