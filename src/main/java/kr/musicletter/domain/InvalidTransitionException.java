package kr.musicletter.domain;

/** 허용되지 않은 상태 전이를 시도했을 때. 웹 계층에서는 409로 바꾼다. */
public class InvalidTransitionException extends RuntimeException {

    public InvalidTransitionException(String message) {
        super(message);
    }
}
