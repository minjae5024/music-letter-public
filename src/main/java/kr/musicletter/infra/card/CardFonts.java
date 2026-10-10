package kr.musicletter.infra.card;

import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.font.TextAttribute;
import java.awt.geom.AffineTransform;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 카드 글자의 대체 글꼴. 기본은 Pretendard 이고, Pretendard 에 없는 한자는 대체 글꼴로 이어 그린다.
 * 가나가 섞인 글(일본어)은 Pretendard JP 를, 그 밖의 한자(중국어·한자어)는 Noto Sans SC 를 먼저 쓴다.
 * 이모지처럼 어느 글꼴에도 없는 글자는 그리지 않는다(CardRenderer.clean 에서 빠진다).
 * 대체할 글자가 없는 글은 예전과 같이 Pretendard 하나로 재고 그려서, 한글·라틴 카드의 배치는 바뀌지 않는다.
 */
final class CardFonts {

    private static final Logger log = LoggerFactory.getLogger(CardFonts.class);

    private static final Font JP_REGULAR = load("fonts/PretendardJP-Regular.otf");
    private static final Font JP_SEMIBOLD = load("fonts/PretendardJP-SemiBold.otf");
    private static final Font JP_BOLD = load("fonts/PretendardJP-Bold.otf");
    private static final Font SC_REGULAR = load("fonts/NotoSansSC-Regular.otf");
    /** Noto Sans SC 는 굵게 하나만 둔다(SemiBold 자리도 굵게). */
    private static final Font SC_BOLD = load("fonts/NotoSansSC-Bold.otf");

    /** 대체 글꼴을 기본 글꼴의 크기·자간으로 맞춘 것. 같은 크기를 자주 쓰므로 모아 둔다. */
    private static final Map<Key, Font> DERIVED = new ConcurrentHashMap<>();

    private record Key(Font family, float size, Object tracking, AffineTransform transform) {
    }

    /** 이어 그릴 한 토막: 글꼴과 글자. */
    record Run(Font font, String text) {
    }

    private CardFonts() {
    }

    private static Font load(String resource) {
        try (InputStream in = CardFonts.class.getClassLoader().getResourceAsStream(resource)) {
            if (in != null) {
                return Font.createFont(Font.TRUETYPE_FONT, in);
            }
            log.warn("font {} not found", resource);
        } catch (IOException | FontFormatException e) {
            log.warn("font {} load failed: {}", resource, e.getMessage());
        }
        return null;
    }

    /** 기본 글꼴이나 대체 글꼴 중 하나로 그릴 수 있는가. */
    static boolean canDisplay(Font base, int cp) {
        return base.canDisplay(cp) || family(base, cp, true) != null;
    }

    /** 가나가 하나라도 있으면 일본어 글로 본다(한자를 Pretendard JP 로 그린다). */
    static boolean japanese(String s) {
        return s.codePoints().anyMatch(cp -> (cp >= 0x3040 && cp <= 0x30FF) || (cp >= 0x31F0 && cp <= 0x31FF)
                || (cp >= 0xFF66 && cp <= 0xFF9F));
    }

    /** 대체 글꼴이 필요한 글자가 있는가(없으면 Pretendard 하나로 그린다). */
    static boolean needsFallback(Font base, String s) {
        return s.codePoints().anyMatch(cp -> !base.canDisplay(cp));
    }

    /** 글자를 글꼴별 토막으로 나눈다. 어느 글꼴에도 없는 글자는 뺀다. */
    static List<Run> runs(Font base, String s) {
        boolean jp = japanese(s);
        List<Run> runs = new ArrayList<>();
        Font current = null;
        StringBuilder part = new StringBuilder();
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            Font f = base.canDisplay(cp) ? base : derived(family(base, cp, jp), base);
            if (f == null) {
                continue;
            }
            if (f != current && !part.isEmpty()) {
                runs.add(new Run(current, part.toString()));
                part.setLength(0);
            }
            current = f;
            part.appendCodePoint(cp);
        }
        if (!part.isEmpty()) {
            runs.add(new Run(current, part.toString()));
        }
        return runs;
    }

    /** fm 의 글꼴로 그렸을 때의 폭. 대체할 글자가 없으면 FontMetrics.stringWidth 와 같다. */
    static float width(FontMetrics fm, String s) {
        Font base = fm.getFont();
        if (!needsFallback(base, s)) {
            return fm.stringWidth(s);
        }
        float w = 0;
        for (Run r : runs(base, s)) {
            w += r.font() == base ? fm.stringWidth(r.text())
                    : (float) r.font().getStringBounds(r.text(), fm.getFontRenderContext()).getWidth();
        }
        return w;
    }

    /** 현재 칠(paint)로 base 기준선에 그린다. 토막마다 글꼴을 바꿔 이어 그린다. */
    static void draw(Graphics2D g, Font base, String s, float x, float y) {
        if (!needsFallback(base, s)) {
            g.setFont(base);
            g.drawString(s, x, y);
            return;
        }
        FontMetrics fm = g.getFontMetrics(base);
        float cx = x;
        for (Run r : runs(base, s)) {
            g.setFont(r.font());
            g.drawString(r.text(), cx, y);
            cx += r.font() == base ? fm.stringWidth(r.text())
                    : (float) r.font().getStringBounds(r.text(), g.getFontRenderContext()).getWidth();
        }
        g.setFont(base);
    }

    /** cp 를 그릴 대체 글꼴(크기 없음). 굵기는 기본 글꼴의 이름(Pretendard-Bold 등)으로 고른다. */
    private static Font family(Font base, int cp, boolean japanese) {
        String name = base.getPSName();
        boolean semibold = name.contains("SemiBold");
        boolean bold = !semibold && name.contains("Bold");
        Font jp = semibold ? JP_SEMIBOLD : bold ? JP_BOLD : JP_REGULAR;
        Font sc = semibold || bold ? SC_BOLD : SC_REGULAR;
        Font first = japanese ? jp : sc;
        Font second = japanese ? sc : jp;
        if (first != null && first.canDisplay(cp)) {
            return first;
        }
        return second != null && second.canDisplay(cp) ? second : null;
    }

    private static Font derived(Font family, Font base) {
        if (family == null) {
            return null;
        }
        Object tracking = base.getAttributes().get(TextAttribute.TRACKING);
        AffineTransform transform = base.isTransformed() ? base.getTransform() : null;
        return DERIVED.computeIfAbsent(new Key(family, base.getSize2D(), tracking, transform), k -> {
            Map<TextAttribute, Object> attrs = new HashMap<>();
            attrs.put(TextAttribute.SIZE, k.size());
            attrs.put(TextAttribute.KERNING, TextAttribute.KERNING_ON);
            if (k.tracking() != null) {
                attrs.put(TextAttribute.TRACKING, k.tracking());
            }
            if (k.transform() != null) {
                attrs.put(TextAttribute.TRANSFORM, k.transform());
            }
            return k.family().deriveFont(attrs);
        });
    }
}
