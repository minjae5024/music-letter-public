package kr.musicletter.domain;

/** 신고 관련 작은 열거형 모음. */
public final class ReportEnums {

    private ReportEnums() {
    }

    public enum ReporterType {
        MEMBER,
        PUBLIC
    }

    public enum ReportStatus {
        OPEN,
        ACTIONED,
        DISMISSED
    }

    public enum ReportAction {
        HIDE("숨김(무기한)"),
        TEMP_BLOCK("임시조치 30일"),
        DELETE("삭제"),
        NONE("조치 없음");

        private final String label;

        ReportAction(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }
}
