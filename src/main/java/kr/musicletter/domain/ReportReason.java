package kr.musicletter.domain;

public enum ReportReason {
    HARASSMENT("괴롭힘·모욕"),
    SEXUAL("성적인 내용"),
    SPAM("스팸·홍보"),
    PRIVACY("개인정보 노출"),
    RIGHTS("권리 침해"),
    OTHER("기타");

    private final String label;

    ReportReason(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
