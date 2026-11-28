package kr.musicletter.infra.card;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import javax.imageio.ImageIO;
import kr.musicletter.infra.card.CardRenderer.BoxCard;
import kr.musicletter.infra.card.CardRenderer.LetterCard;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * 카드 크기·정책·견딤. 견본은 build/card-samples/*.png 에 남겨 눈으로 확인하고, 그린 시간·PNG 크기는 timings.txt 에 적는다.
 * 썸네일 견본은 우리가 만든 그림(src/test/resources/cards)이고 유튜브 이미지가 아니다.
 */
class CardRendererTest {

    private static final Path SAMPLES = Path.of("build", "card-samples");
    private static final String HOST = "musicletter.kr";
    private static final Color MAGENTA = new Color(255, 0, 255);
    /** 길이 상한 견본: 메시지 100자, 곡 제목 60자, 별명 20자, 박스 이름 30자(도메인 상한과 같다). */
    private static final String MSG100 = cut("처음 이 노래를 들었던 날이 아직도 생생해. 비 오는 퇴근길 버스 안이었는데 창밖 불빛이 번지는 게 "
            + "꼭 이 노래 같았거든. 너도 지칠 때 꼭 한 번 들어 봐. 분명 좋아할 거야 진짜로", 100);
    private static final String TITLE60 = cut("아이유 (IU) - 밤편지 (Through the Night) Live Clip 2026 리마스터 특별판 확장", 60);
    private static final String NICK20 = cut("퇴근길에 노래 추천해 주는 옆자리 동료", 20);
    private static final String BOX30 = cut("가을밤에 혼자 걷다가 문득 듣고 싶어지는 노래를 모으는 상자", 30);
    private static final String MESSAGE = "요즘 잠 못 잔다길래. 이거 틀어 놓고 걸으면 머리가 좀 비워져";
    private static CardRenderer renderer;
    private static BufferedImage night;
    private static BufferedImage summer;
    private static BufferedImage pastel;
    private static BufferedImage forest;

    @BeforeAll
    static void setUp() throws IOException {
        renderer = new CardRenderer();
        Files.createDirectories(SAMPLES);
        // 지난 실행의 견본이 섞여 보이지 않게 비운다.
        try (var old = Files.list(SAMPLES)) {
            for (Path p : old.toList()) {
                Files.delete(p);
            }
        }
        night = cover("night");
        summer = cover("summer");
        pastel = cover("pastel");
        forest = cover("forest");
    }

    // ───────────────────────── 견본 ─────────────────────────

    /** 편지 견딤 견본(이름 → 카드). */
    private static Map<String, LetterCard> letterSamples() {
        Map<String, LetterCard> letters = new LinkedHashMap<>();
        letters.put("youtube", letter("새벽 세 시의 산책", "오늘의 일기", MESSAGE, "회사 옆자리", night, true));
        letters.put("long", new LetterCard(TITLE60, "아주 긴 채널 이름을 가진 아티스트 공식 채널 Official", "🎵 " + MSG100,
                NICK20, BOX30, summer, HOST, true, "12월 25일", 128));
        letters.put("empty-message", letter("숲의 아침", "초록 소리", null, "산책 친구", forest, true));
        letters.put("anonymous", letter("파스텔 오후", "말랑", "주말 오후에 커피 마시면서 들으면 딱이야", null, pastel, true));
        letters.put("typed", letter("여름의 끝", "백야", "너랑 바다 갔던 날 차에서 계속 나오던 노래", null, null, false));
        letters.put("typed-long", new LetterCard(TITLE60, null, MSG100, NICK20, BOX30, null, HOST, false, "10월 5일", 3));
        letters.put("unusable", new LetterCard(null, null, "이 노래 꼭 들어 봐", "오래된 친구", "가을밤 플레이리스트", null, HOST,
                false, "10월 5일", 7));
        letters.put("bars-4x3", letter("새벽 세 시의 산책", "오늘의 일기", MESSAGE, "회사 옆자리", barred(night), true));
        letters.put("dark", letter("한밤의 정전", "어둠 속에서", MESSAGE, "회사 옆자리", tinted(night, Color.BLACK, 0.9f), true));
        letters.put("bright", letter("하얀 겨울", "눈사람", MESSAGE, "회사 옆자리", tinted(pastel, Color.WHITE, 0.7f), true));
        letters.put("small-320", letter("여름 해변", "파도", MESSAGE, "회사 옆자리", scaled(summer, 320, 180), true));
        letters.put("tall-9x16", letter("세로 영상", "쇼츠", MESSAGE, "회사 옆자리", scaled(forest, 360, 640), true));
        letters.put("cjk", letter("YOASOBI「夜に駆ける」Official Music Video", "Ayase / YOASOBI", MESSAGE, "회사 옆자리", night,
                true));
        letters.put("cjk-zh", letter("周杰伦 Jay Chou【晴天】Official MV", "周杰伦 Jay Chou", "这首歌 진짜 좋아. 晴天 들어 봐", "大學同學",
                summer, true));
        letters.put("no-host", new LetterCard("새벽 세 시의 산책", "오늘의 일기", MESSAGE, "회사 옆자리", "가을밤 플레이리스트", forest,
                null, true, "10월 5일", 1));
        return letters;
    }

