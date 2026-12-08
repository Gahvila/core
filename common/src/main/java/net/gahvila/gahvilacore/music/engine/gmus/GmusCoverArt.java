package net.gahvila.gahvilacore.music.engine.gmus;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.awt.Color;
import java.util.Arrays;
import java.util.Base64;

/**
 * Immutable true-color RGB pixel-art album cover embedded inside a {@code .gmus} / {@code .gmus.json} song.
 * <p>
 * Stored as raw row-major {@code width * height * 3} RGB bytes (top-to-bottom, left-to-right), allowing
 * Minecraft dialogs to render arbitrary uploaded cover art via static tintable font pixel glyphs without
 * ever adding per-song textures to the resource pack.
 */
public final class GmusCoverArt {

    public static final int MAX_DIMENSION = 64;

    private final int width;
    private final int height;
    private final byte[] rgb;
    private final int accentRgb;

    public GmusCoverArt(int width, int height, @NotNull byte[] rgb) {
        if (width < 1 || width > MAX_DIMENSION || height < 1 || height > MAX_DIMENSION) {
            throw new IllegalArgumentException("Cover art dimensions must be within 1.." + MAX_DIMENSION
                    + ", got " + width + "x" + height);
        }
        int expected = width * height * 3;
        if (rgb.length != expected) {
            throw new IllegalArgumentException("Expected " + expected + " RGB bytes for "
                    + width + "x" + height + " cover art, got " + rgb.length);
        }
        this.width = width;
        this.height = height;
        this.rgb = Arrays.copyOf(rgb, expected);
        this.accentRgb = computeVibrantAccentRgb(this.rgb, width * height);
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    /**
     * Returns the 24-bit {@code 0xRRGGBB} pixel value at {@code (x, y)}.
     */
    public int rgbAt(int x, int y) {
        if (x < 0 || x >= width || y < 0 || y >= height) {
            return 0;
        }
        int idx = (y * width + x) * 3;
        int r = rgb[idx] & 0xFF;
        int g = rgb[idx + 1] & 0xFF;
        int b = rgb[idx + 2] & 0xFF;
        return (r << 16) | (g << 8) | b;
    }

    /**
     * Returns a defensive copy of the raw row-major RGB byte array.
     */
    public byte @NotNull [] rgbBytes() {
        return Arrays.copyOf(rgb, rgb.length);
    }

    /**
     * Returns a vibrant 24-bit {@code 0xRRGGBB} accent color extracted from this cover art,
     * suitable for tinting the top accent strip and active UI highlights.
     */
    public int accentRgb() {
        return accentRgb;
    }

    /**
     * Resamples this cover art to {@code targetW x targetH} using area-averaged box filtering
     * when downscaling and bilinear sampling when upscaling.
     */
    @NotNull
    public GmusCoverArt resize(int targetW, int targetH) {
        if (targetW == width && targetH == height) {
            return this;
        }
        if (targetW < 1 || targetW > MAX_DIMENSION || targetH < 1 || targetH > MAX_DIMENSION) {
            throw new IllegalArgumentException("Invalid target cover size: " + targetW + "x" + targetH);
        }
        byte[] out = new byte[targetW * targetH * 3];
        double scaleX = (double) width / targetW;
        double scaleY = (double) height / targetH;

        for (int ty = 0; ty < targetH; ty++) {
            double srcY0 = ty * scaleY;
            double srcY1 = (ty + 1) * scaleY;
            int yStart = Math.max(0, (int) Math.floor(srcY0));
            int yEnd = Math.min(height - 1, (int) Math.ceil(srcY1) - 1);
            if (yEnd < yStart) yEnd = yStart;

            for (int tx = 0; tx < targetW; tx++) {
                double srcX0 = tx * scaleX;
                double srcX1 = (tx + 1) * scaleX;
                int xStart = Math.max(0, (int) Math.floor(srcX0));
                int xEnd = Math.min(width - 1, (int) Math.ceil(srcX1) - 1);
                if (xEnd < xStart) xEnd = xStart;

                double rSum = 0.0;
                double gSum = 0.0;
                double bSum = 0.0;
                double wSum = 0.0;

                for (int sy = yStart; sy <= yEnd; sy++) {
                    double wy = Math.min(sy + 1.0, srcY1) - Math.max((double) sy, srcY0);
                    if (wy <= 0.0) wy = 1.0;
                    for (int sx = xStart; sx <= xEnd; sx++) {
                        double wx = Math.min(sx + 1.0, srcX1) - Math.max((double) sx, srcX0);
                        if (wx <= 0.0) wx = 1.0;
                        double w = wx * wy;
                        int idx = (sy * width + sx) * 3;
                        rSum += (rgb[idx] & 0xFF) * w;
                        gSum += (rgb[idx + 1] & 0xFF) * w;
                        bSum += (rgb[idx + 2] & 0xFF) * w;
                        wSum += w;
                    }
                }

                int outIdx = (ty * targetW + tx) * 3;
                if (wSum > 0.0) {
                    out[outIdx] = (byte) clampByte((int) Math.round(rSum / wSum));
                    out[outIdx + 1] = (byte) clampByte((int) Math.round(gSum / wSum));
                    out[outIdx + 2] = (byte) clampByte((int) Math.round(bSum / wSum));
                }
            }
        }
        return new GmusCoverArt(targetW, targetH, out);
    }

    @Nullable
    public static GmusCoverArt fromBase64(int width, int height, @Nullable String base64) {
        if (base64 == null || base64.isBlank() || width < 1 || width > MAX_DIMENSION || height < 1 || height > MAX_DIMENSION) {
            return null;
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(base64.trim());
            if (decoded.length != width * height * 3) {
                return null;
            }
            return new GmusCoverArt(width, height, decoded);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    @Nullable
    public static GmusCoverArt fromHex(int width, int height, @Nullable String hex) {
        if (hex == null || hex.isBlank() || width < 1 || width > MAX_DIMENSION || height < 1 || height > MAX_DIMENSION) {
            return null;
        }
        String clean = hex.replaceAll("\\s+", "");
        int expectedBytes = width * height * 3;
        if (clean.length() != expectedBytes * 2) {
            return null;
        }
        byte[] decoded = new byte[expectedBytes];
        try {
            for (int i = 0; i < expectedBytes; i++) {
                int hi = Character.digit(clean.charAt(i * 2), 16);
                int lo = Character.digit(clean.charAt(i * 2 + 1), 16);
                if (hi < 0 || lo < 0) return null;
                decoded[i] = (byte) ((hi << 4) | lo);
            }
            return new GmusCoverArt(width, height, decoded);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static int computeVibrantAccentRgb(byte[] rgb, int pixelCount) {
        float[] hsb = new float[3];
        // Quantize hue into 24 buckets weighted by vibrancy so the dominant colorful hue wins cleanly
        double[] hueWeight = new double[24];
        double[] hueR = new double[24];
        double[] hueG = new double[24];
        double[] hueB = new double[24];

        double totalR = 0.0;
        double totalG = 0.0;
        double totalB = 0.0;

        for (int i = 0; i < pixelCount; i++) {
            int idx = i * 3;
            int r = rgb[idx] & 0xFF;
            int g = rgb[idx + 1] & 0xFF;
            int b = rgb[idx + 2] & 0xFF;
            totalR += r;
            totalG += g;
            totalB += b;

            Color.RGBtoHSB(r, g, b, hsb);
            float sat = hsb[1];
            float bri = hsb[2];
            if (sat < 0.18f || bri < 0.16f) {
                continue;
            }
            // Prefer vibrant mid-bright pixels over washed-out white or muddy shadows
            double lumWeight = 1.0 - Math.abs(bri - 0.72) * 0.7;
            double weight = (sat * sat) * Math.max(0.15, lumWeight);
            int bucket = Math.min(23, Math.max(0, (int) (hsb[0] * 24.0f)));
            hueWeight[bucket] += weight;
            hueR[bucket] += r * weight;
            hueG[bucket] += g * weight;
            hueB[bucket] += b * weight;
        }

        int bestBucket = -1;
        double bestWeight = 0.0;
        for (int b = 0; b < 24; b++) {
            if (hueWeight[b] > bestWeight) {
                bestWeight = hueWeight[b];
                bestBucket = b;
            }
        }

        int r;
        int g;
        int b;
        if (bestBucket >= 0 && bestWeight > 0.0) {
            r = clampByte((int) Math.round(hueR[bestBucket] / bestWeight));
            g = clampByte((int) Math.round(hueG[bestBucket] / bestWeight));
            b = clampByte((int) Math.round(hueB[bestBucket] / bestWeight));
        } else {
            r = clampByte((int) Math.round(totalR / Math.max(1, pixelCount)));
            g = clampByte((int) Math.round(totalG / Math.max(1, pixelCount)));
            b = clampByte((int) Math.round(totalB / Math.max(1, pixelCount)));
        }

        // Ensure the accent color pops nicely on the dark slate player frame
        Color.RGBtoHSB(r, g, b, hsb);
        float outSat = hsb[1] > 0.12f ? Math.max(0.55f, Math.min(0.95f, hsb[1] * 1.15f)) : hsb[1];
        float outBri = Math.max(0.68f, Math.min(1.0f, hsb[2] * 1.15f));
        return Color.HSBtoRGB(hsb[0], outSat, outBri) & 0xFFFFFF;
    }

    private static int clampByte(int v) {
        return Math.max(0, Math.min(255, v));
    }
}
