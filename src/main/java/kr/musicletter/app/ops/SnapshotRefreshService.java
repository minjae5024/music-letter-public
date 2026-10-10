package kr.musicletter.app.ops;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import kr.musicletter.app.music.YoutubeCatalog;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.LetterStatus;
import kr.musicletter.domain.VideoSnapshot;
import kr.musicletter.infra.persistence.LetterRepository;
import kr.musicletter.infra.youtube.VideoInfo;
import kr.musicletter.infra.youtube.YoutubeApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 영상 스냅샷 갱신(매일 04:30 KST). 유튜브 비인가 데이터는 30일 안에만 보관할 수 있어 25일 지난 것을 다시 받는다.
 * videos.list 50개 묶음 = 1유닛. 사라진 영상은 임베드 불가로 표시한다.
 * 쓰기는 영상 정보 칸만 바꾸는 조건부 UPDATE(LetterRepository.refreshSnapshot)라, API 를 부르는 사이 주인·관리자가 바꾼
 * 상태·메시지를 덮어쓰지 않고 지운 편지를 되살리지 않는다. 다른 조치와 잠금 순서가 엇갈리지 않게 id 순서로 쓴다.
 * videos.list 가 실패하면 잡을 실패로 끝낸다(경보, 마지막 성공 시각 그대로). 유닛 한도에 걸리면 멈추기만 한다(이미 경보가 감).
 */
@Service
public class SnapshotRefreshService {

    private static final Logger log = LoggerFactory.getLogger(SnapshotRefreshService.class);
    private static final int BATCH = 50;
    private static final int MAX_BATCHES = 40;

    private final LetterRepository letters;
    private final YoutubeApi api;
    private final YoutubeCatalog catalog;
    private final TransactionTemplate tx;
    private final Clock clock;

    public SnapshotRefreshService(LetterRepository letters, YoutubeApi api, YoutubeCatalog catalog,
                                  TransactionTemplate tx, Clock clock) {
        this.letters = letters;
        this.api = api;
        this.catalog = catalog;
        this.tx = tx;
        this.clock = clock;
    }

    public int run() {
        int refreshed = 0;
        for (int i = 0; i < MAX_BATCHES; i++) {
            Instant now = clock.instant();
            List<Letter> stale = letters.findStaleSnapshots(now.minus(Letter.SNAPSHOT_STALE_AFTER), LetterStatus.DELETED,
                    PageRequest.of(0, BATCH));
            if (stale.isEmpty()) {
                break;
            }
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
                        letters.markSnapshotUnavailable(l.getId(), now, LetterStatus.DELETED);
                    }
                }
            });
            refreshed += stale.size();
        }
        return refreshed;
    }
}
