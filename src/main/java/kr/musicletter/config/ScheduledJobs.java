package kr.musicletter.config;

import kr.musicletter.app.ops.InfraFailureMonitor;
import kr.musicletter.app.ops.JobRunner.Job;
import kr.musicletter.app.ops.OpsJobs;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 배치 스케줄. ml.jobs.enabled=false(테스트)면 뜨지 않는다.
 * 시각은 KST 기준 cron, 잦은 잡은 고정 지연. cron 은 재시작 동안 놓친 실행을 다시 하지 않으므로
 * 저녁 요약은 기동할 때 한 번 확인하고, 일일 집계는 최근 3일을 다시 센다. 나머지 날마다 잡은 다음 날 따라잡는다.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "ml.jobs.enabled", havingValue = "true", matchIfMissing = true)
public class ScheduledJobs {

    private static final Logger log = LoggerFactory.getLogger(ScheduledJobs.class);
    private static final String KST = "Asia/Seoul";

    private final OpsJobs jobs;
    private final InfraFailureMonitor monitor;

    public ScheduledJobs(OpsJobs jobs, InfraFailureMonitor monitor) {
        this.jobs = jobs;
        this.monitor = monitor;
    }

    private void safely(Job job) {
        try {
            jobs.run(job);
        } catch (RuntimeException e) {
            log.debug("job {} failed (already reported)", job);
        }
    }

    /** 21:00 요약을 재시작 때문에 놓쳤으면 기동 직후 한 번 돌린다. */
    @EventListener(ApplicationReadyEvent.class)
    void catchUpMissedDigest() {
        try {
            if (jobs.digestMissed()) {
                log.info("digest missed at 21:00, running it now");
                safely(Job.DIGEST);
            }
        } catch (RuntimeException e) {
            log.warn("digest catch-up check failed: {}", e.getClass().getSimpleName());
        }
    }

    @Scheduled(initialDelayString = "PT20S", fixedDelayString = "PT1M")
    void sealOpen() {
        safely(Job.SEAL_OPEN);
    }

    @Scheduled(initialDelayString = "PT15S", fixedDelayString = "PT10S")
    void outbox() {
        safely(Job.OUTBOX);
    }

    /** DB·Redis 핑(요청이 없는 밤에도 장애를 잡는다). 잡 락·JobRunner 를 거치지 않는다(Redis 가 죽어도 돈다). */
    @Scheduled(initialDelayString = "PT30S", fixedDelayString = "PT1M")
    void infraProbe() {
        try {
            monitor.probe();
        } catch (RuntimeException e) {
            log.warn("infra probe failed: {}", e.getClass().getSimpleName());
        }
    }

    /** 12시간 넘게 처리하지 않은 신고를 다시 알린다(신고마다 한 번). */
    @Scheduled(initialDelayString = "PT2M", fixedDelayString = "PT10M")
    void reportReminder() {
        safely(Job.REPORT_REMINDER);
    }

    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT10M")
    void quotaMirror() {
        safely(Job.QUOTA_MIRROR);
    }

    @Scheduled(cron = "0 10 0 * * *", zone = KST)
    void dailyMetrics() {
        safely(Job.DAILY_METRICS);
    }

    @Scheduled(cron = "0 30 4 * * *", zone = KST)
    void snapshotRefresh() {
        safely(Job.SNAPSHOT_REFRESH);
    }

    @Scheduled(cron = "0 0 5 * * *", zone = KST)
    void kakaoRefresh() {
        safely(Job.KAKAO_REFRESH);
    }

    /** 매시 20분. 배포·다른 잡이 몰리는 정각·30분(00:10, 04:30, 05:00, 05:30, 09:00, 21:00)을 피한다. */
    @Scheduled(cron = "0 20 * * * *", zone = KST)
    void kakaoUnlink() {
        safely(Job.KAKAO_UNLINK);
    }

    @Scheduled(cron = "0 30 5 * * *", zone = KST)
    void retention() {
        safely(Job.RETENTION);
    }

    @Scheduled(cron = "0 0 9 * * *", zone = KST)
    void discordSummary() {
        safely(Job.DISCORD_SUMMARY);
    }

    @Scheduled(cron = "0 5 9 * * *", zone = KST)
    void tempBlockReminder() {
        safely(Job.TEMP_BLOCK_REMINDER);
    }

    @Scheduled(cron = "0 0 21 * * *", zone = KST)
    void digest() {
        safely(Job.DIGEST);
    }
}
