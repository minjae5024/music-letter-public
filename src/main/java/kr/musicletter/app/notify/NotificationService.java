package kr.musicletter.app.notify;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import kr.musicletter.app.common.Times;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.EmailVerification;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.LetterNotifySubscription;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.domain.NotificationOutbox;
import kr.musicletter.domain.NotifyChannel;
import kr.musicletter.domain.OutboxEnums.OutboxChannel;
import kr.musicletter.domain.OutboxEnums.OutboxStatus;
import kr.musicletter.domain.OutboxEnums.OutboxType;
import kr.musicletter.domain.Report;
import kr.musicletter.infra.Json;
import kr.musicletter.infra.persistence.NotificationOutboxRepository;
import kr.musicletter.infra.redis.RedisCounters;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 알림을 아웃박스에 기록한다(호출한 쪽 트랜잭션 안). 실제 발송은 OutboxWorker.
 * 같은 알림은 dedupe_key 유니크로 한 번만 들어간다.
 * 새 편지 알림은 박스마다 묶는다: 한동안 조용했던 박스의 첫 편지는 바로 알리고, 그 뒤 BATCH_WINDOW 안에 온 편지는
 * 모아서 "N통 더" 한 번으로 알린다(편지가 계속 오면 BATCH_WINDOW 마다 한 번). 박스마다 하루 DAILY_CAP 번까지만 보낸다.
 * 박스 행을 잠근 보내기 트랜잭션 안에서 불리므로 같은 박스의 알림 상태를 동시에 바꾸지 않는다.
 * 메일이 꺼져 있으면(ML_MAIL_MODE=disabled) 이메일 알림은 아예 기록하지 않는다. 회원의 저장 채널(EMAIL)은 바꾸지 않고
 * 실효 채널로만 받지 않음으로 본다(다시 켜면 그대로 돌아온다).
 */
