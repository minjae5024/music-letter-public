package kr.musicletter.app.box;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import kr.musicletter.app.card.CardEvictor;
import kr.musicletter.app.common.Exceptions;
import kr.musicletter.app.common.Times;
import kr.musicletter.app.notify.NotificationService;
import kr.musicletter.app.ops.EventRecorder;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.BoxStatus;
import kr.musicletter.domain.EventType;
import kr.musicletter.domain.InvalidTransitionException;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.LetterStatus;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.domain.SenderBlock;
import kr.musicletter.infra.persistence.LetterNotifySubscriptionRepository;
import kr.musicletter.infra.persistence.LetterRepository;
import kr.musicletter.infra.persistence.MusicBoxRepository;
import kr.musicletter.infra.persistence.SenderBlockRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 수신함: 목록·열람·공개·숨김·삭제·발신자 차단. 봉인 중에는 곡 수와 도착 시각만 보이고 편지를 다룰 수 없다
 * (내용을 보지 않고 하는 "오늘 들어온 편지 모두 숨기기"만 봉인 중에도 된다).
 * 편지 상태를 바꿀 때는 박스 행 → 편지 행 순서로 잠그고(LetterLocks), 공개 곡 수는 원자적 UPDATE 로 바꾼다.
 */
@Service
public class InboxService {

    public static final int PAGE_SIZE = 20;
    private static final List<LetterStatus> OPEN_STATUSES = List.of(LetterStatus.RECEIVED, LetterStatus.PUBLISHED);

    private final MusicBoxRepository boxes;
    private final LetterRepository letters;
    private final SenderBlockRepository blocks;
    private final LetterNotifySubscriptionRepository subscriptions;
    private final NotificationService notifications;
    private final EventRecorder events;
    private final LetterLocks locks;
    private final CardEvictor cards;
    private final Clock clock;
    private final MusicLetterProperties props;

    public InboxService(MusicBoxRepository boxes, LetterRepository letters, SenderBlockRepository blocks,
                        LetterNotifySubscriptionRepository subscriptions, NotificationService notifications,
                        EventRecorder events, LetterLocks locks, CardEvictor cards, Clock clock,
                        MusicLetterProperties props) {
        this.boxes = boxes;
        this.letters = letters;
        this.blocks = blocks;
        this.subscriptions = subscriptions;
        this.notifications = notifications;
        this.events = events;
        this.locks = locks;
        this.cards = cards;
        this.clock = clock;
        this.props = props;
    }

    public enum Tab {
        ALL(List.of(LetterStatus.RECEIVED, LetterStatus.PUBLISHED, LetterStatus.ADMIN_BLOCKED)),
        PUBLISHED(List.of(LetterStatus.PUBLISHED)),
        HIDDEN(List.of(LetterStatus.HIDDEN));

        private final List<LetterStatus> statuses;

        Tab(List<LetterStatus> statuses) {
            this.statuses = statuses;
        }

        public List<LetterStatus> statuses() {
            return statuses;
        }

        public static Tab parse(String s) {
            if (s == null) {
                return ALL;
            }
            return switch (s) {
                case "published" -> PUBLISHED;
                case "hidden" -> HIDDEN;
                default -> ALL;
            };
        }

        public String param() {
            return name().toLowerCase();
        }
    }

    /** arrivals: 봉인 중일 때 가장 최근 도착 시각(최대 1개). */
    /** justOpened: 여는 날이 있던 박스가 열린 지 {@link #JUST_OPENED} 안이다(수신함이 카드 저장을 권한다). */
    public record InboxView(MusicBox box, boolean sealed, Tab tab, Page<Letter> letters, List<Instant> arrivals,
                            long countAll, long countPublished, long countHidden, long unread, boolean justOpened) {
    }

    /** 박스가 열린 뒤 수신함이 "카드로 저장해 스토리에 올리기"를 앞세우는 기간. */
    public static final Duration JUST_OPENED = Duration.ofDays(3);

    @Transactional(readOnly = true)
    public InboxView view(Long memberId, Long boxId, Tab tab, int page) {
        MusicBox box = owned(memberId, boxId);
        Instant now = clock.instant();
        boolean sealed = box.isSealed(now);
        long all = letters.countByBoxIdAndStatusIn(boxId, Tab.ALL.statuses());
        long published = letters.countByBoxIdAndStatusIn(boxId, Tab.PUBLISHED.statuses());
        long hidden = letters.countByBoxIdAndStatusIn(boxId, Tab.HIDDEN.statuses());
        long unread = letters.countByBoxIdAndReadAtIsNullAndStatusIn(boxId, OPEN_STATUSES);
        if (sealed) {
            List<Instant> arrivals = letters.findArrivalTimes(boxId, LetterStatus.DELETED, PageRequest.of(0, 1));
            return new InboxView(box, true, tab, Page.empty(), arrivals, all + hidden, published, hidden, unread, false);
        }
        Page<Letter> pageOfLetters = letters.findByBoxIdAndStatusInOrderByCreatedAtDescIdDesc(boxId, tab.statuses(),
                PageRequest.of(Math.max(0, page), PAGE_SIZE));
        boolean justOpened = box.getOpenedAt() != null && box.getOpenedAt().isAfter(now.minus(JUST_OPENED));
        return new InboxView(box, false, tab, pageOfLetters, List.of(), all, published, hidden, unread, justOpened);
    }

