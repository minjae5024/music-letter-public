package kr.musicletter.app.account;

import java.time.Clock;
import java.time.Instant;
import java.util.regex.Pattern;
import kr.musicletter.app.common.Exceptions;
import kr.musicletter.app.common.Exceptions.RateLimitedException;
import kr.musicletter.app.notify.KakaoTokenService;
import kr.musicletter.app.notify.NotificationService;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.EmailVerification;
import kr.musicletter.domain.IdGenerator;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.NotifyChannel;
import kr.musicletter.infra.crypto.Hashing;
import kr.musicletter.infra.kakao.KakaoApi;
import kr.musicletter.infra.persistence.EmailVerificationRepository;
import kr.musicletter.infra.persistence.MemberRepository;
import kr.musicletter.infra.redis.RateLimiter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 알림 설정: 채널 선택, 알림용 이메일 인증, 카카오 연결("나에게 보내기", talk_message 동의).
 * 네이버·Google 로그인 회원도 카카오를 알림용으로만 연결할 수 있다.
 */
@Service
public class NotificationSettingsService {

    private static final Pattern EMAIL = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    public static final String KAKAO_SCOPE = "talk_message";
    public static final int VERIFY_EMAILS_PER_DAY = 5;
    public static final int VERIFY_EMAILS_PER_RECIPIENT_DAY = 3;
    public static final int VERIFY_EMAILS_PER_IP_DAY = 10;

    private final MemberRepository members;
    private final EmailVerificationRepository verifications;
    private final NotificationService notifications;
    private final KakaoTokenService kakaoTokens;
    private final KakaoApi kakaoApi;
    private final KakaoUnlinkService kakaoUnlinks;
    private final RateLimiter rateLimiter;
    private final Hashing hashing;
    private final IdGenerator ids;
    private final Clock clock;
    private final MusicLetterProperties props;

    public NotificationSettingsService(MemberRepository members, EmailVerificationRepository verifications,
                                       NotificationService notifications, KakaoTokenService kakaoTokens,
                                       KakaoApi kakaoApi, KakaoUnlinkService kakaoUnlinks, RateLimiter rateLimiter,
                                       Hashing hashing, IdGenerator ids, Clock clock, MusicLetterProperties props) {
        this.hashing = hashing;
        this.members = members;
        this.verifications = verifications;
        this.notifications = notifications;
        this.kakaoTokens = kakaoTokens;
        this.kakaoApi = kakaoApi;
        this.kakaoUnlinks = kakaoUnlinks;
        this.rateLimiter = rateLimiter;
        this.ids = ids;
        this.clock = clock;
        this.props = props;
    }

    /** channel 은 실효 채널(저장값이 이메일이어도 메일이 꺼져 있으면 받지 않음). emailAvailable 은 kakaoAvailable 과 대칭. */
    public record SettingsView(Member member, NotifyChannel channel, boolean emailAvailable, boolean kakaoAvailable,
                               boolean kakaoLinked, boolean kakaoFake) {
    }

    @Transactional(readOnly = true)
    public SettingsView view(Long memberId) {
        Member m = members.findById(memberId).orElseThrow(() -> new Exceptions.NotFoundException("계정을 찾을 수 없어요."));
        return new SettingsView(m, notifications.effectiveChannel(m), !props.mail().disabled(), kakaoTokens.enabled(),
                kakaoTokens.linked(memberId), props.kakaoMode().equals("fake"));
    }

    @Transactional
    public void changeChannel(Long memberId, NotifyChannel channel) {
        Member m = members.findById(memberId).orElseThrow(() -> new Exceptions.NotFoundException("계정을 찾을 수 없어요."));
        if (channel == NotifyChannel.EMAIL && props.mail().disabled()) {
            throw mailDisabled();
        }
        // 메일이 꺼져 있으면 화면은 실효 채널(받지 않음)을 보여 준다. 바꾸지 않고 저장해도 이메일 선택(저장값)을 지우지 않는다
        // (메일을 다시 켜면 그대로 돌아오게).
        if (props.mail().disabled() && channel == notifications.effectiveChannel(m)) {
            return;
        }
        if (channel == NotifyChannel.EMAIL && !m.hasVerifiedEmail()) {
            throw Exceptions.badRequest("EMAIL_NOT_VERIFIED", "먼저 이메일 인증을 마쳐 주세요.");
        }
        if (channel == NotifyChannel.KAKAO && !kakaoTokens.linked(memberId)) {
            throw Exceptions.badRequest("KAKAO_NOT_LINKED", "먼저 카카오를 연결해 주세요.");
        }
        m.changeNotifyChannel(channel, clock.instant());
    }

