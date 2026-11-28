package kr.musicletter.domain;

/** 제품 지표 이벤트. event_log.type 에 이름 그대로 저장한다. */
public enum EventType {
    BOX_VIEW,
    SEND_PAGE_VIEW,
    SEARCH,
    URL_RESOLVE,
    FILTER_BLOCKED,
    RATE_LIMITED,
    LETTER_SENT,
    BLOCKED_DROP,
    SEND_CTA_CLICK,
    NOTIFY_SUBSCRIBED,
    BOX_CREATED,
    BOX_OPENED,
    LETTER_READ,
    LETTER_PUBLISHED,
    LETTER_HIDDEN,
    LETTER_DELETED,
    CARD_SAVED,
    MEMBER_SIGNUP,
    MEMBER_RETURN,
    REPORT_CREATED,
    /** 유입 경로 한 단계(meta.step: landing·box·signup·box_created, utm 값). 박스·회원·행위자 값 없이 남긴다. */
    SOURCE_HIT,
    /** 박스 주인이 박스 링크를 복사하거나 공유 시트로 보냈다(meta.kind: copy·share). */
    BOX_SHARED,
    NOTIFICATION_SENT,
    NOTIFICATION_FAILED,
    /** 관리자 직접 조치(편지 삭제·박스 정지·발신자 차단 등). meta.action 에 종류를 남긴다. */
    ADMIN_ACTION
}
