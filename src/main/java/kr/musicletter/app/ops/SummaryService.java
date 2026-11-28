package kr.musicletter.app.ops;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import kr.musicletter.app.common.Times;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.LetterStatus;
import kr.musicletter.domain.OutboxEnums.OutboxStatus;
import kr.musicletter.domain.ReportEnums.ReportStatus;
import kr.musicletter.infra.mail.MailBudget;
import kr.musicletter.infra.persistence.LetterRepository;
import kr.musicletter.infra.persistence.NotificationOutboxRepository;
import kr.musicletter.infra.persistence.ReportRepository;
import kr.musicletter.infra.redis.YoutubeQuota;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.stereotype.Service;

/**
 * 디스코드 일일 요약(매일 09:00 KST). 이 메시지가 안 오면 앱이 죽은 것이다(생존 신호).
 */
@Service
public class SummaryService {

    private final MetricsService metrics;
    private final YoutubeQuota quota;
    private final MailBudget mailBudget;
    private final NotificationOutboxRepository outbox;
    private final ReportRepository reports;
    private final LetterRepository letters;
    private final JobRunner jobs;
    private final Clock clock;
    private final MusicLetterProperties props;
    private final ObjectProvider<BuildProperties> build;

    public SummaryService(MetricsService metrics, YoutubeQuota quota, MailBudget mailBudget,
                          NotificationOutboxRepository outbox, ReportRepository reports, LetterRepository letters,
                          JobRunner jobs, Clock clock, MusicLetterProperties props, ObjectProvider<BuildProperties> build) {
        this.metrics = metrics;
        this.quota = quota;
        this.mailBudget = mailBudget;
        this.outbox = outbox;
        this.reports = reports;
        this.letters = letters;
        this.jobs = jobs;
        this.clock = clock;
        this.props = props;
        this.build = build;
    }

    /** 어제 유입 경로 합계와 박스를 만든 경로 위 3줄, 박스 공유 행동. */
    private void appendSources(StringBuilder sb, LocalDate day) {
        List<MetricsService.SourceRow> rows = metrics.sources(day, day);
        long landing = 0, box = 0, signup = 0, created = 0;
        for (MetricsService.SourceRow r : rows) {
            landing += r.landing();
            box += r.box();
            signup += r.signup();
            created += r.boxCreated();
        }
        sb.append("유입 첫 화면 ").append(landing).append(" · 박스 방문 ").append(box)
                .append(" · 가입 ").append(signup).append(" · 박스 만들기 ").append(created).append('\n');
        rows.stream().filter(r -> r.signup() + r.boxCreated() > 0).limit(3).forEach(r -> sb.append("- ")
                .append(r.source().isEmpty() ? "(링크 표시 없음)" : r.source())
                .append(r.content().isEmpty() ? "" : "/" + r.content())
                .append(" 가입 ").append(r.signup()).append(" · 박스 ").append(r.boxCreated()).append('\n'));
        Map<String, Long> s = metrics.shares(day, day);
        sb.append("박스 링크 복사 ").append(s.get("link_copied")).append(" · 공유 ").append(s.get("link_shared"))
                .append(" · 박스 카드 저장 ").append(s.get("box_cards_saved")).append('\n');
    }

    public String dailySummary() {
        Instant now = clock.instant();
        LocalDate yesterday = Times.kstDate(now).minusDays(1);
        Map<String, Long> y = metrics.countDay(yesterday);
        StringBuilder sb = new StringBuilder();
        sb.append("[일일 요약] ").append(yesterday).append('\n');
        sb.append("박스 생성 ").append(y.get("boxes_created"))
                .append(" · 편지 ").append(y.get("letters_sent")).append("(발신자 ").append(y.get("senders_unique")).append(")")
                .append(" · 공개 ").append(y.get("letters_published"))
                .append(" · 카드 저장 ").append(y.get("cards_saved"))
                .append(" · 신고 ").append(y.get("reports_created")).append('\n');
        appendSources(sb, yesterday);
        sb.append("검색 히트 ").append(y.get("search_hits")).append(" / 미스 ").append(y.get("search_misses"))
                .append(" / 불가 ").append(y.get("search_unavailable")).append('\n');
        sb.append("오늘 쿼터 search ").append(quota.searchUsed(now)).append('/').append(props.youtube().searchDailyLimit())
                .append(" · units ").append(quota.unitsUsed(now)).append('\n');
        // 30일이 지나면 카드·공개 목록에서 제목·썸네일이 빠진다. 갱신 잡이 멈추면 이 숫자가 늘어난다.
        sb.append("영상 정보 25일 지남 ")
                .append(letters.countStaleSnapshots(now.minus(Letter.SNAPSHOT_STALE_AFTER), LetterStatus.DELETED))
                .append(" · 30일 지남 ")
                .append(letters.countStaleSnapshots(now.minus(Letter.SNAPSHOT_EXPIRES_AFTER), LetterStatus.DELETED))
                .append('\n');
        sb.append("어제 발송 메일 ").append(y.get("mail_sent")).append(" · 카톡 ").append(y.get("kakao_sent"));
        if (props.mail().disabled()) {
            sb.append(" · 메일 꺼짐");
        } else {
            sb.append(" · 최근 24시간 메일 ").append(mailBudget.used(now)).append('/').append(mailBudget.dailyLimit());
        }
        sb.append('\n');
        sb.append("아웃박스 실패 ").append(outbox.countByStatus(OutboxStatus.FAILED))
                .append(" · 대기 ").append(outbox.countByStatus(OutboxStatus.PENDING))
                .append(" · 미처리 신고 ").append(reports.countByStatus(ReportStatus.OPEN)).append('\n');
        List<MetricsService.Signal> signals = metrics.signals(Times.kstDate(now).minusDays(14), yesterday);
        sb.append("2주 신호:");
        for (MetricsService.Signal s : signals) {
            sb.append("\n- ").append(s.pass() ? "통과 " : "미달 ").append(s.name()).append(' ').append(s.display())
                    .append(" (기준 ").append(s.threshold()).append(')');
        }
        sb.append("\n잡 마지막 성공:");
        jobs.lastSuccess().forEach((job, at) -> {
            if (job == JobRunner.Job.OUTBOX || job == JobRunner.Job.SEAL_OPEN || job == JobRunner.Job.DIGEST
                    || job == JobRunner.Job.RETENTION || job == JobRunner.Job.SNAPSHOT_REFRESH) {
                sb.append("\n- ").append(job.label()).append(' ').append(at == null ? "기록 없음" : Times.shortDateTime(at));
            }
        });
        sb.append("\n판 ").append(version());
        return sb.toString();
    }

    /** 지금 도는 판(커밋·빌드 시각). jar 의 META-INF/build-info.properties 에서 읽고, 없으면 "알 수 없음". */
    String version() {
        BuildProperties b = build.getIfAvailable();
        if (b == null) {
            return "알 수 없음";
        }
        String commit = b.get("commit");
        String when = b.getTime() == null ? "" : " (" + Times.shortDateTime(b.getTime()) + ")";
        return (commit == null ? b.getVersion() : commit) + when;
    }
}
