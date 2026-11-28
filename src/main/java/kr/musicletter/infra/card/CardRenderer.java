package kr.musicletter.infra.card;

import static kr.musicletter.infra.card.CardArt.MINT;
import static kr.musicletter.infra.card.CardArt.MINT_LIGHT;
import static kr.musicletter.infra.card.CardArt.MUTED;
import static kr.musicletter.infra.card.CardArt.TEXT;
import static kr.musicletter.infra.card.CardArt.WHITE;
import static kr.musicletter.infra.card.CardArt.alpha;
import static kr.musicletter.infra.card.CardArt.rgb;
import static kr.musicletter.infra.card.CardArt.round;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.LinearGradientPaint;
import java.awt.Paint;
import java.awt.RenderingHints;
import java.awt.font.LineMetrics;
import java.awt.font.TextAttribute;
import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 공유 카드(Java2D). OG 2:1 = 1200×600, 스토리 9:16 = 1080×1920.
 * 편지 카드 = 시안 D(잠금화면 알림): 큰 날짜, 알림 말풍선(메시지), 그 아래 노래 첨부 카드. 바탕색은 썸네일에서 뽑는다.
 * 박스 카드 = 시안 E(밤하늘): 엠블럼과 박스 이름, 스토리에는 링크 스티커 자리. 서비스 카드도 E 바탕을 쓴다.
 * 유튜브 정책: 썸네일은 CardArt.picture() 로만 통째로 그리고 그 위에는 아무것도 그리지 않는다. 곡 제목·가수는 글자를 빼서
 * 다른 글로 만들지 않는다(그대로 못 그리면 "노래 한 곡"·가수 줄 없음). Pretendard 에 없는 한자·일본어는 CardFonts 의
 * 대체 글꼴(Pretendard JP, Noto Sans SC)로 이어 그린다.
 * 유튜브 데이터를 쓴 카드에만 출처 "YouTube"를 적고, 재생 버튼·진행 막대처럼 재생을 떠올리게 하는 것은 그리지 않는다.
 */
public class CardRenderer {

    private static final Logger log = LoggerFactory.getLogger(CardRenderer.class);

    public static final int OG_W = 1200;
    public static final int OG_H = 600;
    public static final int STORY_W = 1080;
    public static final int STORY_H = 1920;
    /** 그림 배치를 바꾸면 올린다(캐시 파일 이름에 들어간다). 6: 별명 뒤 "(별명)" 표시. 7: 편지 카드의 앱 아이콘을 A1 편지 친구로. */
    public static final int LAYOUT = 7;
    /** 보낸 사람 별명 뒤에 붙이는 작은 표시. 화면의 편지 타일과 같은 말이다. */
    static final String NICKNAME_TAG = "(별명)";

    static final String YOUTUBE_CREDIT = "YouTube";
    private static final String LETTER_KICKER = "A little letter for you";
    private static final String BOX_KICKER = "MY LITTLE MUSIC SPACE";
    private static final String CHRISTMAS_KICKER = "MY CHRISTMAS MUSIC BOX";
    /** 박스 소개가 비었을 때 넣는 줄. */
    private static final String NO_DESCRIPTION = "노래 한 곡 보내 줘";
    /** 카드 글자에서 빈 줄은 한 줄 바꿈으로 줄인다(말풍선이 빈 줄로 커지거나 말줄임만 남지 않게). */
    private static final Pattern BLANK_LINES = Pattern.compile("\\n\\s*\\n");

    /** 인스타그램 스토리에서 화면 위아래 UI에 가리지 않는 세로 범위. 핵심 글자는 이 안에 둔다. */
    private static final int SAFE_TOP = 250;
    private static final int SAFE_BOTTOM = 1580;
    /** 편지 스토리 묶음(머리말 위 ~ 노래 카드 아래)의 세로 가운데. 두 D 시안이 모두 이 높이에 가운데가 온다. */
    private static final int STORY_MID = 920;
    /** 편지 스토리 말풍선 안쪽 폭(936 − 36×2). */
    private static final int STORY_MSG_W = 864;
    private static final Color CREAM = new Color(246, 236, 223);
    private static final Color SOFT = rgb(0xc3cad2);
    /** E 바탕의 반짝임·달 색. */
    private static final Color SPARKLE = rgb(0xdff3ea);
    private static final Color MOON = rgb(0xe3f5ee);
    /** 크리스마스 판에서 달 자리에 두는 별의 색(따뜻한 달빛). */
    private static final Color STAR = rgb(0xf5e6c4);
    /** E 바탕 왼쪽 아래 빛. 크리스마스 판은 같은 자리를 포도주색으로 바꿔 청록 빛과 초록·빨강 짝을 만든다. */
    private static final Color NIGHT_BLUE = new Color(62, 84, 104);
    private static final Color WINE = new Color(110, 44, 58);
    /** 크리스마스 판 머리말 색(밤 바탕 위 대비 9:1 이상). */
    private static final Color CHRISTMAS_GOLD = rgb(0xecc877);

    /** 편지 스토리: 메시지가 길면 이 순서로 줄여 안전 영역에 넣는다(날짜 크기·줄 높이, 메시지 크기·줄 높이). */
    private static final Fit[] STORY_FITS = {new Fit(140, 150, 40, 56), new Fit(140, 150, 36, 50),
        new Fit(116, 124, 36, 50), new Fit(116, 124, 32, 46)};

    private static final Bubble STORY_BUBBLE = new Bubble(936, 28, 36, 30, 40, 48, 27, 16, 18, 38, 46, 780, 24, 60, true);
    private static final Bubble OG_BUBBLE = new Bubble(540, 24, 28, 26, 32, 40, 30, 14, 14, 34, 42, 440, 18, 44, false);
    private static final Panel STORY_PANEL = new Panel(936, 36, 30, 44, 864, 486, 22, 30, 50, 58, 32, 42, 24, 26, 32,
            30, 70, 18, 40);
    private static final Panel OG_PANEL = new Panel(484, 26, 24, 32, 432, 243, 16, 20, 36, 44, 30, 38, 16, 30, 34,
            22, 54, 12, 28);

    /** 박스 미리보기 썸네일 네 칸(시안 E 자리, 칸은 정확히 16:9). */
    private static final int[][] BOX_SLOTS = {{616, 72}, {912, 52}, {636, 392}, {912, 372}};
    private static final int SLOT_W = 224;
    private static final int SLOT_H = 126;

    private final Font regular;
    private final Font semibold;
    private final Font bold;

    public CardRenderer() {
        this.regular = load("fonts/Pretendard-Regular.otf", Font.PLAIN);
        this.semibold = load("fonts/Pretendard-SemiBold.otf", Font.PLAIN);
        this.bold = load("fonts/Pretendard-Bold.otf", Font.BOLD);
    }

    /** 테스트용: 굵은 기본 글꼴. */
    Font boldFont() {
        return bold;
    }

    private static Font load(String resource, int fallbackStyle) {
        try (InputStream in = CardRenderer.class.getClassLoader().getResourceAsStream(resource)) {
            if (in != null) {
                return Font.createFont(Font.TRUETYPE_FONT, in);
            }
        } catch (IOException | FontFormatException e) {
            log.warn("font {} load failed: {}", resource, e.getMessage());
        }
        return new Font(Font.SANS_SERIF, fallbackStyle, 12);
    }

    /**
     * 편지 카드에 들어가는 것. youtube: API에서 받은 영상 정보(제목·채널·썸네일)를 쓰면 true(출처 'YouTube' 표시),
     * 직접 적은 노래이거나 영상 정보를 쓸 수 없으면 false(썸네일도 유튜브 표시도 그리지 않는다).
     * title 이 null 이면 영상 정보를 쓸 수 없는 편지다. thumbnail 은 비율이 제각각일 수 있고, 자르지 않고 넣는다.
     * dateText 는 도착 날짜("10월 5일"), seqNo 는 박스에서 몇 번째 편지인지.
     */
    public record LetterCard(String title, String artist, String message, String nickname, String boxTitle,
                             BufferedImage thumbnail, String siteHost, boolean youtube, String dateText, int seqNo) {
    }

