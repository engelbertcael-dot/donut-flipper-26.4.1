package com.donutflipper.util;

public final class ColorUtil {
    private ColorUtil() {
    }

    public static int withAlpha(int rgb, float alpha) {
        int a = Math.clamp(Math.round(alpha * 255.0f), 0, 255);
        return (a << 24) | (rgb & 0x00FFFFFF);
    }

    public static int brighten(int rgb, float factor) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        r = Math.clamp(Math.round(r + (255 - r) * factor), 0, 255);
        g = Math.clamp(Math.round(g + (255 - g) * factor), 0, 255);
        b = Math.clamp(Math.round(b + (255 - b) * factor), 0, 255);
        return (r << 16) | (g << 8) | b;
    }

    public static int darken(int rgb, float factor) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        r = Math.clamp(Math.round(r * (1.0f - factor)), 0, 255);
        g = Math.clamp(Math.round(g * (1.0f - factor)), 0, 255);
        b = Math.clamp(Math.round(b * (1.0f - factor)), 0, 255);
        return (r << 16) | (g << 8) | b;
    }

    public static int lerpArgb(int c1, int c2, float t) {
        t = Math.clamp(t, 0.0f, 1.0f);
        int a1 = (c1 >>> 24) & 0xFF, r1 = (c1 >> 16) & 0xFF, g1 = (c1 >> 8) & 0xFF, b1 = c1 & 0xFF;
        int a2 = (c2 >>> 24) & 0xFF, r2 = (c2 >> 16) & 0xFF, g2 = (c2 >> 8) & 0xFF, b2 = c2 & 0xFF;
        int a = Math.round(a1 + (a2 - a1) * t);
        int r = Math.round(r1 + (r2 - r1) * t);
        int g = Math.round(g1 + (g2 - g1) * t);
        int b = Math.round(b1 + (b2 - b1) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
