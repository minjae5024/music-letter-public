package kr.musicletter.app.notify;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import kr.musicletter.app.ops.EventRecorder;
import kr.musicletter.app.ops.MlMetrics;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.EventType;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.NotificationOutbox;
import kr.musicletter.domain.NotifyChannel;
import kr.musicletter.domain.OutboxEnums.OutboxChannel;
import kr.musicletter.domain.OutboxEnums.OutboxStatus;
import kr.musicletter.domain.OutboxEnums.OutboxType;
import kr.musicletter.infra.Json;
import kr.musicletter.infra.discord.DiscordNotifier;
import kr.musicletter.infra.kakao.KakaoApi;
import kr.musicletter.infra.mail.MailBudget;
import kr.musicletter.infra.mail.MailGateway;
import kr.musicletter.infra.persistence.LetterNotifySubscriptionRepository;
import kr.musicletter.infra.persistence.MemberRepository;
import kr.musicletter.infra.persistence.NotificationOutboxRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 아웃박스 워커(10초마다). 짧은 트랜잭션으로 20건을 잠그고 리스(5분)를 건 뒤,
 * 트랜잭션 밖에서 보내고 결과를 다시 짧은 트랜잭션으로 기록한다(최소 1회 발송).
 */
@Service
public class OutboxWorker {

    private static final Logger log = LoggerFactory.getLogger(OutboxWorker.class);
    private static final int BATCH = 20;
    private static final Duration LEASE = Duration.ofMinutes(5);
    /**
     * 메일 모드를 바꾸는 배포에서는 두 슬롯이 1분쯤 함께 돈다. 메일이 꺼진 슬롯은 이보다 어린 EMAIL 행을 취소하지 않고 미뤄,
     * 아직 메일을 보내는 슬롯이 보내게 한다. 그보다 오래된 행(전환 전에 남은 것)만 취소한다.
     */
    public static final Duration MAIL_SWITCH_GRACE = Duration.ofMinutes(2);
    private static final Duration MAIL_SWITCH_RETRY = Duration.ofSeconds(30);
    static final Duration FAILURE_WINDOW = Duration.ofHours(1);
    static final int FAILURE_ALERT_THRESHOLD = 10;

    private final NotificationOutboxRepository outbox;
    private final MemberRepository members;
    private final LetterNotifySubscriptionRepository subscriptions;
    private final MessageComposer composer;
    private final MailGateway mail;
    private final MailBudget mailBudget;
    private final KakaoTokenService kakao;
    private final DiscordNotifier discord;
    private final EventRecorder events;
    private final MlMetrics metrics;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final MusicLetterProperties props;

    public OutboxWorker(NotificationOutboxRepository outbox, MemberRepository members,
                        LetterNotifySubscriptionRepository subscriptions, MessageComposer composer, MailGateway mail,
                        MailBudget mailBudget, KakaoTokenService kakao, DiscordNotifier discord, EventRecorder events,
                        MlMetrics metrics, TransactionTemplate tx, Clock clock, MusicLetterProperties props) {
        this.outbox = outbox;
        this.members = members;
        this.subscriptions = subscriptions;
        this.composer = composer;
        this.mail = mail;
        this.mailBudget = mailBudget;
        this.kakao = kakao;
        this.discord = discord;
        this.events = events;
        this.metrics = metrics;
        this.tx = tx;
        this.clock = clock;
        this.props = props;
    }

    /** 보낼 차례가 된 알림을 처리하고 처리한 건수를 돌려준다. */
    public int processDue() {
        Instant now = clock.instant();
        List<Long> ids = tx.execute(s -> {
            List<Long> locked = outbox.lockDueIds(now, BATCH);
            if (!locked.isEmpty()) {
                outbox.lease(locked, now.plus(LEASE));
            }
            return locked;
        });
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        for (Long id : ids) {
            try {
                processOne(id);
            } catch (RuntimeException e) {
                log.error("outbox {} processing crashed", id, e);
            }
        }
        return ids.size();
    }