    /**
     * 박스 카드에 들어가는 것. thumbnails 는 최근 공개 편지의 썸네일(링크 미리보기에만 쓴다), linkText 는 "host/b/slug".
     * christmas 면 스토리를 크리스마스 판으로 그린다(여는 날이 12월 24·25일인 박스, sealUntilText 는 "12월 24일 저녁 8시").
     * 링크 미리보기는 그대로다.
     */
    public record BoxCard(String title, String description, int letterCount, List<BufferedImage> thumbnails,
                          boolean sealed, String sealUntilText, String siteHost, String linkText, boolean christmas) {
    }

    /** 편지 카드에 그릴 노래: 썸네일(유튜브일 때만) 또는 타일 그림, 바탕색, 제목·가수. */
    private record Song(BufferedImage thumbnail, Color tile, CardTone tone, String title, String artist,
                        boolean youtube) {

        /** 제목이 null(영상 정보를 쓸 수 없음)이면 가수 줄도 없다. 그대로 그릴 수 없는 제목·가수는 없는 것으로 본다(songText). */
        static Song of(LetterCard c, Font font) {
            boolean art = c.youtube() && c.thumbnail() != null;
            String title = Objects.requireNonNullElse(songText(font, c.title()), "노래 한 곡");
            String artist = c.title() == null ? null : songText(font, c.artist());
            Color tile = CardArt.tile(title);
            CardTone tone = art ? CardTone.of(c.thumbnail()) : CardTone.of(tile);
            return new Song(art ? c.thumbnail() : null, tile, tone, title, artist, c.youtube());
        }
    }

    private record Fit(float date, float dateLh, float msg, float msgLh) {
    }

    /** 알림 말풍선 치수. 맨 윗줄은 앱 아이콘 + 주소(+ 박스 이름), 그다음 보낸 사람, 메시지. */
    private record Bubble(float w, float padTop, float padX, float padBottom, float radius, float icon, float mark,
                          float markGap, float senderGap, float sender, float senderLh, float senderW,
                          float shadowDy, float shadowBlur, boolean boxTitle) {
    }

    /** 노래 첨부 카드 치수. 썸네일, 제목(두 줄까지), 가수, 바닥 줄("n통째 편지" · "YouTube"). */
    private record Panel(float w, float pad, float padBottom, float radius, int thumbW, int thumbH, float thumbRadius,
                         float titleGap, float title, float titleLh, float artist, float artistLh, float footGap,
                         float foot, float footLh, float shadowDy, float shadowBlur, float thumbDy, float thumbBlur) {
    }

    private enum Align {
        LEFT,
        CENTER,
        RIGHT
    }

    // ───────────────────────── 편지 카드 9:16 ─────────────────────────

