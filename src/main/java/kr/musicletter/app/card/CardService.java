package kr.musicletter.app.card;

import java.awt.image.BufferedImage;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;
import kr.musicletter.app.common.Exceptions;
import kr.musicletter.app.common.Times;
import kr.musicletter.app.ops.MlMetrics;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.LetterStatus;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.infra.card.CardCache;
import kr.musicletter.infra.card.CardRenderer;
import kr.musicletter.infra.card.ThumbnailLoader;
import kr.musicletter.infra.persistence.LetterRepository;
import kr.musicletter.infra.persistence.MusicBoxRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 공유 카드. 공개 카드는 PUBLISHED 편지·공개 중인 박스만, 소유자 카드는 공개 전 편지도 만들 수 있다.
 * 유튜브 정책: 30일 지난 영상 정보와 삭제·비공개로 지워진 영상 정보는 쓰지 않고, 그때는 유튜브 표시도 하지 않는다.
 * 썸네일은 API가 준 주소(maxres, 없으면 medium)만 쓰고 자르지 않는다. 박스 스토리에는 유튜브 데이터를 넣지 않는다.
 * DB 커넥션: 짧은 읽기 트랜잭션에서 그릴 값(record)만 만들고 끝낸다. 썸네일 받기(최대 연결 2초 + 응답 3초)와
 * 그리기는 트랜잭션 밖에서 한다(느린 i.ytimg.com 이 풀을 묶지 않게). 썸네일 받기는 렌더 슬롯 밖에서(느린 i.ytimg.com 이
 * 슬롯도 묶지 않게), 디코딩과 그리기는 CardCache 의 렌더 슬롯 안에서 해 디코딩한 썸네일이 힙에 한꺼번에 쌓이지 않는다.
 * 카드는 캐시 파일 경로로 돌려주고 응답이 디스크에서 흘려 보낸다.
 */
@Service
public class CardService {

    public static final String LETTER_OG = "letter-og";
    public static final String LETTER_STORY = "letter-story";
    public static final String BOX_OG = "box-og";
    public static final String BOX_STORY = "box-story";
    static final String BUSY_MESSAGE = "카드를 만드는 사람이 많아요. 잠시 뒤에 다시 시도해 주세요.";

    private final MusicBoxRepository boxes;
    private final LetterRepository letters;
    private final CardRenderer renderer;
    private final CardCache cache;
    private final ThumbnailLoader thumbnails;
    private final MlMetrics metrics;
    private final Clock clock;
    private final TransactionTemplate readTx;
    private final String siteHost;

    public CardService(MusicBoxRepository boxes, LetterRepository letters, CardRenderer renderer, CardCache cache,
                       ThumbnailLoader thumbnails, MlMetrics metrics, Clock clock, MusicLetterProperties props,
                       PlatformTransactionManager txManager) {
        this.boxes = boxes;
        this.letters = letters;
        this.renderer = renderer;
        this.cache = cache;
        this.thumbnails = thumbnails;
        this.metrics = metrics;
        this.clock = clock;
        this.readTx = new TransactionTemplate(txManager);
        this.readTx.setReadOnly(true);
        String host;
        try {
            host = URI.create(props.baseUrl()).getHost();
        } catch (RuntimeException e) {
            host = null;
        }
        this.siteHost = host;
    }

    public enum LetterFormat {
        OG,
        STORY
    }

    /** 편지 카드 한 장을 그릴 값. thumbnailUrl 이 null 이면 썸네일 없이 그린다. */
    record LetterSpec(String kind, String id, String version, String thumbnailUrl, String title, String artist,
                      String message, String nickname, String boxTitle, boolean youtube, String dateText, int seqNo,
                      LetterFormat format) {
    }

    /** 박스 카드 한 장을 그릴 값. thumbnailUrls 는 링크 미리보기에만 쓴다(스토리는 빈 목록). */
    record BoxSpec(String kind, String id, String version, List<String> thumbnailUrls, String title,
                   String description, int letterCount, boolean sealed, String sealUntilText, String linkText) {
    }

    public Path publicLetterCard(String publicId, LetterFormat format) {
        LetterSpec spec = readTx.execute(s -> {
            Letter letter = letters.findByPublicId(publicId).filter(l -> l.getStatus() == LetterStatus.PUBLISHED)
                    .orElseThrow(() -> new Exceptions.NotFoundException("카드를 찾을 수 없어요."));
            MusicBox box = boxes.findById(letter.getBoxId()).filter(MusicBox::isPublic)
                    .orElseThrow(() -> new Exceptions.NotFoundException("카드를 찾을 수 없어요."));
            return letterSpec(letter, box, format);
        });
        return renderLetter(spec);
    }