    void processOne(Long id) {
        NotificationOutbox o = outbox.findById(id).orElse(null);
        if (o == null || o.getStatus() != OutboxStatus.PENDING) {
            return;
        }
        Instant now = clock.instant();
        Member member = o.getMemberId() == null ? null : members.findById(o.getMemberId()).orElse(null);
        if (o.getMemberId() != null && member == null) {
            finish(id, n -> n.cancel("member deleted"));
            return;
        }
        if (member != null && memberChannelType(o.getType()) && !channelMatches(member, o.getChannel())) {
            finish(id, n -> n.cancel("channel changed"));
            return;
        }
        // 메일이 꺼져 있으면(ML_MAIL_MODE=disabled) 모드를 바꾸기 전에 남은 EMAIL 행을 여기서 취소한다. 막 생긴 행은
        // 함께 도는 다른 슬롯이 보낼 수 있게 잠깐 미룬다(MAIL_SWITCH_GRACE). 예산·디스코드·게이트웨이는 건드리지 않는다
        // (mail-400/450/auth 경보가 나지 않게). 발신자 알림이면 보낼 수 없게 된 신청 행(발신자 이메일)도 지운다.
        if (o.getChannel() == OutboxChannel.EMAIL && props.mail().disabled()) {
            if (o.getCreatedAt() != null && o.getCreatedAt().isAfter(now.minus(MAIL_SWITCH_GRACE))) {
                finish(id, n -> n.scheduleAt(now.plus(MAIL_SWITCH_RETRY)));
                return;
            }
            finish(id, n -> n.cancel("mail disabled"));
            deleteSenderSubscription(o);
            metrics.notification(o.getChannel().name(), "cancelled");
            return;
        }
        MessageComposer.Composed msg = composer.compose(o, member);
        try {
            if (o.getChannel() == OutboxChannel.EMAIL) {
                String to = o.getRecipient() != null ? o.getRecipient()
                        : (member != null && member.hasVerifiedEmail() ? member.getEmail() : null);
                if (to == null) {
                    finish(id, n -> n.cancel("no verified email"));
                    return;
                }
                if (!mailBudget.tryAcquire(now)) {
                    budgetExhausted(id, o.getType(), now);
                    return;
                }
                try {
                    metrics.externalVoid("gmail", () -> mail.send(to, msg.subject(), msg.text()));
                } catch (RuntimeException e) {
                    mailBudget.release(now);
                    throw e;
                }
                if (mailBudget.used(now) >= Math.round(mailBudget.dailyLimit() * 400.0 / 450.0)) {
                    discord.alert("mail-400", "오늘 메일 발송 " + mailBudget.used(now) + "/" + mailBudget.dailyLimit() + "통.");
                }
            } else {
                metrics.externalVoid("kakao", () -> kakao.sendToMe(o.getMemberId(), msg.text(), msg.link(),
                        msg.buttonTitle()));
            }
        } catch (KakaoTokenService.KakaoDisconnectedException e) {
            finish(id, n -> n.cancel("kakao disconnected"));
            metrics.notification(o.getChannel().name(), "cancelled");
            return;
        } catch (RuntimeException e) {
            String error = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
            boolean[] last = new boolean[1];
            finish(id, n -> last[0] = n.markFailure(error, clock.instant()));
            metrics.notification(o.getChannel().name(), last[0] ? "failed" : "retry");
            events.record(EventType.NOTIFICATION_FAILED, null, o.getMemberId(), null,
                    Map.of("channel", o.getChannel().name(), "type", o.getType().name(), "final", last[0]));
            alertOnFailure(o, e, last[0]);
            return;
        }
        finish(id, n -> {
            n.markSent(clock.instant());
            if (n.getType() == OutboxType.EMAIL_VERIFY) {
                n.scrubPayload();
            }
        });
        afterSent(o);
        metrics.notification(o.getChannel().name(), "sent");
        events.record(EventType.NOTIFICATION_SENT, null, o.getMemberId(), null,
                Map.of("channel", o.getChannel().name(), "type", o.getType().name()));
    }

