package kr.musicletter.app.ops;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import kr.musicletter.app.card.CardEvictor;
import kr.musicletter.app.music.YoutubeCatalog;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.LetterStatus;
import kr.musicletter.domain.VideoSnapshot;
import kr.musicletter.infra.discord.DiscordNotifier;
import kr.musicletter.infra.persistence.LetterRepository;
import kr.musicletter.infra.persistence.ReportRepository;
import kr.musicletter.infra.youtube.VideoInfo;
import kr.musicletter.infra.youtube.YoutubeApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 영상 스냅샷 갱신(매일 04:30 KST). 유튜브 비인가 데이터는 30일 안에만 보관할 수 있어 25일 지난 것을 다시 받는다.
 * videos.list 50개 묶음 = 1유닛. 사라진 영상은 임베드 불가로 표시하고 받은 시각은 그대로 둔다.
 * 갱신보다 먼저 정리한다: 29일 안에 다시 받지 못한 영상 정보는 영상 ID까지 지우고(지운 편지 포함), 신고에 복사한 영상 ID도
 * 접수 29일 뒤 지운다. 정리를 앞에 두어 API 장애로 갱신이 실패하는 날에도 30일 규칙은 지켜진다.
 * 쓰기는 영상 정보 칸만 바꾸는 조건부 UPDATE(LetterRepository.refreshSnapshot)라, API 를 부르는 사이 주인·관리자가 바꾼
 * 상태·메시지를 덮어쓰지 않고 지운 편지를 되살리지 않는다. 다른 조치와 잠금 순서가 엇갈리지 않게 id 순서로 쓴다.
 * videos.list 가 실패하면 잡을 실패로 끝낸다(경보, 마지막 성공 시각 그대로). 유닛 한도에 걸리면 멈추기만 한다(이미 경보가 감).
 * <p>
 * 한 번에 받는 양은 편지 수가 아니라 유닛으로 묶는다: 하루 유닛 한도의 1/10(9,000이면 900유닛 = 45,000통)까지.
 * 나머지 9/10 은 낮 동안 이용자의 영상 확인 몫이다. 한 번 실행은 RUN_LIMIT(20분) 안에 멈춰 잡 락(30분)이 풀리기 전에
 * 끝난다(다른 슬롯이 같은 잡을 겹쳐 돌리지 않게). 상한·시간·유닛 때문에 다 받지 못하고 멈췄는데 지워지기 3일 안인
 * 편지가 남아 있으면 디스코드로 알린다(넘친 편지의 영상이 소리 없이 지워지지 않게).
 */
@Service
public class SnapshotRefreshService {

    private static final Logger log = LoggerFactory.getLogger(SnapshotRefreshService.class);
    private static final int BATCH = 50;
    private static final int PURGE_BATCH = 500;
    private static final int PURGE_MAX_BATCHES = 40;
    /** 하루 유닛 한도 가운데 갱신이 쓸 수 있는 몫(1/REFRESH_UNIT_SHARE). */
    private static final int REFRESH_UNIT_SHARE = 10;
    static final Duration RUN_LIMIT = Duration.ofMinutes(20);
    /** 영상 정보가 지워지기까지 이만큼도 남지 않았는데 못 받은 편지가 있으면 알린다. */
    static final Duration PURGE_WARNING = Duration.ofDays(3);

    private final LetterRepository letters;
    private final ReportRepository reports;
    private final CardEvictor cards;
    private final YoutubeApi api;
    private final YoutubeCatalog catalog;
    private final DiscordNotifier discord;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final int maxBatches;

    public SnapshotRefreshService(LetterRepository letters, ReportRepository reports, CardEvictor cards, YoutubeApi api,
                                  YoutubeCatalog catalog, DiscordNotifier discord, TransactionTemplate tx, Clock clock,
                                  MusicLetterProperties props) {
        this.letters = letters;
        this.reports = reports;
        this.cards = cards;
        this.api = api;
        this.catalog = catalog;
        this.discord = discord;
        this.tx = tx;
        this.clock = clock;
        this.maxBatches = Math.max(1, props.youtube().unitsDailyLimit() / REFRESH_UNIT_SHARE);
    }

    /** 한 번 실행에서 받는 최대 묶음 수(묶음 하나 = 50통 = 1유닛). */
    public int maxBatches() {
        return maxBatches;
    }

