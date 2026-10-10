package kr.musicletter.domain;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * 편지 상태와 허용 전이.
 * <pre>
 * RECEIVED ⇄ PUBLISHED, RECEIVED|PUBLISHED → HIDDEN → RECEIVED,
 * RECEIVED|PUBLISHED|HIDDEN → ADMIN_BLOCKED → RECEIVED | HIDDEN(조치 전에 숨겨져 있던 편지) | DELETED,
 * RECEIVED|PUBLISHED|HIDDEN → DELETED
 * </pre>
 */
public enum LetterStatus {
    RECEIVED,
    PUBLISHED,
    HIDDEN,
    ADMIN_BLOCKED,
    DELETED;

    private static final Map<LetterStatus, Set<LetterStatus>> ALLOWED = Map.of(
            RECEIVED, EnumSet.of(PUBLISHED, HIDDEN, ADMIN_BLOCKED, DELETED),
            PUBLISHED, EnumSet.of(RECEIVED, HIDDEN, ADMIN_BLOCKED, DELETED),
            HIDDEN, EnumSet.of(RECEIVED, ADMIN_BLOCKED, DELETED),
            ADMIN_BLOCKED, EnumSet.of(RECEIVED, HIDDEN, DELETED),
            DELETED, EnumSet.noneOf(LetterStatus.class));

    public boolean canTransitionTo(LetterStatus next) {
        return ALLOWED.get(this).contains(next);
    }

    /** 수신자가 수신함에서 볼 수 있는 상태(봉인 해제 뒤). */
    public boolean visibleInInbox() {
        return this == RECEIVED || this == PUBLISHED || this == HIDDEN || this == ADMIN_BLOCKED;
    }
}