    /**
     * 실패 경보. 최종 실패(FAILED)는 첫 시도에서 8시간 넘게 걸리므로 그것만 세면 늦다.
     * 설정 문제로 보이는 실패는 첫 번에, 그 밖에는 최근 1시간의 실패 시도 수(event_log)로 알린다. 같은 종류는 1시간에 한 번.
     */
    private void alertOnFailure(NotificationOutbox o, RuntimeException e, boolean last) {
        String config = configProblem(e);
        if (config != null) {
            discord.alert(config, configMessage(config, e));
        }
        long recent = events.countSince(EventType.NOTIFICATION_FAILED, clock.instant().minus(FAILURE_WINDOW));
        if (recent >= FAILURE_ALERT_THRESHOLD) {
            discord.alert("outbox-failed", "알림 발송 실패가 최근 1시간에 " + recent + "번이에요(마지막: " + o.getChannel()
                    + " " + o.getType() + ", " + e.getClass().getSimpleName() + ").");
        }
        if (last) {
            discord.alert("outbox-final", "알림이 " + NotificationOutbox.MAX_ATTEMPTS + "번 모두 실패해 멈췄어요(" + o.getChannel()
                    + " " + o.getType() + "). 관리 화면 알림 탭에서 다시 보낼 수 있어요.");
        }
    }

    /** 설정 문제(메일 로그인 거절, 카카오 앱 키·권한 거절)면 경보 키, 아니면 null. */
    static String configProblem(Throwable e) {
        Throwable t = e;
        for (int depth = 0; t != null && depth < 10; depth++, t = t.getCause()) {
            if (t instanceof MailAuthenticationException || t instanceof jakarta.mail.AuthenticationFailedException) {
                return "mail-auth";
            }
            if (t instanceof KakaoApi.ConfigurationException) {
                return "kakao-config";
            }
        }
        return null;
    }

    private static String configMessage(String key, RuntimeException e) {
        if (key.equals("mail-auth")) {
            return "Gmail 이 로그인을 거절했어요. ML_MAIL_USER 와 앱 비밀번호(ML_MAIL_APP_PASSWORD)를 확인해 주세요"
                    + "(구글 계정 비밀번호를 바꾸면 앱 비밀번호가 모두 폐기돼요).";
        }
        return "카카오가 알림 발송을 거절했어요(" + e.getMessage() + "). 앱 키·Client Secret 과 talk_message 권한(비즈 앱·동의 항목)을 확인해 주세요.";
    }

    private void budgetExhausted(Long id, OutboxType type, Instant now) {
        discord.alert("mail-450", "메일 하루 예산(" + mailBudget.dailyLimit() + "통)을 다 썼어요. 남은 알림은 저녁 요약으로 묶어요.");
        if (type.digestible()) {
            finish(id, n -> n.skipToDigest(now));
            metrics.notification("EMAIL", "digest");
        } else {
            finish(id, n -> n.markFailure("mail budget exhausted", now));
        }
    }

    private void afterSent(NotificationOutbox o) {
        deleteSenderSubscription(o);
    }

    /** 발신자 알림이 끝나면(보냈거나, 메일이 꺼져 취소했거나) 신청 행(발신자 이메일)을 지운다. */
    private void deleteSenderSubscription(NotificationOutbox o) {
        if (o.getType() == OutboxType.SENDER_NOTIFY) {
            Object subId = Json.map(o.getPayload()).get("subscriptionId");
            if (subId instanceof Number n) {
                tx.executeWithoutResult(s -> subscriptions.findById(n.longValue()).ifPresent(subscriptions::delete));
            }
        }
    }

    /** 결과 기록. 행을 잠그고 최신 값으로 읽어 고친다(그사이 탈퇴가 비운 받는 주소·내용을 되살리지 않게). */
    private void finish(Long id, java.util.function.Consumer<NotificationOutbox> change) {
        tx.executeWithoutResult(s -> outbox.findByIdForUpdate(id).ifPresent(n -> {
            change.accept(n);
            outbox.save(n);
        }));
    }

    private static boolean memberChannelType(OutboxType type) {
        return type == OutboxType.LETTER_RECEIVED || type == OutboxType.LETTER_BATCH || type == OutboxType.SEAL_OPENED
                || type == OutboxType.DIGEST;
    }

    private static boolean channelMatches(Member member, OutboxChannel channel) {
        if (channel == OutboxChannel.KAKAO) {
            return member.getNotifyChannel() == NotifyChannel.KAKAO;
        }
        return member.hasVerifiedEmail() && member.getNotifyChannel() == NotifyChannel.EMAIL;
    }
}
