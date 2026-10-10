package kr.musicletter.support;

import java.time.Instant;
import java.util.UUID;
import kr.musicletter.app.account.AccountService;
import kr.musicletter.app.account.LoginIdentity;
import kr.musicletter.app.box.BoxService;
import kr.musicletter.app.letter.SendLetterService;
import kr.musicletter.app.letter.SendLetterService.SendCommand;
import kr.musicletter.app.letter.SendLetterService.SendOutcome;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.LetterSource;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.domain.Provider;
import kr.musicletter.infra.crypto.Hashing;
import kr.musicletter.infra.persistence.LetterRepository;
import kr.musicletter.infra.persistence.MusicBoxRepository;
import kr.musicletter.web.auth.MemberPrincipal;
import org.springframework.security.core.Authentication;

/** 통합 테스트용 데이터 만들기. 모든 데이터는 실제 서비스를 거쳐 만든다. */
public class Fixtures {

    private final AccountService accounts;
    private final BoxService boxes;
    private final SendLetterService sender;
    private final Hashing hashing;
    private final LetterRepository letters;
    private final MusicBoxRepository boxRepository;

    public Fixtures(AccountService accounts, BoxService boxes, SendLetterService sender, Hashing hashing,
                    LetterRepository letters, MusicBoxRepository boxRepository) {
        this.accounts = accounts;
        this.boxes = boxes;
        this.sender = sender;
        this.hashing = hashing;
        this.letters = letters;
        this.boxRepository = boxRepository;
    }

    /** 이메일 없이 가입(알림 받지 않음). */
    public Member member(String userId) {
        return accounts.signUp(new LoginIdentity(Provider.KAKAO, userId, null, false), true, true, true, false);
    }

    /** 인증된 로그인 이메일로 알림 받기를 골라 가입(알림 채널 = 이메일). */
    public Member memberWithEmail(String userId, String email) {
        return accounts.signUp(new LoginIdentity(Provider.GOOGLE, userId, email, true), true, true, true, true);
    }

    public MusicBox box(Member owner, String title) {
        return boxes.create(owner.getId(), title, null, null, null);
    }

    public MusicBox sealedBox(Member owner, String title, Instant sealUntil) {
        return boxes.create(owner.getId(), title, null, sealUntil, null);
    }

    public MusicBox reload(MusicBox box) {
        return boxRepository.findById(box.getId()).orElseThrow();
    }

    public String tokenHash(String rawSenderToken) {
        return hashing.senderToken(rawSenderToken);
    }

    public SendOutcome send(MusicBox box, String rawSenderToken, String videoId, String message) {
        return send(box, rawSenderToken, "10.0.0." + Math.abs(rawSenderToken.hashCode() % 250), videoId, message,
                UUID.randomUUID().toString());
    }

    public SendOutcome send(MusicBox box, String rawSenderToken, String ip, String videoId, String message,
                            String submitKey) {
        return sender.send(new SendCommand(box.getSlug(), submitKey, LetterSource.SEARCH, null, null, videoId, null,
                message, false, null, hashing.senderToken(rawSenderToken), hashing.ip(ip), "JUnit", ip, null));
    }

    /** 노래 제목·가수를 직접 적어 보낸다(기본 방법). 가수는 null 이어도 된다. */
    public SendOutcome sendText(MusicBox box, String rawSenderToken, String title, String artist, String message) {
        return sender.send(new SendCommand(box.getSlug(), UUID.randomUUID().toString(), LetterSource.TEXT, title, artist,
                null, null, message, false, null, hashing.senderToken(rawSenderToken),
                hashing.ip("10.0.2." + Math.abs(rawSenderToken.hashCode() % 250)), "JUnit", null, null));
    }

    public Letter letter(String publicId) {
        return letters.findByPublicId(publicId).orElseThrow();
    }

    public Authentication auth(Member member) {
        return MemberPrincipal.of(member).toAuthentication();
    }
}
