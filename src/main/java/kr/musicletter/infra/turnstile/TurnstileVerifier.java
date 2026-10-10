package kr.musicletter.infra.turnstile;

/**
 * Cloudflare Turnstile 토큰 확인. 키가 없으면 DISABLED 가 쓰이고 보내기에 확인을 요구하지 않는다.
 * 토큰은 한 번만 확인할 수 있고 5분 동안 유효하다(Cloudflare 문서).
 */
public interface TurnstileVerifier {

    /** PASSED 통과, FAILED 거절(잘못된·만료된·이미 쓴 토큰), UNAVAILABLE Cloudflare 에 묻지 못함(시간 초과·5xx). */
    enum Result {
        PASSED, FAILED, UNAVAILABLE
    }

    boolean enabled();

    /** remoteIp 는 방문자 IP(선택 값, 없으면 null). */
    Result verify(String token, String remoteIp);

    TurnstileVerifier DISABLED = new TurnstileVerifier() {
        @Override
        public boolean enabled() {
            return false;
        }

        @Override
        public Result verify(String token, String remoteIp) {
            return Result.PASSED;
        }
    };
}