    public Path ownerLetterCard(Long memberId, Long letterId, LetterFormat format) {
        LetterSpec spec = readTx.execute(s -> {
            Letter letter = letters.findById(letterId)
                    .filter(l -> l.getStatus() == LetterStatus.RECEIVED || l.getStatus() == LetterStatus.PUBLISHED
                            || l.getStatus() == LetterStatus.HIDDEN)
                    .orElseThrow(() -> new Exceptions.NotFoundException("카드를 찾을 수 없어요."));
            MusicBox box = boxes.findById(letter.getBoxId()).filter(b -> b.isPublic() && b.isOwnedBy(memberId))
                    .orElseThrow(() -> new Exceptions.NotFoundException("카드를 찾을 수 없어요."));
            if (box.isSealed(clock.instant())) {
                throw new Exceptions.NotFoundException("박스가 열린 뒤에 만들 수 있어요.");
            }
            return letterSpec(letter, box, format);
        });
        return renderLetter(spec);
    }

    private LetterSpec letterSpec(Letter letter, MusicBox box, LetterFormat format) {
        Instant now = clock.instant();
        boolean video = letter.hasVideo();
        boolean usable = videoUsable(letter, now);
        String kind = format == LetterFormat.OG ? LETTER_OG : LETTER_STORY;
        String version = letter.cardVersion() + "-" + (!video ? "t" : usable ? "s" : "x");
        // 직접 적은 노래는 적은 제목·가수를 쓰고, 유튜브 썸네일·표시가 없다.
        // 쓸 수 없는 영상 정보는 제목도 비워 두고(렌더러가 "노래 한 곡"으로 그린다) 유튜브 표시를 하지 않는다.
        String title = video ? (usable ? letter.getVideoTitle() : null) : letter.getSongTitle();
        String artist = video ? (usable ? letter.getChannelTitle() : null) : letter.getSongArtist();
        return new LetterSpec(kind, letter.getPublicId(), version, usable ? cardThumbnailUrl(letter) : null, title,
                artist, letter.getMessage(), letter.getNickname(), box.getTitle(), video && usable,
                Times.monthDay(letter.getCreatedAt()), letter.getSeqNo(), format);
    }

    private Path renderLetter(LetterSpec spec) {
        return render(spec.kind(), spec.id(), spec.version(), () -> {
            long start = System.nanoTime();
            return new Fetched<>(spec.thumbnailUrl() == null ? null : thumbnails.fetch(spec.thumbnailUrl()), start);
        }, fetched -> {
            BufferedImage thumb = thumbnails.decode(fetched.data());
            CardRenderer.LetterCard card = new CardRenderer.LetterCard(spec.title(), spec.artist(), spec.message(),
                    spec.nickname(), spec.boxTitle(), thumb, siteHost, spec.youtube(), spec.dateText(), spec.seqNo());
            BufferedImage img = spec.format() == LetterFormat.OG ? renderer.letterOg(card) : renderer.letterStory(card);
            metrics.cardRendered(spec.kind(), System.nanoTime() - fetched.startNanos());
            return img;
        });
    }

    public Path boxCard(String slug) {
        BoxSpec spec = readTx.execute(s -> {
            MusicBox box = boxes.findBySlug(slug).filter(MusicBox::isPublic)
                    .orElseThrow(() -> new Exceptions.NotFoundException("카드를 찾을 수 없어요."));
            return boxOgSpec(box);
        });
        return renderBox(spec);
    }

    public Path ownerBoxCard(Long memberId, Long boxId) {
        BoxSpec spec = readTx.execute(s -> boxOgSpec(ownedPublicBox(memberId, boxId)));
        return renderBox(spec);
    }

    /** 박스 스토리(9:16). 주인이 인스타그램 스토리에 올린다. 유튜브 데이터 없이 그린다. */
    public Path ownerBoxStory(Long memberId, Long boxId) {
        BoxSpec spec = readTx.execute(s -> {
            MusicBox box = ownedPublicBox(memberId, boxId);
            Instant now = clock.instant();
            String version = Integer.toHexString(box.cardVersion(now).hashCode());
            return boxSpec(BOX_STORY, box, version, List.of(), box.isSealed(now));
        });
        return renderBox(spec);
    }

    private MusicBox ownedPublicBox(Long memberId, Long boxId) {
        return boxes.findById(boxId).filter(b -> b.isPublic() && b.isOwnedBy(memberId))
                .orElseThrow(() -> new Exceptions.NotFoundException("카드를 찾을 수 없어요."));
    }

