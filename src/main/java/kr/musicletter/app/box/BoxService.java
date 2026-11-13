package kr.musicletter.app.box;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import kr.musicletter.app.card.CardEvictor;
import kr.musicletter.app.common.Exceptions;
import kr.musicletter.app.notify.NotificationService;
import kr.musicletter.app.ops.EventRecorder;
import kr.musicletter.app.ops.MlMetrics;
import kr.musicletter.domain.BoxSealPolicy;
import kr.musicletter.domain.BoxStatus;
import kr.musicletter.domain.EventType;
import kr.musicletter.domain.IdGenerator;
import kr.musicletter.domain.InvalidTransitionException;
import kr.musicletter.domain.LetterStatus;
import kr.musicletter.domain.MessagePolicy;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.infra.persistence.LetterNotifySubscriptionRepository;
import kr.musicletter.infra.persistence.LetterRepository;
import kr.musicletter.infra.persistence.MemberRepository;
import kr.musicletter.infra.persistence.MusicBoxRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 뮤직박스 만들기·목록·설정·봉인·조기 개봉·받기 멈춤·삭제. 남의 박스는 404로 숨긴다. */
@Service
public class BoxService {

    public static final int MAX_ACTIVE_BOXES = 20;
    private static final List<LetterStatus> INBOX_STATUSES =
            List.of(LetterStatus.RECEIVED, LetterStatus.PUBLISHED, LetterStatus.HIDDEN, LetterStatus.ADMIN_BLOCKED);

    private final MusicBoxRepository boxes;
    private final LetterRepository letters;
    private final MemberRepository members;
    private final MessagePolicy policy;
    private final EventRecorder events;
    private final MlMetrics metrics;
    private final IdGenerator ids;
    private final LetterLocks locks;
    private final NotificationService notifications;
    private final CardEvictor cards;
    private final LetterNotifySubscriptionRepository subscriptions;
    private final Clock clock;

    public BoxService(MusicBoxRepository boxes, LetterRepository letters, MemberRepository members,
                      MessagePolicy policy, EventRecorder events, MlMetrics metrics, IdGenerator ids,
                      LetterLocks locks, NotificationService notifications, CardEvictor cards,
                      LetterNotifySubscriptionRepository subscriptions, Clock clock) {
        this.boxes = boxes;
        this.letters = letters;
        this.members = members;
        this.policy = policy;
        this.events = events;
        this.metrics = metrics;
        this.ids = ids;
        this.locks = locks;
        this.notifications = notifications;
        this.cards = cards;
        this.subscriptions = subscriptions;
        this.clock = clock;
    }

    public record BoxSummary(MusicBox box, boolean sealed, long unread, long visible) {
    }

    @Transactional(readOnly = true)
    public List<BoxSummary> listMine(Long memberId) {
        Instant now = clock.instant();
        List<BoxSummary> out = new ArrayList<>();
        for (MusicBox b : boxes.findByMemberIdAndStatusOrderByCreatedAtDesc(memberId, BoxStatus.ACTIVE)) {
            long unread = letters.countByBoxIdAndReadAtIsNullAndStatusIn(b.getId(),
                    List.of(LetterStatus.RECEIVED, LetterStatus.PUBLISHED));
            long visible = letters.countByBoxIdAndStatusIn(b.getId(), INBOX_STATUSES);
            out.add(new BoxSummary(b, b.isSealed(now), unread, visible));
        }
        return out;
    }

    /**
     * 박스 만들기. sealUntil 이 null 이면 바로 열리는 박스.
     * fromLetter: 이 브라우저가 최근 7일 안에 편지를 보낸 적이 있으면 true(발신자 → 박스 전환 지표).
     * BOX_CREATED 에는 그 참·거짓만 남기고 발신자 해시는 남기지 않는다(회원과 익명 발신자를 잇지 않게).
     */
    @Transactional
    public MusicBox create(Long memberId, String rawTitle, String rawDescription, Instant sealUntil,
                           String senderTokenHash) {
        Instant now = clock.instant();
        // 탈퇴한 계정의 세션이 남아 있으면 FK 위반(500) 대신 다시 로그인하게 한다.
        if (!members.existsById(memberId)) {
            throw noMember();
        }
        if (boxes.countByMemberIdAndStatus(memberId, BoxStatus.ACTIVE) >= MAX_ACTIVE_BOXES) {
            throw Exceptions.badRequest("TOO_MANY_BOXES", "뮤직박스는 " + MAX_ACTIVE_BOXES + "개까지 만들 수 있어요.");
        }
        String title = checked(policy.checkPublicText(rawTitle, MusicBox.TITLE_MAX, "제목", true));
        String description = checked(policy.checkPublicText(rawDescription, MusicBox.DESCRIPTION_MAX, "소개", false));
        if (sealUntil != null) {
            try {
                BoxSealPolicy.validate(sealUntil, now, now);
            } catch (InvalidTransitionException e) {
                throw Exceptions.badRequest("INVALID_SEAL", e.getMessage());
            }
        }
        String slug = ids.slug();
        for (int i = 0; i < 5 && boxes.existsBySlug(slug); i++) {
            slug = ids.slug();
        }
        MusicBox box;
        try {
            box = boxes.save(MusicBox.create(memberId, slug, title, description, sealUntil, now));
        } catch (DataIntegrityViolationException e) {
            // 다른 기기에서 탈퇴하는 중이었다(회원 행 잠금이 풀린 뒤 FK 확인이 실패한다). 이 트랜잭션의 스냅숏에는
            // 회원이 아직 보이므로 다시 읽지 않고 제약 이름으로 가린다.
            if (isMissingMember(e)) {
                throw noMember();
            }
            throw e;
        }
        boolean fromLetter = senderTokenHash != null
                && letters.existsBySenderTokenHashAndCreatedAtAfter(senderTokenHash, now.minus(Duration.ofDays(7)));
        events.record(EventType.BOX_CREATED, box.getId(), memberId, null,
                Map.of("from_letter", fromLetter, "sealed", sealUntil != null));
        metrics.boxCreated();
        return box;
    }

