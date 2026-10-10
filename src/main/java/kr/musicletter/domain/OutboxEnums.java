package kr.musicletter.domain;

/** 알림 아웃박스 열거형 모음. */
public final class OutboxEnums {

    private OutboxEnums() {
    }

    public enum OutboxChannel {
        EMAIL,
        KAKAO
    }

    public enum OutboxType {
        LETTER_RECEIVED,
        /** 같은 박스에 이어서 온 편지를 모아 한 번에 알린다("N통 더 도착"). payload.count 가 통 수. */
        LETTER_BATCH,
        SEAL_OPENED,
        DIGEST,
        EMAIL_VERIFY,
        SENDER_NOTIFY,
        REPORT_RESULT;

        /** 이메일 한도에 걸리면 저녁 요약으로 넘길 수 있는 알림인가. */
        public boolean digestible() {
            return this == LETTER_RECEIVED || this == LETTER_BATCH || this == SEAL_OPENED;
        }
    }

    public enum OutboxStatus {
        PENDING,
        SENT,
        FAILED,
        /** 메일 예산을 넘어 저녁 요약을 기다리는 알림. */
        SKIPPED_DIGEST,
        CANCELLED,
        /** 저녁 요약 한 통에 묶인 알림(SKIPPED_DIGEST 다음 상태). */
        DIGESTED
    }
}