    private BoxSpec boxOgSpec(MusicBox box) {
        Instant now = clock.instant();
        boolean sealed = box.isSealed(now);
        List<Letter> recent = sealed ? List.of()
                : letters.findTop4ByBoxIdAndStatusOrderByPublishedAtDescIdDesc(box.getId(), LetterStatus.PUBLISHED);
        StringBuilder version = new StringBuilder(box.cardVersion(now));
        // 영상이 지워지거나 30일이 지나면 그 썸네일이 빠지도록 스냅샷 상태도 버전에 넣는다.
        recent.forEach(l -> version.append('-').append(l.getId()).append(videoUsable(l, now) ? 's' : 'x')
                .append(l.getSnapshotFetchedAt() == null ? 0 : l.getSnapshotFetchedAt().getEpochSecond()));
        List<String> urls = new ArrayList<>();
        for (Letter l : recent) {
            if (videoUsable(l, now)) {
                urls.add(cardThumbnailUrl(l));
            }
        }
        return boxSpec(BOX_OG, box, Integer.toHexString(version.toString().hashCode()), urls, sealed);
    }

    private BoxSpec boxSpec(String kind, MusicBox box, String version, List<String> thumbnailUrls, boolean sealed) {
        String host = siteHost == null || siteHost.isBlank() ? "musicletter" : siteHost;
        return new BoxSpec(kind, box.getSlug(), version, thumbnailUrls, box.getTitle(), box.getDescription(),
                box.getLetterCount(), sealed, sealed ? Times.monthDay(box.getSealUntil()) : null,
                host + "/b/" + box.getSlug());
    }

    private Path renderBox(BoxSpec spec) {
        return render(spec.kind(), spec.id(), spec.version(), () -> {
            long start = System.nanoTime();
            List<byte[]> files = new ArrayList<>();
            for (String url : spec.thumbnailUrls()) {
                byte[] f = thumbnails.fetch(url);
                if (f != null) {
                    files.add(f);
                }
            }
            return new Fetched<>(files, start);
        }, fetched -> {
            List<BufferedImage> thumbs = new ArrayList<>();
            for (byte[] f : fetched.data()) {
                BufferedImage t = thumbnails.decode(f);
                if (t != null) {
                    thumbs.add(t);
                }
            }
            CardRenderer.BoxCard card = new CardRenderer.BoxCard(spec.title(), spec.description(), spec.letterCount(),
                    thumbs, spec.sealed(), spec.sealUntilText(), siteHost, spec.linkText());
            BufferedImage img = BOX_OG.equals(spec.kind()) ? renderer.boxOg(card) : renderer.boxStory(card);
            metrics.cardRendered(spec.kind(), System.nanoTime() - fetched.startNanos());
            return img;
        });
    }

    /** 영상 정보를 카드에 써도 되는가: 30일 안의 스냅샷이고, 삭제·비공개로 정보가 지워지지 않았다. */
    static boolean videoUsable(Letter letter, Instant now) {
        return letter.snapshotUsable(now) && letter.getVideoTitle() != null;
    }

    /** API가 준 큰 썸네일(maxres)이 있으면 그것, 없으면 저장된 medium 주소. 주소를 조립하지 않는다. */
    private static String cardThumbnailUrl(Letter letter) {
        return letter.getThumbnailLargeUrl() != null ? letter.getThumbnailLargeUrl() : letter.getThumbnailUrl();
    }

    public Path siteCard() {
        return render("site-og", "site", "v1", () -> new Fetched<>(null, System.nanoTime()),
                ignored -> renderer.siteOg(siteHost));
    }

    /** 슬롯 밖에서 받아 둔 썸네일 바이트와 받기 시작한 시각(렌더 시간 지표는 받기부터 잰다). */
    private record Fetched<T>(T data, long startNanos) {
    }

    /**
     * 캐시에 있으면 그 파일, 없으면 fetch(슬롯 밖) 뒤 draw(슬롯 안)로 그린다.
     * 렌더 슬롯이 모자라면 503 으로 다시 시도하게 한다.
     */
    private <T> Path render(String kind, String id, String version, Supplier<Fetched<T>> fetch,
                            Function<Fetched<T>, BufferedImage> draw) {
        try {
            return cache.getOrRender(kind, id, version, fetch, draw);
        } catch (CardCache.BusyException e) {
            metrics.cardBusy(kind);
            throw new Exceptions.UserFacingException(HttpStatus.SERVICE_UNAVAILABLE, "CARD_BUSY", BUSY_MESSAGE);
        }
    }
}
