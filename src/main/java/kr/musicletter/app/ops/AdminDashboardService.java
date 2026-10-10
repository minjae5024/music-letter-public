package kr.musicletter.app.ops;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import kr.musicletter.app.BannedWords;
import kr.musicletter.app.common.Times;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.BoxStatus;
import kr.musicletter.domain.OutboxEnums.OutboxStatus;
import kr.musicletter.domain.ReportEnums.ReportStatus;
import kr.musicletter.infra.card.CardCache;
import kr.musicletter.infra.mail.MailBudget;
import kr.musicletter.infra.persistence.KakaoTokenRepository;
import kr.musicletter.infra.persistence.LetterRepository;
import kr.musicletter.infra.persistence.MemberRepository;
import kr.musicletter.infra.persistence.MusicBoxRepository;
import kr.musicletter.infra.persistence.NotificationOutboxRepository;
import kr.musicletter.infra.persistence.ReportRepository;
import kr.musicletter.infra.redis.YoutubeQuota;
import org.springframework.stereotype.Service;

/** 관리 화면 첫 페이지 데이터. */
@Service
public class AdminDashboardService {

    private final MetricsService metrics;
    private final YoutubeQuota quota;
    private final MailBudget mailBudget;
    private final NotificationOutboxRepository outbox;
    private final ReportRepository reports;
    private final MemberRepository members;
    private final MusicBoxRepository boxes;
    private final LetterRepository letters;
    private final KakaoTokenRepository kakaoTokens;
    private final CardCache cards;
    private final BannedWords bannedWords;
    private final JobRunner jobs;
    private final Clock clock;
    private final MusicLetterProperties props;

    public AdminDashboardService(MetricsService metrics, YoutubeQuota quota, MailBudget mailBudget,
                                 NotificationOutboxRepository outbox, ReportRepository reports,
                                 MemberRepository members, MusicBoxRepository boxes, LetterRepository letters,
                                 KakaoTokenRepository kakaoTokens, CardCache cards, BannedWords bannedWords,
                                 JobRunner jobs, Clock clock, MusicLetterProperties props) {
        this.metrics = metrics;
        this.quota = quota;
        this.mailBudget = mailBudget;
        this.outbox = outbox;
        this.reports = reports;
        this.members = members;
        this.boxes = boxes;
        this.letters = letters;
        this.kakaoTokens = kakaoTokens;
        this.cards = cards;
        this.bannedWords = bannedWords;
        this.jobs = jobs;
        this.clock = clock;
        this.props = props;
    }

    public record Dashboard(LocalDate today, Map<String, Long> todayCounts, Map<String, Long> yesterdayCounts,
                            long searchUsed, int searchLimit, long unitsUsed, int unitsLimit, boolean searchOff,
                            long mailUsed, int mailLimit, long outboxPending, long outboxFailed, long reportsOpen,
                            long members, long activeBoxes, long letters, long kakaoFailing, long cardBytes,
                            int bannedWordCount, String bannedWordSource, List<MetricsService.Signal> signals,
                            Map<JobRunner.Job, Instant> jobs, String youtubeMode, String kakaoMode, String mailMode) {

        // 게이지 폭(%). 템플릿의 th:style 은 빈 참조를 쓸 수 없어 레코드가 직접 계산한다.
        public long searchPct() {
            return pct(searchUsed, searchLimit);
        }

        public long unitsPct() {
            return pct(unitsUsed, unitsLimit);
        }

        public long mailPct() {
            return pct(mailUsed, mailLimit);
        }

        private static long pct(long used, long limit) {
            return limit <= 0 ? 0 : Math.min(100, Math.round(used * 100.0 / limit));
        }
    }

    public Dashboard build() {
        Instant now = clock.instant();
        LocalDate today = Times.kstDate(now);
        return new Dashboard(today,
                metrics.countDay(today),
                metrics.countDay(today.minusDays(1)),
                quota.searchUsed(now), props.youtube().searchDailyLimit(),
                quota.unitsUsed(now), props.youtube().unitsDailyLimit(), quota.searchDisabled(now),
                mailBudget.used(now), mailBudget.dailyLimit(),
                outbox.countByStatus(OutboxStatus.PENDING), outbox.countByStatus(OutboxStatus.FAILED),
                reports.countByStatus(ReportStatus.OPEN),
                members.count(), boxes.countByStatus(BoxStatus.ACTIVE), letters.count(),
                kakaoTokens.countByFailCountGreaterThan(0), cards.totalBytes(),
                bannedWords.words().size(), bannedWords.source(),
                metrics.signals(today.minusDays(13), today),
                jobs.lastSuccess(),
                props.youtube().useFake() ? "fake" : "http", props.kakaoMode(),
                props.mail().logOnly() ? "log" : "smtp");
    }
}