@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    public static final Duration BATCH_WINDOW = Duration.ofMinutes(20);
    /** 박스 하나의 하루(KST) 새 편지 알림 상한(바로 알림 + 모아 알림). */
    public static final int DAILY_CAP = 20;

    private final NotificationOutboxRepository outbox;
    private final RedisCounters counters;
    private final MusicLetterProperties props;

    public NotificationService(NotificationOutboxRepository outbox, RedisCounters counters,
                               MusicLetterProperties props) {
        this.outbox = outbox;
        this.counters = counters;
        this.props = props;
    }

    /** 회원의 실효 채널. 저장값이 이메일이어도 메일이 꺼져 있으면 받지 않음이다(저장값은 그대로). */
    public NotifyChannel effectiveChannel(Member member) {
        if (member.getNotifyChannel() == NotifyChannel.EMAIL && mailDisabled()) {
            return NotifyChannel.NONE;
        }
        return member.getNotifyChannel();
    }

    /** 회원의 현재 채널. 이메일은 인증된 주소가 있어야 한다. 보낼 수 없으면 null. */
    OutboxChannel channelFor(Member member) {
        if (member == null) {
            return null;
        }
        NotifyChannel channel = effectiveChannel(member);
        if (channel == NotifyChannel.KAKAO) {
            return OutboxChannel.KAKAO;
        }
        if (channel == NotifyChannel.EMAIL && member.hasVerifiedEmail()) {
            return OutboxChannel.EMAIL;
        }
        return null;
    }

    private boolean mailDisabled() {
        return props.mail().disabled();
    }

    /** 새 편지 알림. box 는 보내기 트랜잭션에서 잠근 엔티티(알림 묶음 상태를 여기서 바꾼다). */
    public void letterReceived(Member owner, MusicBox box, Letter letter, boolean sealed, Instant now) {
        OutboxChannel channel = channelFor(owner);
        if (channel == null) {
            return;
        }
        // 1. 아직 나가지 않은 모아 알림이 있으면 한 통을 더한다(워커가 집어 보내는 중이면 새로 만든다).
        Instant last = box.getNotifyLastAt();
        if (box.getNotifyBatchId() != null && last != null && now.isBefore(last)
                && outbox.addToBatch(box.getNotifyBatchId(), now, last.plusSeconds(1)) == 1) {
            return;
        }
        long sentToday = countToday(box, now);
        if (sentToday > DAILY_CAP) {
            return;
        }
        boolean lastToday = sentToday == DAILY_CAP;
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("boxId", box.getId());
        p.put("boxTitle", box.getTitle());
        p.put("sealed", sealed);
        if (sealed && box.getSealUntil() != null) {
            p.put("sealUntil", Times.shortDateTime(box.getSealUntil()));
        }
        if (lastToday) {
            p.put("lastToday", true);
        }
        // 2. 조용했던 박스: 바로 알린다.
        if (last == null || !now.isBefore(last.plus(BATCH_WINDOW))) {
            p.put("seq", letter.getSeqNo());
            if (!sealed) {
                // 직접 적은 노래는 제목·가수를 영상 제목·채널 자리에 쓴다.
                p.put("videoTitle", letter.hasVideo() ? letter.getVideoTitle() : letter.getSongTitle());
                p.put("channel", letter.hasVideo() ? letter.getChannelTitle() : letter.getSongArtist());
            }
            save(NotificationOutbox.create(channel, OutboxType.LETTER_RECEIVED, owner.getId(), null, "LETTER",
                    letter.getId(), Json.write(p), now));
            box.recordNotify(now, null);
            return;
        }
        // 3. 방금 알린 박스: 다음 알림 시각에 모아 보낸다. 예약해 둔 묶음 시각이 아직 오지 않았으면 그 시각을 쓴다.
        // 바로 보낸 알림(묶음 없음) 뒤에는 늘 BATCH_WINDOW 뒤다(동시에 온 발신의 now 가 조금 앞서도 곧바로 두 번 울리지 않게).
        Instant at = box.getNotifyBatchId() != null && last.isAfter(now) ? last : last.plus(BATCH_WINDOW);
        p.put("count", 1);
        NotificationOutbox batch = NotificationOutbox.create(channel, OutboxType.LETTER_BATCH, owner.getId(), null,
                "LETTER", letter.getId(), Json.write(p), now);
        batch.scheduleAt(at);
        NotificationOutbox saved = save(batch);
        box.recordNotify(at, saved == null ? null : saved.getId());
    }

    /**
     * 모아 두던 "N통 더" 알림을 보내지 않는다. 봉인이 열리면(개봉 알림이 통 수를 알린다), 박스를 지우면 부른다.
     * 이미 나간 알림이면 아무것도 바뀌지 않는다.
     */
    public void cancelBatch(Long batchId) {
        if (batchId != null) {
            outbox.cancelPending(batchId, "batch dropped", OutboxStatus.PENDING, OutboxStatus.CANCELLED);
        }
    }

    /** 오늘 이 박스로 만든 새 편지 알림 수(이번 것 포함). Redis 가 안 되면 상한을 건너뛴다. */
    private long countToday(MusicBox box, Instant now) {
        try {
            return counters.increment("ml:notify:box:" + box.getId() + ":" + Times.dayKey(Times.kstDate(now)),
                    Duration.ofHours(48));
        } catch (RuntimeException e) {
            log.warn("notify cap skipped: {}", e.getClass().getSimpleName());
            return 1;
        }
    }

    public void sealOpened(Member owner, MusicBox box, Instant now) {
        OutboxChannel channel = channelFor(owner);
        if (channel == null) {
            return;
        }
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("boxId", box.getId());
        p.put("boxTitle", box.getTitle());
        p.put("letterCount", box.getLetterCount());
        save(NotificationOutbox.create(channel, OutboxType.SEAL_OPENED, owner.getId(), null, "BOX", box.getId(),
                Json.write(p), now));
    }

    public void emailVerification(Member member, EmailVerification verification, String rawToken, Instant now) {
        if (mailDisabled()) {
            return;
        }
        Map<String, Object> p = Map.of("token", rawToken);
        save(NotificationOutbox.create(OutboxChannel.EMAIL, OutboxType.EMAIL_VERIFY, member.getId(),
                verification.getEmail(), "VERIFY", verification.getId(), Json.write(p), now));
    }

    public void senderNotify(Letter letter, MusicBox box, LetterNotifySubscription subscription, Instant now) {
        if (mailDisabled()) {
            return;
        }
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("boxSlug", box.getSlug());
        p.put("boxTitle", box.getTitle());
        p.put("unsubscribeToken", subscription.getUnsubscribeToken());
        p.put("subscriptionId", subscription.getId());
        save(NotificationOutbox.create(OutboxChannel.EMAIL, OutboxType.SENDER_NOTIFY, null, subscription.getEmail(),
                "LETTER", letter.getId(), Json.write(p), now));
    }

    /**
     * 공개 신고 처리 결과. 신고한 회원에게 인증된 이메일이 있으면 그 주소로 보낸다(주소는 발송할 때 회원 정보에서 읽는다).
     * 이메일이 없으면 보내지 않는다. V6 이전에 비회원이 적은 연락 이메일(contact_email)이 있는 신고는 그 주소로 보낸다.
     */
    public void reportResult(Report report, Member reporter, Instant now) {
        if (mailDisabled()) {
            return;
        }
        String legacyEmail = report.getContactEmail() == null || report.getContactEmail().isBlank() ? null
                : report.getContactEmail();
        Long memberId = null;
        if (legacyEmail == null) {
            if (reporter == null || !reporter.hasVerifiedEmail() || !reporter.getId().equals(report.getReporterMemberId())) {
                return;
            }
            memberId = reporter.getId();
        }
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("action", report.getAction() == null ? "NONE" : report.getAction().name());
        p.put("actionLabel", report.getAction() == null ? "" : report.getAction().label());
        p.put("reportedAt", Times.shortDateTime(report.getCreatedAt()));
        save(NotificationOutbox.create(OutboxChannel.EMAIL, OutboxType.REPORT_RESULT, memberId, legacyEmail,
                "REPORT", report.getId(), Json.write(p), now));
    }

    /**
     * 저녁 요약. 키는 날짜가 아니라 묶은 알림 중 마지막 아웃박스 번호라서, 같은 날 두 번 돌려도
     * 새로 쌓인 알림은 새 요약으로 나가고 같은 묶음은 두 번 들어가지 않는다.
     */
    public void digest(Long memberId, long lastOutboxId, String dayKey, Map<String, Object> payload, Instant now) {
        if (mailDisabled()) {
            return;
        }
        String key = "DIGEST:EMAIL:M" + memberId + ":O" + lastOutboxId;
        save(NotificationOutbox.createWithKey(key, OutboxChannel.EMAIL, OutboxType.DIGEST, memberId, null, "DAY",
                Long.parseLong(dayKey), Json.write(payload), now));
    }

    /** 알림용 이메일을 지우면 아직 보내지 않은 인증 메일은 보내지 않는다(호출한 쪽 트랜잭션 안). */
    public int cancelPendingVerification(Long memberId) {
        return outbox.cancelPendingOfType(memberId, OutboxType.EMAIL_VERIFY, OutboxStatus.PENDING,
                OutboxStatus.CANCELLED);
    }

    private NotificationOutbox save(NotificationOutbox o) {
        if (!outbox.existsByDedupeKey(o.getDedupeKey())) {
            return outbox.save(o);
        }
        return null;
    }
}
