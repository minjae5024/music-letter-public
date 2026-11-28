package kr.musicletter.infra.card;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Graphics2D;
import java.awt.LinearGradientPaint;
import java.awt.MultipleGradientPaint;
import java.awt.RadialGradientPaint;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;

/**
 * 카드 그림 도구(Java2D): 팔레트, 바탕 그러데이션, 별, 잔무늬, 흐린 그림자, 유리판, 썸네일 칸, 엠블럼, 우표,
 * 크리스마스 판의 별·눈·리본.
 * 썸네일은 picture() 로만 그린다: 통째로(contain) 넣고 모서리만 AA 가림으로 둥글게 하며, 그 위에는 아무것도 그리지 않는다.
 */
final class CardArt {

    static final Color NIGHT_DEEP = rgb(0x1b2026);
    static final Color TEXT = rgb(0xEEEEEE);
    static final Color MUTED = rgb(0xa6afb9);
    static final Color MINT = rgb(0x4ECCA3);
    static final Color MINT_LIGHT = rgb(0x7adbbb);
    static final Color INK = rgb(0x14322a);
    static final Color WHITE = Color.WHITE;
    /** 그림이 없는 자리의 타일 색. */
    static final Color[] TILES = {rgb(0x355f58), rgb(0x3e5468), rgb(0x4f4a66), rgb(0x5c4f45)};
    /** 크리스마스 판의 리본(우표에만 쓰는 붉은색)과 그 테·매듭. */
    static final Color RIBBON = rgb(0xc4444f);
    static final Color RIBBON_DEEP = rgb(0x8c2a35);
    /** 크리스마스 판의 금색 리본, 호랑가시나무 잎·열매, 전구, 전나무, 밤의 눈 언덕. */
    static final Color GOLD = rgb(0xe2b44e);
    static final Color GOLD_DEEP = rgb(0x9a7224);
    static final Color HOLLY = rgb(0x1d5c3e);
    static final Color HOLLY_LIGHT = rgb(0x2f7a53);
    static final Color BERRY = rgb(0xd8333f);
    static final Color[] BULBS = {rgb(0xee5a5f), rgb(0xf4c95e), rgb(0x5fd08f), rgb(0xf7f1df)};
    static final Color FIR = rgb(0x1f4a3b);
    static final Color FIR_DEEP = rgb(0x14342a);

    private static final double[] STAR_RADII = {1.1, 1.3, 1.5, 1.8, 2.1, 2.5};
    private static final double[] STAR_ALPHA = {0.3, 0.4, 0.5, 0.6, 0.75, 0.9};
    private static final int GRAIN_SIZE = 128;
    private static final int[] GRAIN = grainTile();

    private CardArt() {
    }

    static Color rgb(int rgb) {
        return new Color(rgb);
    }

