package kr.musicletter.app.notify;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import kr.musicletter.app.ops.JobRunner;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.KakaoToken;
import kr.musicletter.domain.Member;
import kr.musicletter.infra.crypto.TokenCipher;
import kr.musicletter.infra.kakao.KakaoApi;
import kr.musicletter.infra.kakao.KakaoApi.TokenResponse;
import kr.musicletter.infra.persistence.KakaoTokenRepository;
import kr.musicletter.infra.persistence.MemberRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 카카오 "나에게 보내기" 토큰 관리. 액세스 토큰(6시간)은 필요할 때 갱신하고,
 * 리프레시 토큰(2개월)은 만료 30일 전부터 매일 갱신 잡이 새로 받는다.
 * 3번 연속 실패하면 연결을 끊고 회원 채널을 이메일/없음으로 내린 뒤 수신함 배너로 알린다.
 */
@Service
public class KakaoTokenService {

    private static final Logger log = LoggerFactory.getLogger(KakaoTokenService.class);
    private static final Duration ACCESS_MARGIN = Duration.ofMinutes(5);
    private static final Duration DEFAULT_REFRESH_TTL = Duration.ofDays(60);
    public static final int MAX_FAILURES = 3;

    private final KakaoApi api;
    private final KakaoTokenRepository tokens;
    private final MemberRepository members;
    private final TokenCipher cipher;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final MusicLetterProperties props;

    public KakaoTokenService(KakaoApi api, KakaoTokenRepository tokens, MemberRepository members, TokenCipher cipher,
                             TransactionTemplate tx, Clock clock, MusicLetterProperties props) {
        this.api = api;
        this.tokens = tokens;
        this.members = members;
        this.cipher = cipher;
        this.tx = tx;
        this.clock = clock;
        this.props = props;
    }

    /** 카카오 연결이 끊겨 더 보낼 수 없을 때. 아웃박스는 재시도하지 않고 취소한다. */
    public static class KakaoDisconnectedException extends RuntimeException {

        public KakaoDisconnectedException(String message) {
            super(message);
        }
    }

    public boolean enabled() {
        return !props.kakaoMode().equals("disabled");
    }

    public void link(Long memberId, String kakaoUserId, TokenResponse t) {
        Instant now = clock.instant();
        byte[] access = cipher.encrypt(t.accessToken());
        byte[] refresh = cipher.encrypt(t.refreshToken() == null ? "" : t.refreshToken());
        Instant accessExp = now.plusSeconds(t.expiresInSeconds());
        Instant refreshExp = t.refreshTokenExpiresInSeconds() == null ? now.plus(DEFAULT_REFRESH_TTL)
                : now.plusSeconds(t.refreshTokenExpiresInSeconds());
        tokens.findById(memberId).ifPresentOrElse(
                existing -> {
                    existing.relink(kakaoUserId, access, refresh, accessExp, refreshExp, t.scope(), now);
                    tokens.save(existing);
                },
                () -> tokens.save(KakaoToken.link(memberId, kakaoUserId, access, refresh, accessExp, refreshExp,
                        t.scope(), now)));
    }

    public boolean linked(Long memberId) {
        return tokens.findById(memberId).map(KakaoToken::hasMessageScope).orElse(false);
    }

    public void unlink(Long memberId) {
        tokens.findById(memberId).ifPresent(tokens::delete);
    }

    /**
     * 토큰 행을 지우기 전에 꺼내 둔 값. 행을 지운 트랜잭션이 커밋된 뒤 카카오 연결 끊기·동의 철회에 쓰고 버린다(메모리에만 둔다).
     */
    public record Detached(String kakaoUserId, String accessToken, Instant accessExpiresAt, String refreshToken) {

        @Override
        public String toString() {
            return "Detached[***]";
        }
    }

    /** 회원의 토큰을 풀어 둔다. 없거나 풀 수 없으면(암호화 키가 바뀌었으면) 회원번호만 담고 토큰은 null. */
    public Optional<Detached> detach(Long memberId) {
        return tokens.findById(memberId).map(t -> {
            try {
                return new Detached(t.getKakaoUserId(), cipher.decrypt(t.getAccessTokenEnc()), t.getAccessExpiresAt(),
                        cipher.decrypt(t.getRefreshTokenEnc()));
            } catch (RuntimeException e) {
                log.warn("kakao token not decryptable for member {}: {}", memberId, e.getClass().getSimpleName());
                return new Detached(t.getKakaoUserId(), null, t.getAccessExpiresAt(), null);
            }
        });
    }

    /**
     * 꺼내 둔 토큰으로 쓸 수 있는 액세스 토큰. 만료가 가까우면 리프레시 토큰으로 새로 받는다(행이 없으니 저장하지 않는다).
     * 쓸 수 있는 토큰이 없으면 UnauthorizedException.
     */
    public String accessTokenOf(Detached d) {
        if (d.accessToken() != null && d.accessExpiresAt().isAfter(clock.instant().plus(ACCESS_MARGIN))) {
            return d.accessToken();
        }
        if (d.refreshToken() == null || d.refreshToken().isEmpty()) {
            throw new KakaoApi.UnauthorizedException("no refresh token");
        }
        return api.refresh(d.refreshToken()).accessToken();
    }