    /**
     * 처음 열 때 read_at 을 찍고(조건부 UPDATE 라 한 번만), 발신자가 알림을 신청했으면 한 번 보낸다.
     * 메일이 꺼져 있으면(ML_MAIL_MODE=disabled) 보낼 수 없는 이메일을 보관하지 않고 신청 행을 바로 지운다.
     */
    @Transactional
    public void markRead(Long memberId, Long letterId) {
        Letter letter = ownedLetter(memberId, letterId, false);
        Instant now = clock.instant();
        if (letters.markRead(letter.getId(), now) == 1) {
            events.record(EventType.LETTER_READ, letter.getBoxId(), memberId, null);
            subscriptions.findByLetterId(letter.getId()).ifPresent(sub -> {
                if (props.mail().disabled()) {
                    subscriptions.delete(sub);
                    return;
                }
                if (sub.getNotifiedAt() == null) {
                    sub.markNotified(now);
                    MusicBox box = boxes.findById(letter.getBoxId()).orElseThrow();
                    notifications.senderNotify(letter, box, sub, now);
                }
            });
        }
    }

    @Transactional
    public void publish(Long memberId, Long letterId) {
        change(memberId, letterId, (l, now) -> l.publish(now), EventType.LETTER_PUBLISHED);
    }

    @Transactional
    public void unpublish(Long memberId, Long letterId) {
        change(memberId, letterId, (l, now) -> l.unpublish(), null);
    }

    @Transactional
    public void hide(Long memberId, Long letterId) {
        change(memberId, letterId, (l, now) -> l.hide(now), EventType.LETTER_HIDDEN);
    }

    @Transactional
    public void unhide(Long memberId, Long letterId) {
        change(memberId, letterId, (l, now) -> l.unhide(), null);
    }

    @Transactional
    public void delete(Long memberId, Long letterId) {
        change(memberId, letterId, (l, now) -> l.delete(now), EventType.LETTER_DELETED);
    }

    /**
     * 발신자 차단(이 회원의 모든 박스). hideOthers 면 그 발신자의 다른 편지도 숨긴다. 숨긴 편지 수.
     * 숨길 박스들을 id 순서로 먼저 잠그고, 편지는 잠금 읽기로 가져온다.
     */
    @Transactional
    public int blockSender(Long memberId, Long letterId, boolean hideOthers) {
        Long letterBoxId = letters.findBoxIdById(letterId)
                .orElseThrow(() -> new Exceptions.NotFoundException("편지를 찾을 수 없어요."));
        List<Long> boxIds = hideOthers ? boxes.findIdsByMemberIdAndStatus(memberId, BoxStatus.ACTIVE)
                : List.of(letterBoxId);
        if (!boxIds.contains(letterBoxId)) {
            throw new Exceptions.NotFoundException("편지를 찾을 수 없어요.");
        }
        List<Long> owned = new ArrayList<>();
        for (Long id : boxIds) {
            locks.lockBox(id).filter(b -> b.isActive() && b.isOwnedBy(memberId)).ifPresent(b -> owned.add(b.getId()));
        }
        MusicBox box = boxes.findById(letterBoxId).filter(b -> owned.contains(b.getId()))
                .orElseThrow(() -> new Exceptions.NotFoundException("뮤직박스를 찾을 수 없어요."));
        Letter letter = locks.lockLetter(letterId).filter(l -> l.getStatus() != LetterStatus.DELETED)
                .orElseThrow(() -> new Exceptions.NotFoundException("편지를 찾을 수 없어요."));
        Instant now = clock.instant();
        requireOpen(box, letter, now);
        String hash = letter.getSenderTokenHash();
        if (hash == null) {
            throw Exceptions.badRequest("CANNOT_BLOCK", "이 편지는 보낸 사람을 구분할 수 없어 차단할 수 없어요.");
        }
        if (!blocks.existsByMemberIdAndSenderTokenHash(memberId, hash)) {
            blocks.save(new SenderBlock(memberId, hash, now));
        }
        List<Letter> targets = hideOthers ? letters.lockBySenderInBoxes(owned, hash, OPEN_STATUSES) : List.of(letter);
        int hidden = 0;
        for (Letter l : targets) {
            if (l.getStatus() == LetterStatus.RECEIVED || l.getStatus() == LetterStatus.PUBLISHED) {
                LetterStatus before = l.getStatus();
                l.hide(now);
                adjustPublished(l.getBoxId(), before, l.getStatus());
                hidden++;
            }
        }
        return hidden;
    }

