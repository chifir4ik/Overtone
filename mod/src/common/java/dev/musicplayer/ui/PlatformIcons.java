package dev.musicplayer.ui;

import dev.musicplayer.compat.Canvas;
import dev.musicplayer.model.Platform;

/**
 * Значки площадок, нарисованные примитивами GUI на сетке 24×24: упрощённые, но узнаваемые, и не зависят от картинок.
 * Названия и цвета принадлежат их владельцам; мод с ними не связан.
 */
final class PlatformIcons {
    private static final int WHITE = 0xFFFFFFFF;
    private static final int INK = 0xFF16161A;

    private PlatformIcons() {}

    static void draw(Canvas g, Platform p, int x, int y, int size) {
        switch (p) {
            case YANDEX -> yandex(g, x, y, size);
            case SOUNDCLOUD -> soundcloud(g, x, y, size);
            case LOCAL -> folder(g, x, y, size);
            case SPOTIFY -> spotify(g, x, y, size);
            case YOUTUBE -> youtube(g, x, y, size);
            case APPLE -> apple(g, x, y, size);
            case DEEZER -> deezer(g, x, y, size);
        }
    }

    private static int u(float v, int size) { return Math.round(v * size / 24f); }

    private static void yandex(Canvas g, int x, int y, int s) {
        PlayerTheme.rrect(g, x, y, s, s, u(7, s), 0xFFFFCC00);
        PlayerTheme.circle(g, x + u(9.5f, s), y + u(16.5f, s), u(3.6f, s), INK);
        g.fill(x + u(11.8f, s), y + u(6, s), x + u(14, s), y + u(16.5f, s), INK);
        PlayerTheme.rrect(g, x + u(11.8f, s), y + u(5.5f, s), u(7, s), u(3, s), u(1.2f, s), INK);
    }

    private static void soundcloud(Canvas g, int x, int y, int s) {
        PlayerTheme.rrect(g, x, y, s, s, u(7, s), 0xFFFF5500);
        int[] heights = {5, 8, 6};
        for (int i = 0; i < heights.length; i++) {
            int bx = x + u(3.2f + i * 2.2f, s);
            g.fill(bx, y + u(18.5f - heights[i], s), bx + Math.max(1, u(1.2f, s)), y + u(18.5f, s), WHITE);
        }
        PlayerTheme.rrect(g, x + u(9.5f, s), y + u(13.5f, s), u(11, s), u(5, s), u(2.5f, s), WHITE);
        PlayerTheme.circle(g, x + u(13.8f, s), y + u(12.8f, s), u(3.3f, s), WHITE);
        PlayerTheme.circle(g, x + u(17.4f, s), y + u(14.2f, s), u(2.6f, s), WHITE);
    }

    private static void folder(Canvas g, int x, int y, int s) {
        PlayerTheme.rrect(g, x, y, s, s, u(7, s), 0xFF34D399);
        PlayerTheme.rrect(g, x + u(5, s), y + u(6.5f, s), u(7, s), u(4, s), u(1.4f, s), WHITE);
        PlayerTheme.rrect(g, x + u(5, s), y + u(8.6f, s), u(14, s), u(9.4f, s), u(2, s), WHITE);
    }

    private static void spotify(Canvas g, int x, int y, int s) {
        PlayerTheme.rrect(g, x, y, s, s, u(7, s), 0xFF1DB954);
        PlayerTheme.rrect(g, x + u(5, s), y + u(7, s), u(14, s), Math.max(1, u(2.2f, s)), u(1.1f, s), INK);
        PlayerTheme.rrect(g, x + u(6, s), y + u(11, s), u(12, s), Math.max(1, u(1.9f, s)), u(1, s), INK);
        PlayerTheme.rrect(g, x + u(7, s), y + u(14.6f, s), u(9.5f, s), Math.max(1, u(1.6f, s)), u(0.8f, s), INK);
    }

    /** Красный круг с белым кольцом и треугольником «play». */
    private static void youtube(Canvas g, int x, int y, int s) {
        PlayerTheme.rrect(g, x, y, s, s, u(7, s), 0xFFFF0033);
        int c = x + s / 2, cy = y + s / 2, r = u(6.5f, s);
        PlayerTheme.circle(g, c, cy, r, WHITE);
        PlayerTheme.circle(g, c, cy, Math.max(1, r - Math.max(1, u(1.4f, s))), 0xFFFF0033);
        int th = Math.max(3, u(6, s));
        PlayerTheme.tri(g, c - th / 3, cy, Math.max(2, th * 4 / 5), th, true, WHITE);
    }

    /** Розово-красная плитка с нотой. */
    private static void apple(Canvas g, int x, int y, int s) {
        PlayerTheme.rrect(g, x, y, s, s, u(7, s), 0xFFFA2D48);
        PlayerTheme.rrect(g, x + u(5, s), y + u(13, s), u(10, s), u(9, s), u(3, s), 0xFFFC5C65);
        int stem = Math.max(1, u(1.8f, s));
        g.fill(x + u(13, s), y + u(5.5f, s), x + u(13, s) + stem, y + u(16, s), WHITE);
        g.fill(x + u(13, s), y + u(5.5f, s), x + u(18, s), y + u(5.5f, s) + stem, WHITE);
        g.fill(x + u(18, s) - stem, y + u(5.5f, s), x + u(18, s), y + u(9, s), WHITE);
        PlayerTheme.circle(g, x + u(11, s), y + u(16.5f, s), u(2.6f, s), WHITE);
    }

    /** Фиолетовая плитка со столбиками эквалайзера. */
    private static void deezer(Canvas g, int x, int y, int s) {
        PlayerTheme.rrect(g, x, y, s, s, u(7, s), 0xFFA238FF);
        int[] h = {4, 7, 10, 6, 8};
        int bw = Math.max(1, u(2.2f, s)), base = y + u(18, s);
        for (int i = 0; i < h.length; i++) {
            int bx = x + u(4.5f + i * 3.3f, s);
            g.fill(bx, base - u(h[i], s), bx + bw, base, WHITE);
        }
    }
}
