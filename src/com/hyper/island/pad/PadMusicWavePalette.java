package com.hyper.island.pad;

import android.graphics.Bitmap;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.PriorityQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Exact pure-Java port of HyperOS 3.3 (A16) MiPalette HCT music-wave color extraction
 * (MiPalette.getMainColorHCT + getPaletteColor("tertiary", 14) / ("primary", 12) + 60% alpha),
 * reusing A15 MiuiSystemUI's built-in com.google.ux.material.libmonet.hct.Hct solver.
 */
final class PadMusicWavePalette {

    private static final String CLS_MONET_HCT = "com.google.ux.material.libmonet.hct.Hct";

    // Exact A16 MiPalette defaults (MiPalette.init() -> init(20, 20), MainColorSingleRect::init)
    private static final int TONE_THRESHOLD = 20;
    private static final int CHROMA_THRESHOLD = 20;
    private static final int DEFAULT_MAIN_COLOR = 0xFF407EBF;
    private static final int MAX_BOX_COUNT = 16;
    private static final int SAMPLE_TARGET_DIM = 112; // 0x70 in MainColorSingleRect::getColorResult

    // Exact A16 IslandIconViewHolder.setLottieColor() & MainColorSingleRect::chromas / tones
    private static final double PRIMARY_MIN_CHROMA = 56.0;
    private static final double PRIMARY_TONE = 70.0;      // tones[12]
    private static final double TERTIARY_HUE_SHIFT = 60.0;
    private static final double TERTIARY_CHROMA = 24.0;
    private static final double TERTIARY_TONE = 85.0;     // tones[14]
    private static final int ALPHA_60_PERCENT = 153;      // 0x99

    // Lazy 5-5-5 RGB bin filter cache: bit0=computed, bit1=passL0, bit2=passL1, bit3=passL2
    private static final byte[] BIN_FILTER_CACHE = new byte[32768];

    private static volatile boolean hctInitAttempted = false;
    private static volatile Constructor<?> hctCtorInt = null;
    private static volatile Method hctFromMethod = null;
    private static volatile Field hctFieldHue = null;
    private static volatile Field hctFieldChroma = null;
    private static volatile Field hctFieldTone = null;
    private static volatile Field hctFieldArgb = null;

    static final class PaletteResult {
        final int topRgbOpaque;
        final int bottomRgbOpaque;
        final int gradientTopColor;
        final int gradientBottomColor;
        final Integer[] gradientStops;

        PaletteResult(int topRgbOpaque, int bottomRgbOpaque, int gradientTopColor, int gradientBottomColor) {
            this.topRgbOpaque = topRgbOpaque;
            this.bottomRgbOpaque = bottomRgbOpaque;
            this.gradientTopColor = gradientTopColor;
            this.gradientBottomColor = gradientBottomColor;
            this.gradientStops = new Integer[]{gradientTopColor, gradientBottomColor};
        }
    }

    private static final int DEFAULT_GRADIENT_COLOR =
            (DEFAULT_MAIN_COLOR & 0x00FFFFFF) | (ALPHA_60_PERCENT << 24);
    private static final Integer[] DEFAULT_GRADIENT_STOPS =
            new Integer[]{DEFAULT_GRADIENT_COLOR, DEFAULT_GRADIENT_COLOR};

