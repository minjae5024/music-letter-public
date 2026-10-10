package kr.musicletter.infra.kakao;

/**
 * 카카오 로그인 토큰·"나에게 보내기"(talk_message) 호출.
 * 문서: https://developers.kakao.com/docs/latest/ko/kakaotalk-message/rest-api
 */
public interface KakaoApi {

    /** 인가 코드 → 토큰. */
    TokenResponse exchangeCode(String code, String redirectUri);

    /** 리프레시 토큰으로 갱신. 리프레시 토큰은 만료 1개월 전부터만 새로 내려온다(그 전에는 null). */
    TokenResponse refresh(String refreshToken);

    /** 액세스 토큰의 카카오 회원번호. */
    String fetchUserId(String accessToken);

    /** 기본 텍스트 템플릿으로 나에게 보내기. 401이면 UnauthorizedException. */
    void sendToMe(String accessToken, String text, String linkUrl, String buttonTitle);

    String authorizeUrl(String redirectUri, String state, String scope);

    record TokenResponse(String accessToken, long expiresInSeconds, String refreshToken,
                         Long refreshTokenExpiresInSeconds, String scope) {
    }

    class UnauthorizedException extends RuntimeException {

        public UnauthorizedException(String message) {
            super(message);
        }
    }

    class ApiException extends RuntimeException {

        public ApiException(String message) {
            super(message);
        }

        public ApiException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * 회원 토큰이 아니라 앱 설정(앱 키·Client Secret·talk_message 권한)이 거절된 것으로 보일 때(invalid_client, 403).
     * 회원 연결은 끊지 않고 재시도하며, 운영자에게 첫 번에 알린다.
     */
    class ConfigurationException extends ApiException {

        public ConfigurationException(String message) {
            super(message);
        }
    }
}
