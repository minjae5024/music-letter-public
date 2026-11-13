package kr.musicletter.app.report;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kr.musicletter.app.box.LetterLocks;
import kr.musicletter.app.card.CardEvictor;
import kr.musicletter.app.common.Exceptions;
import kr.musicletter.app.ops.EventRecorder;
import kr.musicletter.domain.EventType;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.LetterStatus;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.domain.SenderBan;
import kr.musicletter.infra.Json;
import kr.musicletter.infra.persistence.LetterNotifySubscriptionRepository;
import kr.musicletter.infra.persistence.LetterRepository;
import kr.musicletter.infra.persistence.MusicBoxRepository;
import kr.musicletter.infra.persistence.SenderBanRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 신고와 별개로 관리자가 직접 하는 조치: 편지 삭제(임시조치한 편지 포함), 박스 정지·해제, 발신자 차단·해제, 박스 조회.
 * 모든 조치는 event_log 에 ADMIN_ACTION(조치한 관리자 member_id, 종류, 대상, 메모)으로 남긴다.
 */
@Service
public class ModerationService {

    public static final int NOTE_MAX = 200;
    public static final int BOX_LETTERS_PAGE = 50;

    private final LetterRepository letters;
    private final MusicBoxRepository boxes;
    private final SenderBanRepository bans;
    private final LetterLocks locks;
    private final CardEvictor cards;
    private final LetterNotifySubscriptionRepository subscriptions;
    private final EventRecorder events;
    private final JdbcClient jdbc;
    private final Clock clock;

