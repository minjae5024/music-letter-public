package kr.musicletter.infra.card;

import java.awt.Color;
import java.awt.image.BufferedImage;

/**
 * 편지 카드(D)의 색 한 벌. 썸네일이나 타일 색에서 색상(hue)과 채도만 가져오고, 밝기는 정해 둔 값(luma)을 써서
 * 어떤 그림이 와도 글자가 읽히는 짙은 바탕이 되게 한다. 그릴 때마다 계산하고 어디에도 저장하지 않는다.
 * brand 는 색이 거의 없는 그림(흑백·아주 어두움)일 때 쓰는 서비스 밤색(#232931 계열)이다.
 */
record CardTone(float hue, float sat, boolean brand) {

    static final CardTone BRAND = new CardTone(212 / 360f, 0.29f, true);

    /** 주된 색으로 칠 만큼 색이 모였는지(가중치 합). 이보다 적으면 BRAND. */
    private static final double MIN_WEIGHT = 4.0;

    static CardTone of(Color c) {
        float[] hsb = Color.RGBtoHSB(c.getRed(), c.getGreen(), c.getBlue(), null);
        return new CardTone(hsb[0], hsb[1], false);
    }

    static CardTone of(BufferedImage thumbnail) {
        float[] d = dominant(thumbnail);
        return d == null ? BRAND : new CardTone(d[0], d[1], false);
    }

    /**
     * 바탕 그러데이션의 한 칸: 밝기(luma 0~255)는 고정, 채도는 sat × k. 채도는 0.3~0.62로 묶어 파스텔 그림도 회색이 아닌
     * 짙은 색 바탕이 되게 한다(D 시안: 갈색 밤 0.31, 보라 밤 0.63).
     */
    Color deep(float luma, float k) {
        return byLuma(hue, clamp(clamp(sat, 0.3f, 0.62f) * k, 0f, 0.9f), luma);
    }

    /** 오른쪽 위에 번지는 큰 빛. */
    Color glow() {
        return brand ? CardArt.rgb(0x3e5468) : Color.getHSBColor(hue, 0.57f, 0.74f);
    }

    /** 왼쪽에 번지는 낮은 빛. */
    Color shade() {
        return brand ? CardArt.rgb(0x355f58) : Color.getHSBColor(hue, clamp(sat * 0.85f, 0.2f, 0.5f), 0.42f);
    }

    /** 큰 날짜 글자 아래쪽 색. */
    Color date() {
        return Color.getHSBColor(hue, brand ? 0.08f : 0.17f, 0.97f);
    }

    /** 박스 이름·가수 같은 보조 글자. */
    Color muted() {
        return brand ? CardArt.MUTED : Color.getHSBColor(hue, 0.15f, 0.85f);
    }

    /** "n통째 편지" 같은 더 옅은 글자. */
    Color subtle() {
        return brand ? CardArt.rgb(0x949daa) : Color.getHSBColor(hue, 0.16f, 0.78f);
    }

    /** 우표 바탕·그림자에 쓰는 짙은 색. */
    Color ink(float luma) {
        return deep(luma, 1.2f);
    }

    /** 박스 미리보기에서 썸네일 둘레에 번지는 빛(그림 바깥). 색이 없으면 옅은 회색. */
    static Color glowOf(BufferedImage thumbnail) {
        float[] d = dominant(thumbnail);
        return d == null ? CardArt.MUTED : Color.getHSBColor(d[0], clamp(d[1], 0.35f, 0.6f), 0.85f);
    }

    /**
     * 주된 색 {hue, sat}. 32×18로 줄여 보고 거의 검정·흰색은 빼고, 채도×밝기를 가중치로 색상 12칸 히스토그램을 만들어
     * 가장 무거운 칸의 평균색을 고른다. 색이 충분히 모이지 않으면 null.
     */
    static float[] dominant(BufferedImage img) {
        // 32×18 칸마다 4×4 점을 뽑아 평균한다(줄인 그림과 같은 값, 그리기가 없어 빠르다).
        int[] px = new int[32 * 18];
        for (int cy = 0; cy < 18; cy++) {
            for (int cx = 0; cx < 32; cx++) {
                int r = 0;
                int gr = 0;
                int b = 0;
                for (int sy = 0; sy < 4; sy++) {
                    for (int sx = 0; sx < 4; sx++) {
                        int p = img.getRGB((int) ((cx * 4 + sx + 0.5) * img.getWidth() / 128),
                                (int) ((cy * 4 + sy + 0.5) * img.getHeight() / 72));
                        r += p >> 16 & 0xff;
                        gr += p >> 8 & 0xff;
                        b += p & 0xff;
                    }
                }
                px[cy * 32 + cx] = (r / 16) << 16 | (gr / 16) << 8 | b / 16;
            }
        }
        double[] weight = new double[12];
        double[][] sum = new double[12][3];
        float[] hsb = new float[3];
        for (int p : px) {
            int r = p >> 16 & 0xff;
            int gr = p >> 8 & 0xff;
            int b = p & 0xff;
            Color.RGBtoHSB(r, gr, b, hsb);
            if (hsb[2] < 0.12f || (hsb[1] < 0.1f && hsb[2] > 0.9f)) {
                continue;
            }
            double w = hsb[1] * hsb[2];
            int bin = (int) (hsb[0] * 12) % 12;
            weight[bin] += w;
            sum[bin][0] += r * w;
            sum[bin][1] += gr * w;
            sum[bin][2] += b * w;
        }
        int best = 0;
        for (int i = 1; i < 12; i++) {
            if (weight[i] > weight[best]) {
                best = i;
            }
        }
        if (weight[best] < MIN_WEIGHT) {
            return null;
        }
        double w = weight[best];
        Color.RGBtoHSB((int) (sum[best][0] / w), (int) (sum[best][1] / w), (int) (sum[best][2] / w), hsb);
        return new float[] {hsb[0], hsb[1]};
    }

    /** 색상·채도는 두고 밝기만 찾아 luma(0.299R+0.587G+0.114B)를 맞춘다. 보라와 갈색이 같은 깊이로 보이게. */
    private static Color byLuma(float hue, float sat, float luma) {
        float lo = 0f;
        float hi = 1f;
        for (int i = 0; i < 14; i++) {
            float mid = (lo + hi) / 2;
            int rgb = Color.HSBtoRGB(hue, sat, mid);
            double y = 0.299 * (rgb >> 16 & 0xff) + 0.587 * (rgb >> 8 & 0xff) + 0.114 * (rgb & 0xff);
            if (y < luma) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        return Color.getHSBColor(hue, sat, (lo + hi) / 2);
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
