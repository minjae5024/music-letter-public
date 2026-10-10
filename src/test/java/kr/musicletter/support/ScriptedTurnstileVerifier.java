package kr.musicletter.support;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import kr.musicletter.infra.turnstile.TurnstileVerifier;

/**
 * 통합 테스트의 봇 확인. 기본은 꺼짐(키가 없는 앱과 같다)이고, 켜면 PASS 토큰만 통과한다.
 * 실제 토큰처럼 한 번 쓴 토큰은 다시 통과하지 않는다. 켠 테스트는 끝나면 reset() 한다.
 */
public class ScriptedTurnstileVerifier implements TurnstileVerifier {

    public static final String PASS = "pass-token";
    public static final String UNAVAILABLE_TOKEN = "unavailable-token";

    private volatile boolean enabled;
    private final List<String> used = Collections.synchronizedList(new ArrayList<>());
    private final List<String> remoteIps = Collections.synchronizedList(new ArrayList<>());

    public void enable() {
        enabled = true;
    }

    public void reset() {
        enabled = false;
        used.clear();
        remoteIps.clear();
    }

    /** 확인을 물은 횟수. */
    public int calls() {
        return used.size();
    }

    public List<String> remoteIps() {
        return List.copyOf(remoteIps);
    }

    @Override
    public boolean enabled() {
        return enabled;
    }

    @Override
    public Result verify(String token, String remoteIp) {
        boolean seen = used.contains(token);
        used.add(token);
        remoteIps.add(remoteIp);
        if (UNAVAILABLE_TOKEN.equals(token)) {
            return Result.UNAVAILABLE;
        }
        return token != null && token.startsWith(PASS) && !seen ? Result.PASSED : Result.FAILED;
    }
}
