package kr.musicletter.app.ops;

import jakarta.annotation.PostConstruct;
import java.time.Clock;
import java.time.Duration;
import kr.musicletter.domain.LetterStatus;
import kr.musicletter.domain.OutboxEnums.OutboxStatus;
import kr.musicletter.domain.ReportEnums.ReportStatus;
import kr.musicletter.infra.mail.MailBudget;
import kr.musicletter.infra.persistence.LetterRepository;
import kr.musicletter.infra.persistence.NotificationOutboxRepository;
import kr.musicletter.infra.persistence.ReportRepository;
import kr.musicletter.infra.redis.YoutubeQuota;
import org.springframework.stereotype.Component;

/** 스크레이프 때마다 읽는 게이지(쿼터·메일 예산·아웃박스·신고·임시조치). */
@Component
public class OpsGauges {

    private final MlMetrics metrics;
    private final YoutubeQuota quota;
    private final MailBudget mailBudget;
    private final NotificationOutboxRepository outbox;
    private final ReportRepository reports;
    private final LetterRepository letters;
    private final Clock clock;

    public OpsGauges(MlMetrics metrics, YoutubeQuota quota, MailBudget mailBudget, NotificationOutboxRepository outbox,
                     ReportRepository reports, LetterRepository letters, Clock clock) {
        this.metrics = metrics;
        this.quota = quota;
        this.mailBudget = mailBudget;
        this.outbox = outbox;
        this.reports = reports;
        this.letters = letters;
        this.clock = clock;
    }

    @PostConstruct
    void register() {
        metrics.gauge("ml.yt.quota.search.used", () -> quota.searchUsed(clock.instant()));
        metrics.gauge("ml.yt.quota.units.used", () -> quota.unitsUsed(clock.instant()));
        metrics.gauge("ml.mail.budget.used", () -> mailBudget.used(clock.instant()));
        metrics.gauge("ml.outbox.pending", () -> outbox.countByStatus(OutboxStatus.PENDING));
        metrics.gauge("ml.outbox.failed", () -> outbox.countByStatus(OutboxStatus.FAILED));
        metrics.gauge("ml.reports.open", () -> reports.countByStatus(ReportStatus.OPEN));
        metrics.gauge("ml.temp.blocks.expiring.7d", () -> letters.findAdminBlocksExpiringBefore(
                LetterStatus.ADMIN_BLOCKED, clock.instant().plus(Duration.ofDays(7))).size());
    }
}
