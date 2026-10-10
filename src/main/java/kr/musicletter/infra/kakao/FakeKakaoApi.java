package kr.musicletter.infra.kakao;

import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 키 없이 로컬에서 "카카오 연결 → 나에게 보내기" 흐름을 확인하기 위한 가짜 구현.
 * 인가 화면 대신 바로 콜백으로 돌아가고, 보낸 메시지와 연결 끊기·동의 철회는 로그와 메모리에 남긴다.
 */
public class FakeKakaoApi implements KakaoApi {

    private static final Logger log = LoggerFactory.getLogger(FakeKakaoApi.class);
    private final List<String> sent = new CopyOnWriteArrayList<>();
    private final List<String> unlinks = new CopyOnWriteArrayList<>();

    @Override
    public String authorizeUrl(String redirectUri, String state, String scope) {
        return redirectUri + (redirectUri.contains("?") ? "&" : "?") + "code=fake-code&state=" + state;
    }

    @Override
    public TokenResponse exchangeCode(String code, String redirectUri) {
        return new TokenResponse("fake-access-" + UUID.randomUUID(), 21599, "fake-refresh-" + UUID.randomUUID(),
                5_183_999L, "talk_message");
    }

    @Override
    public TokenResponse refresh(String refreshToken) {
        return new TokenResponse("fake-access-" + UUID.randomUUID(), 21599, null, null, "talk_message");
    }

    @Override
    public String fetchUserId(String accessToken) {
        return "fake-kakao-user";
    }

    @Override
    public void sendToMe(String accessToken, String text, String linkUrl, String buttonTitle) {
        sent.add(text);
        log.info("[kakao:fake] {} -> {}", text.replace('\n', ' '), linkUrl);
    }

    @Override
    public void unlink(String accessToken) {
        unlinks.add("token");
        log.info("[kakao:fake] unlink with user token");
    }

    @Override
    public void unlinkByAdmin(String kakaoUserId) {
        unlinks.add("admin:" + kakaoUserId);
        log.info("[kakao:fake] unlink with admin key");
    }

    @Override
    public void revokeScopes(String accessToken, List<String> scopes) {
        unlinks.add("revoke:" + String.join(",", scopes));
        log.info("[kakao:fake] revoke scopes {}", scopes);
    }

    public List<String> sentMessages() {
        return sent;
    }

    /** 연결 끊기·동의 철회 기록: "token", "admin:{카카오 회원번호}", "revoke:{동의 항목}". */
    public List<String> unlinkCalls() {
        return unlinks;
    }
}
