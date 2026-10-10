package kr.musicletter.infra.kakao;

import java.util.List;

/**
 * 카카오 로그인 토큰·"나에게 보내기"(talk_message)·연결 끊기·동의 철회 호출.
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

    /**
     * 회원 토큰으로 앱 연결 끊기(POST /v1/user/unlink). 카카오 로그인 연결과 동의가 모두 사라진다.
     * 이미 연결되지 않은 회원(-101)이거나 없는·휴면 계정(-103)이면 끊을 것이 없으므로 성공으로 본다.
     * 문서: https://developers.kakao.com/docs/latest/ko/kakaologin/rest-api#unlink
     */
    void unlink(String accessToken);

    /** 어드민 키로 연결 끊기(target_id_type=user_id). 키가 없거나 거절되면 ConfigurationException. */
    void unlinkByAdmin(String kakaoUserId);

    /** 동의 철회(POST /v2/user/revoke/scopes). 로그인 연결은 두고 이 동의 항목만 거둔다. */
    void revokeScopes(String accessToken, List<String> scopes);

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