    /**
     * 오늘(KST) 들어온 편지 중 받은·공개 상태인 것을 모두 숨긴다. 내용을 보지 않는 조치라 봉인 중에도 된다.
     * 숨긴 편지는 숨김 탭에서 다시 꺼낼 수 있다. 숨긴 편지 수.
     */
    @Transactional
    public int hideArrivedToday(Long memberId, Long boxId) {
        MusicBox box = locks.lockBox(boxId).filter(b -> b.isActive() && b.isOwnedBy(memberId))
                .orElseThrow(() -> new Exceptions.NotFoundException("뮤직박스를 찾을 수 없어요."));
        Instant now = clock.instant();
        Instant since = Times.startOfKstDay(Times.kstDate(now));
        int hidden = 0;
        int delta = 0;
        for (Letter l : letters.lockArrivedSince(box.getId(), since, OPEN_STATUSES)) {
            LetterStatus before = l.getStatus();
            l.hide(now);
            delta += MusicBox.publishedDelta(before, l.getStatus());
            hidden++;
        }
        if (delta != 0) {
            boxes.adjustPublishedCount(box.getId(), delta);
        }
        if (hidden > 0) {
            events.record(EventType.LETTER_HIDDEN, box.getId(), memberId, null, Map.of("bulk", hidden));
        }
        return hidden;
    }

    private interface Change {
        void apply(Letter letter, Instant now);
    }

    private void change(Long memberId, Long letterId, Change change, EventType event) {
        LetterLocks.Locked locked = lockOwned(memberId, letterId);
        MusicBox box = locked.box();
        Letter letter = locked.letter();
        Instant now = clock.instant();
        requireOpen(box, letter, now);
        LetterStatus before = letter.getStatus();
        try {
            change.apply(letter, now);
        } catch (InvalidTransitionException e) {
            throw Exceptions.conflict(e.getMessage());
        }
        adjustPublished(box.getId(), before, letter.getStatus());
        if (letter.getStatus() == LetterStatus.DELETED) {
            cards.letter(letter.getPublicId());
            // 지운 편지의 "열면 알림" 신청(발신자 이메일)은 더 쓸 일이 없어 같은 트랜잭션에서 지운다.
            subscriptions.deleteByLetterIds(List.of(letter.getId()));
        }
        if (event != null) {
            events.record(event, box.getId(), memberId, null, Map.of("from", before.name()));
        }
    }

    private void adjustPublished(Long boxId, LetterStatus before, LetterStatus after) {
        int delta = MusicBox.publishedDelta(before, after);
        if (delta != 0) {
            boxes.adjustPublishedCount(boxId, delta);
        }
    }

    /** 잠근 내 박스의 편지. 남의 편지·지운 편지·닫힌 박스는 404. */
    private LetterLocks.Locked lockOwned(Long memberId, Long letterId) {
        return locks.lock(letterId)
                .filter(x -> x.letter().getStatus() != LetterStatus.DELETED && x.box().isActive()
                        && x.box().isOwnedBy(memberId))
                .orElseThrow(() -> new Exceptions.NotFoundException("편지를 찾을 수 없어요."));
    }

    /** 봉인 중이거나 관리자가 조치한 편지는 다룰 수 없다(내용을 못 보는 상태에서 다루지 않게). */
    private static void requireOpen(MusicBox box, Letter letter, Instant now) {
        if (box.isSealed(now)) {
            throw Exceptions.badRequest("SEALED", "박스가 열린 뒤에 볼 수 있어요.");
        }
        if (letter.getStatus() == LetterStatus.ADMIN_BLOCKED) {
            throw Exceptions.conflict("운영 정책으로 임시 조치된 편지예요.");
        }
    }

    private MusicBox owned(Long memberId, Long boxId) {
        return boxes.findById(boxId).filter(b -> b.isActive() && b.isOwnedBy(memberId))
                .orElseThrow(() -> new Exceptions.NotFoundException("뮤직박스를 찾을 수 없어요."));
    }

    /** 내 박스의 편지(읽기 전용 확인). requireOpen 이면 봉인 중·관리자 조치 편지를 막는다. */
    Letter ownedLetter(Long memberId, Long letterId, boolean requireOpen) {
        Letter letter = letters.findById(letterId)
                .filter(l -> l.getStatus() != LetterStatus.DELETED)
                .orElseThrow(() -> new Exceptions.NotFoundException("편지를 찾을 수 없어요."));
        MusicBox box = owned(memberId, letter.getBoxId());
        if (box.isSealed(clock.instant())) {
            throw Exceptions.badRequest("SEALED", "박스가 열린 뒤에 볼 수 있어요.");
        }
        if (requireOpen && letter.getStatus() == LetterStatus.ADMIN_BLOCKED) {
            throw Exceptions.conflict("운영 정책으로 임시 조치된 편지예요.");
        }
        return letter;
    }

    @Transactional(readOnly = true)
    public Letter getOwnedLetter(Long memberId, Long letterId) {
        return ownedLetter(memberId, letterId, false);
    }
}