    /** 나에게 보내기. 401이면 한 번 갱신해 다시 보낸다. */
    public void sendToMe(Long memberId, String text, String link, String buttonTitle) {
        if (!enabled()) {
            throw new KakaoDisconnectedException("kakao disabled");
        }
        KakaoToken token = tokens.findById(memberId)
                .orElseThrow(() -> new KakaoDisconnectedException("kakao token missing"));
        try {
            String access = validAccessToken(token, false);
            try {
                api.sendToMe(access, text, link, buttonTitle);
            } catch (KakaoApi.UnauthorizedException e) {
                access = validAccessToken(token, true);
                api.sendToMe(access, text, link, buttonTitle);
            }
        } catch (KakaoApi.UnauthorizedException e) {
            fail(memberId, "send unauthorized");
            throw new KakaoApi.ApiException("kakao unauthorized after refresh");
        }
    }

    private String validAccessToken(KakaoToken token, boolean force) {
        Instant now = clock.instant();
        if (!force && token.getAccessExpiresAt().isAfter(now.plus(ACCESS_MARGIN))) {
            return cipher.decrypt(token.getAccessTokenEnc());
        }
        return refresh(token, now);
    }

    private String refresh(KakaoToken token, Instant now) {
        String refreshToken = cipher.decrypt(token.getRefreshTokenEnc());
        if (refreshToken.isEmpty()) {
            throw new KakaoApi.UnauthorizedException("no refresh token");
        }
        TokenResponse r = api.refresh(refreshToken);
        byte[] access = cipher.encrypt(r.accessToken());
        byte[] newRefresh = r.refreshToken() == null ? null : cipher.encrypt(r.refreshToken());
        Instant refreshExp = r.refreshToken() == null ? null
                : (r.refreshTokenExpiresInSeconds() == null ? now.plus(DEFAULT_REFRESH_TTL)
                : now.plusSeconds(r.refreshTokenExpiresInSeconds()));
        tx.executeWithoutResult(s -> tokens.findById(token.getMemberId()).ifPresent(t -> {
            t.refreshed(access, now.plusSeconds(r.expiresInSeconds()), newRefresh, refreshExp, now);
            tokens.save(t);
        }));
        return r.accessToken();
    }

    private void fail(Long memberId, String reason) {
        Instant now = clock.instant();
        Boolean disconnected = tx.execute(s -> {
            KakaoToken t = tokens.findById(memberId).orElse(null);
            if (t == null) {
                return true;
            }
            int fails = t.recordFailure(now);
            if (fails >= MAX_FAILURES) {
                tokens.delete(t);
                // 메일이 꺼져 있으면(ML_MAIL_MODE=disabled) 이메일로 내리지 않고 받지 않음으로 둔다.
                members.findById(memberId).ifPresent(m -> m.downgradeNotifyChannel(Member.ISSUE_KAKAO_DISCONNECTED, now,
                        !props.mail().disabled()));
                return true;
            }
            tokens.save(t);
            return false;
        });
        log.warn("kakao token failure for member {} ({}), disconnected={}", memberId, reason, disconnected);
        if (Boolean.TRUE.equals(disconnected)) {
            throw new KakaoDisconnectedException("kakao disconnected after repeated failures");
        }
    }

    /**
     * 갱신 잡(매일 05:00): 리프레시 토큰 만료 30일 전부터 갱신한다. 갱신한 개수.
     * 카카오가 앱 설정(앱 키·Client Secret)을 거절하면 회원 실패로 세지 않고 멈춘 뒤 잡 실패로 올린다(경보).
     */
    public int refreshExpiring() {
        if (!enabled()) {
            return 0;
        }
        Instant now = clock.instant();
        List<KakaoToken> due = tokens.findByRefreshExpiresAtBefore(now.plus(Duration.ofDays(30)));
        int refreshed = 0;
        for (KakaoToken t : due) {
            try {
                refresh(t, now);
                refreshed++;
            } catch (KakaoApi.ConfigurationException e) {
                throw new JobRunner.JobFailedException("카카오가 토큰 갱신을 거절했어요(" + e.getMessage()
                        + "). 앱 키·Client Secret 을 확인해 주세요. 이번에 " + refreshed + "명 갱신, 남은 대상 "
                        + (due.size() - refreshed) + "명", e);
            } catch (KakaoApi.UnauthorizedException e) {
                try {
                    fail(t.getMemberId(), "refresh unauthorized");
                } catch (KakaoDisconnectedException ignored) {
                    // 연결이 끊긴 회원은 배너로 알린다.
                }
            } catch (RuntimeException e) {
                log.warn("kakao refresh failed for member {}: {}", t.getMemberId(), e.getClass().getSimpleName());
            }
        }
        return refreshed;
    }
}