    public ModerationService(LetterRepository letters, MusicBoxRepository boxes, SenderBanRepository bans,
                             LetterLocks locks, CardEvictor cards, LetterNotifySubscriptionRepository subscriptions,
                             EventRecorder events, JdbcClient jdbc, Clock clock) {
        this.letters = letters;
        this.boxes = boxes;
        this.bans = bans;
        this.locks = locks;
        this.cards = cards;
        this.subscriptions = subscriptions;
        this.events = events;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** 편지 삭제(내용을 비운 DELETED). 임시조치·숨김 편지도 지울 수 있다. */
    @Transactional
    public void deleteLetter(Long letterId, String note, Long adminMemberId) {
        LetterLocks.Locked locked = locks.lock(letterId)
                .orElseThrow(() -> new Exceptions.NotFoundException("편지를 찾을 수 없어요."));
        Letter letter = locked.letter();
        if (letter.getStatus() == LetterStatus.DELETED) {
            throw Exceptions.conflict("이미 지운 편지예요.");
        }
        LetterStatus before = letter.getStatus();
        letter.delete(clock.instant());
        int delta = MusicBox.publishedDelta(before, letter.getStatus());
        if (delta != 0) {
            boxes.adjustPublishedCount(locked.box().getId(), delta);
        }
        cards.letter(letter.getPublicId());
        subscriptions.deleteByLetterIds(List.of(letter.getId()));
        record("LETTER_DELETE", locked.box().getId(), adminMemberId, note, Map.of("letter", letter.getPublicId(),
                "from", before.name()));
    }

    /** 박스 정지: 공개 페이지·보내기·카드가 410·404 가 된다. 주인은 수신함을 그대로 본다. */
    @Transactional
    public void suspendBox(String slug, String note, Long adminMemberId) {
        MusicBox box = lockActiveBox(slug);
        if (box.isSuspended()) {
            throw Exceptions.conflict("이미 정지한 박스예요.");
        }
        box.suspend(clock.instant());
        cards.box(box.getSlug());
        record("BOX_SUSPEND", box.getId(), adminMemberId, note, Map.of("box", box.getSlug()));
    }

    @Transactional
    public void unsuspendBox(String slug, String note, Long adminMemberId) {
        MusicBox box = lockActiveBox(slug);
        if (!box.isSuspended()) {
            throw Exceptions.conflict("정지한 박스가 아니에요.");
        }
        box.unsuspend(clock.instant());
        record("BOX_UNSUSPEND", box.getId(), adminMemberId, note, Map.of("box", box.getSlug()));
    }

    /**
     * 이 편지를 보낸 사람(브라우저 구분값 해시)을 모든 박스에서 1년 동안 막는다. 막힌 사람에게는 성공처럼 보인다.
     * 이미 막혀 있으면 그대로 둔다.
     */
    @Transactional
    public SenderBan banSender(Long letterId, String note, Long adminMemberId) {
        Letter letter = letters.findById(letterId)
                .orElseThrow(() -> new Exceptions.NotFoundException("편지를 찾을 수 없어요."));
        String hash = letter.getSenderTokenHash();
        if (hash == null) {
            throw Exceptions.badRequest("CANNOT_BAN", "이 편지는 보낸 사람을 구분할 수 없어 막을 수 없어요.");
        }
        Instant now = clock.instant();
        SenderBan existing = bans.findBySenderTokenHash(hash).orElse(null);
        if (existing != null && existing.activeAt(now)) {
            return existing;
        }
        if (existing != null) {
            bans.delete(existing);
            bans.flush();
        }
        SenderBan ban = bans.save(SenderBan.of(hash, letter.getPublicId(), clip(note), adminMemberId, now));
        record("SENDER_BAN", letter.getBoxId(), adminMemberId, note, Map.of("letter", letter.getPublicId(),
                "ban", ban.getId()));
        return ban;
    }

    @Transactional
    public void liftBan(Long banId, Long adminMemberId) {
        SenderBan ban = bans.findById(banId)
                .orElseThrow(() -> new Exceptions.NotFoundException("차단 기록을 찾을 수 없어요."));
        bans.delete(ban);
        record("SENDER_UNBAN", null, adminMemberId, null, Map.of("ban", banId));
    }

    @Transactional(readOnly = true)
    public List<SenderBan> activeBans() {
        return bans.findByExpiresAtAfterOrderByCreatedAtDesc(clock.instant(), PageRequest.of(0, 200));
    }

    @Transactional(readOnly = true)
    public boolean isBanned(String senderTokenHash) {
        return senderTokenHash != null && bans.existsBySenderTokenHashAndExpiresAtAfter(senderTokenHash, clock.instant());
    }

    public record BoxView(MusicBox box, Page<Letter> letters) {
    }

    /** 관리 화면: slug 로 박스와 편지(지운 편지 포함, 최근 50통씩)를 본다. */
    @Transactional(readOnly = true)
    public BoxView box(String slug, int page) {
        MusicBox box = boxes.findBySlug(slug)
                .orElseThrow(() -> new Exceptions.NotFoundException("뮤직박스를 찾을 수 없어요."));
        return new BoxView(box, letters.findByBoxIdOrderByIdDesc(box.getId(),
                PageRequest.of(Math.max(0, page), BOX_LETTERS_PAGE)));
    }

    /** 관리자 조치 기록 한 줄(event_log ADMIN_ACTION). letter 는 편지 대상일 때만 있다. */
    public record ActionLog(Instant at, Long adminMemberId, String action, String letter, String note) {
    }

    /** 이 박스에 한 관리자 조치(최근 50건). */
    @Transactional(readOnly = true)
    public List<ActionLog> actions(Long boxId) {
        return jdbc.sql("SELECT created_at, member_id, meta FROM event_log WHERE type = 'ADMIN_ACTION' AND box_id = :box "
                        + "ORDER BY id DESC LIMIT 50")
                .param("box", boxId)
                .query((rs, n) -> {
                    Map<String, Object> meta = Json.map(rs.getString("meta"));
                    Timestamp at = rs.getTimestamp("created_at");
                    long admin = rs.getLong("member_id");
                    return new ActionLog(at.toInstant(), rs.wasNull() ? null : admin, String.valueOf(meta.get("action")),
                            meta.get("letter") == null ? null : String.valueOf(meta.get("letter")),
                            meta.get("note") == null ? null : String.valueOf(meta.get("note")));
                })
                .list();
    }

    private MusicBox lockActiveBox(String slug) {
        Long id = boxes.findIdBySlug(slug)
                .orElseThrow(() -> new Exceptions.NotFoundException("뮤직박스를 찾을 수 없어요."));
        MusicBox box = locks.lockBox(id)
                .orElseThrow(() -> new Exceptions.NotFoundException("뮤직박스를 찾을 수 없어요."));
        if (!box.isActive()) {
            throw Exceptions.conflict("주인이 지운 박스예요.");
        }
        return box;
    }

    private void record(String action, Long boxId, Long adminMemberId, String note, Map<String, Object> target) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("action", action);
        meta.putAll(target);
        String n = clip(note);
        if (n != null) {
            meta.put("note", n);
        }
        events.record(EventType.ADMIN_ACTION, boxId, adminMemberId, null, meta);
    }

    private static String clip(String note) {
        String t = ReportService.trim(note);
        return t == null ? null : (t.length() > NOTE_MAX ? t.substring(0, NOTE_MAX) : t);
    }
}