    /**
     * 인증 메일 요청. 회원당 하루 5번, 받는 주소당 하루 3번, IP(IPv6 는 /64)당 하루 10번. 계정 여러 개로 남의 주소에 메일을
     * 보내거나 같은 Gmail 예산을 쓰지 못하게 한다. 받는 주소는 페퍼 해시로만 센다. 토큰은 해시만 저장한다.
     * 메일이 꺼져 있으면 횟수를 세기 전에 거절한다. ipHash 는 Hashing.ip 값.
     */
    @Transactional
    public void requestEmailVerification(Long memberId, String rawEmail, String ipHash) {
        if (props.mail().disabled()) {
            throw mailDisabled();
        }
        String email = rawEmail == null ? "" : rawEmail.strip();
        if (email.length() > 254 || !EMAIL.matcher(email).matches()) {
            throw Exceptions.badRequest("INVALID_EMAIL", "이메일 주소를 다시 확인해 주세요.");
        }
        Instant now = clock.instant();
        if (!rateLimiter.tryAcquireDaily("verify-ip", ipHash, VERIFY_EMAILS_PER_IP_DAY, now)) {
            throw new RateLimitedException(RateLimiter.Rule.VERIFY_EMAIL_IP_DAILY.name(),
                    RateLimiter.Rule.VERIFY_EMAIL_IP_DAILY.message(VERIFY_EMAILS_PER_IP_DAY));
        }
        if (!rateLimiter.tryAcquireDaily("verify", String.valueOf(memberId), VERIFY_EMAILS_PER_DAY, now)) {
            throw new RateLimitedException(RateLimiter.Rule.VERIFY_EMAIL_DAILY.name(),
                    RateLimiter.Rule.VERIFY_EMAIL_DAILY.message(VERIFY_EMAILS_PER_DAY));
        }
        if (!rateLimiter.tryAcquireDaily("verify-to", hashing.email(email), VERIFY_EMAILS_PER_RECIPIENT_DAY, now)) {
            throw new RateLimitedException(RateLimiter.Rule.VERIFY_EMAIL_RECIPIENT_DAILY.name(),
                    RateLimiter.Rule.VERIFY_EMAIL_RECIPIENT_DAILY.message(VERIFY_EMAILS_PER_RECIPIENT_DAY));
        }
        Member m = members.findById(memberId).orElseThrow(() -> new Exceptions.NotFoundException("계정을 찾을 수 없어요."));
        String raw = ids.urlToken(32);
        EmailVerification v = verifications.save(EmailVerification.issue(memberId, email, Hashing.sha256Hex(raw), now));
        notifications.emailVerification(m, v, raw, now);
    }

    /** 인증 링크 처리. 링크를 연 사람이 같은 계정으로 로그인해 있어야 한다. */
    @Transactional
    public String verifyEmail(Long memberId, String rawToken) {
        if (props.mail().disabled()) {
            throw mailDisabled();
        }
        if (rawToken == null || rawToken.isBlank()) {
            throw Exceptions.badRequest("INVALID_TOKEN", "인증 링크가 올바르지 않아요.");
        }
        Instant now = clock.instant();
        EmailVerification v = verifications.findByTokenHash(Hashing.sha256Hex(rawToken.strip()))
                .orElseThrow(() -> Exceptions.badRequest("INVALID_TOKEN", "인증 링크가 올바르지 않아요."));
        if (!v.getMemberId().equals(memberId)) {
            throw Exceptions.badRequest("INVALID_TOKEN", "인증을 요청한 계정으로 로그인해 주세요.");
        }
        if (!v.usable(now)) {
            throw Exceptions.badRequest("EXPIRED_TOKEN", "인증 링크가 만료됐어요. 다시 요청해 주세요.");
        }
        v.markUsed(now);
        Member m = members.findById(memberId).orElseThrow(() -> new Exceptions.NotFoundException("계정을 찾을 수 없어요."));
        m.verifyEmail(v.getEmail(), now);
        return v.getEmail();
    }