    static Color alpha(Color c, double a) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), (int) Math.round(Math.max(0, Math.min(1, a)) * 255));
    }

    /** 제목으로 고르는 타일 색(같은 제목이면 늘 같은 색). */
    static Color tile(String title) {
        return TILES[Math.floorMod(title.hashCode(), TILES.length)];
    }

    // ───────────────────────── 바탕 ─────────────────────────

    /**
     * 바탕: 흐린 그러데이션을 4분의 1 크기로 그린 뒤 카드 전체(img, TYPE_INT_RGB)에 늘려 깔고, 같은 걸음에 필름 잔무늬를 더한다.
     * 부드러운 면이라 차이가 없고 훨씬 빠르다. paint 는 원래 크기 좌표로 그린다. 판·글자·썸네일은 이 뒤에 그린다.
     */
    static void field(BufferedImage img, Consumer<Graphics2D> paint) {
        int sw = img.getWidth() / 4;
        int sh = img.getHeight() / 4;
        BufferedImage small = new BufferedImage(sw, sh, BufferedImage.TYPE_INT_RGB);
        Graphics2D sg = small.createGraphics();
        sg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        sg.scale(0.25, 0.25);
        paint.accept(sg);
        sg.dispose();
        // 잔무늬(±3)를 더해도 넘치지 않게 채널을 3~252로 묶어 둔다(눈에 보이지 않는 차이).
        int[] px = pixels(small);
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            px[i] = Math.max(3, Math.min(252, p >> 16 & 0xff)) << 16 | Math.max(3, Math.min(252, p >> 8 & 0xff)) << 8
                    | Math.max(3, Math.min(252, p & 0xff));
        }
        bilinear(px, sw, sh, pixels(img), img.getWidth(), img.getHeight(), null, true);
    }

    private static int[] pixels(BufferedImage img) {
        return ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
    }

    /**
     * 쌍선형 크기 바꾸기(src sw×sh → dst w×h, 픽셀 가운데 기준, 가장자리는 늘려 쓴다). 줄마다 위아래 두 줄을 먼저 섞어
     * Java2D 보간 그리기보다 몇 배 빠르다. hole 안은 건너뛰고(0으로 둔다), grain 이면 잔무늬 타일을 2px 단위로 더한다.
     */
    private static void bilinear(int[] src, int sw, int sh, int[] dst, int w, int h, Rectangle hole, boolean grain) {
        int[] x0 = new int[w];
        int[] x1 = new int[w];
        int[] wx = new int[w];
        for (int x = 0; x < w; x++) {
            double sx = (x + 0.5) * sw / w - 0.5;
            int i = (int) Math.floor(sx);
            wx[x] = (int) Math.round((sx - i) * 256);
            x0[x] = Math.max(0, Math.min(sw - 1, i));
            x1[x] = Math.max(0, Math.min(sw - 1, i + 1));
        }
        int[] row = new int[sw];
        for (int y = 0; y < h; y++) {
            double sy = (y + 0.5) * sh / h - 0.5;
            int j = (int) Math.floor(sy);
            int wy = (int) Math.round((sy - j) * 256);
            int r0 = Math.max(0, Math.min(sh - 1, j)) * sw;
            int r1 = Math.max(0, Math.min(sh - 1, j + 1)) * sw;
            for (int i = 0; i < sw; i++) {
                row[i] = lerp(src[r0 + i], src[r1 + i], wy);
            }
            boolean skipRow = hole != null && y >= hole.y && y < hole.y + hole.height;
            int noise = ((y >> 1) & (GRAIN_SIZE - 1)) * GRAIN_SIZE;
            int o = y * w;
            for (int x = 0; x < w; x++) {
                if (skipRow && x == hole.x) {
                    x += hole.width - 1;
                    continue;
                }
                int p = lerp(row[x0[x]], row[x1[x]], wx[x]);
                dst[o + x] = grain ? p + GRAIN[noise + ((x >> 1) & (GRAIN_SIZE - 1))] : p;
            }
        }
    }

    /** ARGB 네 채널을 둘씩 묶어 한 번에 섞는다(w: 0~256). */
    private static int lerp(int a, int b, int w) {
        int v = 256 - w;
        int rb = (((a & 0xff00ff) * v + (b & 0xff00ff) * w) >>> 8) & 0xff00ff;
        int ag = (((a >>> 8) & 0xff00ff) * v + ((b >>> 8) & 0xff00ff) * w) & 0xff00ff00;
        return ag | rb;
    }

    /** CSS linear-gradient(deg, ...) 을 상자에 맞춘 칠. 180deg = 위에서 아래. */
    static LinearGradientPaint linear(double x, double y, double w, double h, double deg, float[] stops, Color... colors) {
        double a = Math.toRadians(deg);
        double dx = Math.sin(a);
        double dy = -Math.cos(a);
        double half = (Math.abs(w * dx) + Math.abs(h * dy)) / 2;
        double cx = x + w / 2;
        double cy = y + h / 2;
        return new LinearGradientPaint(new Point2D.Double(cx - dx * half, cy - dy * half),
                new Point2D.Double(cx + dx * half, cy + dy * half), stops, colors);
    }

    /** CSS radial-gradient(rx ry at cx cy, ...): 가운데 색이 stops 끝에서 투명해지는 타원 빛. 끝 안쪽만 칠한다. */
    static void radial(Graphics2D g, double cx, double cy, double rx, double ry, float[] stops, Color... colors) {
        AffineTransform squash = new AffineTransform();
        squash.translate(cx, cy);
        squash.scale(1, ry / rx);
        squash.translate(-cx, -cy);
        g.setPaint(new RadialGradientPaint(new Point2D.Double(cx, cy), (float) rx, new Point2D.Double(cx, cy), stops,
                colors, MultipleGradientPaint.CycleMethod.NO_CYCLE, MultipleGradientPaint.ColorSpaceType.SRGB, squash));
        double reach = stops[stops.length - 1];
        g.fill(new Rectangle2D.Double(cx - rx * reach, cy - ry * reach, rx * reach * 2, ry * reach * 2));
    }

    /** 빛 한 점: 가운데 color(a) → reach 에서 투명. */
    static void glow(Graphics2D g, double cx, double cy, double rx, double ry, Color color, double a, float reach) {
        radial(g, cx, cy, rx, ry, new float[] {0f, reach}, alpha(color, a), alpha(color, 0));
    }

    /** CSS radial-gradient(closest-side, ...) 를 상자(x, y, w, h)에 그린다. */
    static void box(Graphics2D g, double x, double y, double w, double h, float[] stops, Color... colors) {
        radial(g, x + w / 2, y + h / 2, w / 2, h / 2, stops, colors);
    }

    /** 별(작은 점) n개. 같은 seed 면 늘 같은 자리. avoid 안과 다른 별 30px 안에는 두지 않고, topBias 만큼은 위쪽 22%에 모은다. */
    static void stars(Graphics2D g, long seed, int n, int w, int h, Shape avoid, double topBias, Color color) {
        Random r = new Random(seed);
        List<Point2D> placed = new ArrayList<>();
        for (int tries = 0; placed.size() < n && tries < n * 300; tries++) {
            double x = 8 + r.nextDouble() * (w - 16);
            double y = r.nextDouble() < topBias ? 8 + r.nextDouble() * (h * 0.22 - 8) : 8 + r.nextDouble() * (h - 16);
            double rad = STAR_RADII[r.nextInt(STAR_RADII.length)];
            double a = STAR_ALPHA[r.nextInt(STAR_ALPHA.length)];
            if ((avoid != null && avoid.contains(x, y)) || placed.stream().anyMatch(p -> p.distanceSq(x, y) < 900)) {
                continue;
            }
            placed.add(new Point2D.Double(x, y));
            g.setColor(alpha(color, a));
            g.fill(new Ellipse2D.Double(x - rad, y - rad, rad * 2, rad * 2));
        }
    }

    /** 네 갈래 반짝임(D): 끝이 둥근 곡선. */
    static void sparkle(Graphics2D g, double cx, double cy, double r, Color color, double a) {
        double k = r * 0.113;
        Path2D p = new Path2D.Double();
        p.moveTo(cx, cy - r);
        p.curveTo(cx + k, cy - k, cx + k, cy - k, cx + r, cy);
        p.curveTo(cx + k, cy + k, cx + k, cy + k, cx, cy + r);
        p.curveTo(cx - k, cy + k, cx - k, cy + k, cx - r, cy);
        p.curveTo(cx - k, cy - k, cx - k, cy - k, cx, cy - r);
        p.closePath();
        g.setColor(alpha(color, a));
        g.fill(p);
    }

    /** 네 갈래 반짝임(E): 가운데로 모이는 2차 곡선. */
    static void twinkle(Graphics2D g, double cx, double cy, double r, Color color, double a) {
        Path2D p = new Path2D.Double();
        p.moveTo(cx, cy - r);
        p.quadTo(cx, cy, cx + r, cy);
        p.quadTo(cx, cy, cx, cy + r);
        p.quadTo(cx, cy, cx - r, cy);
        p.quadTo(cx, cy, cx, cy - r);
        p.closePath();
        g.setColor(alpha(color, a));
        g.fill(p);
    }

    /** 초승달: 큰 원에서 오른쪽 위로 비킨 원을 뺀다. */
    static void moon(Graphics2D g, double cx, double cy, double r, Color color, double a) {
        Area moon = new Area(circle(cx, cy, r));
        moon.subtract(new Area(circle(cx + r * 0.426, cy - r * 0.283, r * 0.905)));
        g.setColor(alpha(color, a));
        g.fill(moon);
    }

    // ───────────────────────── 크리스마스 판 ─────────────────────────

    /** 크리스마스 별(달 자리): 아래 갈래가 긴 네 갈래 반짝임에 짧은 대각선 네 갈래를 겹쳐 한 번에 칠한다. */
    static void christmasStar(Graphics2D g, double cx, double cy, double r, Color color, double a) {
        Area star = new Area(rays(cx, cy, r, r * 0.64, r * 1.36, 0.12));
        Area diagonal = new Area(rays(cx, cy, r * 0.4, r * 0.4, r * 0.4, 0.2));
        diagonal.transform(AffineTransform.getRotateInstance(Math.toRadians(45), cx, cy));
        star.add(diagonal);
        g.setColor(alpha(color, a));
        g.fill(star);
    }

    /** 네 갈래 반짝임(위 up, 양옆 side, 아래 down). k 는 가운데 쪽 곡선의 두께(갈래 길이 비율). */
    private static Path2D rays(double cx, double cy, double up, double side, double down, double k) {
        double ku = up * k;
        double ks = side * k;
        double kd = down * k;
        Path2D p = new Path2D.Double();
        p.moveTo(cx, cy - up);
        p.curveTo(cx + ks, cy - ku, cx + ks, cy - ku, cx + side, cy);
        p.curveTo(cx + ks, cy + kd, cx + ks, cy + kd, cx, cy + down);
        p.curveTo(cx - ks, cy + kd, cx - ks, cy + kd, cx - side, cy);
        p.curveTo(cx - ks, cy - ku, cx - ks, cy - ku, cx, cy - up);
        p.closePath();
        return p;
    }

    /** 눈송이: 여섯 갈래, 갈래마다 바깥으로 벌어진 잔가지 둘. 끝이 둥근 선 하나로 그려 겹친 곳이 진해지지 않는다. */
    static void snowflake(Graphics2D g0, double cx, double cy, double r, Color color, double a) {
        Path2D p = new Path2D.Double();
        for (int i = 0; i < 6; i++) {
            double t = Math.toRadians(90 + i * 60);
            p.moveTo(cx, cy);
            p.lineTo(cx + Math.cos(t) * r, cy - Math.sin(t) * r);
            double bx = cx + Math.cos(t) * r * 0.56;
            double by = cy - Math.sin(t) * r * 0.56;
            for (int side = -1; side <= 1; side += 2) {
                double u = t + side * Math.toRadians(42);
                p.moveTo(bx, by);
                p.lineTo(bx + Math.cos(u) * r * 0.34, by - Math.sin(u) * r * 0.34);
            }
        }
        Graphics2D g = (Graphics2D) g0.create();
        g.setColor(alpha(color, a));
        g.setStroke(new BasicStroke((float) Math.max(1.6, r * 0.13), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(p);
        g.dispose();
    }

    /**
     * 내리는 눈: 별보다 크고 가장자리가 부드러운 둥근 점 n개. 같은 seed 면 늘 같은 자리. avoid 와 겹치거나 다른 눈 gap
     * 안에는 두지 않고, topBias 만큼은 위쪽 22%에 모은다. 큰 눈일수록 옅게(가까이 지나가는 눈처럼) 그린다.
     */
    static void snow(Graphics2D g, long seed, int n, int w, int h, Shape avoid, double gap, double topBias,
                     Color color) {
        Random r = new Random(seed);
        List<Point2D> placed = new ArrayList<>();
        for (int tries = 0; placed.size() < n && tries < n * 300; tries++) {
            double x = 10 + r.nextDouble() * (w - 20);
            double y = r.nextDouble() < topBias ? 10 + r.nextDouble() * (h * 0.22 - 10)
                    : 10 + r.nextDouble() * (h - 20);
            double rad = 2.6 + r.nextDouble() * r.nextDouble() * 5;
            if (avoid.intersects(x - rad - 4, y - rad - 4, rad * 2 + 8, rad * 2 + 8)
                    || placed.stream().anyMatch(p -> p.distanceSq(x, y) < gap * gap)) {
                continue;
            }
            placed.add(new Point2D.Double(x, y));
            double a = 0.85 - (rad - 2.6) / 5 * 0.4;
            double reach = rad * 1.5;
            g.setPaint(new RadialGradientPaint(new Point2D.Double(x, y), (float) reach, new float[] {0f, 0.55f, 1f},
                    new Color[] {alpha(color, a), alpha(color, a * 0.85), alpha(color, 0)}));
            g.fill(circle(x, y, reach));
        }
    }

    /**
     * 전구 줄: 고리(anchors 의 x, y) 사이를 sag 만큼 처진 전선으로 잇고, 구간마다 perSpan 개의 전구를 전선에 수직으로
     * 매단다. 색은 BULBS 차례(빨강·금색·초록·흰색)이고 구간마다 한 칸씩 밀어 같은 무늬가 되풀이되지 않게 한다.
     * 빛 번짐 → 전선 → 전구 순으로 그려 번짐이 전선을 덮지 않는다.
     */
    static void garland(Graphics2D g0, double[][] anchors, double sag, int perSpan) {
        List<double[]> bulbs = new ArrayList<>();
        Path2D wire = new Path2D.Double();
        wire.moveTo(anchors[0][0], anchors[0][1]);
        for (int i = 0; i + 1 < anchors.length; i++) {
            double x0 = anchors[i][0];
            double y0 = anchors[i][1];
            double x1 = anchors[i + 1][0];
            double y1 = anchors[i + 1][1];
            double cx = (x0 + x1) / 2;
            double cy = (y0 + y1) / 2 + sag * 2;
            wire.quadTo(cx, cy, x1, y1);
            for (int k = 0; k < perSpan; k++) {
                double t = (k + 0.5) / perSpan;
                double u = 1 - t;
                double px = u * u * x0 + 2 * u * t * cx + t * t * x1;
                double py = u * u * y0 + 2 * u * t * cy + t * t * y1;
                // 전선의 기울기(2차 곡선의 접선)만큼 돌려 전구가 전선에 수직으로 매달리게 한다.
                double angle = Math.atan2(2 * u * (cy - y0) + 2 * t * (y1 - cy),
                        2 * u * (cx - x0) + 2 * t * (x1 - cx));
                bulbs.add(new double[] {px, py, angle, (bulbs.size() + i) % BULBS.length});
            }
        }
        Graphics2D g = (Graphics2D) g0.create();
        for (double[] b : bulbs) {
            Color c = BULBS[(int) b[3]];
            glow(g, b[0] - Math.sin(b[2]) * 26, b[1] + Math.cos(b[2]) * 26, 56, 56, c, 0.32, 1f);
        }
        g.setColor(alpha(rgb(0x0b0f13), 0.9));
        g.setStroke(new BasicStroke(3.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(wire);
        for (double[] b : bulbs) {
            Color c = BULBS[(int) b[3]];
            Graphics2D bg = (Graphics2D) g.create();
            bg.translate(b[0], b[1]);
            bg.rotate(b[2]);
            // 전구 모양은 높이 36 기준으로 그리고 1.3배로 키운다.
            bg.scale(1.3, 1.3);
            bg.setColor(rgb(0x3a424b));
            bg.fill(round(-5.5, -1, 11, 10, 2));
            Path2D bulb = new Path2D.Double();
            bulb.moveTo(-6.5, 8);
            bulb.curveTo(-11, 16, -9, 33, 0, 36);
            bulb.curveTo(9, 33, 11, 16, 6.5, 8);
            bulb.closePath();
            bg.setColor(c);
            bg.fill(bulb);
            bg.setColor(alpha(WHITE, 0.6));
            bg.fill(new Ellipse2D.Double(-5, 13, 3.6, 9));
            bg.dispose();
        }
        g.dispose();
    }

    /**
     * 선물 상자(빈 타일 자리, x, y, w, h): 타일 색 상자에 살짝 넓은 뚜껑, 가운데 세로띠와 몸통 가로띠, 뚜껑 위 나비 매듭.
     */
    static void gift(Graphics2D g0, double x, double y, double w, double h, double radius, Color box, Color ribbon,
                     Color ribbonDeep) {
        Graphics2D g = (Graphics2D) g0.create();
        double lidH = Math.round(h * 0.28);
        double lip = Math.round(w * 0.03);
        float[] hsb = Color.RGBtoHSB(box.getRed(), box.getGreen(), box.getBlue(), null);
        Color light = Color.getHSBColor(hsb[0], Math.min(1, hsb[1] * 1.15f), Math.min(1, hsb[2] * 1.3f));
        Color dark = Color.getHSBColor(hsb[0], hsb[1], hsb[2] * 0.72f);
        RoundRectangle2D body = round(x, y + lidH - 2, w, h - lidH + 2, radius);
        g.setPaint(new LinearGradientPaint((float) x, (float) (y + lidH), (float) x, (float) (y + h),
                new float[] {0f, 1f}, new Color[] {box, dark}));
        g.fill(body);
        RoundRectangle2D lid = round(x - lip, y, w + lip * 2, lidH, Math.min(radius, 8));
        g.setPaint(new LinearGradientPaint((float) x, (float) y, (float) x, (float) (y + lidH), new float[] {0f, 1f},
                new Color[] {light, box}));
        g.fill(lid);
        g.setColor(alpha(Color.BLACK, 0.22));
        g.fill(new Rectangle2D.Double(x, y + lidH, w, 3));
        double band = Math.round(w * 0.11);
        double bx = x + (w - band) / 2;
        double by = y + lidH + (h - lidH - band) / 2;
        g.setColor(ribbon);
        g.fill(new Rectangle2D.Double(bx, y, band, h));
        g.fill(new Rectangle2D.Double(x, by, w, band));
        g.setColor(alpha(WHITE, 0.2));
        g.setStroke(new BasicStroke(1.5f));
        g.draw(new Line2D.Double(bx + band * 0.3, y + 1, bx + band * 0.3, y + h - 1));
        g.setColor(alpha(WHITE, 0.13));
        g.draw(inset(lid, 0.75));
        g.draw(inset(body, 0.75));
        bow(g, x + w / 2, y + 1, w * 0.2, h * 0.3, ribbon, ribbonDeep);
        g.dispose();
    }

    /** 나비 매듭: (kx, ky)에서 양옆 위로 고리 둘(폭 span, 높이 rise), 아래로 짧은 꼬리 둘, 가운데 매듭. */
    private static void bow(Graphics2D g, double kx, double ky, double span, double rise, Color ribbon, Color deep) {
        Path2D loops = new Path2D.Double();
        loops.moveTo(kx, ky);
        loops.curveTo(kx - span * 0.1, ky - rise * 1.45, kx - span * 1.35, ky - rise * 0.75, kx, ky);
        loops.moveTo(kx, ky);
        loops.curveTo(kx + span * 0.1, ky - rise * 1.45, kx + span * 1.35, ky - rise * 0.75, kx, ky);
        double tail = rise * 0.8;
        Path2D tails = new Path2D.Double();
        tails.append(poly(kx - 2, ky, kx - span * 0.45, ky + tail, kx - span * 0.22, ky + tail * 0.85, kx + 2, ky + 3),
                false);
        tails.append(poly(kx + 2, ky, kx + span * 0.45, ky + tail, kx + span * 0.22, ky + tail * 0.85, kx - 2, ky + 3),
                false);
        g.setColor(ribbon);
        g.fill(tails);
        g.fill(loops);
        g.setColor(deep);
        g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(loops);
        g.draw(tails);
        double knot = Math.max(8, span * 0.32);
        g.fill(round(kx - knot / 2, ky - knot * 0.4, knot, knot * 0.8, knot * 0.3));
    }

    /** 눈 덮인 전나무: 밑동 가운데 (cx, base), 높이 height. 세 단 가지 끝마다 눈이 얹히고 꼭대기에도 눈. */
    static void fir(Graphics2D g0, double cx, double base, double height) {
        Graphics2D g = (Graphics2D) g0.create();
        double top = base - height;
        double trunkW = height * 0.09;
        g.setColor(rgb(0x2a2622));
        g.fill(new Rectangle2D.Double(cx - trunkW / 2, base - height * 0.12, trunkW, height * 0.12));
        double[][] tiers = {{0, 0.38, 0.2}, {0.2, 0.64, 0.29}, {0.42, 0.9, 0.38}};
        for (double[] t : tiers) {
            double ty = top + height * t[0];
            double by = top + height * t[1];
            double half = height * t[2];
            Path2D tier = new Path2D.Double();
            tier.moveTo(cx, ty);
            tier.lineTo(cx + half, by);
            tier.quadTo(cx, by - height * 0.07, cx - half, by);
            tier.closePath();
            g.setPaint(new LinearGradientPaint((float) cx, (float) ty, (float) cx, (float) by, new float[] {0f, 1f},
                    new Color[] {FIR, FIR_DEEP}));
            g.fill(tier);
            Path2D snowLine = new Path2D.Double();
            snowLine.moveTo(cx - half * 0.94, by - height * 0.006);
            snowLine.quadTo(cx, by - height * 0.075, cx + half * 0.94, by - height * 0.006);
            g.setColor(alpha(rgb(0xe6eef3), 0.85));
            g.setStroke(new BasicStroke((float) Math.max(2.5, height * 0.03), BasicStroke.CAP_ROUND,
                    BasicStroke.JOIN_ROUND));
            g.draw(snowLine);
        }
        g.setColor(alpha(rgb(0xe6eef3), 0.9));
        g.fill(poly(cx, top - 1, cx + height * 0.06, top + height * 0.1, cx - height * 0.06, top + height * 0.1));
        g.dispose();
    }

    /** 잔무늬 타일: 밝기 ±3 안의 가우스 잡음을 세 채널에 같이 더할 값(n × 0x010101)으로 둔다. */
    private static int[] grainTile() {
        Random r = new Random(7);
        int[] t = new int[GRAIN_SIZE * GRAIN_SIZE];
        for (int i = 0; i < t.length; i++) {
            t[i] = (int) Math.max(-3, Math.min(3, Math.round(r.nextGaussian() * 1.3))) * 0x010101;
        }
        return t;
    }

    // ───────────────────────── 그림자·유리판 ─────────────────────────

    /**
     * CSS box-shadow(dx dy blur color). 작게(1/4, 흐림이 작으면 1/2) 그린 가림판을 상자 흐림 세 번(가우스 근사)으로 흐리고
     * 원래 크기로 늘려 그린다. CSS처럼 모양 안쪽에는 칠하지 않는다(안쪽 네모는 건너뛰고 남은 띠는 AA로 지운다).
     */
    static void shadow(Graphics2D g, Shape shape, Color color, double blur, double dx, double dy) {
        double sigma = blur / 2;
        int k = blur >= 24 ? 4 : 2;
        int pad = (int) Math.ceil(sigma * 3) + 2;
        Rectangle2D b = shape.getBounds2D();
        int sw = (int) Math.ceil((b.getWidth() + pad * 2) / k);
        int sh = (int) Math.ceil((b.getHeight() + pad * 2) / k);
        int ox = (int) Math.round(b.getX() + dx) - pad;
        int oy = (int) Math.round(b.getY() + dy) - pad;
        BufferedImage mask = new BufferedImage(sw, sh, BufferedImage.TYPE_INT_ARGB);
        Graphics2D mg = mask.createGraphics();
        mg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        mg.scale(1.0 / k, 1.0 / k);
        mg.translate(dx - ox, dy - oy);
        mg.setColor(WHITE);
        mg.fill(shape);
        mg.dispose();
        int[] px = pixels(mask);
        int[] a = new int[px.length];
        for (int i = 0; i < px.length; i++) {
            a[i] = px[i] >>> 24;
        }
        double s = sigma / k;
        int radius = Math.max(1, (int) Math.round((Math.sqrt(1 + 4 * s * s) - 1) / 2));
        for (int pass = 0; pass < 3; pass++) {
            boxBlur(a, sw, sh, radius, true);
            boxBlur(a, sw, sh, radius, false);
        }
        int rgb = color.getRGB() & 0xffffff;
        for (int i = 0; i < px.length; i++) {
            px[i] = a[i] << 24 | rgb;
        }
        Rectangle2D in = inner(shape);
        Rectangle hole = in == null ? null : new Rectangle((int) Math.ceil(in.getX()) - ox,
                (int) Math.ceil(in.getY()) - oy, (int) Math.floor(in.getWidth()) - 1, (int) Math.floor(in.getHeight()) - 1);
        BufferedImage layer = new BufferedImage(sw * k, sh * k, BufferedImage.TYPE_INT_ARGB);
        bilinear(px, sw, sh, pixels(layer), sw * k, sh * k, hole, false);
        // 지우는 띠는 건너뛴 네모 안쪽까지 3px 겹쳐서, 띠 안쪽 AA 경계가 이미 비어 있는 곳에 떨어지게 한다.
        Area band = new Area(shape);
        if (in != null) {
            band.subtract(new Area(new Rectangle2D.Double(in.getX() + 3, in.getY() + 3, in.getWidth() - 6,
                    in.getHeight() - 6)));
        }
        Graphics2D lg = layer.createGraphics();
        lg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        lg.setComposite(AlphaComposite.DstOut);
        lg.translate(-ox, -oy);
        lg.fill(band);
        lg.dispose();
        Composite old = g.getComposite();
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, color.getAlpha() / 255f));
        g.drawImage(layer, ox, oy, null);
        g.setComposite(old);
    }

    /** 모양 안에 꼭 들어가는 네모(둥근 네모는 모서리 반지름의 0.3만큼 더 안쪽). 모르는 모양이면 null. */
    private static Rectangle2D inner(Shape shape) {
        double d;
        if (shape instanceof RoundRectangle2D r) {
            d = Math.max(r.getArcWidth(), r.getArcHeight()) / 2 * 0.3 + 1;
        } else if (shape instanceof Rectangle2D) {
            d = 1;
        } else {
            return null;
        }
        Rectangle2D b = shape.getBounds2D();
        return new Rectangle2D.Double(b.getX() + d, b.getY() + d, b.getWidth() - d * 2, b.getHeight() - d * 2);
    }

    private static void boxBlur(int[] a, int w, int h, int r, boolean horizontal) {
        int n = horizontal ? w : h;
        int lines = horizontal ? h : w;
        int step = horizontal ? 1 : w;
        int[] line = new int[n];
        int div = r * 2 + 1;
        for (int l = 0; l < lines; l++) {
            int start = horizontal ? l * w : l;
            for (int i = 0; i < n; i++) {
                line[i] = a[start + i * step];
            }
            int sum = 0;
            for (int i = -r; i <= r; i++) {
                sum += line[Math.max(0, Math.min(n - 1, i))];
            }
            for (int i = 0; i < n; i++) {
                a[start + i * step] = sum / div;
                sum += line[Math.min(n - 1, i + r + 1)] - line[Math.max(0, i - r)];
            }
        }
    }

    /** 유리판: 위 top → 아래 bottom 으로 옅어지는 흰 면과 1.5px 흰 테(border). */
    static void glass(Graphics2D g, RoundRectangle2D r, double top, double bottom, double border) {
        g.setPaint(new LinearGradientPaint((float) r.getX(), (float) r.getY(), (float) r.getX(), (float) r.getMaxY(),
                new float[] {0f, 1f}, new Color[] {alpha(WHITE, top), alpha(WHITE, bottom)}));
        g.fill(r);
        g.setStroke(new BasicStroke(1.5f));
        g.setColor(alpha(WHITE, border));
        g.draw(inset(r, 0.75));
    }

    static RoundRectangle2D round(double x, double y, double w, double h, double radius) {
        return new RoundRectangle2D.Double(x, y, w, h, radius * 2, radius * 2);
    }

    static RoundRectangle2D inset(RoundRectangle2D r, double d) {
        return new RoundRectangle2D.Double(r.getX() + d, r.getY() + d, r.getWidth() - d * 2, r.getHeight() - d * 2,
                Math.max(0, r.getArcWidth() - d * 2), Math.max(0, r.getArcHeight() - d * 2));
    }

    static Ellipse2D circle(double cx, double cy, double r) {
        return new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2);
    }

    // ───────────────────────── 썸네일 칸 ─────────────────────────

    /**
     * 그림을 (x, y, w, h) 칸에 통째로 넣는다: 자르지 않고 비율대로 줄여(contain) 가운데 두고, 남는 칸은 어두운 면으로 채운다.
     * 모서리는 ARGB 판에 AA 가림을 그리고 SrcIn 으로만 둥글게 한다. 그림 자체에는 색·투명도·효과를 더하지 않는다.
     */
    static void picture(Graphics2D g, BufferedImage src, int x, int y, int w, int h, double radius) {
        BufferedImage layer = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D lg = layer.createGraphics();
        lg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        lg.setColor(WHITE);
        lg.fill(round(0, 0, w, h, radius));
        lg.setComposite(AlphaComposite.SrcIn);
        double s = Math.min(w / (double) src.getWidth(), h / (double) src.getHeight());
        // 아주 길쭉한 그림도 한 줄은 남긴다(0이면 BufferedImage 를 만들 수 없다).
        int dw = Math.max(1, Math.min(w, (int) Math.round(src.getWidth() * s)));
        int dh = Math.max(1, Math.min(h, (int) Math.round(src.getHeight() * s)));
        if (dw < w || dh < h) {
            lg.setColor(NIGHT_DEEP);
            lg.fillRect(0, 0, w, h);
        }
        lg.drawImage(resize(src, dw, dh), (w - dw) / 2, (h - dh) / 2, null);
        lg.dispose();
        g.drawImage(layer, x, y, null);
    }

    /** 그림 바깥 1px 테(CSS 0 0 0 1px). 그림 위에는 닿지 않는다. */
    static void ring(Graphics2D g, int x, int y, int w, int h, double radius, double a) {
        g.setColor(alpha(WHITE, a));
        g.setStroke(new BasicStroke(1f));
        g.draw(round(x - 0.5, y - 0.5, w + 1, h + 1, radius + 0.5));
    }

    /** 그림을 w×h 로: 반씩 줄여(2×2 평균) 두 배 안쪽까지 간 뒤 쌍선형으로 맞춘다. */
    static BufferedImage resize(BufferedImage src, int w, int h) {
        BufferedImage near = halveTo(src, w, h);
        if (near.getWidth() == w && near.getHeight() == h) {
            return near;
        }
        if (near.getType() != BufferedImage.TYPE_INT_RGB) {
            BufferedImage rgb = new BufferedImage(near.getWidth(), near.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = rgb.createGraphics();
            g.drawImage(near, 0, 0, null);
            g.dispose();
            near = rgb;
        }
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        bilinear(pixels(near), near.getWidth(), near.getHeight(), pixels(out), w, h, null, false);
        return out;
    }

    /** 크게 줄일 때는 반씩 여러 번 줄여(2×2 평균) 무늬가 깨지지 않게 한다. 목표의 두 배보다 작아지면 멈춘다. */
    private static BufferedImage halveTo(BufferedImage src, int w, int h) {
        BufferedImage cur = src;
        while (cur.getWidth() / 2 >= w && cur.getHeight() / 2 >= h) {
            BufferedImage half = new BufferedImage(cur.getWidth() / 2, cur.getHeight() / 2, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = half.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(cur, 0, 0, half.getWidth(), half.getHeight(), null);
            g.dispose();
            cur = half;
        }
        return cur;
    }

    /** 그림이 없는 편지의 그림 자리(w×h): 타일 색 그러데이션 위에 별과 엠블럼. 864×486 시안을 비율대로 줄인다. */
    static BufferedImage tileArt(int w, int h, Color tile) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        double k = w / 864.0;
        float[] hsb = Color.RGBtoHSB(tile.getRed(), tile.getGreen(), tile.getBlue(), null);
        Color light = Color.getHSBColor(hsb[0], Math.min(1, hsb[1] * 1.35f), Math.min(1, hsb[2] * 1.35f));
        Color dark = Color.getHSBColor(hsb[0], hsb[1] * 0.96f, hsb[2] * 0.63f);
        Color highlight = Color.getHSBColor(hsb[0] + 13 / 360f, 0.47f, 0.9f);
        Color next = TILES[(indexOf(tile) + 1) % TILES.length];
        g.setPaint(linear(0, 0, w, h, 150, new float[] {0f, 0.5f, 1f}, light, tile, dark));
        g.fillRect(0, 0, w, h);
        glow(g, w * 0.08, h, 520 * k, 380 * k, next, 0.6, 0.72f);
        glow(g, w * 0.82, h * 0.16, 440 * k, 320 * k, highlight, 0.5, 0.7f);
        double[][] dots = {{70, 64, 2, .55}, {142, 128, 1.4, .45}, {96, 210, 1.6, .35}, {768, 300, 1.6, .4},
            {808, 410, 2, .5}, {700, 70, 1.2, .6}, {610, 40, 1.6, .45}};
        for (double[] d : dots) {
            g.setColor(alpha(WHITE, d[3]));
            g.fill(circle(d[0] * k, d[1] * k, Math.max(0.8, d[2] * k)));
        }
        sparkle(g, 752 * k, 112 * k, 13.5 * k, WHITE, 0.75);
        emblem(g, 162 * k, 54 * k, 540 * k);
        g.dispose();
        return img;
    }

    private static int indexOf(Color tile) {
        for (int i = 0; i < TILES.length; i++) {
            if (TILES[i].equals(tile)) {
                return i;
            }
        }
        return 0;
    }

    // ───────────────────────── 엠블럼·아이콘·우표 ─────────────────────────

    /** 엠블럼(레코드 + 열린 편지 봉투). 시안 SVG(viewBox 0 0 220 156)를 옮겼다. (x, y)에서 폭 w. */
    static void emblem(Graphics2D g0, double x, double y, double w) {
        emblem(g0, x, y, w, false);
    }

    /** 크리스마스 판 엠블럼: 같은 엠블럼의 봉인 양옆으로 호랑가시나무 잎 둘, 봉인 위에 빨간 열매 셋. */
    static void hollyEmblem(Graphics2D g0, double x, double y, double w) {
        emblem(g0, x, y, w, true);
    }

    private static void emblem(Graphics2D g0, double x, double y, double w, boolean holly) {
        Graphics2D g = (Graphics2D) g0.create();
        g.translate(x, y);
        g.scale(w / 220, w / 220);
        g.setColor(alpha(rgb(0x0d1115), 0.4));
        g.fill(new Ellipse2D.Double(41, 137, 138, 10));

        AffineTransform base = g.getTransform();
        g.rotate(Math.toRadians(11), 139, 69);
        g.setColor(rgb(0x1f252c));
        g.fill(circle(139, 66, 55));
        g.setStroke(new BasicStroke(1f));
        g.setColor(rgb(0x5f7a72));
        g.draw(circle(139, 66, 55));
        g.setStroke(new BasicStroke(0.6f));
        g.setColor(alpha(rgb(0x4a5c57), 0.7));
        for (int r = 48; r >= 33; r -= 5) {
            g.draw(circle(139, 66, r));
        }
        g.setStroke(new BasicStroke(2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
        g.setColor(alpha(rgb(0xa4c7b8), 0.25));
        g.draw(new Arc2D.Double(90, 17, 98, 98, 132.5, -53.1, Arc2D.OPEN));
        g.draw(new Arc2D.Double(90, 17, 98, 98, -52.4, -45.7, Arc2D.OPEN));
        g.setColor(MINT);
        g.fill(circle(139, 66, 21));
        note(g, INK, 2f);

        g.setTransform(base);
        g.rotate(Math.toRadians(-8), 97, 104);
        g.setStroke(new BasicStroke(1f));
        Path2D back = poly(33, 69, 96, 31, 158, 69, 158, 130, 33, 130);
        g.setColor(rgb(0x3c8a70));
        g.fill(back);
        g.setColor(rgb(0x8fd1b8));
        g.draw(back);
        g.setColor(rgb(0xe4ebe6));
        g.fill(new RoundRectangle2D.Double(43, 52, 106, 70, 6, 6));
        g.setColor(alpha(rgb(0x6f8f80), 0.55));
        g.draw(new Line2D.Double(59, 67, 100, 67));
        g.draw(new Line2D.Double(59, 74, 122, 74));
        g.draw(new Line2D.Double(59, 81, 108, 81));
        Path2D front = new Path2D.Double();
        front.moveTo(33, 69);
        front.lineTo(96, 106);
        front.lineTo(158, 69);
        front.lineTo(158, 130);
        front.quadTo(158, 135, 153, 135);
        front.lineTo(38, 135);
        front.quadTo(33, 135, 33, 130);
        front.closePath();
        g.setColor(rgb(0x5fb393));
        g.fill(front);
        g.setColor(rgb(0x9fdcc4));
        g.draw(front);
        g.setColor(alpha(rgb(0x3f8c71), 0.7));
        g.draw(new Line2D.Double(34, 130, 81, 90));
        g.draw(new Line2D.Double(157, 130, 110, 90));
        g.setColor(rgb(0x7fc7ab));
        g.fill(poly(34, 131, 95, 89, 157, 131));
        if (holly) {
            // 잎은 덮개 두 변을 따라 봉인 뒤에서 뻗는다.
            hollyLeaf(g, 96, 104, -150, 34, 13);
            hollyLeaf(g, 96, 104, -30, 34, 13);
        }
        g.setColor(rgb(0x1f4a3c));
        g.fill(circle(96, 108, 10));
        Path2D heart = new Path2D.Double();
        heart.moveTo(96, 112);
        heart.curveTo(94, 110, 90, 108, 90, 105);
        heart.curveTo(89.34, 101, 95.34, 100, 96, 104);
        heart.curveTo(96.66, 100, 102.66, 101, 102, 105);
        heart.curveTo(102, 108, 98, 110, 96, 112);
        heart.closePath();
        g.setColor(rgb(0xb5e6d1));
        g.fill(heart);
        if (holly) {
            for (double[] b : new double[][] {{89.5, 97.5}, {102.5, 97.5}, {96, 93}}) {
                g.setColor(BERRY);
                g.fill(circle(b[0], b[1], 4.4));
                g.setColor(alpha(rgb(0x7a1620), 0.9));
                g.setStroke(new BasicStroke(0.6f));
                g.draw(circle(b[0], b[1], 4.4));
                g.setColor(alpha(WHITE, 0.7));
                g.fill(circle(b[0] - 1.4, b[1] - 1.5, 1.1));
            }
        }
        g.dispose();
    }

    /** 호랑가시나무 잎: (x, y)에서 deg 방향으로 길이 len, 폭 wide. 가장자리에 가시 셋씩, 가운데 잎맥. */
    private static void hollyLeaf(Graphics2D g0, double x, double y, double deg, double len, double wide) {
        Graphics2D g = (Graphics2D) g0.create();
        g.translate(x, y);
        g.rotate(Math.toRadians(deg));
        double h = wide / 2;
        Path2D leaf = new Path2D.Double();
        leaf.moveTo(0, 0);
        // 위쪽 가장자리: 가시 끝(뾰족) → 오목한 사이를 세 번.
        leaf.lineTo(len * 0.16, -h * 0.95);
        leaf.quadTo(len * 0.27, -h * 0.45, len * 0.4, -h * 1.05);
        leaf.quadTo(len * 0.52, -h * 0.5, len * 0.66, -h * 1.0);
        leaf.quadTo(len * 0.77, -h * 0.4, len * 0.86, -h * 0.75);
        leaf.lineTo(len, 0);
        leaf.lineTo(len * 0.86, h * 0.75);
        leaf.quadTo(len * 0.77, h * 0.4, len * 0.66, h * 1.0);
        leaf.quadTo(len * 0.52, h * 0.5, len * 0.4, h * 1.05);
        leaf.quadTo(len * 0.27, h * 0.45, len * 0.16, h * 0.95);
        leaf.closePath();
        g.setPaint(new LinearGradientPaint(0, (float) -h, 0, (float) h, new float[] {0f, 1f},
                new Color[] {HOLLY_LIGHT, HOLLY}));
        g.fill(leaf);
        g.setColor(rgb(0x0f3324));
        g.setStroke(new BasicStroke(0.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(leaf);
        g.setColor(alpha(rgb(0x8fd6ae), 0.6));
        g.draw(new Line2D.Double(len * 0.08, 0, len * 0.9, 0));
        g.dispose();
    }

    /** 이음표(♫) 원본 좌표(엠블럼 라벨 자리, viewBox 123.5 53 26 26). */
    private static void note(Graphics2D g, Color color, float stroke) {
        g.setColor(color);
        g.setStroke(new BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_MITER));
        Path2D p = new Path2D.Double();
        p.moveTo(133, 60);
        p.lineTo(133, 72);
        p.moveTo(133, 61);
        p.lineTo(146, 58);
        p.lineTo(146, 69);
        g.draw(p);
        g.fill(new Ellipse2D.Double(126.4, 69.5, 7.2, 5));
        g.fill(new Ellipse2D.Double(139.4, 66.5, 7.2, 5));
    }

    /** 이음표 아이콘을 (x, y)의 size 칸에 그린다. */
    static void noteIcon(Graphics2D g0, double x, double y, double size, Color color, float stroke) {
        Graphics2D g = (Graphics2D) g0.create();
        g.translate(x, y);
        g.scale(size / 26, size / 26);
        g.translate(-123.5, -53);
        note(g, color, stroke);
        g.dispose();
    }

    private static final Color ICON_INK = rgb(0x232931);
    private static final Color ICON_PAPER = rgb(0xFFF6E6);
    private static final Color ICON_CHEEK = rgb(0xF4A6A0);

    /**
     * 앱 아이콘 A1 "편지 친구": 민트 둥근 네모 위에 웃는 크림 봉투와 음표. 화면의 파비콘(frontend/public/favicon.svg)과
     * 같은 그림을 1024 칸 좌표 그대로 옮겼다.
     */
    static void appIcon(Graphics2D g, double x, double y, double size) {
        Graphics2D t = (Graphics2D) g.create();
        t.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        t.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        t.translate(x, y);
        t.scale(size / 1024, size / 1024);
        t.setColor(MINT);
        t.fill(new RoundRectangle2D.Double(0, 0, 1024, 1024, 448, 448));
        // 봉투 뒤로 솟은 음표(줄기·깃발·머리)
        t.setColor(ICON_INK);
        AffineTransform note = AffineTransform.getTranslateInstance(604, 350);
        t.fill(note.createTransformedShape(new RoundRectangle2D.Double(32, -180, 28, 190, 20, 20)));
        Path2D flag = new Path2D.Double();
        flag.moveTo(60, -178);
        flag.curveTo(136, -154, 168, -98, 140, -28);
        flag.curveTo(128, -80, 96, -100, 60, -102);
        flag.closePath();
        t.fill(note.createTransformedShape(flag));
        AffineTransform head = new AffineTransform(note);
        head.rotate(Math.toRadians(-22));
        t.fill(head.createTransformedShape(new Ellipse2D.Double(-62, 2 - 48, 124, 96)));
        // 봉투: 아래로 비낀 그림자, 크림 몸통과 짙은 테두리, 덮개 선
        t.fill(new RoundRectangle2D.Double(230, 354, 600, 420, 112, 112));
        RoundRectangle2D body = new RoundRectangle2D.Double(212, 332, 600, 420, 112, 112);
        t.setColor(ICON_PAPER);
        t.fill(body);
        t.setColor(ICON_INK);
        t.setStroke(new BasicStroke(26, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        t.draw(body);
        Path2D flap = new Path2D.Double();
        flap.moveTo(240, 362);
        flap.lineTo(512, 556);
        flap.lineTo(784, 362);
        t.draw(flap);
        // 얼굴: 눈 둘, 웃는 입, 볼
        t.fill(new Ellipse2D.Double(436 - 27, 622 - 27, 54, 54));
        t.fill(new Ellipse2D.Double(588 - 27, 622 - 27, 54, 54));
        Path2D smile = new Path2D.Double();
        smile.moveTo(478, 668);
        smile.quadTo(512, 700, 546, 668);
        t.setStroke(new BasicStroke(18, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        t.draw(smile);
        t.setColor(ICON_CHEEK);
        t.fill(new Ellipse2D.Double(380 - 34, 672 - 20, 68, 40));
        t.fill(new Ellipse2D.Double(644 - 34, 672 - 20, 68, 40));
        t.dispose();
    }

    /** 편지 우표(D): 9도 기운 둥근 네모, 민트 점선 테와 안쪽 가는 테, 가운데 이음표. 96×114 시안 기준 비율. */
    static void letterStamp(Graphics2D g0, double x, double y, double w, double h, Color fill) {
        double k = w / 96;
        Graphics2D g = (Graphics2D) g0.create();
        g.rotate(Math.toRadians(9), x + w / 2, y + h / 2);
        RoundRectangle2D outer = round(x, y, w, h, 10 * k);
        g.setColor(fill);
        g.fill(outer);
        g.setColor(MINT_LIGHT);
        g.setStroke(new BasicStroke((float) (3 * k), BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f,
                new float[] {(float) (8 * k), (float) (5 * k)}, 0f));
        g.draw(inset(outer, 1.5 * k));
        g.setColor(alpha(MINT_LIGHT, 0.45));
        g.setStroke(new BasicStroke((float) (1.5 * k)));
        g.draw(inset(round(x + 7 * k, y + 7 * k, w - 14 * k, h - 14 * k, 5 * k), 0.75 * k));
        double glyph = 46 * k;
        noteIcon(g, x + (w - glyph) / 2, y + (h - glyph) / 2, glyph, MINT_LIGHT, 2f);
        g.dispose();
    }

    /** 박스 우표(E): 8도 기운 네모, 흰 점선 테, 민트 그러데이션 면에 음표 하나. 108×124 시안 크기. */
    static void boxStamp(Graphics2D g0, double x, double y) {
        boxStamp(g0, x, y, false);
    }

    /** 크리스마스 판 박스 우표: 같은 우표에 붉은 리본을 선물처럼 두른다. */
    static void giftStamp(Graphics2D g0, double x, double y) {
        boxStamp(g0, x, y, true);
    }

    private static void boxStamp(Graphics2D g0, double x, double y, boolean ribbon) {
        double w = 108;
        double h = 124;
        Graphics2D g = (Graphics2D) g0.create();
        g.rotate(Math.toRadians(8), x + w / 2, y + h / 2);
        Rectangle2D outer = new Rectangle2D.Double(x, y, w, h);
        shadow(g, outer, alpha(Color.BLACK, 0.35), 24, 0, 10);
        g.setColor(alpha(NIGHT_DEEP, 0.85));
        g.fill(outer);
        g.setColor(alpha(TEXT, 0.62));
        g.setStroke(new BasicStroke(2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[] {6f, 4f}, 0f));
        g.draw(new Rectangle2D.Double(x + 1, y + 1, w - 2, h - 2));
        g.setPaint(linear(x + 10, y + 10, w - 20, h - 20, 160, new float[] {0f, 1f}, rgb(0x3c8a70), rgb(0x234a3e)));
        g.fill(new Rectangle2D.Double(x + 10, y + 10, w - 20, h - 20));
        Graphics2D n = (Graphics2D) g.create();
        n.translate(x + (w - 46) / 2, y + (h - 46) / 2);
        n.scale(46 / 24.0, 46 / 24.0);
        n.setColor(rgb(0xe4ebe6));
        n.setStroke(new BasicStroke(1.7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        n.draw(circle(8, 18, 4));
        Path2D stem = new Path2D.Double();
        stem.moveTo(12, 18);
        stem.lineTo(12, 2);
        stem.lineTo(19, 6);
        n.draw(stem);
        n.dispose();
        if (ribbon) {
            ribbon(g, x, y, w, h);
        }
        g.dispose();
    }

    /**
     * 우표 리본: 위쪽 가로띠와 오른쪽 세로띠, 만나는 곳에 나비 매듭. 음표(가운데 x+39~68, y+43~81)는 가리지 않는다.
     */
    private static void ribbon(Graphics2D g, double x, double y, double w, double h) {
        double band = 10;
        double bx = x + w - 27;
        double by = y + 15;
        g.setColor(RIBBON);
        g.fill(new Rectangle2D.Double(x, by, w, band));
        g.fill(new Rectangle2D.Double(bx, y, band, h));
        // 띠 가운데 옅은 결 한 줄.
        g.setColor(alpha(WHITE, 0.18));
        g.setStroke(new BasicStroke(1.2f));
        g.draw(new Line2D.Double(x, by + band / 2, bx, by + band / 2));
        g.draw(new Line2D.Double(bx + band / 2, by + band, bx + band / 2, y + h));
        double kx = bx + band / 2;
        double ky = by + band / 2;
        Path2D loops = new Path2D.Double();
        loops.moveTo(kx, ky);
        loops.curveTo(kx - 4, ky - 30, kx - 36, ky - 24, kx, ky);
        loops.moveTo(kx, ky);
        loops.curveTo(kx + 4, ky - 30, kx + 36, ky - 24, kx, ky);
        Path2D tails = new Path2D.Double();
        tails.append(poly(kx - 2, ky + 1, kx - 13, ky + 24, kx - 7, ky + 21, kx - 3, ky + 27, kx + 3, ky + 3), false);
        tails.append(poly(kx + 2, ky + 1, kx + 13, ky + 24, kx + 7, ky + 21, kx + 3, ky + 27, kx - 3, ky + 3), false);
        g.setColor(RIBBON);
        g.fill(tails);
        g.fill(loops);
        g.setColor(RIBBON_DEEP);
        g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(loops);
        g.draw(tails);
        g.fill(round(kx - 6, ky - 5, 12, 10, 4));
    }

    /** 소인 물결: 반 마디 seg, 높이 amp 의 2차 곡선을 n번 이은 줄을 rows 줄(간격 gap). */
    static Path2D waves(double x, double y, double seg, double amp, int n, int rows, double gap) {
        Path2D p = new Path2D.Double();
        for (int row = 0; row < rows; row++) {
            double cy = y + row * gap;
            p.moveTo(x, cy);
            for (int i = 0; i < n; i++) {
                double x0 = x + i * seg;
                p.quadTo(x0 + seg / 2, cy + (i % 2 == 0 ? -amp : amp), x0 + seg, cy);
            }
        }
        return p;
    }

    private static Path2D poly(double... xy) {
        Path2D p = new Path2D.Double();
        p.moveTo(xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) {
            p.lineTo(xy[i], xy[i + 1]);
        }
        p.closePath();
        return p;
    }

}