    public int run() {
        Instant started = clock.instant();
        purgeExpired(started);
        int refreshed = 0;
        long afterId = 0;
        boolean stoppedEarly = true;
        for (int i = 0; i < maxBatches; i++) {
            Instant now = clock.instant();
            if (!now.isBefore(started.plus(RUN_LIMIT))) {
                log.warn("snapshot refresh stopped: run time limit {}", RUN_LIMIT);
                break;
            }
            List<Letter> stale = letters.findStaleSnapshots(now.minus(Letter.SNAPSHOT_STALE_AFTER), LetterStatus.DELETED,
                    afterId, PageRequest.of(0, BATCH));
            if (stale.isEmpty()) {
                stoppedEarly = false;
                break;
            }
            afterId = stale.get(stale.size() - 1).getId();
            if (!catalog.tryUnits(now, 1)) {
                log.warn("snapshot refresh stopped: unit budget exhausted");
                break;
            }
            List<String> ids = stale.stream().map(Letter::getVideoId).distinct().toList();
            Map<String, VideoInfo> found;
            try {
                found = api.videos(ids).stream().collect(Collectors.toMap(VideoInfo::videoId, Function.identity(),
                        (a, b) -> a));
            } catch (RuntimeException e) {
                // 삼키면 잡이 성공으로 기록돼 30일을 넘기는 동안 아무도 모른다. 남은 수와 함께 실패로 올린다.
                long left = letters.countStaleSnapshots(now.minus(Letter.SNAPSHOT_STALE_AFTER), LetterStatus.DELETED);
                throw new JobRunner.JobFailedException("videos.list 실패 " + e.getClass().getSimpleName() + ", 이번에 "
                        + refreshed + "통 갱신, 남은 대상 " + left + "통", e);
            }
            Map<String, VideoInfo> result = found;
            List<Letter> ordered = stale.stream().sorted(Comparator.comparing(Letter::getId)).toList();
            tx.executeWithoutResult(s -> {
                for (Letter l : ordered) {
                    VideoInfo v = result.get(l.getVideoId());
                    if (v != null) {
                        VideoSnapshot snap = v.toSnapshot();
                        letters.refreshSnapshot(l.getId(), snap.title(), snap.channel(), snap.thumbnailUrl(),
                                snap.thumbnailLargeUrl(), snap.durationSeconds(), snap.embeddable(), now,
                                LetterStatus.DELETED);
                    } else {
                        letters.markSnapshotUnavailable(l.getId(), LetterStatus.DELETED);
                    }
                }
            });
            refreshed += stale.size();
        }
        if (stoppedEarly) {
            warnIfPurgeNear(clock.instant(), refreshed);
        }
        return refreshed;
    }

    /**
     * 다 받지 못하고 멈췄을 때: 영상 정보가 3일 안에 지워질 편지가 남았으면 알린다. 끝까지 받고도 남은 편지(영상이
     * 지워져 찾지 못한 편지)는 지워지는 것이 맞으므로 다 받은 날에는 부르지 않는다.
     */
    private void warnIfPurgeNear(Instant now, int refreshed) {
        long atRisk = letters.countStaleSnapshots(now.minus(Letter.SNAPSHOT_PURGE_AFTER.minus(PURGE_WARNING)),
                LetterStatus.DELETED);
        if (atRisk > 0) {
            discord.alert("yt-snapshot-backlog", "영상 정보 갱신이 다 끝나지 못했어요(이번에 " + refreshed + "통). "
                    + PURGE_WARNING.toDays() + "일 안에 영상 정보가 지워질 편지가 " + atRisk + "통 남았어요. "
                    + "유닛 한도(ML_YT_UNITS_DAILY_LIMIT)와 갱신 몫을 확인해 주세요.");
        }
    }

    /**
     * 30일 규칙 정리. cutoff 전에 받은 뒤 다시 받지 못한 편지의 영상 ID·영상 정보를 지우고 그 편지 카드 파일을 지운다.
     * 신고에 복사해 둔 영상 ID도 같은 기준으로 지운다. 지운 편지 수를 돌려준다.
     */
    int purgeExpired(Instant now) {
        Instant cutoff = now.minus(Letter.SNAPSHOT_PURGE_AFTER);
        int purged = 0;
        for (int i = 0; i < PURGE_MAX_BATCHES; i++) {
            List<Letter> expired = letters.findVideoDataToPurge(cutoff, PageRequest.of(0, PURGE_BATCH));
            if (expired.isEmpty()) {
                break;
            }
            List<Long> ids = expired.stream().map(Letter::getId).toList();
            List<String> publicIds = expired.stream().map(Letter::getPublicId).toList();
            Integer n = tx.execute(s -> {
                int updated = letters.purgeVideoData(ids);
                cards.letters(publicIds);
                return updated;
            });
            purged += n == null ? 0 : n;
        }
        Integer reportsPurged = tx.execute(s -> reports.purgeVideoIds(cutoff));
        if (purged > 0 || (reportsPurged != null && reportsPurged > 0)) {
            log.info("youtube data purged: letters={} reports={}", purged, reportsPurged);
        }
        return purged;
    }
}
