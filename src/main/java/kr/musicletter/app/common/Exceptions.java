package kr.musicletter.app.common;

import org.springframework.http.HttpStatus;

/** 앱 계층 예외 모음. 웹 계층(GlobalExceptionHandler)이 상태 코드와 화면으로 바꾼다. */
public final class Exceptions {

    private Exceptions() {
    }

    /** 사용자에게 그대로 보여 줄 수 있는 오류. */
    public static class UserFacingException extends RuntimeException {

        private final HttpStatus status;
        private final String code;

        public UserFacingException(HttpStatus status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }

        public HttpStatus status() {
            return status;
        }

        public String code() {
            return code;
        }
    }

    public static class NotFoundException extends UserFacingException {

        public NotFoundException(String message) {
            super(HttpStatus.NOT_FOUND, "NOT_FOUND", message);
        }
    }

    public static class GoneException extends UserFacingException {

        public GoneException(String message) {
            super(HttpStatus.GONE, "GONE", message);
        }
    }

    /** 신고로 관리자가 가린 공개 편지(451). 공개 주소에서 말없이 사라지지 않고 조치 사실을 알린다(44조의2 2항). */
    public static class TakenDownException extends UserFacingException {

        public TakenDownException(String message) {
            super(HttpStatus.UNAVAILABLE_FOR_LEGAL_REASONS, "TAKEN_DOWN", message);
        }
    }

    public static class RateLimitedException extends UserFacingException {

        private final String rule;

        public RateLimitedException(String rule, String message) {
            super(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", message);
            this.rule = rule;
        }

        public String rule() {
            return rule;
        }
    }

    public static UserFacingException badRequest(String code, String message) {
        return new UserFacingException(HttpStatus.BAD_REQUEST, code, message);
    }

    public static UserFacingException conflict(String message) {
        return new UserFacingException(HttpStatus.CONFLICT, "CONFLICT", message);
    }
}