    @Test
    void 모든_견본을_그리고_크기_시간_PNG를_잰다() throws IOException {
        Map<String, LetterCard> letters = letterSamples();

        String boxTitle30 = cut("퇴근길 지하철에서 들으면 하루가 조금 덜 피곤해지는 노래들 모음", 30);
        String desc80 = cut("요즘 출퇴근길이 너무 길어서 매일 같은 노래만 듣고 있어. 네가 좋아하는 노래 하나만 알려 주면 내일 아침에 꼭 들어 볼게. "
                + "장르는 상관없어! 고마워", 80);
        List<BufferedImage> four = List.of(night, summer, pastel, forest);
        Map<String, BoxCard> stories = new LinkedHashMap<>();
        stories.put("new", box("가을밤 플레이리스트", "요즘 듣는 노래 하나만 알려 줘", 0, List.of(), false, null));
        stories.put("count-12", box("가을밤 플레이리스트", "요즘 듣는 노래 하나만 알려 줘", 12, four, false, null));
        stories.put("long", box(boxTitle30, desc80, 12, List.of(), false, null));
        stories.put("empty-desc", box("가을밤 플레이리스트", null, 3, List.of(), false, null));
        stories.put("sealed", box("크리스마스에 열어 볼 노래", "올해 마지막 날까지 모아 둘게", 5, List.of(), true, "12월 24일"));
        stories.put("christmas-sealed", christmas("크리스마스 플리", "크리스마스에 같이 듣고 싶은 노래 하나", 5, true));
        stories.put("christmas-opened", christmas("크리스마스 플리", "크리스마스에 같이 듣고 싶은 노래 하나", 12, false));
        stories.put("christmas-long-sealed", christmas(boxTitle30, desc80, 5, true));
        stories.put("christmas-long-opened", christmas(boxTitle30, desc80, 1234, false));
        stories.put("christmas-empty-desc", christmas("메리 크리스마스", null, 0, true));
        // 이브 저녁에 여는 박스. 분까지 있어도 한 줄에 들어가면 권유(" · 익명으로 보내도 돼")를 남긴다(넘칠 때만 뺀다).
        stories.put("christmas-eve-sealed", christmasAt("크리스마스 이브 플리", "이브에 같이 듣고 싶은 노래", 3, "12월 24일 저녁 8시"));
        stories.put("christmas-eve-long-sealed", christmasAt(boxTitle30, desc80, 3, "12월 24일 저녁 8시 30분"));
        Map<String, BoxCard> ogs = new LinkedHashMap<>();
        ogs.put("thumbs-4", box("가을밤 플레이리스트", "요즘 듣는 노래 하나만 알려 줘", 12, four, false, null));
        ogs.put("thumbs-1", box("가을밤 플레이리스트", "요즘 듣는 노래 하나만 알려 줘", 1, List.of(barred(summer)), false, null));
        ogs.put("thumbs-0", box("가을밤 플레이리스트", null, 0, List.of(), false, null));
        ogs.put("long", box(boxTitle30, desc80, 1234, List.of(scaled(night, 320, 180), forest), false, null));
        ogs.put("sealed", box("크리스마스에 열어 볼 노래", "올해 마지막 날까지 모아 둘게", 5, four, true, "12월 24일"));

        Map<String, Supplier<BufferedImage>> cards = new LinkedHashMap<>();
        letters.forEach((name, card) -> {
            cards.put("letter-story-" + name, () -> renderer.letterStory(card));
            cards.put("letter-og-" + name, () -> renderer.letterOg(card));
        });
        stories.forEach((name, card) -> cards.put("box-story-" + name, () -> renderer.boxStory(card)));
        ogs.forEach((name, card) -> cards.put("box-og-" + name, () -> renderer.boxOg(card)));
        cards.put("site-og", () -> renderer.siteOg(HOST));
        cards.put("site-og-no-host", () -> renderer.siteOg(null));

        List<String> report = new ArrayList<>();
        long worstMs = 0;
        long worstStoryPng = 0;
        // 데우기: 모든 견본을 두 번씩 먼저 그려 JIT가 자리 잡은 뒤에 잰다.
        for (int i = 0; i < 2; i++) {
            cards.values().forEach(Supplier::get);
        }
        for (var e : cards.entrySet()) {
            BufferedImage img = e.getValue().get();
            long ms = medianMs(e.getValue());
            long start = System.nanoTime();
            byte[] png = CardRenderer.png(img);
            long pngMs = (System.nanoTime() - start) / 1_000_000;
            Files.write(SAMPLES.resolve(e.getKey() + ".png"), png);
            boolean story = e.getKey().contains("story");
            assertThat(img.getWidth()).isEqualTo(story ? CardRenderer.STORY_W : CardRenderer.OG_W);
            assertThat(img.getHeight()).isEqualTo(story ? CardRenderer.STORY_H : CardRenderer.OG_H);
            worstMs = Math.max(worstMs, ms);
            if (story) {
                worstStoryPng = Math.max(worstStoryPng, png.length);
            }
            report.add(String.format("%-30s render %4d ms  png %4d ms %6.0f KB", e.getKey(), ms, pngMs,
                    png.length / 1024.0));
        }
        Files.write(SAMPLES.resolve("timings.txt"), report);
        report.forEach(System.out::println);
        // 넉넉한 상한(CI 편차). 실제 값은 timings.txt.
        assertThat(worstMs).isLessThan(1000);
        assertThat(worstStoryPng).isLessThan(4L * 1024 * 1024);
    }

