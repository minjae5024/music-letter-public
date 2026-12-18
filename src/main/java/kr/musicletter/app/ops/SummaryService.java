package kr.musicletter.app.ops;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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
 * 이용·유입은 늘 보이고, 공유·검색·알림은 값이 있을 때만, 운영 항목은 문제가 있을 때만 보인다(평소에는 "이상 없음" 한 줄).
 * 값 모으기(collect)와 글 쓰기(render)를 나눠 형식은 단위 테스트로 본다.
 */
@Service
public class SummaryService {

    /** 요약에서 보는 잡과, 마지막 성공이 이보다 오래되면 알릴 간격(자주 도는 잡 10분, 하루 한 번 도는 잡 26시간). */
    static final List<Map.Entry<JobRunner.Job, Duration>> WATCHED_JOBS = List.of(
            Map.entry(JobRunner.Job.SEAL_OPEN, Duration.ofMinutes(10)),
            Map.entry(JobRunner.Job.OUTBOX, Duration.ofMinutes(10)),
            Map.entry(JobRunner.Job.DIGEST, Duration.ofHours(26)),
            Map.entry(JobRunner.Job.SNAPSHOT_REFRESH, Duration.ofHours(26)),
            Map.entry(JobRunner.Job.RETENTION, Duration.ofHours(26)));

    /**
     * 요약 한 번에 들어가는 값. counts 는 MetricsService.countDay, shares 는 MetricsService.shares 의 열 이름을 쓴다.
     * snapshotsBacklog 는 갱신 잡(04:30)이 하루 늦어도 남지 않아야 할 26일 넘은 편지 수다. 25일 넘은 편지는
     * 04:30 뒤에 25일을 넘긴 것이 09:00 에 늘 조금 있어 그것만으로는 문제가 아니다.
     */
    record Data(LocalDate day, Instant now, Map<String, Long> counts, List<MetricsService.SourceRow> sources,
                Map<String, Long> shares, long searchUsed, int searchLimit, long unitsUsed,
                long snapshotsStale, long snapshotsBacklog, long snapshotsExpired, boolean mailDisabled, long mailUsed, int mailLimit,
                long outboxFailed, long outboxPending, long openReports, List<MetricsService.Signal> signals,
                Map<JobRunner.Job, Instant> lastSuccess, String version) {
    }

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

    public String dailySummary() {
        return render(collect());
    }

    Data collect() {
        Instant now = clock.instant();
        LocalDate yesterday = Times.kstDate(now).minusDays(1);
        boolean mailDisabled = props.mail().disabled();
        return new Data(yesterday, now, metrics.countDay(yesterday), metrics.sources(yesterday, yesterday),
                metrics.shares(yesterday, yesterday), quota.searchUsed(now), props.youtube().searchDailyLimit(),
                quota.unitsUsed(now),
                // 30일이 지나면 카드·공개 목록에서 제목·썸네일이 빠진다. 갱신 잡이 멈추면 이 숫자가 늘어난다.
                letters.countStaleSnapshots(now.minus(Letter.SNAPSHOT_STALE_AFTER), LetterStatus.DELETED),
                letters.countStaleSnapshots(now.minus(Letter.SNAPSHOT_STALE_AFTER.plusDays(1)), LetterStatus.DELETED),
                letters.countStaleSnapshots(now.minus(Letter.SNAPSHOT_EXPIRES_AFTER), LetterStatus.DELETED),
                mailDisabled, mailDisabled ? 0 : mailBudget.used(now), mailBudget.dailyLimit(),
                outbox.countByStatus(OutboxStatus.FAILED), outbox.countByStatus(OutboxStatus.PENDING),
                reports.countByStatus(ReportStatus.OPEN),
                metrics.signals(Times.kstDate(now).minusDays(14), yesterday), jobs.lastSuccess(), version());
    }

    static String render(Data d) {
        Map<String, Long> y = d.counts();
        StringBuilder sb = new StringBuilder();
        sb.append("**일일 요약** ").append(d.day())
                .append(" (").append(d.day().getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.KOREAN)).append(')');

        line(sb, "이용", "박스 " + y.get("boxes_created") + " · 편지 " + y.get("letters_sent")
                + " (보낸 사람 " + y.get("senders_unique") + ") · 공개 " + y.get("letters_published")
                + " · 신고 " + y.get("reports_created"));
        appendSources(sb, d.sources());

        long copied = d.shares().get("link_copied");
        long shared = d.shares().get("link_shared");
        long cards = y.get("cards_saved");
        if (copied + shared + cards > 0) {
            line(sb, "공유", "링크 복사 " + copied + " · 공유 " + shared + " · 카드 저장 " + cards
                    + " (박스 카드 " + d.shares().get("box_cards_saved") + ")");
        }

