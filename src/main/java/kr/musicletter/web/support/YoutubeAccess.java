package kr.musicletter.web.support;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import kr.musicletter.app.common.Exceptions.UserFacingException;
import kr.musicletter.infra.crypto.Hashing;
import kr.musicletter.infra.crypto.SignedValueCodec;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * 유튜브 검색·링크 확인(/api/yt/*)을 보내기 화면에서만 쓰게 하는 짧은 토큰.
 * 보내기 화면(GET /api/boxes/{slug})이 박스 id 와 이 브라우저의 발신자 쿠키(ml_sid)에 묶어 6시간짜리 서명 토큰을 주고,
 * 검색·링크 확인은 그 토큰과 같은 쿠키가 함께 와야 받는다. 열린 박스 없이 검색 결과(YouTube API 데이터)를 꺼내 가는
 * 공개 JSON 으로 쓰이지 않게 한다(YouTube API 정책 III.I.15, 쿼터 확장 감사).
 * 토큰에는 발신자 해시 대신 그 해시를 한 번 더 해시한 앞 16자만 넣는다(화면 스크립트가 발신자 해시를 보지 않게).
 */
@Component
public class YoutubeAccess {

    static final String PURPOSE = "yt";
    public static final Duration TTL = Duration.ofHours(6);
    public static final String EXPIRED_MESSAGE = "보내기 화면을 새로 고친 뒤 다시 찾아 주세요.";

    private final SignedValueCodec codec;
    private final SenderIdentityService senders;
    private final Clock clock;

    public YoutubeAccess(SignedValueCodec codec, SenderIdentityService senders, Clock clock) {
        this.codec = codec;
        this.senders = senders;
        this.clock = clock;
    }

    /** 보내기 화면에 줄 토큰. */
    public String issue(long boxId, String senderTokenHash) {
        return codec.signWithExpiry(PURPOSE, boxId + ":" + bind(senderTokenHash), clock.instant().plus(TTL));
    }

    /** 토큰이 없거나 만료됐거나 이 브라우저(발신자 쿠키)에 준 것이 아니면 403. 맞으면 박스 id. */
    public long require(HttpServletRequest request, String token) {
        Optional<String> value = codec.verifyWithExpiry(PURPOSE, token, clock.instant());
        Optional<SenderIdentityService.Sender> sender = senders.resolve(request);
        if (value.isPresent() && sender.isPresent()) {
            String v = value.get();
            int colon = v.indexOf(':');
            if (colon > 0 && v.substring(colon + 1).equals(bind(sender.get().tokenHash()))) {
                try {
                    return Long.parseLong(v.substring(0, colon));
                } catch (NumberFormatException ignored) {
                    // 아래에서 거절한다.
                }
            }
        }
        throw new UserFacingException(HttpStatus.FORBIDDEN, "SEND_PAGE_EXPIRED", EXPIRED_MESSAGE);
    }

    private static String bind(String senderTokenHash) {
        return Hashing.sha256Hex("yt:" + senderTokenHash).substring(0, 16);
    }
}