    // Single-threaded background executor so GPU readback & reflective HCT never block SystemUI's UI thread
    // and BIN_FILTER_CACHE has strictly single-threaded mutation without lock contention.
    private static final ExecutorService PALETTE_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "HyperIslandPad-Palette");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });
    private static final AtomicLong REQUEST_SEQ = new AtomicLong(0L);

    private static volatile PaletteResult currentResult = null;

    private PadMusicWavePalette() {}

    static boolean hasExtractedColors() {
        return currentResult != null;
    }

    static Integer[] getGradientStops() {
        PaletteResult r = currentResult;
        return r != null ? r.gradientStops : DEFAULT_GRADIENT_STOPS;
    }

    static int getTopRgbOpaque() {
        PaletteResult r = currentResult;
        return r != null ? r.topRgbOpaque : DEFAULT_MAIN_COLOR;
    }

    static int getBottomRgbOpaque() {
        PaletteResult r = currentResult;
        return r != null ? r.bottomRgbOpaque : DEFAULT_MAIN_COLOR;
    }

    static void reset() {
        REQUEST_SEQ.incrementAndGet();
        currentResult = null;
    }

    static boolean isHctAvailable() {
        ensureHctReflection();
        return hctCtorInt != null && hctFromMethod != null;
    }

    /**
     * Asynchronously extracts A16-matching gradientTopColor ("tertiary", toneIndex=14, 60% alpha)
     * and gradientBottomColor ("primary", toneIndex=12, 60% alpha) from the album art bitmap on a
     * dedicated single-threaded background executor. Monotonic request sequence prevents stale tasks
     * from overwriting newer track colors.
     *
     * @return true if extraction was scheduled via libmonet Hct, false if unavailable or bitmap invalid.
     */
    static boolean updateFromBitmapAsync(Bitmap bitmap, Consumer<PaletteResult> onExtracted) {
        if (bitmap == null || bitmap.isRecycled()) {
            reset();
            return false;
        }
        if (!isHctAvailable()) return false;

        final long seq = REQUEST_SEQ.incrementAndGet();
        try {
            PALETTE_EXECUTOR.execute(() -> {
                if (REQUEST_SEQ.get() != seq || bitmap.isRecycled()) {
                    return;
                }
                PaletteResult res = computePalette(bitmap);
                if (res != null && REQUEST_SEQ.get() == seq) {
                    currentResult = res;
                    if (onExtracted != null) {
                        try {
                            onExtracted.accept(res);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            });
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static PaletteResult computePalette(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled()) return null;
        int mainColor = extractMainColorHct(bitmap);
        HctValues hct = toHct(mainColor);
        if (hct == null) return null;

        int topRgb = fromHctToArgb(hct.hue + TERTIARY_HUE_SHIFT, TERTIARY_CHROMA, TERTIARY_TONE, mainColor);
        int botRgb = fromHctToArgb(hct.hue, Math.max(hct.chroma, PRIMARY_MIN_CHROMA), PRIMARY_TONE, mainColor);

        return new PaletteResult(
                topRgb | 0xFF000000,
                botRgb | 0xFF000000,
                (topRgb & 0x00FFFFFF) | (ALPHA_60_PERCENT << 24),
                (botRgb & 0x00FFFFFF) | (ALPHA_60_PERCENT << 24));
    }

    private static int extractMainColorHct(Bitmap bitmap) {
        Bitmap src = bitmap;
        boolean copied = false;
        if (bitmap.getConfig() == Bitmap.Config.HARDWARE) {
            src = bitmap.copy(Bitmap.Config.ARGB_8888, false);
            if (src == null) return DEFAULT_MAIN_COLOR;
            copied = true;
        }
        try {
            int w = src.getWidth();
            int h = src.getHeight();
            if (w <= 0 || h <= 0) return DEFAULT_MAIN_COLOR;

            int stepX = Math.max(1, w / SAMPLE_TARGET_DIM);
            int stepY = Math.max(1, h / SAMPLE_TARGET_DIM);

            int[] hist = new int[32768];
            int[] rowBuf = new int[w];
            int uniqueAll = 0;

            for (int y = 0; y < h; y += stepY) {
                src.getPixels(rowBuf, 0, w, 0, y, w, 1);
                for (int x = 0; x < w; x += stepX) {
                    int p = rowBuf[x];
                    int bin = ((p >>> 9) & 0x7C00) | ((p >>> 6) & 0x03E0) | ((p >>> 3) & 0x001F);
                    if (hist[bin] == 0) {
                        uniqueAll++;
                    }
                    hist[bin]++;
                }
            }
            if (uniqueAll == 0) return DEFAULT_MAIN_COLOR;

            // Collect non-zero bins once and evaluate filter levels 0 -> 1 -> 2 lazily
            int[] allBins = new int[uniqueAll];
            int[] allCounts = new int[uniqueAll];
            int idx = 0;
            for (int bin = 0; bin < 32768; bin++) {
                int c = hist[bin];
                if (c > 0) {
                    allBins[idx] = bin;
                    allCounts[idx] = c;
                    idx++;
                }
            }

            ColorInfo[] filtered = null;
            int usedLevel = 0;
            for (int level = 0; level <= 2; level++) {
                int maskBit = 1 << (level + 1);
                int matchCount = 0;
                for (int i = 0; i < uniqueAll; i++) {
                    if ((getBinFilterFlags(allBins[i]) & maskBit) != 0) {
                        matchCount++;
                    }
                }
                if (matchCount > 0) {
                    filtered = new ColorInfo[matchCount];
                    int j = 0;
                    for (int i = 0; i < uniqueAll; i++) {
                        int bin = allBins[i];
                        if ((getBinFilterFlags(bin) & maskBit) != 0) {
                            filtered[j++] = new ColorInfo(
                                    (bin >>> 10) & 0x1F, (bin >>> 5) & 0x1F, bin & 0x1F, allCounts[i]);
                        }
                    }
                    usedLevel = level;
                    break;
                }
            }

            int result = DEFAULT_MAIN_COLOR;
            if (filtered != null && filtered.length > 0) {
                int n = filtered.length;
                if (n >= 17 && n <= 999) {
                    result = selectFromMedianCutBoxes(filtered, usedLevel);
                } else {
                    result = selectFromVector(filtered, usedLevel);
                }
            }

            if (result == DEFAULT_MAIN_COLOR) {
                // Exact Level-3 fallback (MainColorSingleRect::getMainColorFromVectorFast)
                ColorInfo[] allColors = new ColorInfo[uniqueAll];
                for (int i = 0; i < uniqueAll; i++) {
                    int bin = allBins[i];
                    allColors[i] = new ColorInfo(
                            (bin >>> 10) & 0x1F, (bin >>> 5) & 0x1F, bin & 0x1F, allCounts[i]);
                }
                result = selectFromVectorFast(allColors);
            }
            return result;
        } catch (Throwable ignored) {
            return DEFAULT_MAIN_COLOR;
        } finally {
            if (copied) {
                src.recycle();
            }
        }
    }

    private static int selectFromMedianCutBoxes(ColorInfo[] colors, int level) {
        PriorityQueue<ColorBox> pq = new PriorityQueue<>(MAX_BOX_COUNT, (a, b) -> Integer.compare(b.volume, a.volume));
        pq.add(new ColorBox(colors, 0, colors.length - 1));

        while (pq.size() < MAX_BOX_COUNT && !pq.isEmpty()) {
            ColorBox box = pq.peek();
            if (box == null || box.end <= box.start) break;
            pq.poll();
            if (box.end - box.start == 1) {
                pq.add(new ColorBox(colors, box.start, box.start));
                pq.add(new ColorBox(colors, box.end, box.end));
                continue;
            }
            int axis = box.longestAxis;
            Arrays.sort(colors, box.start, box.end + 1, (a, b) -> {
                if (axis == 0) return Integer.compare(a.r, b.r);
                if (axis == 1) return Integer.compare(a.g, b.g);
                return Integer.compare(a.b, b.b);
            });
            int half = box.totalCount >> 1;
            int acc = 0;
            int split = box.start;
            for (int i = box.start; i <= box.end; i++) {
                acc += colors[i].count;
                if (acc >= half) {
                    split = Math.min(i, box.end - 1);
                    break;
                }
            }
            pq.add(new ColorBox(colors, box.start, split));
            pq.add(new ColorBox(colors, split + 1, box.end));
        }

        ColorBox[] boxes = pq.toArray(new ColorBox[0]);
        Arrays.sort(boxes, (a, b) -> Integer.compare(b.totalCount, a.totalCount));

        int toneMin = TONE_THRESHOLD >> level; // 20, 10, 5
        int toneMax = 100 - toneMin;

        for (int i = 0; i < boxes.length; i++) {
            int argb0 = boxes[i].averageArgb(colors);
            HctValues hct0 = toHct(argb0);
            if (hct0 == null) continue;
            if (hct0.chroma < CHROMA_THRESHOLD || hct0.tone < toneMin || hct0.tone > toneMax) {
                continue;
            }
            // Exact tie-breaker from MainColorSingleRect::getMainColorFromQueue:
            // if next box is within 1% count and valid with higher chroma, pick next box.
            if (i + 1 < boxes.length && boxes[i].totalCount > 0) {
                float diffRatio = (boxes[i].totalCount - boxes[i + 1].totalCount) / (float) boxes[i].totalCount;
                if (diffRatio < 0.01f) {
                    int argb1 = boxes[i + 1].averageArgb(colors);
                    HctValues hct1 = toHct(argb1);
                    if (hct1 != null
                            && hct1.chroma >= CHROMA_THRESHOLD
                            && hct1.tone >= toneMin && hct1.tone <= toneMax
                            && hct1.chroma > hct0.chroma) {
                        return argb1;
                    }
                }
            }
            return argb0;
        }
        return DEFAULT_MAIN_COLOR;
    }

    private static int selectFromVector(ColorInfo[] colors, int level) {
        Arrays.sort(colors, (a, b) -> Integer.compare(b.count, a.count));
        int toneMin = TONE_THRESHOLD >> level;
        int toneMax = 100 - toneMin;
        for (ColorInfo c : colors) {
            int argb = c.toArgb();
            HctValues hct = toHct(argb);
            if (hct != null && hct.chroma >= CHROMA_THRESHOLD && hct.tone >= toneMin && hct.tone <= toneMax) {
                return argb;
            }
        }
        return DEFAULT_MAIN_COLOR;
    }

    private static int selectFromVectorFast(ColorInfo[] colors) {
        Arrays.sort(colors, (a, b) -> Integer.compare(b.count, a.count));
        int halfChroma = CHROMA_THRESHOLD >> 1; // 10
        int halfTone = TONE_THRESHOLD >> 1;     // 10
        for (ColorInfo c : colors) {
            HctValues hct = toHct(c.toArgb());
            if (hct != null
                    && hct.chroma >= halfChroma
                    && hct.tone >= halfTone
                    && hct.tone <= 100 - halfTone) {
                int clampedChroma = Math.max(CHROMA_THRESHOLD, (int) hct.chroma);
                int clampedTone = Math.max(TONE_THRESHOLD, Math.min(100 - TONE_THRESHOLD, (int) hct.tone));
                return fromHctToArgb(hct.hue, clampedChroma, clampedTone, DEFAULT_MAIN_COLOR);
            }
        }
        return DEFAULT_MAIN_COLOR;
    }

    private static byte getBinFilterFlags(int bin) {
        byte cached = BIN_FILTER_CACHE[bin];
        if ((cached & 1) != 0) return cached;

        int r5 = (bin >>> 10) & 0x1F;
        int g5 = (bin >>> 5) & 0x1F;
        int b5 = bin & 0x1F;
        int argb = 0xFF000000 | (r5 << 19) | (g5 << 11) | (b5 << 3);

        byte flags = 1; // computed
        HctValues hct = toHct(argb);
        if (hct != null && hct.chroma >= CHROMA_THRESHOLD) {
            double t = hct.tone;
            if (t >= TONE_THRESHOLD && t <= 100 - TONE_THRESHOLD) flags |= (1 << 1);
            if (t >= (TONE_THRESHOLD >> 1) && t <= 100 - (TONE_THRESHOLD >> 1)) flags |= (1 << 2);
            if (t >= (TONE_THRESHOLD >> 2) && t <= 100 - (TONE_THRESHOLD >> 2)) flags |= (1 << 3);
        }
        BIN_FILTER_CACHE[bin] = flags;
        return flags;
    }

    private static void ensureHctReflection() {
        if (hctInitAttempted) return;
        synchronized (PadMusicWavePalette.class) {
            if (hctInitAttempted) return;
            ClassLoader cl = PadIslandBridge.getSysUiClassLoader();
            if (cl == null) return;
            hctInitAttempted = true;
            try {
                Class<?> hctCls = Class.forName(CLS_MONET_HCT, false, cl);
                Constructor<?> ctor = hctCls.getDeclaredConstructor(int.class);
                ctor.setAccessible(true);
                Method from = hctCls.getDeclaredMethod("from", double.class, double.class, double.class);
                from.setAccessible(true);
                Field fHue = hctCls.getDeclaredField("hue");
                Field fChroma = hctCls.getDeclaredField("chroma");
                Field fTone = hctCls.getDeclaredField("tone");
                Field fArgb = hctCls.getDeclaredField("argb");
                fHue.setAccessible(true);
                fChroma.setAccessible(true);
                fTone.setAccessible(true);
                fArgb.setAccessible(true);

                hctFieldHue = fHue;
                hctFieldChroma = fChroma;
                hctFieldTone = fTone;
                hctFieldArgb = fArgb;
                hctCtorInt = ctor;
                hctFromMethod = from;
            } catch (Throwable ignored) {
                hctCtorInt = null;
                hctFromMethod = null;
            }
        }
    }

    private static HctValues toHct(int argb) {
        Constructor<?> ctor = hctCtorInt;
        if (ctor == null) return null;
        try {
            Object hct = ctor.newInstance(argb);
            return new HctValues(
                    hctFieldHue.getDouble(hct),
                    hctFieldChroma.getDouble(hct),
                    hctFieldTone.getDouble(hct));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int fromHctToArgb(double hue, double chroma, double tone, int fallback) {
        Method from = hctFromMethod;
        if (from == null) return fallback;
        try {
            Object hct = from.invoke(null, hue, chroma, tone);
            return hct != null ? hctFieldArgb.getInt(hct) : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static final class HctValues {
        final double hue;
        final double chroma;
        final double tone;

        HctValues(double hue, double chroma, double tone) {
            this.hue = hue;
            this.chroma = chroma;
            this.tone = tone;
        }
    }

    private static final class ColorInfo {
        final int r;
        final int g;
        final int b;
        final int count;

        ColorInfo(int r, int g, int b, int count) {
            this.r = r;
            this.g = g;
            this.b = b;
            this.count = count;
        }

        int toArgb() {
            return 0xFF000000 | (r << 19) | (g << 11) | (b << 3);
        }
    }

    private static final class ColorBox {
        final int start;
        final int end;
        final int totalCount;
        final int volume;
        final int longestAxis;

        ColorBox(ColorInfo[] colors, int start, int end) {
            this.start = start;
            this.end = end;
            int minR = 31, maxR = 0;
            int minG = 31, maxG = 0;
            int minB = 31, maxB = 0;
            int sum = 0;
            for (int i = start; i <= end; i++) {
                ColorInfo c = colors[i];
                sum += c.count;
                if (c.r < minR) minR = c.r;
                if (c.r > maxR) maxR = c.r;
                if (c.g < minG) minG = c.g;
                if (c.g > maxG) maxG = c.g;
                if (c.b < minB) minB = c.b;
                if (c.b > maxB) maxB = c.b;
            }
            this.totalCount = sum;
            int dr = Math.max(0, maxR - minR);
            int dg = Math.max(0, maxG - minG);
            int db = Math.max(0, maxB - minB);
            this.volume = (dr + 1) * (dg + 1) * (db + 1);
            if (dr >= dg && dr >= db) {
                this.longestAxis = 0;
            } else if (dg >= dr && dg >= db) {
                this.longestAxis = 1;
            } else {
                this.longestAxis = 2;
            }
        }

        int averageArgb(ColorInfo[] colors) {
            if (totalCount <= 0) return DEFAULT_MAIN_COLOR;
            long sumR = 0, sumG = 0, sumB = 0;
            for (int i = start; i <= end; i++) {
                ColorInfo c = colors[i];
                sumR += (long) c.r * c.count;
                sumG += (long) c.g * c.count;
                sumB += (long) c.b * c.count;
            }
            int avgR = (int) ((float) sumR / (float) totalCount);
            int avgG = (int) ((float) sumG / (float) totalCount);
            int avgB = (int) ((float) sumB / (float) totalCount);
            return 0xFF000000 | (avgR << 19) | (avgG << 11) | (avgB << 3);
        }
    }
}