        long hits = y.get("search_hits");
        long misses = y.get("search_misses");
        long blocked = y.get("search_unavailable");
        if (hits + misses + blocked + d.searchUsed() + d.unitsUsed() > 0) {
            line(sb, "검색", "새로 " + misses + " · 캐시 " + hits + " · 막힘 " + blocked
                    + " · 오늘 쿼터 " + d.searchUsed() + "/" + d.searchLimit() + " · 유닛 " + d.unitsUsed());
        }

        long kakao = y.get("kakao_sent");
        if (!d.mailDisabled()) {
            line(sb, "알림", "메일 " + y.get("mail_sent") + " · 카톡 " + kakao
                    + " · 최근 24시간 메일 " + d.mailUsed() + "/" + d.mailLimit());
        } else if (kakao > 0) {
            line(sb, "알림", "카톡 " + kakao);
        }

        List<String> issues = issues(d);
        line(sb, "운영", (issues.isEmpty() ? "이상 없음" : "확인할 것 " + issues.size())
                + (d.mailDisabled() ? " · 메일 꺼짐" : ""));
        issues.forEach(i -> sb.append("\n- ").append(i));

        appendSignals(sb, d.signals());
        sb.append("\n-# 판 ").append(d.version());
        return sb.toString();
    }

    /** 유입 합계와, 가입·박스 만들기가 나온 경로 위 3줄. */
    private static void appendSources(StringBuilder sb, List<MetricsService.SourceRow> rows) {
        long landing = 0, box = 0, signup = 0, created = 0;
        for (MetricsService.SourceRow r : rows) {
            landing += r.landing();
            box += r.box();
            signup += r.signup();
            created += r.boxCreated();
        }
        line(sb, "유입", "첫 화면 " + landing + " → 박스 방문 " + box + " → 가입 " + signup + " → 박스 만들기 " + created);
        rows.stream().filter(r -> r.signup() + r.boxCreated() > 0).limit(3).forEach(r -> sb.append("\n- ")
                .append(r.source().isEmpty() ? "(링크 표시 없음)" : r.source())
                .append(r.content().isEmpty() ? "" : "/" + r.content())
                .append(" 가입 ").append(r.signup()).append(" · 박스 ").append(r.boxCreated()));
    }

    /** 운영에서 손을 대야 할 것. 비어 있으면 "이상 없음". */
    static List<String> issues(Data d) {
        List<String> out = new ArrayList<>();
        if (d.openReports() > 0) {
            out.add("미처리 신고 " + d.openReports());
        }
        if (d.outboxFailed() > 0) {
            out.add("아웃박스 실패 " + d.outboxFailed() + " · 대기 " + d.outboxPending());
        }
        if (d.snapshotsBacklog() + d.snapshotsExpired() > 0) {
            out.add("영상 정보 25일 지남 " + d.snapshotsStale() + " · 30일 지남 " + d.snapshotsExpired());
        }
        for (Map.Entry<JobRunner.Job, Duration> e : WATCHED_JOBS) {
            Instant at = d.lastSuccess().get(e.getKey());
            if (at == null) {
                out.add("잡 '" + e.getKey().label() + "' 성공 기록 없음");
            } else if (at.isBefore(d.now().minus(e.getValue()))) {
                out.add("잡 '" + e.getKey().label() + "' 마지막 성공 " + Times.shortDateTime(at));
            }
        }
        return out;
    }

    /** 통과·미달·데이터 없음의 개수와, 데이터가 있는데 미달인 신호만 한 줄씩. */
    private static void appendSignals(StringBuilder sb, List<MetricsService.Signal> signals) {
        long pass = signals.stream().filter(MetricsService.Signal::pass).count();
        List<MetricsService.Signal> failing = signals.stream().filter(s -> !s.pass() && s.denominator() > 0).toList();
        long noData = signals.stream().filter(s -> s.denominator() == 0).count();
        List<String> parts = new ArrayList<>();
        if (pass > 0) {
            parts.add("통과 " + pass);
        }
        if (!failing.isEmpty()) {
            parts.add("미달 " + failing.size());
        }
        if (noData > 0) {
            parts.add("데이터 없음 " + noData);
        }
        line(sb, "2주 신호", String.join(" · ", parts));
        failing.forEach(s -> sb.append("\n- 미달 ").append(s.name()).append(' ').append(s.display())
                .append(", 기준 ").append(s.threshold()));
    }

    private static void line(StringBuilder sb, String label, String body) {
        sb.append("\n**").append(label).append("** ").append(body);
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