    /**
     * 알림용 이메일 지우기: 주소·인증 시각을 비우고, 이메일 알림이었으면 받지 않음으로 바꾼다.
     * 남은 인증 요청과 아직 보내지 않은 인증 메일도 지운다(지운 주소로 메일이 가지 않게).
     */
    @Transactional
    public void removeEmail(Long memberId) {
        Member m = members.findById(memberId).orElseThrow(() -> new Exceptions.NotFoundException("계정을 찾을 수 없어요."));
        m.removeEmail(clock.instant());
        verifications.deleteByMember(memberId);
        notifications.cancelPendingVerification(memberId);
    }

    public String kakaoRedirectUri() {
        return props.absoluteUrl("/me/settings/kakao/callback");
    }

    /** 카카오 인가 화면 주소. state는 세션에 두고 콜백에서 대조한다. */
    public String kakaoAuthorizeUrl(String state) {
        if (!kakaoTokens.enabled()) {
            throw Exceptions.badRequest("KAKAO_DISABLED", "지금은 카카오 알림을 쓸 수 없어요.");
        }
        return kakaoApi.authorizeUrl(kakaoRedirectUri(), state, KAKAO_SCOPE);
    }

    @Transactional
    public void completeKakaoLink(Long memberId, String code) {
        if (code == null || code.isBlank()) {
            throw Exceptions.badRequest("KAKAO_CANCELLED", "카카오 연결을 취소했어요.");
        }
        KakaoApi.TokenResponse token;
        String kakaoUserId;
        try {
            token = kakaoApi.exchangeCode(code, kakaoRedirectUri());
            kakaoUserId = kakaoApi.fetchUserId(token.accessToken());
        } catch (RuntimeException e) {
            throw Exceptions.badRequest("KAKAO_FAILED", "카카오 연결에 실패했어요. 잠시 뒤에 다시 시도해 주세요.");
        }
        if (token.scope() == null || !token.scope().contains(KAKAO_SCOPE)) {
            throw Exceptions.badRequest("KAKAO_SCOPE", "카카오톡 메시지 전송에 동의해야 알림을 받을 수 있어요.");
        }
        kakaoTokens.link(memberId, kakaoUserId, token);
        Member m = members.findById(memberId).orElseThrow(() -> new Exceptions.NotFoundException("계정을 찾을 수 없어요."));
        Instant now = clock.instant();
        m.changeNotifyChannel(NotifyChannel.KAKAO, now);
        m.clearNotifyIssue(now);
    }

    /**
     * 카카오 알림 해제: 로컬 토큰을 지우고 채널을 내린 뒤, 커밋되면 카카오에 talk_message 동의 철회를 보낸다.
     * 철회가 실패해도 해제는 끝난다(KakaoUnlinkService.revokeMessageScope).
     */
    @Transactional
    public void unlinkKakao(Long memberId) {
        kakaoTokens.detach(memberId).ifPresent(d -> AccountService.afterCommit(() -> kakaoUnlinks.revokeMessageScope(d)));
        kakaoTokens.unlink(memberId);
        members.findById(memberId).ifPresent(m -> {
            if (m.getNotifyChannel() == NotifyChannel.KAKAO) {
                // 메일이 꺼져 있으면 인증된 이메일이 있어도 받지 않음으로 내린다.
                boolean toEmail = m.hasVerifiedEmail() && !props.mail().disabled();
                m.changeNotifyChannel(toEmail ? NotifyChannel.EMAIL : NotifyChannel.NONE, clock.instant());
            }
        });
    }

    @Transactional
    public void dismissIssue(Long memberId) {
        members.findById(memberId).ifPresent(m -> m.clearNotifyIssue(clock.instant()));
    }

    /** ML_MAIL_MODE=disabled 에서 이메일 알림·인증을 요청했을 때. 화면 문구는 frontend/src/notices.ts 와 같다. */
    static Exceptions.UserFacingException mailDisabled() {
        return Exceptions.badRequest("MAIL_DISABLED", "지금은 이메일 알림을 쓸 수 없어요.");
    }
}