    @Transactional(readOnly = true)
    public MusicBox getOwned(Long memberId, Long boxId) {
        MusicBox box = boxes.findById(boxId).filter(b -> b.isActive() && b.isOwnedBy(memberId))
                .orElseThrow(() -> new Exceptions.NotFoundException("뮤직박스를 찾을 수 없어요."));
        return box;
    }

    @Transactional
    public void update(Long memberId, Long boxId, String rawTitle, String rawDescription) {
        MusicBox box = lockOwned(memberId, boxId);
        String title = checked(policy.checkPublicText(rawTitle, MusicBox.TITLE_MAX, "제목", true));
        String description = checked(policy.checkPublicText(rawDescription, MusicBox.DESCRIPTION_MAX, "소개", false));
        box.rename(title, description, clock.instant());
    }

    @Transactional
    public void changeSeal(Long memberId, Long boxId, Instant sealUntil) {
        MusicBox box = lockOwned(memberId, boxId);
        try {
            box.changeSeal(sealUntil, clock.instant());
        } catch (InvalidTransitionException e) {
            throw Exceptions.badRequest("INVALID_SEAL", e.getMessage());
        }
    }

    /** 조기 개봉. 개봉 뒤에는 다시 봉인할 수 없다. 모아 두던 봉인 중 알림은 보내지 않는다. */
    @Transactional
    public void openEarly(Long memberId, Long boxId) {
        MusicBox box = lockOwned(memberId, boxId);
        Instant now = clock.instant();
        if (!box.isSealed(now)) {
            throw Exceptions.badRequest("NOT_SEALED", "여는 날이 정해진 박스가 아니에요.");
        }
        Long batchId = box.getNotifyBatchId();
        if (boxes.markOpened(boxId, now) == 1) {
            notifications.cancelBatch(batchId);
            events.record(EventType.BOX_OPENED, boxId, memberId, null, Map.of("early", true));
        }
    }

    /**
     * 편지 받기 잠시 멈춤(봉인 중에도 된다). 멈추면 보내기 화면에 안내가 보이고 보내기는 409 로 막힌다.
     * 박스 링크·받은 편지는 그대로다.
     */
    @Transactional
    public void setPaused(Long memberId, Long boxId, boolean paused) {
        MusicBox box = lockOwned(memberId, boxId);
        Instant now = clock.instant();
        if (paused) {
            box.pause(now);
        } else {
            box.resume(now);
        }
    }

    /**
     * 박스 삭제: 편지는 내용을 비운 DELETED(해시는 90일 뒤 정리), 박스는 DELETED. 박스 행을 잠근 뒤
     * 현재 값 기준 UPDATE 로 지우고, 카드 이미지 파일도 커밋 뒤 바로 지운다. 모아 두던 새 편지 알림은 보내지 않는다.
     */
    @Transactional
    public void delete(Long memberId, Long boxId) {
        MusicBox box = lockOwned(memberId, boxId);
        Instant now = clock.instant();
        notifications.cancelBatch(box.getNotifyBatchId());
        letters.deleteAllInBoxes(List.of(boxId), LetterStatus.DELETED, now);
        subscriptions.deleteByBoxIds(List.of(boxId));
        cards.letters(letters.findPublicIdsByBoxIdIn(List.of(boxId)));
        cards.box(box.getSlug());
        box.markDeleted(now);
    }

    private MusicBox lockOwned(Long memberId, Long boxId) {
        return locks.lockBox(boxId).filter(b -> b.isActive() && b.isOwnedBy(memberId))
                .orElseThrow(() -> new Exceptions.NotFoundException("뮤직박스를 찾을 수 없어요."));
    }

    private static boolean isMissingMember(DataIntegrityViolationException e) {
        String m = e.getMostSpecificCause().getMessage();
        return m != null && m.contains("fk_music_box_member");
    }

    private static Exceptions.UserFacingException noMember() {
        return new Exceptions.UserFacingException(org.springframework.http.HttpStatus.UNAUTHORIZED, "NO_MEMBER",
                "계정을 찾을 수 없어요. 다시 로그인해 주세요.");
    }

    private static String checked(MessagePolicy.Result r) {
        if (!r.ok()) {
            throw Exceptions.badRequest("INVALID_" + r.rule().toUpperCase(), r.userMessage());
        }
        return r.message();
    }
}
