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
import kr.musicletter.infra.crypto.SignedValueCodec;
import kr.musicletter.infra.persistence.LetterNotifySubscriptionRepository;
import kr.musicletter.infra.persistence.LetterRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 발신자의 "주인이 열면 알림 받기". 완료 화면에서 10분 안에만 신청할 수 있다(서명 토큰).
 * 이메일은 편지와 분리해 저장하고, 알림을 보낸 직후 지운다.
 */
@Service
public class SenderNotifyService {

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

    public SenderNotifyService(LetterRepository letters, LetterNotifySubscriptionRepository subscriptions,
                               SignedValueCodec codec, IdGenerator ids, EventRecorder events, Clock clock,
                               MusicLetterProperties props) {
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
     */
    @Transactional
    public void subscribe(String letterPublicId, String token, String rawEmail) {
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
        if (letter.isEmpty() || letter.get().getReadAt() != null) {
            return;
        }
        if (subscriptions.findByLetterId(letter.get().getId()).isEmpty()) {
            subscriptions.save(new LetterNotifySubscription(letter.get().getId(), email, ids.hexToken(16), now));
            events.record(EventType.NOTIFY_SUBSCRIBED, letter.get().getBoxId(), null, null);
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