    @Test
    void 편지_스토리의_글자는_인스타그램_안전_영역_안에_있다() {
        // 안전 영역(250~1580) 바로 바깥 띠는 별을 두지 않는 자리라, 밝은 점이 있으면 글자가 넘친 것이다.
        letterSamples().forEach((name, card) -> {
            BufferedImage story = renderer.letterStory(card);
            assertThat(brightPixels(story, 250, 1580)).as(name + " text inside").isPositive();
            assertThat(brightPixels(story, 236, 248)).as(name + " top").isZero();
            assertThat(brightPixels(story, 1584, 1600)).as(name + " bottom").isZero();
        });
    }

    // ───────────────────────── 정책 ─────────────────────────

    @Test
    void 박스_스토리는_썸네일을_받아도_그리지_않는다() {
        BufferedImage with = renderer.boxStory(box("가을밤 플레이리스트", "요즘 듣는 노래", 4,
                List.of(solid(1280, 720, MAGENTA), night), false, null));
        BufferedImage without = renderer.boxStory(box("가을밤 플레이리스트", "요즘 듣는 노래", 4, List.of(), false, null));
        assertThat(pixels(with)).isEqualTo(pixels(without));
        assertThat(bounds(with, MAGENTA)).isNull();
    }

    @Test
    void 크리스마스_박스_스토리도_썸네일을_받아도_그리지_않는다() {
        BoxCard with = asChristmas(box("가을밤 플레이리스트", "요즘 듣는 노래", 4, List.of(solid(1280, 720, MAGENTA), night),
                true, "12월 25일"));
        BoxCard without = asChristmas(box("가을밤 플레이리스트", "요즘 듣는 노래", 4, List.of(), true, "12월 25일"));
        BufferedImage story = renderer.boxStory(with);
        assertThat(pixels(story)).isEqualTo(pixels(renderer.boxStory(without)));
        assertThat(bounds(story, MAGENTA)).isNull();
    }

