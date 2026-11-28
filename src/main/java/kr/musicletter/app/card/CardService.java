package kr.musicletter.app.card;

import java.awt.image.BufferedImage;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.Month;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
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
 * 그리기는 트랜잭션 밖에서 한다(느린 i.ytimg.com 이 풀을 묶지 않게). 썸네일 받기는 CardCache 의 받기 슬롯에서(느린
 * i.ytimg.com 이 렌더 슬롯을 묶지 않게), 디코딩과 그리기는 렌더 슬롯에서 해 디코딩한 썸네일이 힙에 한꺼번에 쌓이지 않는다.
 * 카드는 캐시 파일 경로로 돌려주고 응답이 디스크에서 흘려 보낸다. 새로 그린 뒤에는 그릴 값을 다시 읽어 그사이 지워진
 * 편지·박스의 카드를 남기지 않는다(CardEvictor 는 커밋 뒤에 돌아 그리던 요청보다 먼저 지나갈 수 있다).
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

    /**
     * 박스 카드 한 장을 그릴 값. thumbnailUrls 는 링크 미리보기에만 쓴다(스토리는 빈 목록).
     * christmas 는 스토리만 쓴다(여는 날이 12월 24일이나 25일인 박스, christmasOpening). 그때 sealUntilText 는
     * 날짜와 시각("12월 24일 저녁 8시")이다.
     */
    record BoxSpec(String kind, String id, String version, List<String> thumbnailUrls, String title,
                   String description, int letterCount, boolean sealed, String sealUntilText, String linkText,
                   boolean christmas) {
    }

    public Path publicLetterCard(String publicId, LetterFormat format) {
        Supplier<LetterSpec> load = () -> readTx.execute(s -> {
            Letter letter = letters.findByPublicId(publicId).filter(l -> l.getStatus() == LetterStatus.PUBLISHED)
                    .orElseThrow(() -> new Exceptions.NotFoundException("카드를 찾을 수 없어요."));
            MusicBox box = boxes.findById(letter.getBoxId()).filter(MusicBox::isPublic)
                    .orElseThrow(() -> new Exceptions.NotFoundException("카드를 찾을 수 없어요."));
            return letterSpec(letter, box, format);
        });
        return renderLetter(load);
    }

    public Path ownerLetterCard(Long memberId, Long letterId, LetterFormat format) {
        Supplier<LetterSpec> load = () -> readTx.execute(s -> {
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
        return renderLetter(load);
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

    /** load 는 그릴 값을 읽는다(없으면 NotFound). 새로 그린 뒤 같은 load 로 편지가 아직 있는지 다시 확인한다. */
    private Path renderLetter(Supplier<LetterSpec> load) {
        LetterSpec spec = load.get();
        long start = System.nanoTime();
        return render(spec.kind(), spec.id(), spec.version(),
                () -> spec.thumbnailUrl() == null ? null : thumbnails.fetch(spec.thumbnailUrl()),
                bytes -> {
                    BufferedImage thumb = thumbnails.decode(bytes);
                    CardRenderer.LetterCard card = new CardRenderer.LetterCard(spec.title(), spec.artist(),
                            spec.message(), spec.nickname(), spec.boxTitle(), thumb, siteHost, spec.youtube(),
                            spec.dateText(), spec.seqNo());
                    BufferedImage img = spec.format() == LetterFormat.OG ? renderer.letterOg(card)
                            : renderer.letterStory(card);
                    metrics.cardRendered(spec.kind(), System.nanoTime() - start);
                    return img;
                }, () -> stillThere(load));
    }

    public Path boxCard(String slug) {
        Supplier<BoxSpec> load = () -> readTx.execute(s -> {
            MusicBox box = boxes.findBySlug(slug).filter(MusicBox::isPublic)
                    .orElseThrow(() -> new Exceptions.NotFoundException("카드를 찾을 수 없어요."));
            return boxOgSpec(box);
        });
        return renderBox(load);
    }

    public Path ownerBoxCard(Long memberId, Long boxId) {
        Supplier<BoxSpec> load = () -> readTx.execute(s -> boxOgSpec(ownedPublicBox(memberId, boxId)));
        return renderBox(load);
    }

    /** 박스 스토리(9:16). 주인이 인스타그램 스토리에 올린다. 유튜브 데이터 없이 그린다. */
    public Path ownerBoxStory(Long memberId, Long boxId) {
        Supplier<BoxSpec> load = () -> readTx.execute(s -> {
            MusicBox box = ownedPublicBox(memberId, boxId);
            Instant now = clock.instant();
            boolean christmas = christmasOpening(box.getSealUntil());
            // 크리스마스 판은 버전 끝에 표시와 여는 시각을 붙여 보통 판과 캐시 파일을 나눈다. 카드에 여는 시각이 적히므로,
            // 여는 날을 바꾼 시각이 같은 초여서 cardVersion 이 그대로여도 크리스마스 ↔ 다른 날, 24일 저녁 ↔ 25일 0시로
            // 바꾸면 다른 파일이 되어 새로 그린다.
            String version = Integer.toHexString(box.cardVersion(now).hashCode())
                    + (christmas ? "-xmas" + Long.toString(box.getSealUntil().getEpochSecond(), 36) : "");
            return boxSpec(BOX_STORY, box, version, List.of(), box.isSealed(now), christmas);
        });
        return renderBox(load);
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
        return boxSpec(BOX_OG, box, Integer.toHexString(version.toString().hashCode()), urls, sealed, false);
    }

    private BoxSpec boxSpec(String kind, MusicBox box, String version, List<String> thumbnailUrls, boolean sealed,
                            boolean christmas) {
        String host = siteHost == null || siteHost.isBlank() ? "musicletter" : siteHost;
        String sealText = !sealed ? null
                : christmas ? Times.monthDay(box.getSealUntil()) + " " + Times.spokenTime(box.getSealUntil())
                : Times.monthDay(box.getSealUntil());
        return new BoxSpec(kind, box.getSlug(), version, thumbnailUrls, box.getTitle(), box.getDescription(),
                box.getLetterCount(), sealed, sealText, host + "/b/" + box.getSlug(), christmas);
    }

    /**
     * 여는 날이 12월 24일이나 25일(KST, 해마다, 시각은 아무 때나)인가. 크리스마스 박스는 스토리 카드를 크리스마스 판으로
     * 그린다. 이브 저녁에 여는 사람도 0시에 여는 사람도 있어서 이틀을 모두 본다. 열린 뒤에도 같은 판이다.
     */
    static boolean christmasOpening(Instant sealUntil) {
        if (sealUntil == null) {
            return false;
        }
        ZonedDateTime t = sealUntil.atZone(Times.KST);
        return t.getMonth() == Month.DECEMBER && (t.getDayOfMonth() == 24 || t.getDayOfMonth() == 25);
    }

    private Path renderBox(Supplier<BoxSpec> load) {
        BoxSpec spec = load.get();
        long start = System.nanoTime();
        return render(spec.kind(), spec.id(), spec.version(), () -> {
            List<byte[]> files = new ArrayList<>();
            for (String url : spec.thumbnailUrls()) {
                byte[] f = thumbnails.fetch(url);
                if (f != null) {
                    files.add(f);
                }
            }
            return files;
        }, files -> {
            List<BufferedImage> thumbs = new ArrayList<>();
            for (byte[] f : files) {
                BufferedImage t = thumbnails.decode(f);
                if (t != null) {
                    thumbs.add(t);
                }
            }
            CardRenderer.BoxCard card = new CardRenderer.BoxCard(spec.title(), spec.description(), spec.letterCount(),
                    thumbs, spec.sealed(), spec.sealUntilText(), siteHost, spec.linkText(), spec.christmas());
            BufferedImage img = BOX_OG.equals(spec.kind()) ? renderer.boxOg(card) : renderer.boxStory(card);
            metrics.cardRendered(spec.kind(), System.nanoTime() - start);
            return img;
        }, () -> stillThere(load));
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
        return render("site-og", "site", "v1", () -> null, ignored -> renderer.siteOg(siteHost), () -> true);
    }

    /** 그릴 값을 다시 읽어 편지·박스가 아직 카드를 낼 상태인지(새로 그린 뒤 지우기와 겹쳤는지 볼 때). */
    private static boolean stillThere(Supplier<?> load) {
        try {
            load.get();
            return true;
        } catch (Exceptions.NotFoundException e) {
            return false;
        }
    }

    /**
     * 캐시에 있으면 그 파일, 없으면 fetch(받기 슬롯) 뒤 draw(렌더 슬롯)로 그린다.
     * 슬롯이 모자라면 503 으로 다시 시도하게 하고, 그리는 사이 지워졌으면 404.
     */
    private <T> Path render(String kind, String id, String version, Supplier<T> fetch,
                            Function<T, BufferedImage> draw, BooleanSupplier stillWanted) {
        try {
            return cache.getOrRender(kind, id, version, fetch, draw, stillWanted);
        } catch (CardCache.BusyException e) {
            metrics.cardBusy(kind);
            throw new Exceptions.UserFacingException(HttpStatus.SERVICE_UNAVAILABLE, "CARD_BUSY", BUSY_MESSAGE);
        } catch (CardCache.GoneException e) {
            throw new Exceptions.NotFoundException("카드를 찾을 수 없어요.");
        }
    }
}
