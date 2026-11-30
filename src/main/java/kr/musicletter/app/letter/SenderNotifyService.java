package kr.musicletter.app.letter;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.regex.Pattern;
import kr.musicletter.app.common.Exceptions;
import kr.musicletter.app.ops.EventRecorder;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.EventType;
import kr.musicletter.domain.IdGenerator;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.LetterNotifySubscription;
import kr.musicletter.app.common.Exceptions.RateLimitedException;
import kr.musicletter.infra.crypto.Hashing;
import kr.musicletter.infra.crypto.SignedValueCodec;
import kr.musicletter.infra.persistence.LetterNotifySubscriptionRepository;
import kr.musicletter.infra.persistence.LetterRepository;
import kr.musicletter.infra.redis.RateLimiter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 발신자의 "주인이 열면 알림 받기". 완료 화면에서 10분 안에만 신청할 수 있다(서명 토큰).
 * 이메일은 편지와 분리해 저장하고, 알림을 보낸 직후 지운다.
 * <p>
 * 주소는 인증하지 않으므로 남의 주소로 신청해 서비스 메일을 보내게 할 수 있다(자기 박스에 보내고 직접 열면 된다).
 * 그래서 받는 주소마다 하루 RECIPIENT_PER_DAY 통, 한 네트워크(IP)에서 하루 IP_PER_DAY 번까지만 받는다.
 * 한도는 인증 메일(주소 3·IP 10)보다 넉넉하다: 하루에 여러 친구 박스에 보내며 매번 신청하는 사람과, 학교·회사망처럼
 * 한 IP 를 나눠 쓰는 곳에서 박스가 유행할 때를 막지 않게.
 */
@Service
public class SenderNotifyService {

    public static final int RECIPIENT_PER_DAY = 5;
    public static final int IP_PER_DAY = 30;
    public static final Duration WINDOW = Duration.ofMinutes(10);
    private static final String PURPOSE = "notify";
    private static final Pattern EMAIL = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");

    private final LetterRepository letters;
    private final LetterNotifySubscriptionRepository subscriptions;
    private final SignedValueCodec codec;
    private final IdGenerator ids;
    private final EventRecorder events;
    private final Clock clock;
    private final MusicLetterProperties props;
    private final RateLimiter rateLimiter;
    private final Hashing hashing;

    public SenderNotifyService(LetterRepository letters, LetterNotifySubscriptionRepository subscriptions,
                               SignedValueCodec codec, IdGenerator ids, EventRecorder events, Clock clock,
                               MusicLetterProperties props, RateLimiter rateLimiter, Hashing hashing) {
        this.rateLimiter = rateLimiter;
        this.hashing = hashing;
        this.letters = letters;
        this.subscriptions = subscriptions;
        this.codec = codec;
        this.ids = ids;
        this.events = events;
        this.clock = clock;
        this.props = props;
    }

    public String issueToken(String letterPublicId) {
        return codec.signWithExpiry(PURPOSE, letterPublicId, clock.instant().plus(WINDOW));
    }

    /**
     * 신청. 메일이 꺼져 있으면(ML_MAIL_MODE=disabled) 토큰을 보기 전에 거절한다.
     * 토큰이 맞지 않거나 만료면 오류. 편지가 없으면(차단된 발신자의 유령 전송) 아무것도 하지 않고 성공처럼 끝낸다.
     * 이미 신청한 편지에 다시 누르면 한도를 세지 않는다. 유령 전송도 한도는 센다(차단 여부가 응답으로 드러나지 않게).
     */
    @Transactional
    public void subscribe(String letterPublicId, String token, String rawEmail, String ipHash) {
        if (props.mail().disabled()) {
            throw Exceptions.badRequest("MAIL_DISABLED", "지금은 이메일 알림을 쓸 수 없어요.");
        }
        Instant now = clock.instant();
        Optional<String> signed = codec.verifyWithExpiry(PURPOSE, token, now);
        if (signed.isEmpty() || !signed.get().equals(letterPublicId)) {
            throw Exceptions.badRequest("EXPIRED", "알림 신청 시간이 지났어요(보낸 뒤 10분 안에 신청할 수 있어요).");
        }
        String email = rawEmail == null ? "" : rawEmail.strip();
        if (email.length() > 254 || !EMAIL.matcher(email).matches()) {
            throw Exceptions.badRequest("INVALID_EMAIL", "이메일 주소를 다시 확인해 주세요.");
        }
        Optional<Letter> letter = letters.findByPublicId(letterPublicId);
        if (letter.isPresent() && subscriptions.findByLetterId(letter.get().getId()).isPresent()) {
            return;
        }
        checkLimits(email, ipHash, now);
        if (letter.isEmpty() || letter.get().getReadAt() != null) {
            return;
        }
        subscriptions.save(new LetterNotifySubscription(letter.get().getId(), email, ids.hexToken(16), now));
        events.record(EventType.NOTIFY_SUBSCRIBED, letter.get().getBoxId(), null, null);
    }

    /** IP 를 먼저 센다: 한 네트워크가 주소를 바꿔 가며 신청해도 받는 사람 쪽 한도를 쓰지 않게. */
    private void checkLimits(String email, String ipHash, Instant now) {
        if (!rateLimiter.tryAcquireDaily("notify-ip", ipHash, IP_PER_DAY, now)) {
            throw new RateLimitedException(RateLimiter.Rule.NOTIFY_IP_DAILY.name(),
                    RateLimiter.Rule.NOTIFY_IP_DAILY.message(IP_PER_DAY));
        }
        if (!rateLimiter.tryAcquireDaily("notify-to", hashing.email(email), RECIPIENT_PER_DAY, now)) {
            throw new RateLimitedException(RateLimiter.Rule.NOTIFY_RECIPIENT_DAILY.name(),
                    RateLimiter.Rule.NOTIFY_RECIPIENT_DAILY.message(RECIPIENT_PER_DAY));
        }
    }

    @Transactional
    public boolean unsubscribe(String token) {
        if (token == null || token.length() != 32) {
            return false;
        }
        return subscriptions.findByUnsubscribeToken(token).map(s -> {
            subscriptions.delete(s);
            return true;
        }).orElse(false);
    }
}