    @Test
    void 크리스마스_판은_박스_스토리에만_있고_링크_미리보기는_그대로다() {
        for (boolean sealed : new boolean[] {true, false}) {
            BoxCard plain = box("크리스마스 플리", "같이 듣고 싶은 노래", 3, List.of(), sealed, sealed ? "12월 25일" : null);
            BoxCard xmas = asChristmas(plain);
            assertThat(pixels(renderer.boxStory(xmas))).as("story sealed=" + sealed)
                    .isNotEqualTo(pixels(renderer.boxStory(plain)));
            assertThat(pixels(renderer.boxOg(xmas))).as("og sealed=" + sealed).isEqualTo(pixels(renderer.boxOg(plain)));
        }
    }

    @Test
    void 유튜브가_아닌_편지는_썸네일을_받아도_그리지_않는다() {
        LetterCard typed = letter("여름의 끝", "백야", "바다 노래", null, null, false);
        LetterCard typedWithThumb = letter("여름의 끝", "백야", "바다 노래", null, solid(1280, 720, MAGENTA), false);
        assertThat(pixels(renderer.letterStory(typedWithThumb))).isEqualTo(pixels(renderer.letterStory(typed)));
        assertThat(pixels(renderer.letterOg(typedWithThumb))).isEqualTo(pixels(renderer.letterOg(typed)));
    }