    public BufferedImage letterStory(LetterCard c) {
        BufferedImage img = new BufferedImage(STORY_W, STORY_H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = prepare(img);
        Song song = Song.of(c, regular);
        CardTone tone = song.tone();

        // 재기: 안전 영역에 다 들어갈 때까지 메시지 글꼴을 줄이고(STORY_FITS), 그래도 넘치면 곡 제목을 한 줄로,
        // 마지막에야 메시지를 말줄임한다. 메시지가 편지의 본문이라 제목보다 먼저 지킨다.
        Font titleFont = font(bold, STORY_PANEL.title(), -0.8f);
        int room = SAFE_BOTTOM - SAFE_TOP;
        Fit fit = STORY_FITS[0];
        List<String> title = List.of();
        int msgLines = 0;
        float panelH = 0;
        search:
        for (int titleLines = 2; titleLines >= 1; titleLines--) {
            title = split(g, titleFont, song.title(), STORY_PANEL.thumbW(), titleLines, false);
            panelH = panelHeight(STORY_PANEL, title.size(), song.artist() != null);
            for (Fit f : STORY_FITS) {
                fit = f;
                msgLines = lineCount(g, font(regular, f.msg(), -0.3f), c.message(), STORY_MSG_W);
                if (storyHeight(f, msgLines, panelH) <= room) {
                    break search;
                }
            }
        }
        if (storyHeight(fit, msgLines, panelH) > room) {
            msgLines = Math.max(1, (int) ((room - storyHeight(fit, 0, panelH) - 6) / fit.msgLh()));
        }
        Font msgFont = font(regular, fit.msg(), -0.3f);
        List<String> msg = split(g, msgFont, c.message(), STORY_MSG_W, msgLines, true);
        float h = storyHeight(fit, msg.size(), panelH);
        float top = Math.max(SAFE_TOP, Math.min(STORY_MID - h / 2, SAFE_BOTTOM - h));
        float bubbleTop = top + 74 + fit.dateLh();

        // 바탕: 색과 잔무늬 → 별(안전 영역에는 양옆 가장자리만). 판·글자·썸네일은 그 뒤에 그린다.
        letterSky(img, tone);
        CardArt.stars(g, 11, 40, STORY_W, STORY_H,
                new Rectangle2D.Float(56, SAFE_TOP - 24, 968, SAFE_BOTTOM - SAFE_TOP + 48), 0.5, WHITE);
        CardArt.sparkle(g, 196, 156, 15, WHITE, 0.8);
        CardArt.sparkle(g, 560, 214, 9, WHITE, 0.8);
        CardArt.sparkle(g, 968, 1712, 12, WHITE, 0.8);
        CardArt.sparkle(g, 150, 1790, 8.25, WHITE, 0.8);

        line(g, font(semibold, 28, 3.6f), alpha(TEXT, 0.74), LETTER_KICKER, 540, top, 34, 960, Align.CENTER);
        date(g, c.dateText(), fit.date(), 540, top + 42, fit.dateLh(), tone, Align.CENTER);
        bubble(g, STORY_BUBBLE, c, tone, 72, bubbleTop, msgFont, msg, fit.msgLh());
        CardArt.letterStamp(g, 904, bubbleTop - 34, 96, 114, alpha(tone.ink(30), 0.75));
        float panelTop = bubbleTop + bubbleHeight(STORY_BUBBLE, msg.size(), fit.msgLh()) + 21;
        panel(g, STORY_PANEL, song, titleFont, title, c.seqNo(), 72, panelTop);
        g.dispose();
        return img;
    }

    /** 머리말(34) + 8 + 날짜 + 32 + 말풍선 + 21 + 노래 카드. */
    private static float storyHeight(Fit f, int msgLines, float panelH) {
        return 74 + f.dateLh() + bubbleHeight(STORY_BUBBLE, msgLines, f.msgLh()) + 21 + panelH;
    }

    // ───────────────────────── 편지 카드 2:1 ─────────────────────────

    public BufferedImage letterOg(LetterCard c) {
        BufferedImage img = new BufferedImage(OG_W, OG_H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = prepare(img);
        Song song = Song.of(c, regular);
        CardTone tone = song.tone();

        Font titleFont = font(bold, OG_PANEL.title(), -0.5f);
        List<String> title = split(g, titleFont, song.title(), OG_PANEL.thumbW(), 2, false);
        float panelH = panelHeight(OG_PANEL, title.size(), song.artist() != null);
        float panelTop = (OG_H - panelH) / 2;
        Font msgFont = font(regular, 30, 0);
        // 말풍선 안쪽 폭(540 − 28×2 = 484)에서 4px 여유.
        List<String> msg = split(g, msgFont, c.message(), 480, 3, true);
        // 왼쪽(머리말·날짜·말풍선)은 세로 가운데. 머리말 위 ~ 말풍선 위 = 174.
        float leftH = 174 + bubbleHeight(OG_BUBBLE, msg.size(), 42);
        float top = Math.max(32, (OG_H - leftH) / 2);

        letterSky(img, tone);
        Area avoid = new Area(new Rectangle2D.Float(56, top - 16, 580, leftH + 32));
        avoid.add(new Area(new Rectangle2D.Float(628, panelTop - 16, 516, panelH + 32)));
        CardArt.stars(g, 23, 26, OG_W, OG_H, avoid, 0.3, WHITE);
        CardArt.sparkle(g, 470, 66, 10.5, WHITE, 0.8);

        line(g, font(semibold, 30, 3.2f), alpha(TEXT, 0.74), LETTER_KICKER, 72, top, 36, 540, Align.LEFT);
        date(g, c.dateText(), 104, 70, top + 40, 116, tone, Align.LEFT);
        bubble(g, OG_BUBBLE, c, tone, 72, top + 174, msgFont, msg, 42);
        CardArt.letterStamp(g, 546, top + 150, 72, 86, alpha(tone.ink(30), 0.78));
        panel(g, OG_PANEL, song, titleFont, title, c.seqNo(), 644, panelTop);
        g.dispose();
        return img;
    }

    // ───────────────────────── 편지 카드 부품 ─────────────────────────

    /** D 바탕: tone 색의 세로 그러데이션 위에 큰 빛 넷(민트·낮은 색·주된 색·달빛). 시안 좌표를 비율로 쓴다. */
    private static void letterSky(BufferedImage img, CardTone t) {
        int w = img.getWidth();
        int h = img.getHeight();
        CardArt.field(img, f -> {
            if (h > w) {
                f.setPaint(CardArt.linear(0, 0, w, h, 180, new float[] {0f, 0.26f, 0.5f, 0.76f, 1f},
                        t.deep(20.5f, 0.9f), t.deep(30.5f, 1f), t.deep(42f, 1.05f), t.deep(30.5f, 0.95f),
                        t.deep(18f, 0.75f)));
                f.fillRect(0, 0, w, h);
                CardArt.glow(f, w * 0.6, h * 0.98, 520, 420, MINT, 0.13, 0.7f);
                CardArt.glow(f, w * 0.06, h * 0.6, 640, 580, t.shade(), 0.66, 0.72f);
                CardArt.glow(f, w * 0.86, h * 0.3, 600, 480, t.glow(), 0.57, 0.72f);
                CardArt.glow(f, w * 0.84, h * 0.07, 360, 300, CREAM, 0.16, 0.7f);
            } else {
                f.setPaint(CardArt.linear(0, 0, w, h, 160, new float[] {0f, 0.4f, 0.72f, 1f},
                        t.deep(21.8f, 0.9f), t.deep(31.7f, 1f), t.deep(40.6f, 1.05f), t.deep(25.2f, 0.85f)));
                f.fillRect(0, 0, w, h);
                CardArt.glow(f, w * 0.55, h * 1.04, 420, 260, MINT, 0.12, 0.7f);
                CardArt.glow(f, w * 0.3, 0, 300, 200, CREAM, 0.1, 0.7f);
                CardArt.glow(f, w * 0.04, h * 0.92, 560, 420, t.shade(), 0.66, 0.72f);
                CardArt.glow(f, w * 0.88, h * 0.22, 520, 360, t.glow(), 0.6, 0.72f);
            }
        });
    }

    /** 큰 날짜: 위는 흰색, 아래로 갈수록 바탕 색이 살짝 비친다. */
    private void date(Graphics2D g, String text, float size, float x, float top, float lh, CardTone tone, Align align) {
        Paint paint = new LinearGradientPaint(0, top, 0, top + lh, new float[] {0f, 0.15f, 1f},
                new Color[] {WHITE, WHITE, tone.date()});
        line(g, font(bold, size, -size * 0.0215f), paint, text, x, top, lh, 1000, align);
    }

    private static float bubbleHeight(Bubble b, int msgLines, float msgLh) {
        return 3 + b.padTop() + b.icon() + b.senderGap() + b.senderLh() + (msgLines > 0 ? 6 + msgLh * msgLines : 0)
                + b.padBottom();
    }

    /** 알림 말풍선: 앱 아이콘 + 주소(+ 박스 이름) / "누구님이 보낸 노래" / 메시지. */
    private void bubble(Graphics2D g, Bubble b, LetterCard c, CardTone tone, float x, float top, Font msgFont,
                        List<String> msg, float msgLh) {
        RoundRectangle2D box = round(x, top, b.w(), bubbleHeight(b, msg.size(), msgLh), b.radius());
        CardArt.shadow(g, box, alpha(tone.ink(5.5f), 0.35), b.shadowBlur(), 0, b.shadowDy());
        CardArt.glass(g, box, 0.16, 0.09, 0.16);
        float ix = x + b.padX();
        float y = top + 1.5f + b.padTop();
        CardArt.appIcon(g, ix, y, b.icon());
        Font mark = font(bold, b.mark(), 0);
        float mx = ix + b.icon() + b.markGap();
        float mw = wordmark(g, host(c.siteHost()), mark, font(semibold, b.mark(), 0), alpha(TEXT, 0.62), mx,
                baseline(g, mark, y, b.icon()), Align.LEFT);
        if (b.boxTitle()) {
            // 박스 이름은 오른쪽 위 우표(x 904, 9도 기울어 ~895부터) 앞 880에서 끊는다.
            float bx = mx + mw + 16;
            line(g, font(regular, 26, 0), tone.muted(), c.boxTitle(), bx, y, b.icon(), Math.min(500, 880 - bx),
                    Align.LEFT);
        }
        y += b.icon() + b.senderGap();
        Font senderFont = font(bold, b.sender(), -0.4f);
        FontMetrics sfm = g.getFontMetrics(senderFont);
        if (text(senderFont, c.nickname(), "").isEmpty()) {
            line(g, senderFont, TEXT, sender(sfm, senderFont, null, (int) b.senderW()), ix, y, b.senderLh(),
                    b.senderW(), Align.LEFT);
        } else {
            // 별명 뒤에 작게 "(별명)": 보낸 사람이 직접 적은 이름이고 확인하지 않았다는 표시(사칭 대비).
            Font tagFont = font(regular, Math.round(b.sender() * 0.62f), 0);
            FontMetrics tfm = g.getFontMetrics(tagFont);
            float gap = b.sender() * 0.24f;
            float tagW = CardFonts.width(tfm, NICKNAME_TAG);
            String s = sender(sfm, senderFont, c.nickname(), (int) (b.senderW() - tagW - gap));
            float base = baseline(g, senderFont, y, b.senderLh());
            draw(g, sfm, senderFont, TEXT, s, ix, base, Align.LEFT);
            draw(g, tfm, tagFont, tone.muted(), NICKNAME_TAG, ix + CardFonts.width(sfm, s) + gap, base, Align.LEFT);
        }
        if (!msg.isEmpty()) {
            lines(g, msgFont, alpha(TEXT, 0.92), msg, ix, y + b.senderLh() + 6, msgLh, Align.LEFT);
        }
    }

    /** "{별명}님이 보낸 노래". 별명이 길면 별명만 줄이고, 없으면 "익명으로 온 노래". */
    private static String sender(FontMetrics fm, Font f, String nickname, int maxWidth) {
        String name = text(f, nickname, "");
        if (name.isEmpty()) {
            return "익명으로 온 노래";
        }
        String suffix = "님이 보낸 노래";
        return ellipsize(fm, name, maxWidth - (int) Math.ceil(CardFonts.width(fm, suffix))) + suffix;
    }

    private static float panelHeight(Panel p, int titleLines, boolean artist) {
        return 3 + p.pad() + p.thumbH() + p.titleGap() + p.titleLh() * titleLines + (artist ? p.artistLh() : 0)
                + p.footGap() + p.footLh() + p.padBottom();
    }

    /**
     * 노래 첨부 카드. 썸네일(없으면 타일 그림)은 그림자·테만 바깥에 두고 통째로 그린다.
     * 바닥 줄 오른쪽 "YouTube"는 유튜브 데이터일 때만. 재생 버튼·진행 막대는 그리지 않는다.
     */
    private void panel(Graphics2D g, Panel p, Song song, Font titleFont, List<String> title, int seqNo, float x,
                       float top) {
        CardTone tone = song.tone();
        RoundRectangle2D box = round(x, top, p.w(), panelHeight(p, title.size(), song.artist() != null), p.radius());
        CardArt.shadow(g, box, alpha(tone.ink(5.5f), 0.4), p.shadowBlur(), 0, p.shadowDy());
        CardArt.glass(g, box, 0.15, 0.08, 0.15);
        int tx = Math.round(x + (p.w() - p.thumbW()) / 2);
        int ty = Math.round(top + 1.5f + p.pad());
        CardArt.shadow(g, round(tx, ty, p.thumbW(), p.thumbH(), p.thumbRadius()), alpha(tone.ink(4), 0.45),
                p.thumbBlur(), 0, p.thumbDy());
        BufferedImage art = song.thumbnail() != null ? song.thumbnail()
                : CardArt.tileArt(p.thumbW(), p.thumbH(), song.tile());
        CardArt.picture(g, art, tx, ty, p.thumbW(), p.thumbH(), p.thumbRadius());
        CardArt.ring(g, tx, ty, p.thumbW(), p.thumbH(), p.thumbRadius(), 0.14);

        float y = lines(g, titleFont, TEXT, title, tx, ty + p.thumbH() + p.titleGap(), p.titleLh(), Align.LEFT);
        if (song.artist() != null) {
            line(g, font(regular, p.artist(), 0), tone.muted(), song.artist(), tx, y, p.artistLh(), p.thumbW(),
                    Align.LEFT);
            y += p.artistLh();
        }
        y += p.footGap();
        line(g, font(regular, p.foot(), 0), tone.subtle(), Math.max(1, seqNo) + "통째 편지", tx, y, p.footLh(),
                p.thumbW() / 2f, Align.LEFT);
        if (song.youtube()) {
            line(g, font(semibold, p.foot(), 0), alpha(TEXT, 0.8), YOUTUBE_CREDIT, tx + p.thumbW(), y, p.footLh(),
                    p.thumbW() / 2f, Align.RIGHT);
        }
    }

    // ───────────────────────── 박스 카드 9:16 ─────────────────────────

    /** 박스 스토리(인스타그램 스토리에 링크 스티커와 함께 올린다). 유튜브 데이터(썸네일·곡 제목·YouTube)를 넣지 않는다. */
    public BufferedImage boxStory(BoxCard c) {
        BufferedImage img = new BufferedImage(STORY_W, STORY_H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = prepare(img);

        // 재기: 제목은 두 줄에 들어가는 크기까지 줄이고, 소개·안내 줄이 길어지면 스티커 자리를 아래로 민다.
        String titleText = text(bold, c.title(), "뮤직박스");
        float titleSize = titleSize(g, titleText, 888, new float[] {84, 72, 64}, new int[] {2, 2, 2});
        Font titleFont = font(bold, titleSize, -titleSize * 0.03f);
        List<String> title = split(g, titleFont, titleText, 888, 2, true);
        float titleLh = Math.round(titleSize * 1.19f);
        Font descFont = font(semibold, 44, -0.44f);
        List<String> desc = split(g, descFont, text(semibold, c.description(), NO_DESCRIPTION), 888,
                4 - title.size(), true);
        float descTop = 782 + titleLh * title.size() + 20;
        Font subFont = font(regular, 34, 0);
        String status = boxStatus(c, true);
        if (g.getFontMetrics(subFont).stringWidth(status) > 888) {
            status = boxStatus(c, false); // "12월 24일 저녁 8시 30분에 열려요"처럼 길면 권유를 뺀다
        }
        List<String> sub = split(g, subFont, status, 888, 1, false);
        float subTop = descTop + 56 * desc.size() + 14;
        // 크리스마스 판 안내 줄("12월 24일 저녁 8시에 열려요 · …")은 길어 오른쪽 끝이 우표 자리까지 오므로, 글자가 길어
        // 스티커를 밀어낼 때는 28px 더 띄운다.
        float stickerTop = Math.max(1190, subTop + 44 + (c.christmas() ? 84 : 56));
        float shift = stickerTop - 1190;
        Area text = new Area();
        addLines(text, g, titleFont, title, 782, titleLh);
        addLines(text, g, descFont, desc, descTop, 56);
        addLines(text, g, subFont, sub, subTop, 44);

        boxSky(img, shift, c.christmas() ? WINE : NIGHT_BLUE);
        CardArt.stars(g, 31, 80, STORY_W, STORY_H, new Rectangle2D.Float(64, 280, 952, 1290), 0.55, TEXT);
        if (c.christmas()) {
            christmasSky(g, text, stickerTop);
        } else {
            CardArt.twinkle(g, 150, 240, 14, SPARKLE, 0.85);
            CardArt.twinkle(g, 690, 158, 8, SPARKLE, 0.7);
            CardArt.twinkle(g, 110, 1472, 12, SPARKLE, 0.55);
            CardArt.twinkle(g, 820, 1714, 14, SPARKLE, 0.6);
            CardArt.moon(g, 874, 148, 42, MOON, 0.92);
        }
        // 엠블럼에서 우표로 이어지는 점선 꼬리(반짝임 하나). 제목·소개가 길면 글자 둘레는 비켜 그린다.
        Graphics2D tg = (Graphics2D) g.create();
        Area clear = new Area(new Rectangle2D.Float(0, 0, STORY_W, STORY_H));
        clear.subtract(text);
        tg.clip(clear);
        Path2D trail = new Path2D.Double();
        trail.moveTo(770, 726);
        trail.curveTo(1000, 780, 1022, 980 + shift, 912, 1120 + shift);
        tg.setColor(alpha(MINT_LIGHT, 0.55));
        tg.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 10f, new float[] {1f, 13f}, 0f));
        tg.draw(trail);
        CardArt.twinkle(tg, 960, 1052 + shift, 12, SPARKLE, 0.6);
        tg.dispose();
        if (c.christmas()) {
            // 빈 타일 넷은 같은 자리·같은 색의 선물 상자로(빨강·금색 리본을 엇갈려).
            CardArt.gift(g, 72, 394, 176, 99, 12, CardArt.TILES[0], CardArt.RIBBON, CardArt.RIBBON_DEEP);
            CardArt.gift(g, 126, 636, 144, 81, 10, CardArt.TILES[2], CardArt.GOLD, CardArt.GOLD_DEEP);
            CardArt.gift(g, 834, 374, 176, 99, 12, CardArt.TILES[1], CardArt.GOLD, CardArt.GOLD_DEEP);
            CardArt.gift(g, 818, 616, 152, 86, 10, CardArt.TILES[3], CardArt.RIBBON, CardArt.RIBBON_DEEP);
            line(g, font(semibold, 26, 5.2f), CHRISTMAS_GOLD, CHRISTMAS_KICKER, 540, 284, 32, 888, Align.CENTER);
            CardArt.hollyEmblem(g, 270, 346, 540);
        } else {
            toneTile(g, 72, 394, 176, 99, 14, CardArt.TILES[0], 12.5, 0.75);
            toneTile(g, 126, 636, 144, 81, 12, CardArt.TILES[2], 10.5, 0.6);
            toneTile(g, 834, 374, 176, 99, 14, CardArt.TILES[1], 12.5, 0.75);
            toneTile(g, 818, 616, 152, 86, 12, CardArt.TILES[3], 11, 0.6);
            line(g, font(semibold, 26, 5.2f), MINT, BOX_KICKER, 540, 284, 32, 888, Align.CENTER);
            CardArt.emblem(g, 270, 346, 540);
        }
        lines(g, titleFont, TEXT, title, 540, 782, titleLh, Align.CENTER);
        lines(g, descFont, TEXT, desc, 540, descTop, 56, Align.CENTER);
        lines(g, subFont, MINT_LIGHT, sub, 540, subTop, 44, Align.CENTER);
        sticker(g, stickerTop);
        if (c.christmas()) {
            CardArt.giftStamp(g, 836, stickerTop - 58);
        } else {
            CardArt.boxStamp(g, 836, stickerTop - 58);
        }
        Font name = font(bold, 36, -0.72f);
        wordmark(g, text(regular, c.linkText(), host(c.siteHost())), name, font(regular, 32, -0.64f), MUTED, 540,
                baseline(g, name, 1494, 44), Align.CENTER);
        g.dispose();
        return img;
    }

    /** 가운데 맞춘 줄들이 차지하는 자리(둘레 16px)를 area 에 더한다. */
    private static void addLines(Area area, Graphics2D g, Font f, List<String> lines, float top, float lineHeight) {
        FontMetrics fm = g.getFontMetrics(f);
        for (int i = 0; i < lines.size(); i++) {
            float w = CardFonts.width(fm, lines.get(i));
            area.add(new Area(new Rectangle2D.Float(540 - w / 2 - 16, top + lineHeight * i, w + 32, lineHeight)));
        }
    }

    /**
     * 크리스마스 판 하늘(뒤에서 앞으로): 눈 덮인 언덕 두 겹과 전나무, 내리는 눈, 눈송이, 달 자리의 별, 맨 위 전구 줄.
     * 언덕·나무는 주소(1494~1538) 아래에만 있다. 눈은 글자 묶음(text 를 감싼 네모와 둘레 40px), 머리말, 엠블럼,
     * 선물 상자, 스티커·우표, 주소, 전구 줄 자리를 비켜 내린다. 제목·소개가 길면 눈이 양옆 가장자리로만 물러난다.
     */
    private static void christmasSky(Graphics2D g, Area text, float stickerTop) {
        snowyHills(g);
        Rectangle2D words = text.getBounds2D();
        Area avoid = new Area(new Rectangle2D.Double(words.getX() - 40, words.getY() - 28, words.getWidth() + 80,
                words.getHeight() + 56));
        avoid.add(new Area(new Rectangle2D.Float(300, 268, 480, 64)));
        avoid.add(new Area(new Rectangle2D.Float(250, 340, 580, 410)));
        avoid.add(new Area(new Rectangle2D.Float(56, 344, 230, 390)));
        avoid.add(new Area(new Rectangle2D.Float(802, 324, 224, 394)));
        avoid.add(new Area(new Rectangle2D.Float(170, stickerTop - 90, 800, 290)));
        avoid.add(new Area(new Rectangle2D.Float(320, 1478, 440, 76)));
        avoid.add(new Area(new Rectangle2D.Float(800, 100, 150, 160)));
        avoid.add(new Area(new Rectangle2D.Float(0, 0, STORY_W, 150)));
        for (float[] p : new float[][] {{150, 240}, {690, 170}, {60, 1400}}) {
            avoid.add(new Area(CardArt.circle(p[0], p[1], 40)));
        }
        CardArt.snow(g, 25, 60, STORY_W, STORY_H, avoid, 72, 0.3, WHITE);
        CardArt.snowflake(g, 150, 240, 20, SPARKLE, 0.85);
        CardArt.twinkle(g, 690, 170, 8, SPARKLE, 0.7);
        CardArt.snowflake(g, 60, 1400, 16, SPARKLE, 0.6);
        CardArt.christmasStar(g, 874, 176, 44, STAR, 0.95);
        CardArt.garland(g, new double[][] {{-40, 12}, {250, 18}, {540, 10}, {830, 18}, {1120, 12}}, 58, 4);
    }

    /** 크리스마스 판 바닥: 어두운 뒤 언덕 위에 전나무, 달빛 받은 앞 언덕. 언덕 위 테두리에 눈빛 선. */
    private static void snowyHills(Graphics2D g) {
        Path2D backRidge = new Path2D.Double();
        backRidge.moveTo(0, 1660);
        backRidge.curveTo(170, 1610, 360, 1630, 520, 1690);
        backRidge.curveTo(680, 1750, 860, 1600, 1080, 1640);
        hill(g, backRidge, rgb(0x34414e), rgb(0x1d242c), 0.3);
        CardArt.fir(g, 132, 1650, 176);
        CardArt.fir(g, 242, 1666, 112);
        CardArt.fir(g, 944, 1640, 186);
        CardArt.fir(g, 1040, 1652, 124);
        CardArt.fir(g, 836, 1676, 96);
        Path2D frontRidge = new Path2D.Double();
        frontRidge.moveTo(0, 1790);
        frontRidge.curveTo(240, 1720, 450, 1745, 620, 1790);
        frontRidge.curveTo(790, 1835, 940, 1745, 1080, 1755);
        hill(g, frontRidge, rgb(0x758b9e), rgb(0x394552), 0.7);
    }

    /** 언덕 하나: ridge(왼쪽 끝 → 오른쪽 끝) 아래를 top → bottom 그러데이션으로 칠하고, 테두리에 흰 선(ridgeAlpha). */
    private static void hill(Graphics2D g, Path2D ridge, Color top, Color bottom, double ridgeAlpha) {
        Path2D fill = new Path2D.Double(ridge);
        fill.lineTo(STORY_W, STORY_H);
        fill.lineTo(0, STORY_H);
        fill.closePath();
        Rectangle2D b = ridge.getBounds2D();
        g.setPaint(new LinearGradientPaint(0, (float) b.getMinY(), 0, STORY_H, new float[] {0f, 1f},
                new Color[] {top, bottom}));
        g.fill(fill);
        g.setColor(alpha(WHITE, ridgeAlpha));
        g.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(ridge);
    }

    /**
     * 스토리 안내 줄: 편지 수·봉인 상태를 앞에 붙인다. 크리스마스 판은 열리기 전에 "12월 24일 저녁 8시에 열려요".
     * withInvite 가 false 면 크리스마스 판의 " · 익명으로 보내도 돼"를 뺀다(줄이 넘칠 때).
     */
    private static String boxStatus(BoxCard c, boolean withInvite) {
        String invite = "익명으로 보내도 돼";
        if (c.sealed() && c.christmas()) {
            String when = c.sealUntilText() == null || c.sealUntilText().isBlank() ? "크리스마스" : c.sealUntilText();
            return when + "에 열려요" + (withInvite ? " · " + invite : "");
        }
        if (c.sealed()) {
            return (c.sealUntilText() == null || c.sealUntilText().isBlank() ? "열리기 전" : c.sealUntilText() + " 개봉")
                    + " · " + invite;
        }
        return c.letterCount() > 0 ? c.letterCount() + "통 도착 · " + invite : invite;
    }

    /** 인스타그램 링크 스티커를 붙일 자리: 민트 점선 알약, 안팎으로 번지는 빛, 소인 물결. */
    private static void sticker(Graphics2D g, float top) {
        RoundRectangle2D pill = round(200, top, 680, 170, 85);
        CardArt.shadow(g, pill, alpha(MINT, 0.22), 70, 0, 0);
        g.setColor(alpha(MINT, 0.07));
        g.fill(pill);
        Graphics2D inner = (Graphics2D) g.create();
        inner.clip(pill);
        Area frame = new Area(new Rectangle2D.Double(140, top - 60, 800, 290));
        frame.subtract(new Area(pill));
        CardArt.shadow(inner, frame, alpha(MINT, 0.14), 36, 0, 0);
        inner.dispose();
        g.setColor(alpha(MINT, 0.24));
        g.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(CardArt.waves(296, top + 55, 40, 11, 13, 3, 30));
        g.setColor(alpha(MINT, 0.85));
        g.setStroke(new BasicStroke(3f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[] {10f, 7f}, 0f));
        g.draw(CardArt.inset(pill, 1.5));
    }

    /** 그림 대신 놓는 빈 타일: 타일 색 면, 옅은 흰 테, 가운데 민트 반짝임. */
    private static void toneTile(Graphics2D g, double x, double y, double w, double h, double radius, Color tile,
                                 double sparkle, double sparkleAlpha) {
        RoundRectangle2D r = round(x, y, w, h, radius);
        g.setColor(alpha(tile, 0.72));
        g.fill(r);
        g.setColor(alpha(WHITE, 0.13));
        g.setStroke(new BasicStroke(1.5f));
        g.draw(r);
        CardArt.twinkle(g, x + w / 2, y + h / 2, sparkle, MINT_LIGHT, sparkleAlpha);
    }

    /** E 바탕: 밤색 세로 그러데이션 위에 파랑·청록·민트 빛. shift 는 스토리 아래쪽 민트 빛을 스티커와 함께 내린다. */
    private static void boxSky(BufferedImage img, float shift) {
        boxSky(img, shift, NIGHT_BLUE);
    }

    /** blue 는 왼쪽 아래 빛의 색(크리스마스 판은 포도주색). */
    private static void boxSky(BufferedImage img, float shift, Color blue) {
        int w = img.getWidth();
        int h = img.getHeight();
        CardArt.field(img, f -> {
            Color teal = new Color(53, 95, 88);
            float[] two = {0f, 1f};
            if (h > w) {
                f.setPaint(CardArt.linear(0, 0, w, h, 180, new float[] {0f, 0.24f, 0.55f, 0.8f, 1f}, rgb(0x13181e),
                        rgb(0x1b2027), rgb(0x232931), rgb(0x1f242c), rgb(0x161a20)));
                f.fillRect(0, 0, w, h);
                CardArt.box(f, -420, 900, 1100, 1100, two, alpha(blue, 0.55), alpha(blue, 0));
                CardArt.box(f, 520, -120, 1000, 900, two, alpha(teal, 0.55), alpha(teal, 0));
                CardArt.box(f, -100, 60, 1280, 1100, new float[] {0f, 0.42f, 1f}, alpha(MINT, 0.3), alpha(MINT, 0.11),
                        alpha(MINT, 0));
                CardArt.box(f, 120, 1010 + shift, 840, 520, new float[] {0f, 0.55f, 1f}, alpha(MINT, 0.22),
                        alpha(MINT, 0.06), alpha(MINT, 0));
            } else {
                f.setPaint(CardArt.linear(0, 0, w, h, 180, new float[] {0f, 0.55f, 1f}, rgb(0x151a20), rgb(0x20252d),
                        rgb(0x1b2026)));
                f.fillRect(0, 0, w, h);
                CardArt.box(f, -300, 200, 900, 800, two, alpha(blue, 0.55), alpha(blue, 0));
                CardArt.box(f, 520, -260, 760, 760, two, alpha(teal, 0.55), alpha(teal, 0));
                CardArt.box(f, 556, -40, 640, 640, new float[] {0f, 0.45f, 1f}, alpha(MINT, 0.3), alpha(MINT, 0.1),
                        alpha(MINT, 0));
            }
        });
    }

    // ───────────────────────── 박스 카드 2:1 ─────────────────────────

    /** 박스 링크 미리보기. 최근 썸네일 네 칸(통째로, 바깥에 그 그림 색의 빛)과 출처 "YouTube" 한 번. 봉인 중이면 썸네일 없이. */
    public BufferedImage boxOg(BoxCard c) {
        BufferedImage img = new BufferedImage(OG_W, OG_H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = prepare(img);
        List<BufferedImage> shown = c.sealed() || c.thumbnails() == null ? List.of()
                : c.thumbnails().stream().filter(Objects::nonNull).limit(BOX_SLOTS.length).toList();

        // 왼쪽 글자: 제목은 두 줄에 들어가는 크기까지 줄이고, 두 줄이면 소인을 조금 작게.
        String titleText = text(bold, c.title(), "뮤직박스");
        float titleSize = titleSize(g, titleText, 510, new float[] {64, 54, 46, 42}, new int[] {1, 2, 2, 2});
        Font titleFont = font(bold, titleSize, -titleSize * 0.03f);
        List<String> title = split(g, titleFont, titleText, 510, 2, true);
        float titleLh = Math.round(titleSize * 1.19f);
        float descTop = 126 + titleLh * title.size() + 12;
        float markTop = descTop + 44 + 26;
        double markScale = title.size() > 1 ? 0.85 : 1;

        boxSky(img, 0);
        Area avoid = new Area(new Rectangle2D.Float(56, 72, 548, 480));
        for (int[] s : BOX_SLOTS) {
            avoid.add(new Area(new Rectangle2D.Float(s[0] - 12, s[1] - 12, SLOT_W + 24, SLOT_H + 24)));
        }
        CardArt.stars(g, 41, 30, OG_W, OG_H, avoid, 0.3, TEXT);
        CardArt.twinkle(g, 590, 220, 10, SPARKLE, 0.7);
        CardArt.twinkle(g, 1166, 388, 8, SPARKLE, 0.6);
        CardArt.twinkle(g, 876, 208, 8, MINT_LIGHT, 0.8);
        CardArt.twinkle(g, 500, 530, 10, SPARKLE, 0.55);

        line(g, font(semibold, 30, 3.6f), MINT, BOX_KICKER, 64, 80, 36, 510, Align.LEFT);
        lines(g, titleFont, TEXT, title, 64, 126, titleLh, Align.LEFT);
        line(g, font(regular, 32, 0), SOFT, text(regular, c.description(), NO_DESCRIPTION), 64, descTop, 44, 510,
                Align.LEFT);
        postmark(g, 50, markTop, markScale, c);
        Font name = font(bold, 34, -1f);
        wordmark(g, host(c.siteHost()), name, font(regular, 30, -0.9f), MUTED, 64, baseline(g, name, 494, 44),
                Align.LEFT);

        // 오른쪽: 썸네일 빛·그림자 → 엠블럼 → 썸네일(맨 위, 그 위에는 아무것도 그리지 않는다).
        for (int i = 0; i < BOX_SLOTS.length; i++) {
            int[] s = BOX_SLOTS[i];
            RoundRectangle2D slot = round(s[0], s[1], SLOT_W, SLOT_H, 12);
            if (i < shown.size()) {
                CardArt.shadow(g, slot, alpha(CardTone.glowOf(shown.get(i)), 0.52), 44, 0, 0);
                CardArt.shadow(g, slot, alpha(Color.BLACK, 0.45), 30, 0, 14);
            } else {
                toneTile(g, s[0], s[1], SLOT_W, SLOT_H, 12, CardArt.TILES[i], 12, 0.7);
            }
        }
        CardArt.emblem(g, 756, 200, 240);
        for (int i = 0; i < shown.size(); i++) {
            int[] s = BOX_SLOTS[i];
            CardArt.picture(g, shown.get(i), s[0], s[1], SLOT_W, SLOT_H, 12);
            CardArt.ring(g, s[0], s[1], SLOT_W, SLOT_H, 12, 0.16);
        }
        if (!shown.isEmpty()) {
            line(g, font(regular, 30, 0), MUTED, YOUTUBE_CREDIT, 1136, 508, 36, SLOT_W, Align.RIGHT);
        }
        g.dispose();
        return img;
    }

    /** 소인: 민트 원 두 겹과 물결. 안에는 "n통 / 도착", 새 박스는 "새 박스 / 열렸어요", 봉인 중이면 "날짜 / 개봉". */
    private void postmark(Graphics2D g0, double x, double y, double scale, BoxCard c) {
        String big;
        String small;
        boolean noDate = c.sealUntilText() == null || c.sealUntilText().isBlank();
        if (c.sealed()) {
            big = noDate ? "열리기 전" : c.sealUntilText();
            small = noDate ? c.letterCount() + "통" : "개봉";
        } else if (c.letterCount() > 0) {
            big = c.letterCount() + "통";
            small = "도착";
        } else {
            big = "새 박스";
            small = "열렸어요";
        }
        Graphics2D g = (Graphics2D) g0.create();
        g.translate(x, y);
        g.scale(scale, scale);
        g.rotate(Math.toRadians(-7), 88, 88);
        g.setColor(alpha(MINT, 0.08));
        g.fill(CardArt.circle(88, 88, 72));
        g.setColor(MINT);
        g.setStroke(new BasicStroke(2.5f));
        g.draw(CardArt.circle(88, 88, 72));
        g.setColor(alpha(MINT, 0.5));
        g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[] {5f, 5f}, 0f));
        g.draw(CardArt.circle(88, 88, 63));
        g.setStroke(new BasicStroke(2.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(CardArt.waves(172, 66, 36, 12, 6, 3, 22));
        // 가장 작은 크기로도 원 안에 안 들어가면 말줄임한다.
        Font bigFont = fit(g, bold, 40, 24, -0.025f, big, 116);
        FontMetrics bm = g.getFontMetrics(bigFont);
        draw(g, bm, bigFont, TEXT, ellipsize(bm, big, 116), 88, 92, Align.CENTER);
        Font smallFont = fit(g, semibold, 28, 20, 0, small, 104);
        FontMetrics sm = g.getFontMetrics(smallFont);
        draw(g, sm, smallFont, MINT_LIGHT, ellipsize(sm, small, 104), 88, 128, Align.CENTER);
        g.dispose();
    }

    // ───────────────────────── 서비스 카드 2:1 ─────────────────────────

    public BufferedImage siteOg(String siteHost) {
        BufferedImage img = new BufferedImage(OG_W, OG_H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = prepare(img);
        boxSky(img, 0);
        CardArt.stars(g, 53, 30, OG_W, OG_H, new Rectangle2D.Float(56, 140, 1100, 330), 0.3, TEXT);
        CardArt.twinkle(g, 640, 120, 10, SPARKLE, 0.7);
        CardArt.twinkle(g, 1150, 470, 9, SPARKLE, 0.6);
        CardArt.twinkle(g, 520, 500, 8, MINT_LIGHT, 0.8);
        CardArt.moon(g, 1086, 92, 34, MOON, 0.92);

        line(g, font(semibold, 30, 3.6f), MINT, BOX_KICKER, 64, 176, 36, 600, Align.LEFT);
        Font name = font(bold, 76, -2.2f);
        wordmark(g, host(siteHost), name, font(regular, 64, -1.9f), MUTED, 60, baseline(g, name, 222, 92),
                Align.LEFT);
        line(g, font(regular, 34, 0), SOFT, "익명으로 노래를 받는 뮤직박스", 64, 330, 46, 600, Align.LEFT);
        CardArt.emblem(g, 690, 150, 430);
        g.dispose();
        return img;
    }

    public static byte[] png(BufferedImage img) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream(256 * 1024)) {
            ImageIO.write(img, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ───────────────────────── 글자 ─────────────────────────

    private static Graphics2D prepare(BufferedImage img) {
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        return g;
    }

    /** Pretendard 를 크기·자간(px)과 함께 꺼낸다. 커닝은 브라우저처럼 켠다. */
    private static Font font(Font base, float size, float trackingPx) {
        Map<TextAttribute, Object> attrs = new HashMap<>();
        attrs.put(TextAttribute.SIZE, size);
        attrs.put(TextAttribute.KERNING, TextAttribute.KERNING_ON);
        if (trackingPx != 0) {
            attrs.put(TextAttribute.TRACKING, trackingPx / size);
        }
        return base.deriveFont(attrs);
    }

    /** 폭 maxWidth 에 들어갈 때까지 글꼴을 2px씩 줄인다(min 까지). 자간은 em 비율(trackingEm)로 유지한다. */
    private static Font fit(Graphics2D g, Font base, float size, float min, float trackingEm, String text,
                            float maxWidth) {
        Font f = font(base, size, size * trackingEm);
        while (size > min && CardFonts.width(g.getFontMetrics(f), text) > maxWidth) {
            size -= 2;
            f = font(base, size, size * trackingEm);
        }
        return f;
    }

    /** CSS 줄 상자(top, lineHeight) 안의 기준선. */
    private static float baseline(Graphics2D g, Font f, float top, float lineHeight) {
        LineMetrics m = f.getLineMetrics("가", g.getFontRenderContext());
        return top + (lineHeight - m.getAscent() - m.getDescent()) / 2 + m.getAscent();
    }

    /** 한 줄(넘치면 말줄임). x 는 align 에 따라 왼쪽·가운데·오른쪽 끝, top 은 줄 상자 위. */
    private static void line(Graphics2D g, Font f, Paint paint, String text, float x, float top, float lineHeight,
                             float maxWidth, Align align) {
        String s = text(f, text, "");
        if (s.isEmpty()) {
            return;
        }
        FontMetrics fm = g.getFontMetrics(f);
        draw(g, fm, f, paint, ellipsize(fm, s, (int) maxWidth), x, baseline(g, f, top, lineHeight), align);
    }

    /** 나눠 둔 여러 줄을 그리고 마지막 줄 상자 아래 y 를 돌려준다. */
    private static float lines(Graphics2D g, Font f, Paint paint, List<String> lines, float x, float top,
                               float lineHeight, Align align) {
        FontMetrics fm = g.getFontMetrics(f);
        float y = top;
        for (String s : lines) {
            draw(g, fm, f, paint, s, x, baseline(g, f, y, lineHeight), align);
            y += lineHeight;
        }
        return y;
    }

    private static void draw(Graphics2D g, FontMetrics fm, Font f, Paint paint, String s, double x, double base,
                             Align align) {
        double w = CardFonts.width(fm, s);
        double left = align == Align.LEFT ? x : align == Align.CENTER ? x - w / 2 : x - w;
        g.setPaint(paint);
        CardFonts.draw(g, f, s, (float) left, (float) base);
    }

    /** "musicletter.kr/b/…" 꼴 주소: 이름은 굵게, 첫 점은 민트, 나머지는 tail 글꼴·색. 그린 폭을 돌려준다. */
    private static float wordmark(Graphics2D g, String text, Font name, Font tail, Color tailColor, float x,
                                  float base, Align align) {
        int dot = text.indexOf('.');
        int cut = dot > 0 ? dot : text.indexOf('/');
        String head = cut > 0 ? text.substring(0, cut) : text;
        String mid = dot > 0 ? "." : "";
        String rest = cut > 0 ? text.substring(dot > 0 ? cut + 1 : cut) : "";
        FontMetrics nm = g.getFontMetrics(name);
        FontMetrics tm = g.getFontMetrics(tail);
        float headW = CardFonts.width(nm, head);
        float midW = CardFonts.width(nm, mid);
        float w = headW + midW + CardFonts.width(tm, rest);
        float left = align == Align.LEFT ? x : align == Align.CENTER ? x - w / 2 : x - w;
        draw(g, nm, name, TEXT, head, left, base, Align.LEFT);
        draw(g, nm, name, MINT, mid, left + headW, base, Align.LEFT);
        draw(g, tm, tail, tailColor, rest, left + headW + midW, base, Align.LEFT);
        return w;
    }

    private static String host(String siteHost) {
        if (siteHost == null || siteHost.isBlank()) {
            return "Music Letter";
        }
        return siteHost.startsWith("www.") ? siteHost.substring(4) : siteHost;
    }

    /** 박스 이름 크기: sizes 를 차례로 재어 maxLines 줄 안에 다 들어가는 첫 크기(없으면 가장 작은 크기). 자간 -0.03em. */
    private float titleSize(Graphics2D g, String text, int maxWidth, float[] sizes, int[] maxLines) {
        for (int i = 0; i < sizes.length; i++) {
            if (lineCount(g, font(bold, sizes[i], -sizes[i] * 0.03f), text, maxWidth) <= maxLines[i]) {
                return sizes[i];
            }
        }
        return sizes[sizes.length - 1];
    }

    /** 자르지 않으면 몇 줄인지(자리 재기용). text-wrap: balance 로 나눠도 줄 수는 같다. */
    private static int lineCount(Graphics2D g, Font f, String text, int maxWidth) {
        String s = text(f, text, "");
        return s.isEmpty() ? 0 : wrap(g.getFontMetrics(f), s, maxWidth, Integer.MAX_VALUE).size();
    }

    /** 글꼴에 맞춰 정리(이모지 빼기)하고 줄을 나눈다. balance 면 줄 수는 그대로 두고 길이를 고르게(CSS text-wrap: balance). */
    private static List<String> split(Graphics2D g, Font f, String text, int maxWidth, int maxLines, boolean balance) {
        String s = text(f, text, "");
        if (s.isEmpty()) {
            return List.of();
        }
        FontMetrics fm = g.getFontMetrics(f);
        List<String> lines = wrap(fm, s, maxWidth, Integer.MAX_VALUE);
        if (lines.size() > maxLines) {
            return wrap(fm, s, maxWidth, maxLines);
        }
        if (!balance || lines.size() < 2) {
            return lines;
        }
        int lo = maxWidth / lines.size();
        int hi = maxWidth;
        while (lo < hi) {
            int mid = (lo + hi) / 2;
            if (wrap(fm, s, mid, Integer.MAX_VALUE).size() <= lines.size()) {
                hi = mid;
            } else {
                lo = mid + 1;
            }
        }
        return wrap(fm, s, hi, Integer.MAX_VALUE);
    }

    /** 기본·대체 글꼴 어디에도 없는 문자(이모지 등)는 빼서 네모(□)가 찍히지 않게 한다. */
    static String clean(Font font, String text) {
        StringBuilder sb = new StringBuilder(text.length());
        text.codePoints().forEach(cp -> {
            if (cp == '\n' || CardFonts.canDisplay(font, cp)) {
                sb.appendCodePoint(cp);
            }
        });
        return sb.toString();
    }

    /**
     * 줄 나누기. 한글·라틴은 띄어쓰기 단위로(CSS word-break: keep-all), 한자·가나는 글자 사이에서도 나눈다
     * (닫는 괄호·문장부호 앞, 여는 괄호 뒤는 빼고). 그래도 넘치는 덩어리는 글자 단위로 자른다.
     */
    static List<String> wrap(FontMetrics fm, String text, int maxWidth, int maxLines) {
        List<String> lines = new ArrayList<>();
        for (String paragraph : text.split("\n")) {
            StringBuilder line = new StringBuilder();
            for (String word : paragraph.split(" ")) {
                List<String> pieces = cjkPieces(word);
                for (int k = 0; k < pieces.size(); k++) {
                    String piece = pieces.get(k);
                    String candidate = line.isEmpty() ? piece : line + (k == 0 ? " " : "") + piece;
                    if (CardFonts.width(fm, candidate) <= maxWidth) {
                        line.setLength(0);
                        line.append(candidate);
                        continue;
                    }
                    if (!line.isEmpty()) {
                        lines.add(line.toString());
                        line.setLength(0);
                    }
                    // 한 덩어리가 너무 길면 글자 단위로 자른다.
                    StringBuilder part = new StringBuilder();
                    for (int i = 0; i < piece.length(); ) {
                        int cp = piece.codePointAt(i);
                        i += Character.charCount(cp);
                        String next = part.toString() + new String(Character.toChars(cp));
                        if (CardFonts.width(fm, next) > maxWidth && !part.isEmpty()) {
                            lines.add(part.toString());
                            part.setLength(0);
                        }
                        part.appendCodePoint(cp);
                    }
                    line.append(part);
                }
            }
            lines.add(line.toString());
        }
        if (lines.size() > maxLines) {
            List<String> cut = new ArrayList<>(lines.subList(0, maxLines));
            String last = cut.get(maxLines - 1);
            cut.set(maxLines - 1, ellipsize(fm, last + "…", maxWidth));
            return cut;
        }
        return lines;
    }

    /** 한자·가나·전각 문장부호(한글은 빼고). */
    private static boolean cjk(int cp) {
        return (cp >= 0x3000 && cp <= 0x30FF) || (cp >= 0x31F0 && cp <= 0x31FF) || (cp >= 0x3400 && cp <= 0x4DBF)
                || (cp >= 0x4E00 && cp <= 0x9FFF) || (cp >= 0xF900 && cp <= 0xFAFF) || (cp >= 0xFF00 && cp <= 0xFFEF);
    }

    /** 이 글자 앞에서는 줄을 바꾸지 않는다(닫는 괄호, 문장부호, 작은 가나, 장음). */
    private static final String NO_BREAK_BEFORE = "、。，．・：；？！ー～」』）】〉》〕］｝ぁぃぅぇぉっゃゅょゎァィゥェォッャュョヮヵヶ)]}.,!?:;";
    /** 이 글자 뒤에서는 줄을 바꾸지 않는다(여는 괄호). */
    private static final String NO_BREAK_AFTER = "「『（【〈《〔［｛([{";

    /** 띄어쓰기 없는 한 단어를 한자·가나 경계에서 나눌 수 있는 덩어리로 쪼갠다. 한자·가나가 없으면 그대로. */
    static List<String> cjkPieces(String word) {
        if (word.codePoints().noneMatch(CardRenderer::cjk)) {
            return List.of(word);
        }
        List<String> pieces = new ArrayList<>();
        StringBuilder part = new StringBuilder();
        int prev = -1;
        for (int i = 0; i < word.length(); ) {
            int cp = word.codePointAt(i);
            i += Character.charCount(cp);
            boolean breakable = prev >= 0 && (cjk(prev) || cjk(cp)) && NO_BREAK_BEFORE.indexOf(cp) < 0
                    && NO_BREAK_AFTER.indexOf(prev) < 0;
            if (breakable && !part.isEmpty()) {
                pieces.add(part.toString());
                part.setLength(0);
            }
            part.appendCodePoint(cp);
            prev = cp;
        }
        pieces.add(part.toString());
        return pieces;
    }

    static String ellipsize(FontMetrics fm, String s, int maxWidth) {
        if (CardFonts.width(fm, s) <= maxWidth) {
            return s;
        }
        String base = s.endsWith("…") ? s.substring(0, s.length() - 1) : s;
        while (!base.isEmpty() && CardFonts.width(fm, base + "…") > maxWidth) {
            base = base.substring(0, base.offsetByCodePoints(base.length(), -1));
        }
        return base.stripTrailing() + "…";
    }

    /** 그릴 글자: 글꼴에 없는 문자를 빼고(clean) 빈 줄과 앞뒤 공백을 지운다. 남는 게 없으면 fallback. */
    private static String text(Font f, String s, String fallback) {
        String t = s == null ? "" : BLANK_LINES.matcher(clean(f, s)).replaceAll("\n").strip();
        return t.isEmpty() ? fallback : t;
    }

    /**
     * 곡 제목·가수(대개 유튜브 API 데이터). 기본·대체 글꼴 어디에도 없는 글자·숫자가 하나라도 있으면 null: 빼고 그리면
     * 다른 제목이 되기 때문이다(API 데이터를 바꿔 보이지 않는다). 이모지·기호만 빼고 그린다.
     */
    private static String songText(Font f, String s) {
        if (s == null || s.codePoints().anyMatch(cp -> Character.isLetterOrDigit(cp) && !CardFonts.canDisplay(f, cp))) {
            return null;
        }
        return text(f, s, null);
    }
}
