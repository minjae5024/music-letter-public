package kr.musicletter.app.ops;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import kr.musicletter.app.account.KakaoUnlinkService;
import kr.musicletter.app.box.SealService;
import kr.musicletter.app.common.Times;
import kr.musicletter.app.notify.DigestService;
import kr.musicletter.app.notify.KakaoTokenService;
import kr.musicletter.app.notify.OutboxWorker;
import kr.musicletter.app.ops.JobRunner.Job;
import kr.musicletter.app.report.ReportService;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.Report;
import kr.musicletter.infra.discord.DiscordNotifier;
import kr.musicletter.infra.redis.YoutubeQuota;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * 잡 본문 모음. 스케줄(ScheduledJobs)과 관리 화면의 "지금 실행"이 같은 메서드를 부른다.
 */
@Service
public class OpsJobs {

    /** 일일 집계는 최근 며칠을 다시 센다(00:10 실행을 재시작으로 놓친 날을 메운다). */
    static final int METRICS_REDO_DAYS = 3;
    /** 저녁 요약 시각(KST). ScheduledJobs 의 cron 과 같다. */
    static final Duration DIGEST_AT = Duration.ofHours(21);

    private final JobRunner runner;
    private final SealService seals;
    private final OutboxWorker outbox;
    private final DigestService digests;
    private final SnapshotRefreshService snapshots;
    private final KakaoTokenService kakao;
    private final KakaoUnlinkService kakaoUnlinks;
    private final RetentionService retention;
    private final MetricsService metrics;
    private final SummaryService summary;
    private final ReportService reports;
    private final YoutubeQuota quota;
    private final DiscordNotifier discord;
    private final JdbcClient jdbc;
    private final Clock clock;

    public OpsJobs(JobRunner runner, SealService seals, OutboxWorker outbox, DigestService digests,
                   SnapshotRefreshService snapshots, KakaoTokenService kakao, KakaoUnlinkService kakaoUnlinks,
                   RetentionService retention, MetricsService metrics, SummaryService summary, ReportService reports, YoutubeQuota quota,
                   DiscordNotifier discord, JdbcClient jdbc, Clock clock) {
        this.runner = runner;
        this.seals = seals;
        this.outbox = outbox;
        this.digests = digests;
        this.snapshots = snapshots;
        this.kakao = kakao;
        this.kakaoUnlinks = kakaoUnlinks;
        this.retention = retention;
        this.metrics = metrics;
        this.summary = summary;
        this.reports = reports;
        this.quota = quota;
        this.discord = discord;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public Optional<Object> run(Job job) {
        return switch (job) {
            case SEAL_OPEN -> runner.run(job, seals::openDue);
            case OUTBOX -> runner.run(job, outbox::processDue);
            case DIGEST -> runner.run(job, digests::buildDigests);
            case SNAPSHOT_REFRESH -> runner.run(job, snapshots::run);
            case KAKAO_REFRESH -> runner.run(job, kakao::refreshExpiring);
            case KAKAO_UNLINK -> runner.run(job, kakaoUnlinks::retryDue);
            case RETENTION -> runner.run(job, retention::run);
            case DAILY_METRICS -> runner.run(job, this::aggregateRecentDays);
            case DISCORD_SUMMARY -> runner.run(job, () -> {
                discord.send(summary.dailySummary());
                return "sent";
            });
            case QUOTA_MIRROR -> runner.run(job, this::mirrorQuota);
            case TEMP_BLOCK_REMINDER -> runner.run(job, this::remindTempBlocks);
            case REPORT_REMINDER -> runner.run(job, this::remindOverdueReports);
        };
    }

    /** 어제까지 최근 METRICS_REDO_DAYS 일을 다시 집계한다(같은 날은 덮어쓴다). 어제 값을 돌려준다. */
    Object aggregateRecentDays() {
        LocalDate yesterday = Times.kstDate(clock.instant()).minusDays(1);
        for (int i = METRICS_REDO_DAYS - 1; i > 0; i--) {
            metrics.aggregate(yesterday.minusDays(i));
        }
        return metrics.aggregate(yesterday);
    }

    /**
     * 오늘 21:00(KST)이 지났는데 그 뒤로 저녁 요약이 성공한 적이 없으면 true.
     * cron 은 재시작 동안 놓친 실행을 다시 하지 않으므로 기동할 때 이것을 보고 한 번 돌린다.
     */
    public boolean digestMissed() {
        Instant now = clock.instant();
        Instant todayDigest = Times.startOfKstDay(Times.kstDate(now)).plus(DIGEST_AT);
        if (now.isBefore(todayDigest)) {
            return false;
        }
        Instant last = runner.lastSuccess().get(Job.DIGEST);
        return last == null || last.isBefore(todayDigest);
    }

    /** Redis 쿼터 카운터를 quota_daily 에 남긴다(관리 화면·추이). */
    Object mirrorQuota() {
        Instant now = clock.instant();
        LocalDate day = YoutubeQuota.pacificDate(now);
        Timestamp at = Timestamp.from(now);
        jdbc.sql("DELETE FROM quota_daily WHERE date_pt = :d").param("d", Date.valueOf(day)).update();
        jdbc.sql("INSERT INTO quota_daily (date_pt, search_calls, units_used, search_blocked, updated_at) "
                        + "VALUES (:d, :s, :u, :b, :at)")
                .param("d", Date.valueOf(day))
                .param("s", quota.searchUsed(now))
                .param("u", quota.unitsUsed(now))
                .param("b", quota.searchBlocked(now))
                .param("at", at)
                .update();
        return Map.of("search", quota.searchUsed(now), "units", quota.unitsUsed(now));
    }

    /**
     * 결정이 필요한 임시조치를 알린다. 목록은 관리 화면 대시보드에 늘 있으므로, 디스코드에는 편지마다
     * "만료 7일 전"과 "만료" 때 한 번씩만 보낸다(같은 알림이 매일 쌓여 다른 알림을 묻지 않게).
     */
    Object remindTempBlocks() {
        List<Letter> expiring = reports.expiringTempBlocks();
        List<Letter> fresh = reports.tempBlocksToRemind(expiring);
        if (!fresh.isEmpty()) {
            discord.send(reports.reminderText(fresh, expiring.size()));
        }
        return Map.of("pending", expiring.size(), "notified", fresh.size());
    }

    /**
     * 접수 뒤 12시간이 지나도록 처리하지 않은 신고를 다시 알린다(10분마다, 신고마다 한 번).
     * 접수 알림 하나만으로는 놓치기 쉬워 "24시간 안에 1차 조치" 약속 전에 한 번 더 알린다.
     * 임시조치 알림과 같이 새로 넘은 것만 모아 한 통으로 보낸다.
     */
    Object remindOverdueReports() {
        List<Report> overdue = reports.overdueReports();
        List<Report> fresh = reports.overdueReportsToRemind(overdue);
        if (!fresh.isEmpty()) {
            discord.send(reports.overdueReportText(fresh, overdue.size()));
        }
        return Map.of("overdue", overdue.size(), "notified", fresh.size());
    }
}