    @Test
    void 유튜브_출처는_유튜브_데이터일_때만_적는다() {
        // 썸네일을 못 받은 유튜브 편지와 직접 적은 편지는 바닥 줄 "YouTube"만 다르다.
        LetterCard youtube = letter("여름의 끝", "백야", "바다 노래", null, null, true);
        LetterCard typed = letter("여름의 끝", "백야", "바다 노래", null, null, false);
        int[] a = pixels(renderer.letterStory(youtube));
        int[] b = pixels(renderer.letterStory(typed));
        Rectangle diff = null;
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) {
                Rectangle p = new Rectangle(i % CardRenderer.STORY_W, i / CardRenderer.STORY_W, 1, 1);
                diff = diff == null ? p : diff.union(p);
            }
        }
        assertThat(diff).isNotNull();
        // 다른 곳은 노래 카드 바닥 줄 오른쪽 한 군데뿐이다.
        assertThat(diff.x).isGreaterThan(CardRenderer.STORY_W / 2);
        assertThat(diff.height).isLessThan(40);
    }

    @Test
    void 썸네일은_자르지_않고_통째로_그리고_그_위에는_아무것도_없다() {
        BufferedImage wide = solid(1280, 720, MAGENTA);
        assertWhole(renderer.letterStory(letter("제목", "가수", "메시지", "별명", wide, true)), 864, 486, 22);
        assertWhole(renderer.letterOg(letter("제목", "가수", "메시지", "별명", wide, true)), 432, 243, 16);
        Rectangle slot = assertWhole(renderer.boxOg(box("박스", "소개", 1, List.of(wide), false, null)), 224, 126, 12);
        assertThat(slot.getLocation()).isEqualTo(new Point(616, 72));
        // 4:3 그림은 칸 높이에 맞춰 가운데(contain): 486 × 4/3 = 648.
        assertWhole(renderer.letterStory(letter("제목", "가수", "메시지", "별명", solid(480, 360, MAGENTA), true)),
                648, 486, 0);
        // 아주 길쭉한 그림도 터지지 않고 한 줄(칸 가운데)로 통째로 들어간다.
        assertWhole(renderer.letterStory(letter("제목", "가수", "메시지", "별명", solid(2000, 1, MAGENTA), true)),
                864, 1, 0);
        assertWhole(renderer.letterOg(letter("제목", "가수", "메시지", "별명", solid(1, 2000, MAGENTA), true)),
                1, 243, 0);
    }

    @Test
    void 봉인된_박스_미리보기는_썸네일도_출처도_없다() {
        BufferedImage sealed = renderer.boxOg(box("박스", "소개", 3, List.of(solid(1280, 720, MAGENTA)), true, "12월 24일"));
        BufferedImage empty = renderer.boxOg(box("박스", "소개", 3, List.of(), true, "12월 24일"));
        assertThat(bounds(sealed, MAGENTA)).isNull();
        assertThat(pixels(sealed)).isEqualTo(pixels(empty));
    }

    // ───────────────────────── 글자 견딤 ─────────────────────────

    @Test
    void 영상_정보를_쓸_수_없는_편지는_노래_한_곡이고_가수_줄이_없다() {
        LetterCard unusable = new LetterCard(null, "남아 있는 채널 이름", "메시지", "별명", "박스", null, HOST, false, "10월 5일", 2);
        LetterCard plain = new LetterCard("노래 한 곡", null, "메시지", "별명", "박스", null, HOST, false, "10월 5일", 2);
        assertThat(pixels(renderer.letterStory(unusable))).isEqualTo(pixels(renderer.letterStory(plain)));
        assertThat(pixels(renderer.letterOg(unusable))).isEqualTo(pixels(renderer.letterOg(plain)));
    }

    @Test
    void 글꼴에_없는_글자뿐인_제목은_노래_한_곡으로_그린다() {
        LetterCard emoji = letter("🎵🎶", "백야", "메시지", "별명", null, false);
        LetterCard plain = letter("노래 한 곡", "백야", "메시지", "별명", null, false);
        assertThat(pixels(renderer.letterStory(emoji))).isEqualTo(pixels(renderer.letterStory(plain)));
        BoxCard emojiBox = box("🎵", "  ", 0, List.of(), false, null);
        BoxCard plainBox = box("뮤직박스", "노래 한 곡 보내 줘", 0, List.of(), false, null);
        assertThat(pixels(renderer.boxStory(emojiBox))).isEqualTo(pixels(renderer.boxStory(plainBox)));
        assertThat(pixels(renderer.boxOg(emojiBox))).isEqualTo(pixels(renderer.boxOg(plainBox)));
    }

    @Test
    void 일본어_중국어_곡_정보는_대체_글꼴로_그대로_그린다() {
        // 한자는 Pretendard 에 없어 대체 글꼴(Pretendard JP, Noto Sans SC)로 그린다. "노래 한 곡"으로 바뀌지 않는다.
        LetterCard fallback = letter("노래 한 곡", "Ayase / YOASOBI", "메시지", "별명", night, true);
        LetterCard kanjiTitle = letter("YOASOBI「夜に駆ける」Official Music Video", "Ayase / YOASOBI", "메시지", "별명", night, true);
        assertThat(pixels(renderer.letterStory(kanjiTitle))).isNotEqualTo(pixels(renderer.letterStory(fallback)));
        assertThat(pixels(renderer.letterOg(kanjiTitle))).isNotEqualTo(pixels(renderer.letterOg(fallback)));
        LetterCard kanjiArtist = letter("Lemon", "米津玄師", "메시지", "별명", night, true);
        LetterCard noArtist = letter("Lemon", null, "메시지", "별명", night, true);
        assertThat(pixels(renderer.letterStory(kanjiArtist))).isNotEqualTo(pixels(renderer.letterStory(noArtist)));
        LetterCard chinese = letter("周杰伦 - 晴天", "周杰伦 Jay Chou", "메시지", "별명", night, true);
        assertThat(pixels(renderer.letterStory(chinese))).isNotEqualTo(pixels(renderer.letterStory(fallback)));
        // 대체 글꼴이 고르는 순서: 가나가 섞이면 일본어 글꼴, 아니면 중국어 글꼴.
        Font bold = new CardRenderer().boldFont();
        assertThat(CardFonts.runs(bold, "夜に駆ける").getFirst().font().getPSName()).startsWith("PretendardJP");
        assertThat(CardFonts.runs(bold, "晴天").getFirst().font().getPSName()).startsWith("NotoSansSC");
        assertThat(CardFonts.runs(bold, "새벽 세 시").getFirst().font()).isSameAs(bold);
    }

    @Test
    void 한자_가나는_글자_사이에서_줄을_바꾸고_한글은_띄어쓰기로_나눈다() {
        assertThat(CardRenderer.cjkPieces("YOASOBI「夜に駆ける」Official"))
                .containsExactly("YOASOBI", "「夜", "に", "駆", "け", "る」", "Official");
        assertThat(CardRenderer.cjkPieces("새벽세시의산책")).containsExactly("새벽세시의산책");
        assertThat(CardRenderer.cjkPieces("Official")).containsExactly("Official");
    }

    @Test
    void 대체_글꼴이_없는_글은_예전과_같은_폭으로_잰다() {
        Font bold = new CardRenderer().boldFont().deriveFont(40f);
        FontMetrics fm = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB).createGraphics().getFontMetrics(bold);
        assertThat(CardFonts.width(fm, "새벽 세 시의 산책 Official")).isEqualTo(fm.stringWidth("새벽 세 시의 산책 Official"));
        assertThat(CardFonts.width(fm, "晴天")).isPositive();
    }

    @Test
    void 메시지의_빈_줄은_한_줄_바꿈으로_줄인다() {
        LetterCard blank = letter("제목", "가수", "첫 줄\n\n둘째 줄", "별명", night, true);
        LetterCard single = letter("제목", "가수", "첫 줄\n둘째 줄", "별명", night, true);
        assertThat(pixels(renderer.letterStory(blank))).isEqualTo(pixels(renderer.letterStory(single)));
        assertThat(pixels(renderer.letterOg(blank))).isEqualTo(pixels(renderer.letterOg(single)));
    }

    @Test
    void 바탕색은_썸네일의_주된_색에서_오고_색이_없으면_서비스_밤색() {
        float[] purple = CardTone.dominant(night);
        assertThat(purple).isNotNull();
        assertThat(purple[0] * 360).isBetween(230f, 300f);
        assertThat(CardTone.dominant(solid(640, 360, new Color(0x777777)))).isNull();
        assertThat(CardTone.dominant(solid(640, 360, new Color(0x050505)))).isNull();
        assertThat(CardTone.of(tinted(night, Color.BLACK, 0.95f))).isEqualTo(CardTone.BRAND);
    }

    @Test
    void 글꼴에_없는_문자는_빼고_그린다() {
        Font font = new Font(Font.SANS_SERIF, Font.PLAIN, 12);
        String nonCharacter = new String(Character.toChars(0x10FFFF));
        String cleaned = CardRenderer.clean(font, "노래" + nonCharacter + "좋아");
        assertThat(cleaned).doesNotContain(nonCharacter);
    }

    // ───────────────────────── 도구 ─────────────────────────

    private static LetterCard letter(String title, String artist, String message, String nickname,
                                     BufferedImage thumb, boolean youtube) {
        return new LetterCard(title, artist, message, nickname, "가을밤 플레이리스트", thumb, HOST, youtube, "10월 5일", 12);
    }

    private static BoxCard box(String title, String desc, int count, List<BufferedImage> thumbs, boolean sealed,
                               String sealUntil) {
        return new BoxCard(title, desc, count, thumbs, sealed, sealUntil, HOST, HOST + "/b/gtRhRVja", false);
    }

    /** 여는 날이 12월 24일 저녁인 박스(크리스마스 판, 열리기 전). */
    private static BoxCard christmasAt(String title, String desc, int count, String when) {
        return new BoxCard(title, desc, count, List.of(), true, when, HOST, HOST + "/b/gtRhRVja", true);
    }

    /** 여는 날이 12월 25일 0시인 박스(크리스마스 판). 열리기 전이면 "12월 25일 0시". */
    private static BoxCard christmas(String title, String desc, int count, boolean sealed) {
        return new BoxCard(title, desc, count, List.of(), sealed, sealed ? "12월 25일 0시" : null, HOST,
                HOST + "/b/gtRhRVja", true);
    }

    private static BoxCard asChristmas(BoxCard c) {
        return new BoxCard(c.title(), c.description(), c.letterCount(), c.thumbnails(), c.sealed(), c.sealUntilText(),
                c.siteHost(), c.linkText(), true);
    }

    /** 칸 크기만큼 정확히 MAGENTA 이고(자르지 않음), 둥근 모서리를 뺀 안쪽에 다른 색이 하나도 없다(덮어 그리지 않음). */
    private static Rectangle assertWhole(BufferedImage img, int w, int h, int radius) {
        Rectangle r = bounds(img, MAGENTA);
        assertThat(r).isNotNull();
        assertThat(r.width).isEqualTo(w);
        assertThat(r.height).isEqualTo(h);
        for (int y = r.y; y < r.y + h; y++) {
            int inset = y - r.y < radius || r.y + h - 1 - y < radius ? radius : 0;
            for (int x = r.x + inset; x < r.x + w - inset; x++) {
                assertThat(img.getRGB(x, y) & 0xffffff).as("pixel %d,%d", x, y).isEqualTo(0xff00ff);
            }
        }
        return r;
    }

    private static Rectangle bounds(BufferedImage img, Color c) {
        int target = c.getRGB() & 0xffffff;
        Rectangle r = null;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                if ((img.getRGB(x, y) & 0xffffff) == target) {
                    r = r == null ? new Rectangle(x, y, 1, 1) : r.union(new Rectangle(x, y, 1, 1));
                }
            }
        }
        return r;
    }

    /** 가로 64~1016 안, y0~y1 줄에서 가장 밝은 채널이 150을 넘는 점의 수(글자는 넘고 바탕·판은 넘지 않는다). */
    private static int brightPixels(BufferedImage img, int y0, int y1) {
        int n = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = 64; x < 1016; x++) {
                int p = img.getRGB(x, y);
                if (Math.max(p >> 16 & 0xff, Math.max(p >> 8 & 0xff, p & 0xff)) > 150) {
                    n++;
                }
            }
        }
        return n;
    }

    private static int[] pixels(BufferedImage img) {
        return img.getRGB(0, 0, img.getWidth(), img.getHeight(), null, 0, img.getWidth());
    }

    /** 다섯 번 그린 시간의 가운데 값. */
    private static long medianMs(Supplier<BufferedImage> render) {
        long[] t = new long[5];
        for (int i = 0; i < t.length; i++) {
            long start = System.nanoTime();
            render.get();
            t[i] = (System.nanoTime() - start) / 1_000_000;
        }
        Arrays.sort(t);
        return t[t.length / 2];
    }

    private static String cut(String s, int codePoints) {
        if (s.codePointCount(0, s.length()) < codePoints) {
            throw new IllegalStateException("sample shorter than " + codePoints + ": " + s);
        }
        return s.substring(0, s.offsetByCodePoints(0, codePoints));
    }

    private static BufferedImage cover(String name) throws IOException {
        try (InputStream in = CardRendererTest.class.getResourceAsStream("/cards/cover_" + name + ".jpg")) {
            if (in == null) {
                throw new IOException("missing sample cover " + name);
            }
            return ImageIO.read(in);
        }
    }

    /** 유튜브 hqdefault 처럼 4:3(480×360) 안에 16:9 그림과 위아래 검은 띠. */
    private static BufferedImage barred(BufferedImage src) {
        BufferedImage img = new BufferedImage(480, 360, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 45, 480, 270, null);
        g.dispose();
        return img;
    }

    private static BufferedImage scaled(BufferedImage src, int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return img;
    }

    /** 아주 어둡거나 밝은 견본 그림을 만든다(테스트 입력을 만드는 것이고, 렌더러는 썸네일에 색을 덮지 않는다). */
    private static BufferedImage tinted(BufferedImage src, Color c, float a) {
        BufferedImage img = scaled(src, src.getWidth(), src.getHeight());
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), Math.round(a * 255)));
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        g.dispose();
        return img;
    }

    private static BufferedImage solid(int w, int h, Color c) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(c);
        g.fillRect(0, 0, w, h);
        g.dispose();
        return img;
    }
}
