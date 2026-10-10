package kr.musicletter.support;

import java.util.concurrent.atomic.AtomicInteger;
import kr.musicletter.infra.kakao.FakeKakaoApi;

/**
 * 가짜 카카오 API에 실패를 끼워 넣는다(만료·401·갱신 거절·장애·앱 설정 거절, 연결 끊기·동의 철회 실패).
 * 기본 동작은 FakeKakaoApi 와 같다.
 */
public class ScriptedKakaoApi extends FakeKakaoApi {

    private final AtomicInteger sendUnauthorized = new AtomicInteger();
    private final AtomicInteger sendErrors = new AtomicInteger();
    private final AtomicInteger sendForbidden = new AtomicInteger();
    private final AtomicInteger refreshCalls = new AtomicInteger();
    private volatile boolean refreshRejected;
    private volatile boolean refreshConfigRejected;
    private final AtomicInteger unlinkErrors = new AtomicInteger();
    private volatile boolean tokenUnlinkRejected;
    private volatile boolean adminKeyRejected;
    private volatile boolean revokeFailing;

    public void reset() {
        sendUnauthorized.set(0);
        sendErrors.set(0);
        sendForbidden.set(0);
        refreshCalls.set(0);
        refreshRejected = false;
        refreshConfigRejected = false;
        unlinkErrors.set(0);
        tokenUnlinkRejected = false;
        adminKeyRejected = false;
        revokeFailing = false;
        unlinkCalls().clear();
    }

    /** 다음 n번의 연결 끊기(토큰·어드민 키 모두)를 카카오 장애(5xx)로 실패시킨다. */
    public void failNextUnlinks(int n) {
        unlinkErrors.set(n);
    }

    /** 회원 토큰으로 끊기를 401(토큰 만료·폐기)로 거절한다. */
    public void rejectTokenUnlink(boolean rejected) {
        this.tokenUnlinkRejected = rejected;
    }

    /** 어드민 키 끊기를 설정 문제(키 없음·틀림)로 거절한다. */
    public void rejectAdminKey(boolean rejected) {
        this.adminKeyRejected = rejected;
    }

    /** 동의 철회를 카카오 장애로 실패시킨다. */
    public void failRevoke(boolean failing) {
        this.revokeFailing = failing;
    }

    /** 다음 n번의 보내기를 401로 거절한다. */
    public void rejectNextSends(int n) {
        sendUnauthorized.set(n);
    }

    /** 다음 n번의 보내기를 카카오 장애(5xx)로 실패시킨다. */
    public void failNextSends(int n) {
        sendErrors.set(n);
    }

    /** 다음 n번의 보내기를 앱 설정 문제(403, talk_message 권한 없음)로 거절한다. */
    public void forbidNextSends(int n) {
        sendForbidden.set(n);
    }

    /** 리프레시 토큰을 invalid_grant 로 거절한다. */
    public void rejectRefresh(boolean rejected) {
        this.refreshRejected = rejected;
    }

    /** 토큰 갱신을 앱 설정 문제(invalid_client, 앱 키·Client Secret 오류)로 거절한다. */
    public void rejectRefreshAsConfig(boolean rejected) {
        this.refreshConfigRejected = rejected;
    }

    public int refreshCalls() {
        return refreshCalls.get();
    }

    @Override
    public TokenResponse refresh(String refreshToken) {
        refreshCalls.incrementAndGet();
        if (refreshConfigRejected) {
            throw new ConfigurationException("kakao invalid_client (KOE010)");
        }
        if (refreshRejected) {
            throw new UnauthorizedException("kakao invalid_grant");
        }
        return super.refresh(refreshToken);
    }

    @Override
    public void unlink(String accessToken) {
        if (tokenUnlinkRejected) {
            throw new UnauthorizedException("kakao 401");
        }
        if (unlinkErrors.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0) {
            throw new ApiException("kakao status 503");
        }
        super.unlink(accessToken);
    }

    @Override
    public void unlinkByAdmin(String kakaoUserId) {
        if (adminKeyRejected) {
            throw new ConfigurationException("kakao admin key missing");
        }
        if (unlinkErrors.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0) {
            throw new ApiException("kakao status 503");
        }
        super.unlinkByAdmin(kakaoUserId);
    }

    @Override
    public void revokeScopes(String accessToken, java.util.List<String> scopes) {
        if (revokeFailing) {
            throw new ApiException("kakao status 503");
        }
        super.revokeScopes(accessToken, scopes);
    }

    @Override
    public void sendToMe(String accessToken, String text, String linkUrl, String buttonTitle) {
        if (sendUnauthorized.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0) {
            throw new UnauthorizedException("kakao 401");
        }
        if (sendForbidden.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0) {
            throw new ConfigurationException("kakao status 403");
        }
        if (sendErrors.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0) {
            throw new ApiException("kakao status 503");
        }
        super.sendToMe(accessToken, text, linkUrl, buttonTitle);
    }
}
