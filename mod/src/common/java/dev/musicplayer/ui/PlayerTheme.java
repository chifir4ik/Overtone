package dev.musicplayer.ui;

import dev.musicplayer.compat.Tex;
import dev.musicplayer.compat.Textures;
import dev.musicplayer.util.T;
import dev.musicplayer.compat.Canvas;
import dev.musicplayer.config.PlayerConfig;
import dev.musicplayer.controller.PlayerController;
import dev.musicplayer.hud.CoverArt;
import dev.musicplayer.model.Track;
import net.minecraft.client.gui.Font;

/**
 * Цвета и примитивы окон мода (плеер, настройки, обучение). Все цвета выводятся из одного акцента.
 * Иконки рисуются прямоугольниками — не зависят от шрифта и версии игры.
 */
final class PlayerTheme {
    final int accent, accentHover;
    /** Акцент для текста: тот же цвет, но осветлённый или затемнённый ровно настолько, чтобы читаться на фоне стиля. */
    final int accentInk;
    final int panelTop, panel2, fieldBg, trackBg, hover, rowCurrent, border, dim;
    final int radius;
    final int accentRgb;
    final PlayerConfig.Style style;
    /** Пиксельный стиль (палитра и баннер), null — стиль рисуется по-своему. */
    final Skin.Look look;
    /** Светлый стиль: тёмный текст без тени. */
    final boolean light;
    /** Подложка под строки настроек и текст подсказок поверх фона (0 — не нужна). */
    final int content;
    /** Цвет заголовка окна. */
    final int title;
    /** Тонкие разделители. */
    final int line;
    private final int text, textMid, textDim, onAccent, opacity;
    private final long key;

    /** Высота шапки окна: заголовок на py+9, линия под шапкой на py+24. */
    static final int HEAD = 25;

    /** Цвета текста текущего стиля (меняются вместе со стилем). */
    static int TEXT_MAIN = 0xFFFFFFFF;
    static int TEXT_MID = 0xFFB4B4C0;
    static int TEXT_DIM = 0xFF6E6E7C;
    /** Текст и значки поверх цвета акцента (на светлом акценте — тёмные). */
    static int ON_ACCENT = 0xFFFFFFFF;
    static int WARN = 0xFFE0AF68;

    private static PlayerTheme cached;

    private PlayerTheme(PlayerConfig pc, long key) {
        this.key = key;
        style = pc.style;
        look = Skin.look(style);
        int acc = pc.accentRgb() & 0xFFFFFF;
        if (style == PlayerConfig.Style.CUSTOM && CustomBg.ready()) acc = CustomBg.accent();
        accentRgb = acc;
        int bg = Math.round(pc.windowOpacity * 2.55f);
        opacity = bg;
        float k = pc.tint * 0.05f;
        accent = 0xFF000000 | accentRgb;
        accentHover = 0xFF000000 | mix(accentRgb, 0xFFFFFF, 0.15f);
        int rad = (pc.cornerRadius + 1) / 2;
        int c2, fld, trk, hov, row, edge, cont = 0, ttl = accent, ln = argb(0xFFFFFF, 18);
        int tMain = 0xFFFFFFFF, tMid = 0xFFB4B4C0, tDim = 0xFF6E6E7C;
        int top = 0x111115;
        boolean lt = false;
        if (look != null) {
            Skin.Look l = look;
            lt = l.light();
            c2 = argb(mix(l.top(), l.bottom(), 0.5f), lt ? 220 : 150);
            fld = 0xFF000000 | l.field(); trk = 0xFF000000 | l.track(); hov = 0xFF000000 | l.hover(); row = 0xFF000000 | l.row();
            edge = 0xFF000000 | l.outline();
            cont = lt ? argb(l.top(), 200) : argb(l.bottom(), 150);
            ttl = 0xFF000000 | l.title();
            ln = 0xFF000000 | l.outline();
            tMain = 0xFF000000 | l.text(); tMid = 0xFF000000 | l.mid(); tDim = 0xFF000000 | l.dim();
            top = l.top();
            rad = 0;
        } else switch (style) {
            case GLASS -> {
                c2 = argb(0x000000, 60); fld = argb(0x0A0A10, 150); trk = argb(0xFFFFFF, 34); hov = argb(0xFFFFFF, 64);
                row = argb(0xFFFFFF, 52); edge = argb(0xFFFFFF, 90); cont = argb(0x000000, 40); rad = Math.max(rad, 12);
                tMid = 0xFFE6E8F0; tDim = 0xFFA8ACBA; top = 0x2A2E3A; ttl = 0xFFFFFFFF; ln = argb(0xFFFFFF, 30);
            }
            case CYBER -> {
                c2 = argb(0x000000, 150); fld = 0xFF050508; trk = 0xFF15131F; hov = 0xFF2A2440; row = 0xFF231C38;
                edge = argb(accentRgb, 230); cont = argb(0x000000, 110); rad = 0;
                tMid = 0xFFB8C0D8; tDim = 0xFF6B7290; top = 0x0B0A12;
            }
            case SOVIET -> {
                c2 = argb(0xE4DFD3, 215); fld = 0xFFF4F1EA; trk = 0xFFCFC8B8; hov = 0xFFBDB4A0; row = 0xFFD9CDB5;
                edge = 0xFF161210; cont = argb(0xE9E4D8, 205); rad = 0; ttl = 0xFFF3E6C8; ln = argb(0x161210, 70);
                tMain = 0xFF161210; tMid = 0xFF4A443A; tDim = 0xFF7A7264; lt = true; top = 0xDCD6C8;
            }
            case CUSTOM -> {
                int base = CustomBg.base(), dark = mix(base, 0x000000, 0.6f);
                c2 = argb(dark, 150); fld = 0xFF000000 | mix(base, 0x000000, 0.78f);
                trk = argb(mix(base, 0x000000, 0.35f), 225); hov = argb(mix(base, 0xFFFFFF, 0.12f), 235);
                row = argb(mix(mix(base, 0x000000, 0.3f), accentRgb, 0.3f), 235);
                edge = argb(accentRgb, 170); cont = argb(dark, 150); rad = 0; ttl = 0xFF000000 | mix(accentRgb, 0xFFFFFF, 0.3f);
                tMid = 0xFFE0E0E8; tDim = 0xFFA6A6B2; top = dark;
            }
            default -> {
                c2 = argb(mix(0x08080A, accentRgb, k * 0.4f), bg); fld = 0xFF000000 | mix(0x09090C, accentRgb, k * 0.3f);
                trk = 0xFF000000 | mix(0x24242A, accentRgb, k * 0.5f); hov = 0xFF000000 | mix(0x303038, accentRgb, k * 0.5f + 0.08f);
                row = 0xFF000000 | mix(0x1A1A20, accentRgb, 0.3f); edge = argb(0xFFFFFF, 30);
                top = mix(0x111115, accentRgb, k * 0.6f);
            }
        }
        light = lt;
        panelTop = argb(top, Math.round(bg * 0.94f));
        panel2 = c2;
        fieldBg = fld;
        trackBg = trk;
        hover = hov;
        // выбранная строка подкрашивается акцентом (у светлых стилей — едва-едва, иначе тёмный текст не читается)
        rowCurrent = style == PlayerConfig.Style.CLASSIC ? row
                : (row & 0xFF000000) | mix(row, accentRgb, lt ? 0.12f : 0.25f);
        border = edge;
        content = cont;
        title = ttl;
        line = ln;
        // фоны, на которых бывает текст: окно, кнопка, она же под курсором, выбранная строка
        int[] under = {top, over(top, trk), over(top, hov), over(top, rowCurrent)};
        text = tMain;
        textMid = legible(tMid, 4.5f, lt, under);
        textDim = legible(tDim, 3f, lt, under);
        accentInk = legible(accent, 3.5f, lt, under);
        // у ВК акцентная кнопка всегда синяя, какой бы акцент ни выбрали
        onAccent = style == PlayerConfig.Style.VK ? 0xFFFFFFFF : on(accentRgb);
        dim = argb(0x000000, Math.round(pc.dim * 2.55f));
        radius = rad;
    }

    private static double linear(int c) {
        double v = (c & 255) / 255.0;
        return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    /** Контраст двух цветов по WCAG: 1 — одинаковые, 21 — чёрный на белом. */
    private static double contrast(int a, int b) {
        double la = 0.2126 * linear(a >> 16) + 0.7152 * linear(a >> 8) + 0.0722 * linear(a);
        double lb = 0.2126 * linear(b >> 16) + 0.7152 * linear(b >> 8) + 0.0722 * linear(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    /** Белый или почти чёрный текст — что читается на этом цвете. */
    static int on(int bg) { return contrast(bg, 0xFFFFFF) >= 3 ? 0xFFFFFFFF : 0xFF111111; }

    /** Текст поверх плашки цвета акцента с прозрачностью alpha. */
    int onTint(int alpha) { return on(mix(panelTop & 0xFFFFFF, accentRgb, alpha / 255f)); }

    /** Полупрозрачный цвет поверх фона. */
    private static int over(int bg, int argb) { return mix(bg, argb & 0xFFFFFF, (argb >>> 24) / 255f); }

    /** Сдвигает цвет к белому (у светлых стилей — к чёрному), пока контраст со всеми фонами не дотянет до min. */
    private static int legible(int argb, float min, boolean light, int... bgs) {
        int rgb = argb & 0xFFFFFF;
        for (int i = 0; i <= 20; i++) {
            int c = mix(rgb, light ? 0x000000 : 0xFFFFFF, i / 20f);
            boolean ok = true;
            for (int bg : bgs) ok &= contrast(c, bg) >= min;
            if (ok) return 0xFF000000 | c;
        }
        return light ? 0xFF000000 : 0xFFFFFFFF;
    }

    /** Тема пересобирается только при смене настроек, а не каждый кадр. */
    static PlayerTheme current() {
        PlayerConfig pc = PlayerConfig.get();
        boolean custom = pc.style == PlayerConfig.Style.CUSTOM && CustomBg.ready();
        long key = (pc.accentRgb() & 0xFFFFFFL) | (long) pc.tint << 24 | (long) pc.dim << 26
                | (long) pc.cornerRadius << 33 | (long) pc.windowOpacity << 38 | (long) pc.style.ordinal() << 46
                | (custom ? 1L << 53 | (long) (CustomBg.base() ^ CustomBg.accent() * 31) << 54 : 0L);
        if (cached == null || cached.key != key) cached = new PlayerTheme(pc, key);
        PlayerTheme t = cached;
        TEXT_MAIN = t.text; TEXT_MID = t.textMid; TEXT_DIM = t.textDim; ON_ACCENT = t.onAccent;
        WARN = t.light ? 0xFF8A5200 : 0xFFE0AF68;
        Canvas.uiShadow = !t.light;
        return t;
    }

    /** Мелкие элементы скругляются не сильнее окна, но хотя бы на 3 px; в пиксельных стилях всё угловатое. */
    private static int small(int r) {
        PlayerTheme t = current();
        if (t.radius == 0 && t.style != PlayerConfig.Style.CLASSIC) return 0;
        return Math.min(r, Math.max(3, Math.min(t.radius, 6)));
    }

    /** Верх последнего большого окна: кнопки в полосе его шапки рисуются как часть шапки (ссылки ВК, серая панель Веб 1.0). */
    private static int headTop = Integer.MIN_VALUE;

    private boolean is(PlayerConfig.Style s) { return style == s; }

    void window(Canvas g, int x, int y, int w, int h) {
        if (w >= 300) { headTop = y; Skin.pending = new int[]{x, y, w, h}; }
        switch (style) {
            case CLASSIC -> {
                Shapes.shadow(g, x + 2, y, w, h, radius, 3, argb(0x000000, (panelTop >>> 24) / 3));
                Shapes.fill(g, x, y, w, h, radius, panelTop);
                Shapes.ring(g, x, y, w, h, radius, border);
                // светлая линия по верхнему краю: панель читается как объёмная, как кнопки самой игры
                g.fill(x + radius + 1, y + 1, x + w - radius - 1, y + 2, argb(0xFFFFFF, 14));
            }
            case GLASS -> glass(g, x, y, w, h);
            case CYBER -> {
                Shapes.shadow(g, x + 2, y, w, h, 0, 3, argb(0x000000, opacity / 3));
                float unit = (float) net.minecraft.client.Minecraft.getInstance().getWindow().getGuiScale();
                if (!Backdrop.draw(g, style, x, y, w, h, 0, accentRgb, false, unit, argb(0xFFFFFF, opacity))) {
                    Shapes.vgrad(g, x, y, w, h, 0, argb(0x07070D, opacity), argb(0x0E0B1A, opacity));
                    Shapes.ring(g, x, y, w, h, 0, border);
                }
                int ly = y + 2 + (int) ((System.currentTimeMillis() / 16) % Math.max(1, h - 4));
                g.fill(x + 2, ly, x + w - 2, ly + 1, argb(accentRgb, 26));
            }
            case SOVIET -> soviet(g, x, y, w, h);
            case CUSTOM -> custom(g, x, y, w, h);
            case CRT -> crt(g, x, y, w, h);
            case VK -> vk(g, x, y, w, h);
            default -> pixel(g, x, y, w, h);
        }
    }

    // ------------------------------------------------------------------------------------------------- стили

    /** Жидкое стекло: матовая полупрозрачная плита, мягкая тень, тонкий светлый кант и блик по верхней кромке. */
    private void glass(Canvas g, int x, int y, int w, int h) {
        int r = radius;
        Shapes.shadow(g, x + 1, y + 3, w, h, r, 4, argb(0x000000, 40));
        Shapes.fill(g, x, y, w, h, r, argb(0x14161E, opacity * 45 / 100));
        Shapes.vgrad(g, x, y, w, h, r, argb(0xFFFFFF, 30 + opacity / 12), argb(0xFFFFFF, 10 + opacity / 24));
        Shapes.ring(g, x, y, w, h, r, argb(0xFFFFFF, 64));
        g.fill(x + r, y + 1, x + w - r, y + 2, argb(0xFFFFFF, 96));
        g.fill(x + r, y + h - 2, x + w - r, y + h - 1, argb(0x000000, 30));
    }

    /** Советский брутализм: бетонная плита, швы опалубки, красная шапка с чёрной плашкой, заклёпки, тяжёлая рамка. */
    private void soviet(Canvas g, int x, int y, int w, int h) {
        g.fill(x + 4, y + 4, x + w + 4, y + h + 4, argb(0x000000, 170));
        g.fill(x, y, x + w, y + h, argb(0xDCD6C8, opacity));
        for (int sx = x + 96; sx < x + w - 20; sx += 96) g.fill(sx, y + HEAD, sx + 1, y + h - 3, argb(0x000000, 26));
        g.fill(x + 3, y + HEAD + (h - HEAD) / 2, x + w - 3, y + HEAD + (h - HEAD) / 2 + 1, argb(0x000000, 18));
        for (int i = 0; i < 9; i++) {
            int bx = x + 6 + (int) (hash(i * 3 + w) * (w - 40)), by = y + HEAD + 4 + (int) (hash(i * 7 + h) * (h - HEAD - 16));
            g.fill(bx, by, bx + 8 + (int) (hash(i + 99) * 22), by + 2 + i % 3, argb(0x000000, 10));
        }
        g.fill(x, y, x + w, y + HEAD, 0xFFC8231B);
        int plate = Math.max(70, Math.min(130, w / 4));
        g.fill(x, y, x + plate, y + HEAD, 0xFF161210);
        g.fill(x + plate, y + HEAD - 4, x + w, y + HEAD - 3, 0xFF8E1712);
        for (int rx = x + plate + 8; rx < x + w - 6; rx += 22) g.fill(rx, y + 3, rx + 2, y + 5, 0xFF7A120E);
        g.fill(x, y + HEAD - 1, x + w, y + HEAD, 0xFF161210);
        g.fill(x, y, x + w, y + 3, 0xFF161210);
        g.fill(x, y + h - 3, x + w, y + h, 0xFF161210);
        g.fill(x, y, x + 3, y + h, 0xFF161210);
        g.fill(x + w - 3, y, x + w, y + h, 0xFF161210);
    }

    /** Своя картинка: сама картинка, затемнение по прозрачности окна, рамка цвета картинки. */
    private void custom(Canvas g, int x, int y, int w, int h) {
        g.fill(x + 2, y + 2, x + w + 2, y + h + 2, argb(0x000000, 90));
        int base = CustomBg.base();
        if (!CustomBg.draw(g, x, y, w, h, 255)) g.fill(x, y, x + w, y + h, 0xFF000000 | mix(base, 0x000000, 0.5f));
        g.fill(x, y, x + w, y + h, argb(mix(base, 0x000000, 0.65f), opacity * 60 / 100));
        g.fill(x, y, x + w, y + HEAD, argb(0x000000, 60));
        Skin.frame(g, x, y, w, h, argb(0x000000, 200), argb(mix(accentRgb, 0xFFFFFF, 0.2f), 220), argb(mix(accentRgb, 0x000000, 0.5f), 220));
    }

    /**
     * Старый монитор: чёрно-зелёный экран в выпуклом кинескопе. Кромка экрана выгнута наружу (по центру сторон
     * на пару пикселей), углы скруглены, вокруг — зелёное свечение; развёртка и виньетка ложатся поверх всего окна.
     */
    private void crt(Canvas g, int x, int y, int w, int h) {
        int gl = 0x5CE09A;
        for (int i = 3; i >= 1; i--) bulge(g, x - 3 - i * 2, y - 3 - i * 2, w + 6 + i * 4, h + 6 + i * 4, 18 + i, i * 3, argb(gl, 10 + (3 - i) * 8));
        bulge(g, x - 3, y - 3, w + 6, h + 6, 16, 4, 0xFF050806);
        bulge(g, x, y, w, h, 12, 2, argb(0x07130C, Math.max(opacity, 215)));
        bulgeRing(g, x, y, w, h, 12, 2, argb(gl, 150));
        g.fill(x + 8, y + HEAD, x + w - 8, y + HEAD + 1, argb(gl, 110));
    }

    /** Выпуклый прямоугольник: стороны выгнуты наружу на {@code bow} пикселей к середине, углы скруглены. */
    private static void bulge(Canvas g, int x, int y, int w, int h, int r, int bow, int c) {
        g.fill(x + r, y + r, x + w - r, y + h - r, c);
        // куски стороны с одинаковым выгибом сливаются: выгибов всего пара десятков, а не по куску на 4 пикселя
        for (int sx = x + r; sx < x + w - r; ) {
            int o = bowAt(bow, sx - x, w), e = sx + 4;
            while (e < x + w - r && bowAt(bow, e - x, w) == o) e += 4;
            e = Math.min(e, x + w - r);
            g.fill(sx, y - o, e, y + r, c);
            g.fill(sx, y + h - r, e, y + h + o, c);
            sx = e;
        }
        for (int sy = y + r; sy < y + h - r; ) {
            int o = bowAt(bow * 0.6f, sy - y, h), e = sy + 4;
            while (e < y + h - r && bowAt(bow * 0.6f, e - y, h) == o) e += 4;
            e = Math.min(e, y + h - r);
            g.fill(x - o, sy, x + r, e, c);
            g.fill(x + w - r, sy, x + w + o, e, c);
            sy = e;
        }
        for (int i = 0; i < r; i++) {
            int d = r - (int) Math.round(Math.sqrt(r * r - (r - i - 0.5) * (r - i - 0.5)));
            g.fill(x + d, y + i, x + r, y + i + 1, c);
            g.fill(x + w - r, y + i, x + w - d, y + i + 1, c);
            g.fill(x + d, y + h - 1 - i, x + r, y + h - i, c);
            g.fill(x + w - r, y + h - 1 - i, x + w - d, y + h - i, c);
        }
    }

    /** Насколько сторона выгнута в точке at из len. */
    private static int bowAt(float bow, int at, int len) { return Math.round(bow * (float) Math.sin(Math.PI * at / len)); }

    /** Кромка выпуклого прямоугольника в один пиксель. */
    private static void bulgeRing(Canvas g, int x, int y, int w, int h, int r, int bow, int c) {
        for (int sx = x + r; sx < x + w - r; ) {
            int o = bowAt(bow, sx - x, w), e = sx + 4;
            while (e < x + w - r && bowAt(bow, e - x, w) == o) e += 4;
            e = Math.min(e, x + w - r);
            g.fill(sx, y - o, e, y - o + 1, c);
            g.fill(sx, y + h + o - 1, e, y + h + o, c);
            sx = e;
        }
        for (int sy = y + r; sy < y + h - r; ) {
            int o = bowAt(bow * 0.6f, sy - y, h), e = sy + 4;
            while (e < y + h - r && bowAt(bow * 0.6f, e - y, h) == o) e += 4;
            e = Math.min(e, y + h - r);
            g.fill(x - o, sy, x - o + 1, e, c);
            g.fill(x + w + o - 1, sy, x + w + o, e, c);
            sy = e;
        }
        int pd = r;
        for (int i = 0; i < r; i++) {
            int d = r - (int) Math.round(Math.sqrt(r * r - (r - i - 0.5) * (r - i - 0.5)));
            int a = Math.min(d, pd), b = Math.max(d, pd) + 1;
            g.fill(x + a, y + i, x + b, y + i + 1, c);
            g.fill(x + w - b, y + i, x + w - a, y + i + 1, c);
            g.fill(x + a, y + h - 1 - i, x + b, y + h - i, c);
            g.fill(x + w - b, y + h - 1 - i, x + w - a, y + h - i, c);
            pd = d;
        }
    }

    /** Старый ВК: светло-серое окно, синяя шапка с логотипом, белые колонки с тонкой серой рамкой. */
    private void vk(Canvas g, int x, int y, int w, int h) {
        Shapes.shadow(g, x + 1, y + 2, w, h, 2, 4, argb(0x000000, 50));
        g.fill(x, y, x + w, y + h, argb(0xEDEEF0, Math.max(opacity, 225)));
        g.fill(x, y, x + w, y + HEAD - 1, 0xFF4A76A8);
        g.fill(x, y + HEAD - 2, x + w, y + HEAD - 1, 0xFF3D6898);
        Shapes.ring(g, x, y, w, h, 0, 0xFFB6C3D1);
    }

    /** Пиксельный стиль: картинка на всё окно, шапка, рамка и маленькая живая деталь. */
    private void pixel(Canvas g, int x, int y, int w, int h) {
        Skin.Look l = look;
        int ol = 0xFF000000 | l.outline();
        if (is(PlayerConfig.Style.PUMPCAT)) cat(g, x, y, w, h, true);
        if (is(PlayerConfig.Style.PROGRAM)) g.fill(x + 3, y + 3, x + w + 3, y + h + 3, 0xFF000000 | mix(accentRgb, 0x000000, 0.35f));
        else g.fill(x + 3, y + 3, x + w + 3, y + h + 3, argb(0x000000, 60 + opacity / 4));
        int bx = x + 2, by = y + HEAD, bw = w - 4, bh = h - HEAD - 2;
        Skin.Img im = Skin.img(l.head(), accentRgb);
        if (im != null) {
            Skin.cover(g, im, bx, by, bw, bh, argb(0xFFFFFF, Math.max(opacity, 160)));
            if (!l.light()) g.fill(bx, by, bx + bw, by + bh, argb(l.bottom(), opacity * 30 / 100));
        } else {
            Skin.bands(g, bx, by, bw, bh, l.top(), l.bottom(), opacity, 6);
            if (is(PlayerConfig.Style.WEB)) webStars(g, bx, by, bw, bh);
            if (is(PlayerConfig.Style.CASINO)) felt(g, bx, by, bw, bh);
        }
        head(g, x + 2, y + 2, w - 4, HEAD - 2);
        g.fill(x + 2, y + HEAD - 1, x + w - 2, y + HEAD, ol);
        Skin.frame(g, x, y, w, h, ol, 0xFF000000 | l.hi(), 0xFF000000 | l.lo());
        if (is(PlayerConfig.Style.AERO)) Shapes.ring(g, x + 2, y + HEAD, w - 4, h - HEAD - 2, 0, 0xFF2A64E0);
        deco(g, x, y, w, h);
    }

    /** Шапка окна в духе стиля. */
    private void head(Canvas g, int x, int y, int w, int h) {
        Skin.Look l = look;
        switch (style) {
            case AERO -> {
                // синяя шапка окна как на примере: светлая кромка, насыщенная середина, тёмный низ
                Skin.bands(g, x, y, w, h, 0x3D95FF, 0x0050D8, 255, 4);
                g.fill(x, y, x + w, y + 1, 0xFF8CC0FF);
                g.fill(x, y + h - 2, x + w, y + h, 0xFF0040B0);
            }
            case RAIN -> {
                Skin.bands(g, x, y, w, h, 0x7A9CC4, 0x56769E, 255, 3);
                g.fill(x, y, x + w, y + 1, 0xFFA8C4E4);
            }
            case CHERRY -> {
                Skin.bands(g, x, y, w, h, 0xC25A8E, 0x8E3468, 255, 3);
                g.fill(x, y, x + w, y + 1, 0xFFFCCBE7);
                for (int i = 0, px = x + w / 3; px < x + w - 120; px += 26, i++) blossom(g, px, y + 4 + (i % 2) * 8);
            }
            case WEB -> {
                g.fill(x, y, x + w, y + h, 0xFFDEDEDE);
                g.fill(x, y, x + w, y + 1, 0xFFFFFFFF);
                g.fill(x, y + h - 2, x + w, y + h, 0xFF9A9A9A);
            }
            case VK -> { }
            case CASINO -> {
                Skin.bands(g, x, y, w, h, 0x7A0A28, 0x3A0012, 255, 3);
                int tick = (int) (System.currentTimeMillis() / 160);
                for (int bx = x + 4, i = 0; bx < x + w - 3; bx += 8, i++)
                    g.fill(bx, y + h - 4, bx + 2, y + h - 2, (i + tick) % 3 == 0 ? 0xFFFFF6D0 : 0xFFB8860B);
            }
            case PROGRAM -> {
                g.fill(x, y, x + w, y + h, 0xFFE1D5B6);
                g.fill(x, y, x + w, y + 1, 0xFFF4EEDC);
                g.fill(x, y + h - 1, x + w, y + h, 0xFF32322F);
                grip(g, x + w * 45 / 100, y + 6, w * 15 / 100, h - 11, 0xFF8C8574);
            }
            case PUMPCAT -> {
                Skin.bands(g, x, y, w, h, 0x550055, 0x1C001C, 255, 4);
                float t = secs();
                for (int i = 0; i < 9; i++) {
                    float a = 0.5f + 0.5f * (float) Math.sin(t * 2f + i * 1.9f);
                    int sx = x + w / 3 + (int) (hash(i * 13 + w) * (w / 3)), sy = y + 3 + (int) (hash(i * 5) * (h - 7));
                    plus(g, sx, sy, argb(0xFF60E4, Math.round(220 * a)));
                }
            }
            case WINTER -> {
                Skin.bands(g, x, y, w, h, 0x0F5E2A, 0x0A3E1C, 255, 3);
                float t = secs();
                int[] bulbs = {0xFF4A4A, 0xFFD54A, 0x4AFF7A, 0x4AB8FF};
                for (int bx = x + 10, i = 0; bx < x + w - 6; bx += 14, i++) {
                    boolean on = ((i + (int) (t * 2.5f)) % 3) != 0;
                    g.fill(bx, y + h - 5, bx + 3, y + h - 1, argb(bulbs[i % 4], on ? 255 : 90));
                }
            }
            case GTA -> {
                Skin.bands(g, x, y, w, h, 0x2A0060, 0x11002F, 255, 3);
                g.fill(x, y + h - 2, x + w, y + h - 1, 0xFFFF2C9C);
                g.fill(x, y + h - 1, x + w, y + h, 0xFF48E0FF);
            }
            case CRT -> { }
            default -> {
                Skin.bands(g, x, y, w, h, mix(l.lo(), 0x000000, 0.1f), l.bottom(), 255, 3);
                g.fill(x, y, x + w, y + 1, argb(l.hi(), 90));
            }
        }
    }

    /** Сукно игрового стола: пиксельные ромбы в шахматку и золотая нитка по краю. */
    /** Плитка сукна с ромбиками (период узора 24 по обеим осям), запекается один раз. */
    private static final int FELT_TILE = 192;
    private static Tex feltTex;

    /**
     * Зелёное сукно казино: ромбики по всему окну. Раньше каждый ромбик был пятью заливками, и на большом окне
     * (масштаб ×1) это были десятки тысяч прямоугольников за кадр: FPS падал с 200 до 20. Теперь узор запечён
     * в плитку, и на всё окно уходит несколько блитов.
     */
    private void felt(Canvas g, int x, int y, int w, int h) {
        if (feltTex == null) {
            int[] px = new int[FELT_TILE * FELT_TILE];
            int c = argb(0xB8860B, 46);
            for (int ry = 0, row = 0; ry < FELT_TILE; ry += 12, row++)
                for (int rx = (row % 2) * 12; rx < FELT_TILE; rx += 24) {
                    int[][] runs = {{2, 0, 1}, {1, 1, 3}, {0, 2, 5}, {1, 3, 3}, {2, 4, 1}};   // dx, dy, длина
                    for (int[] r : runs) for (int i = 0; i < r[2]; i++) px[(ry + r[1]) * FELT_TILE + rx + r[0] + i] = c;
                }
            feltTex = Textures.upload("skin/felt", px, FELT_TILE);
        }
        // только целые ромбики: начала их стоят через 12 и не дальше, чем раньше рисовал цикл
        int fx = x + 8, fy = y + 8, fw = (w - 17) / 12 * 12 + 5, fh = (h - 15) / 12 * 12 + 5;
        if (feltTex != null && fw > 0 && fh > 0) {
            int tint = argb(0xFFFFFF, opacity);
            for (int ty = 0; ty < fh; ty += FELT_TILE)
                for (int tx = 0; tx < fw; tx += FELT_TILE) {
                    int cw = Math.min(FELT_TILE, fw - tx), ch = Math.min(FELT_TILE, fh - ty);
                    g.blit(feltTex, fx + tx, fy + ty, cw, ch, 0, 0, cw, ch, FELT_TILE, tint);
                }
        }
        Shapes.ring(g, x + 3, y + 3, w - 6, h - 6, 0, argb(0xB8860B, pa(110)));
    }

    /** Цветок сакуры из пяти квадратиков. */
    private static void blossom(Canvas g, int x, int y) {
        g.fill(x + 1, y, x + 3, y + 1, 0xFFFCCBE7);
        g.fill(x, y + 1, x + 4, y + 3, 0xFFF29CC8);
        g.fill(x + 1, y + 3, x + 3, y + 4, 0xFFFCCBE7);
        g.fill(x + 1, y + 1, x + 3, y + 3, 0xFFFFE6F2);
    }

    /** Рифлёная «ручка» окна: шахматка точек, как на примере ретро-ОС. */
    private static void grip(Canvas g, int x, int y, int w, int h, int c) {
        for (int gy = y; gy < y + h; gy += 2) for (int gx = x + (gy - y) % 4 / 2 * 2; gx < x + w; gx += 4) g.fill(gx, gy, gx + 1, gy + 1, c);
    }

    /** Звёздное небо Веб 1.0: полосы уже нарисованы, сверху пиксельные звёзды и крестики. */
    private void webStars(Canvas g, int x, int y, int w, int h) {
        float t = secs();
        for (int i = 0; i < 46; i++) {
            int sx = x + 6 + (int) (hash(i * 7 + 1) * (w - 12)), sy = y + 6 + (int) (hash(i * 11 + 5) * (h - 12));
            int c = argb(i % 3 == 0 ? 0x8A9CFF : 0x5A6FE0, pa(i % 5 == 0 ? Math.round(150 + 100 * (float) Math.sin(t * 2 + i)) : 200));
            if (i % 4 == 0) {
                g.fill(sx - 2, sy, sx + 3, sy + 1, c); g.fill(sx, sy - 2, sx + 1, sy + 3, c);
            } else {
                g.fill(sx - 1, sy, sx + 2, sy + 2, c); g.fill(sx, sy - 1, sx + 1, sy, c); g.fill(sx - 2, sy + 2, sx - 1, sy + 3, c); g.fill(sx + 2, sy + 2, sx + 3, sy + 3, c);
            }
        }
    }

    private static float secs() { return (System.nanoTime() % 3_600_000_000_000L) / 1e9f; }

    /** Псевдослучайное число 0..1 по номеру: детали стоят на одних и тех же местах. */
    private static float hash(int n) {
        int v = n * 0x27D4EB2D;
        v ^= v >>> 15;
        v *= 0x165667B1;
        v ^= v >>> 13;
        return (v & 0xFFFF) / 65535f;
    }

    /** Пиксельная звёздочка «плюсом». */
    private static void plus(Canvas g, int x, int y, int c) {
        g.fill(x - 1, y, x + 2, y + 1, c);
        g.fill(x, y - 1, x + 1, y + 2, c);
    }

    private int pa(int alpha) { return alpha * opacity / 255; }

    /** Живая часть стиля за содержимым окна: дождь, лепестки, снег, лампочки — десятки прямоугольников. */
    private void deco(Canvas g, int x, int y, int w, int h) {
        float t = secs();
        int bx = x + 3, by = y + HEAD + 1, bw = w - 6, bh = h - HEAD - 4;
        switch (style) {
            case AERO, SUNSET, GTA -> {
                for (int i = 0; i < 7; i++) {
                    float a = (float) Math.sin(t * 1.3f + i * 2.4f);
                    if (a <= 0) continue;
                    int sx = bx + 4 + (int) (hash(i * 31 + 7) * (bw - 8)), sy = by + 4 + (int) (hash(i * 17 + 3) * (bh * 0.45f));
                    plus(g, sx, sy, argb(0xFFFFFF, Math.round(230 * a)));
                }
            }
            case RAIN -> {
                for (int i = 0; i < 34; i++) {
                    float sp = 0.55f + hash(i) * 0.5f;
                    float ph = (t * sp + hash(i * 7)) % 1f;
                    int rx = bx + (int) (hash(i * 13 + 1) * bw), ry = by + (int) (ph * (bh - 6));
                    g.fill(rx, ry, rx + 1, ry + 6, argb(0xC8E0E6, 120));
                }
            }
            case CHERRY -> {
                for (int i = 0; i < 12; i++) {
                    float ph = (t / (9f + i % 4 * 2f) + hash(i * 3)) % 1f;
                    int px = bx + (int) ((hash(i * 11) * 0.85f + ph * 0.15f) * bw + (float) Math.sin(t * 1.2f + i) * 6f);
                    int py = by + (int) (ph * (bh - 3));
                    int c = argb(i % 2 == 0 ? 0xFFB7DA : 0xF78CC4, 230);
                    g.fill(px, py, px + 2, py + 2, c);
                    g.fill(px + (((int) (t * 3 + i)) % 2 == 0 ? 2 : -1), py + 1, px + (((int) (t * 3 + i)) % 2 == 0 ? 3 : 0), py + 2, c);
                }
            }
            case WINTER -> {
                for (int i = 0; i < 26; i++) {
                    float ph = (t / (10f + hash(i) * 6f) + hash(i * 5)) % 1f;
                    int sx = bx + (int) (hash(i * 9 + 2) * bw + (float) Math.sin(t + i) * 4f), sy = by + (int) (ph * (bh - 2));
                    int s = i % 3 == 0 ? 2 : 1;
                    g.fill(sx, sy, sx + s, sy + s, argb(0xFFFFFF, 220));
                }
            }
            case FOREST -> {
                for (int i = 0; i < 8; i++) {
                    float glow = 0.5f + 0.5f * (float) Math.sin(t * 2.2f + i * 1.3f);
                    int fx = bx + (int) (bw * (0.08f + hash(i * 3) * 0.84f) + Math.sin(t * 0.5f + i * 1.7f) * 12f);
                    int fy = by + (int) (bh * (0.45f + hash(i * 7) * 0.5f) + Math.cos(t * 0.7f + i) * 6f);
                    g.fill(fx - 1, fy - 1, fx + 2, fy + 2, argb(0xD8F27A, Math.round(60 * glow)));
                    g.fill(fx, fy, fx + 1, fy + 1, argb(0xF4FFB0, Math.round(255 * glow)));
                }
            }
            case GRAVE -> {
                for (int i = 0; i < 3; i++) {
                    int fw = bw / 3, span = bw + fw;
                    int fx = bx - fw + (int) ((t * (6 + i * 3) + hash(i) * span) % span);
                    int fy = by + bh - 16 - i * 10;
                    int a0 = Math.max(bx, fx), a1 = Math.min(bx + bw, fx + fw);
                    if (a1 > a0) g.fill(a0, fy, a1, fy + 6, argb(0xC8D0DA, 22));
                }
            }
            case GLOOM -> {
                // иней по кромке окна
                for (int fx = x + 3, i = 0; fx < x + w - 3; fx += 3, i++) {
                    int up = 1 + (int) (hash(i) * 4), dn = 1 + (int) (hash(i + 500) * 3);
                    g.fill(fx, y - up, fx + 2, y, 0xFF8A95B2);
                    g.fill(fx, y - up, fx + 1, y - up + 1, 0xFFDDE5FA);
                    g.fill(fx, y + h, fx + 2, y + h + dn, 0xFF8A95B2);
                }
                for (int fy = y + 3, i = 0; fy < y + h - 3; fy += 3, i++) {
                    int l = 1 + (int) (hash(i + 900) * 3), r = 1 + (int) (hash(i + 1300) * 3);
                    g.fill(x - l, fy, x, fy + 2, 0xFF8A95B2);
                    g.fill(x + w, fy, x + w + r, fy + 2, 0xFF8A95B2);
                }
            }
            case MONSTER -> {
                int c = argb(0x2AFF00, Math.round(140 + 80 * (float) Math.sin(t * 2f)));
                int[][] corners = {{x + 4, y + HEAD + 3, 1, 1}, {x + w - 5, y + HEAD + 3, -1, 1}, {x + 4, y + h - 5, 1, -1}, {x + w - 5, y + h - 5, -1, -1}};
                for (int[] k : corners) {
                    g.fill(Math.min(k[0], k[0] + k[2] * 10), k[1], Math.max(k[0] + 1, k[0] + k[2] * 10 + 1), k[1] + 1, c);
                    g.fill(k[0], Math.min(k[1], k[1] + k[3] * 10), k[0] + 1, Math.max(k[1] + 1, k[1] + k[3] * 10 + 1), c);
                    g.fill(k[0] + k[2] * 3, k[1] + k[3] * 3, k[0] + k[2] * 3 + 2, k[1] + k[3] * 3 + 2, c);
                }
            }
            case CASINO -> {
                int tick = (int) (System.currentTimeMillis() / (Slots.winning() ? 60 : 140));
                int i = 0;
                for (int px = x + 4; px < x + w - 4; px += 10, i++) {
                    int c = (i + tick) % 3 == 0 ? 0xFFFFF6D0 : 0xFF8A5A00;
                    g.fill(px, y + h - 2, px + 2, y + h, c);
                    g.fill(px, y, px + 2, y + 2, ((i + tick + 1) % 3 == 0) ? 0xFFFFF6D0 : 0xFF8A5A00);
                }
                for (int py = y + HEAD + 4; py < y + h - 4; py += 10, i++) {
                    int c = (i + tick) % 3 == 0 ? 0xFFFFF6D0 : 0xFF8A5A00;
                    g.fill(x, py, x + 2, py + 2, c);
                    g.fill(x + w - 2, py, x + w, py + 2, c);
                }
                if (w >= 300) Slots.draw(g, x, y, w, accentRgb, tick);
            }
            default -> { }
        }
    }

    // --------------------------------------------------------------------------------- части окна плеера

    /** Колонка со списком. */
    static final int P_LIST = 0;
    /** Правая колонка: обложка, текст, управление. */
    static final int P_MAIN = 1;
    /** Окошко с текстом песни. */
    static final int P_LYRICS = 2;

    /** Подложка части окна в духе стиля: вложенные окошки, рамки люминофора, белые блоки ВК. */
    void panel(Canvas g, int x, int y, int w, int h, int kind) {
        if (w <= 4 || h <= 4) return;
        switch (style) {
            case CLASSIC, GLASS, CYBER -> {
                if (kind == P_LIST) rrect(g, x, y, w, h, Math.max(0, radius - 2), panel2);
                else if (kind == P_LYRICS) rrect(g, x, y, w, h, 4, argb(panel2, 150));
            }
            case VK -> {
                if (kind == P_LYRICS) { g.fill(x, y, x + w, y + h, 0xFFF5F7FA); Shapes.ring(g, x, y, w, h, 0, 0xFFDCE1E6); }
                else { g.fill(x, y, x + w, y + h, 0xFFFFFFFF); Shapes.ring(g, x, y, w, h, 0, 0xFFDCE1E6); }
            }
            case CRT -> {
                int gl = 0x5CE09A;
                if (kind == P_LYRICS) g.fill(x, y, x + w, y + h, argb(0x000000, 70));
                Shapes.ring(g, x, y, w, h, 0, argb(gl, kind == P_LYRICS ? 90 : 120));
            }
            case SOVIET -> {
                g.fill(x + 2, y + 2, x + w + 2, y + h + 2, 0x66161210);
                g.fill(x, y, x + w, y + h, kind == P_LYRICS ? 0xFFF4F1EA : 0xFFE4DFD3);
                Shapes.ring(g, x, y, w, h, 0, 0xFF161210);
                if (kind != P_LYRICS) g.fill(x, y, x + w, y + 3, 0xFFC8231B);
            }
            case CUSTOM -> {
                g.fill(x, y, x + w, y + h, argb(mix(CustomBg.base(), 0x000000, 0.7f), kind == P_LYRICS ? 120 : 150));
                Shapes.ring(g, x, y, w, h, 0, argb(accentRgb, 120));
            }
            default -> pixelPanel(g, x, y, w, h, kind);
        }
    }

    /** Вложенное пиксельное окошко: полупрозрачное тело, рамка с фаской, у некоторых стилей — полоса заголовка. */
    private void pixelPanel(Canvas g, int x, int y, int w, int h, int kind) {
        Skin.Look l = look;
        int ol = 0xFF000000 | l.outline();
        if (kind == P_LYRICS) {
            // утопленное окошко: тёмная кромка сверху-слева, светлая снизу-справа
            g.fill(x, y, x + w, y + h, l.light() ? argb(0xFFFFFF, 170) : argb(l.bottom(), 175));
            g.fill(x, y, x + w, y + 1, argb(0x000000, 90));
            g.fill(x, y, x + 1, y + h, argb(0x000000, 90));
            g.fill(x, y + h - 1, x + w, y + h, argb(l.hi(), 110));
            g.fill(x + w - 1, y, x + w, y + h, argb(l.hi(), 110));
            return;
        }
        // сквозь колонки видна сцена стиля: список плотнее (его читают), правая колонка почти прозрачная
        int body = l.light() ? argb(0xF4EEDC, 245)
                : argb(l.bottom(), kind == P_LIST ? Math.min(200, 90 + opacity / 3) : Math.min(120, 30 + opacity / 4));
        if (is(PlayerConfig.Style.PROGRAM)) g.fill(x + 2, y + 2, x + w + 2, y + h + 2, 0xFF32322F);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, body);
        // под ползунком и кнопками управления сцена притушена, чтобы кнопки читались
        if (kind == P_MAIN && !l.light() && h > 120) g.fill(x + 1, y + h - 66, x + w - 1, y + h - 1, argb(l.bottom(), 120));
        Skin.frame(g, x, y, w, h, ol, argb(l.hi(), 200), argb(l.lo(), 220));
        // полоса заголовка вложенного окна, как на примерах (6 px: выше начинается содержимое)
        int bar = 6;
        switch (style) {
            case AERO -> { Skin.bands(g, x + 1, y + 1, w - 2, bar, 0x3D95FF, 0x0050D8, 255, 2); winButtons(g, x + w - 4, y + 1, 0xFF0B2F86, true); }
            case RAIN -> { g.fill(x + 1, y + 1, x + w - 1, y + 1 + bar, 0xFF5D7FA8); winButtons(g, x + w - 4, y + 1, 0xFF2A3E58, false); }
            case PROGRAM -> {
                g.fill(x + 1, y + 1, x + w - 1, y + 1 + bar, 0xFFE1D5B6);
                g.fill(x + 1, y + 1 + bar, x + w - 1, y + 2 + bar, 0xFF32322F);
                for (int i = 0; i < 2; i++) Shapes.ring(g, x + 3 + i * 7, y + 1, 6, 6, 0, 0xFF32322F);
                g.fill(x + 4, y + 2, x + 8, y + 3, 0xFF32322F);
                grip(g, x + w - 22, y + 2, 18, 4, 0xFF8C8574);
            }
            case WEB -> {
                g.fill(x + 1, y + 1, x + w - 1, y + 1 + bar, 0xFFDEDEDE);
                g.fill(x + 3, y + 2, x + 7, y + 6, 0xFFE81818); g.fill(x + 9, y + 2, x + 13, y + 6, 0xFFE8A800); g.fill(x + 15, y + 2, x + 19, y + 6, 0xFF18C818);
            }
            case GLOOM -> {
                // уголки-скобки, как у окошек на примере
                int c = 0xFFDDE5FA;
                g.fill(x, y, x + 6, y + 2, c); g.fill(x, y, x + 2, y + 6, c);
                g.fill(x + w - 6, y, x + w, y + 2, c); g.fill(x + w - 2, y, x + w, y + 6, c);
                g.fill(x, y + h - 2, x + 6, y + h, c); g.fill(x, y + h - 6, x + 2, y + h, c);
                g.fill(x + w - 6, y + h - 2, x + w, y + h, c); g.fill(x + w - 2, y + h - 6, x + w, y + h, c);
            }
            case CASINO -> Shapes.ring(g, x + 2, y + 2, w - 4, h - 4, 0, 0xFFB8860B);
            default -> { }
        }
    }

    /** Кнопки окна «свернуть, развернуть, закрыть» в полосе заголовка вложенного окна (правый край — rx). */
    private static void winButtons(Canvas g, int rx, int y, int edge, boolean red) {
        for (int i = 0; i < 3; i++) {
            int bx = rx - 6 - i * 7;
            g.fill(bx, y, bx + 6, y + 6, i == 0 && red ? 0xFFE04A30 : 0xFFDDE8F8);
            Shapes.ring(g, bx, y, 6, 6, 0, edge);
        }
    }

    /** Эффекты поверх всего окна: развёртка и виньетка монитора, кот, держащий плеер лапами. */
    void overlay(Canvas g, int x, int y, int w, int h) {
        switch (style) {
            case CRT -> {
                for (int sy = y; sy < y + h; sy += 2) g.fill(x + 1, sy, x + w - 1, sy + 1, argb(0x000000, 52));
                int ry = y + (int) ((System.currentTimeMillis() / 22) % Math.max(1, h));
                g.fill(x + 2, ry, x + w - 2, Math.min(y + h, ry + 3), argb(0x9CF0C0, 12));
                // виньетка: края кинескопа темнее, середина светится
                for (int i = 0; i < 4; i++) {
                    int a = 46 - i * 11, d = i * 4;
                    g.fill(x + d, y + d, x + w - d, y + d + 4, argb(0x000000, a));
                    g.fill(x + d, y + h - d - 4, x + w - d, y + h - d, argb(0x000000, a));
                    g.fill(x + d, y + d + 4, x + d + 4, y + h - d - 4, argb(0x000000, a));
                    g.fill(x + w - d - 4, y + d + 4, x + w - d, y + h - d - 4, argb(0x000000, a));
                }
                g.fill(x + w / 6, y + 6, x + w * 5 / 6, y + h / 3, argb(0x9CF0C0, 5));
            }
            case PUMPCAT -> cat(g, x, y, w, h, false);
            case CASINO -> Slots.overlay(g, x, y, w, h);
            default -> { }
        }
    }

    /** Столбцы головы в cat.png: всё левее и правее — лапы. */
    private static final int CAT_HEAD0 = 47, CAT_HEAD1 = 113;

    /**
     * Тыквенный кот под окном: голова рисуется до окна (её макушка уходит за нижнюю кромку), лапы — после всего,
     * поверх кромки, как будто кот держит плеер.
     */
    private void cat(Canvas g, int x, int y, int w, int h, boolean head) {
        Skin.Img cat = Skin.img("cat", accentRgb);
        if (cat == null) return;
        int k = w >= 420 ? 2 : 1;
        // голова чуть ниже лап: из-за кромки торчат уши и бантик, лапы заходят на окно
        int cx = x + (w - cat.w() * k) / 2, cy = y + h - (head ? 2 : 7) * k;
        if (head) {
            g.blit(cat.tex(), cx + CAT_HEAD0 * k, cy, (CAT_HEAD1 - CAT_HEAD0) * k, cat.h() * k, CAT_HEAD0, 0, CAT_HEAD1 - CAT_HEAD0, cat.h(), cat.size(), 0xFFFFFFFF);
        } else {
            g.blit(cat.tex(), cx, cy, CAT_HEAD0 * k, cat.h() * k, 0, 0, CAT_HEAD0, cat.h(), cat.size(), 0xFFFFFFFF);
            g.blit(cat.tex(), cx + CAT_HEAD1 * k, cy, (cat.w() - CAT_HEAD1) * k, cat.h() * k, CAT_HEAD1, 0, cat.w() - CAT_HEAD1, cat.h(), cat.size(), 0xFFFFFFFF);
        }
    }

    // ------------------------------------------------------------------------------------- шапка и обложка

    /** Ширина заголовка окна вместе с логотипом стиля. */
    int titleW(Font font, String title) {
        return switch (style) {
            case VK -> 20 + font.width(MusicPlayerModName());
            case WEB -> 26 + font.width(title);
            case PROGRAM -> 24 + font.width("/" + MusicPlayerModName().toUpperCase(java.util.Locale.ROOT) + ".EXE");
            case CRT -> font.width("> " + MusicPlayerModName().toUpperCase(java.util.Locale.ROOT) + "_");
            case RAIN -> 10 + font.width(title);
            default -> font.width(title);
        };
    }

    private static String MusicPlayerModName() { return dev.musicplayer.MusicPlayerMod.NAME; }

    /** Заголовок окна: у части стилей — с логотипом или значками окна. */
    void drawTitle(Canvas g, Font font, String title, int x, int y) {
        String name = MusicPlayerModName();
        switch (style) {
            case VK -> {
                Shapes.fill(g, x - 3, y - 4, 16, 16, 3, 0xFFFFFFFF);
                g.text(font, "VK", x - 3 + (16 - font.width("VK")) / 2 + 1, y, 0xFF4A76A8, false);
                g.text(font, name, x + 20, y, 0xFFFFFFFF, false);
            }
            case WEB -> {
                g.fill(x, y, x + 6, y + 6, 0xFFE81818);
                g.fill(x + 8, y, x + 14, y + 6, 0xFFE8A800);
                g.fill(x + 16, y, x + 22, y + 6, 0xFF18C818);
                g.text(font, title, x + 26, y, 0xFF1A1A2A, false);
            }
            case PROGRAM -> {
                // [X][□] как у окон на примере, потом имя «файла»
                Shapes.ring(g, x, y - 1, 9, 9, 0, 0xFF32322F);
                g.fill(x + 2, y + 1, x + 3, y + 2, 0xFF32322F); g.fill(x + 6, y + 1, x + 7, y + 2, 0xFF32322F);
                g.fill(x + 3, y + 2, x + 6, y + 5, 0xFF32322F);
                g.fill(x + 2, y + 5, x + 3, y + 6, 0xFF32322F); g.fill(x + 6, y + 5, x + 7, y + 6, 0xFF32322F);
                Shapes.ring(g, x + 11, y - 1, 9, 9, 0, 0xFF32322F);
                Shapes.ring(g, x + 13, y + 1, 5, 5, 0, 0xFF32322F);
                g.text(font, "/" + name.toUpperCase(java.util.Locale.ROOT) + ".EXE", x + 24, y, 0xFF32322F, false);
            }
            case CRT -> {
                boolean blink = (System.currentTimeMillis() / 530) % 2 == 0;
                g.text(font, "> " + name.toUpperCase(java.util.Locale.ROOT) + (blink ? "_" : " "), x, y, 0xFF9CF0C0, true);
            }
            case RAIN -> {
                g.fill(x, y - 1, x + 6, y + 7, 0xFFE8F0FF);
                g.fill(x + 4, y - 1, x + 6, y + 1, 0xFF7A9CC4);
                g.fill(x + 1, y + 2, x + 5, y + 3, 0xFF7A9CC4);
                g.fill(x + 1, y + 4, x + 5, y + 5, 0xFF7A9CC4);
                g.text(font, title, x + 10, y, title(), true);
            }
            default -> g.text(font, title, x, y, this.title);
        }
    }

    private int title() { return title; }

    /** Кнопка лежит в полосе шапки большого окна. */
    private static boolean inHead(int y) { return y >= headTop && y < headTop + HEAD - 4; }

    /** Цвет текста кнопки: в шапке ВК — белые ссылки, на серой панели Веб 1.0 — тёмный. */
    int headText(int y, int fg, float glow) {
        if (!inHead(y)) return fg;
        return switch (style) {
            case VK -> glow > 0.5f ? 0xFFFFFFFF : 0xFFE1E9F3;
            case WEB -> 0xFF1A1A2A;
            default -> fg;
        };
    }

    /** Обложка в монохромном стиле красится в цвет люминофора (0 — как есть). */
    int coverTint() { return style == PlayerConfig.Style.CRT ? 0x8CF0B4 : 0; }

    /** Рамка вокруг обложки. */
    void coverFrame(Canvas g, int x, int y, int s) {
        switch (style) {
            case CRT -> Shapes.ring(g, x - 1, y - 1, s + 2, s + 2, 0, argb(0x5CE09A, 170));
            case VK -> Shapes.ring(g, x - 1, y - 1, s + 2, s + 2, 0, 0xFFDCE1E6);
            case CLASSIC, GLASS, CYBER, CUSTOM -> { }
            default -> {
                if (look != null) Skin.frame(g, x - 2, y - 2, s + 4, s + 4, 0xFF000000 | look.outline(), 0xFF000000 | look.hi(), 0xFF000000 | look.lo());
            }
        }
    }

    /** Поле ввода игры пишет светлым текстом; на светлых стилях (светлые поля) текст делаем тёмным. */
    static net.minecraft.client.gui.components.EditBox field(net.minecraft.client.gui.components.EditBox box) {
        PlayerTheme t = current();
        box.setTextColor(t.light ? 0xFF1A1A1A : 0xFFE0E0E0);
        return box;
    }

    /** Тусклый текст в шапке окна (поверх баннера или цветной шапки). */
    int headDim() {
        if (style == PlayerConfig.Style.SOVIET) return 0xFFE9D3B0;
        if (style == PlayerConfig.Style.VK) return 0xFFD5E1F0;
        if (style == PlayerConfig.Style.WEB) return 0xFF505060;
        return TEXT_MID;
    }

    /** Подложка под содержимое окна (строки настроек, текст подсказки), чтобы текст читался поверх картинки. */
    void content(Canvas g, int x, int y, int w, int h) {
        if ((content >>> 24) == 0) return;
        Shapes.fill(g, x, y, w, h, small(6), content);
    }

    /**
     * Кнопка в духе стиля, когда её цвет плавно перетекает (наведение): acc — кнопка цвета акцента, hover — 0..1.
     * В классике это обычная заливка.
     */
    static void button(Canvas g, int x, int y, int w, int h, int r, int color, boolean acc, float hover) {
        PlayerTheme t = current();
        if (t.style == PlayerConfig.Style.CLASSIC || h < 9 || w < 9) { Shapes.fill(g, x, y, w, h, small(r), color); return; }
        face(g, t, x, y, w, h, small(r), color, acc, hover > 0.5f);
    }

    private static void face(Canvas g, PlayerTheme t, int x, int y, int w, int h, int r, int color) {
        face(g, t, x, y, w, h, r, color, color == t.accent || color == t.accentHover, color == t.hover || color == t.accentHover);
    }

    /** Кнопка в духе стиля: пиксельная с фаской, стеклянная, неоновая, плоская как в ВК или с жёсткой тенью. */
    private static void face(Canvas g, PlayerTheme t, int x, int y, int w, int h, int r, int color, boolean acc, boolean hov) {
        switch (t.style) {
            case SOVIET -> {
                g.fill(x + 2, y + 2, x + w + 2, y + h + 2, 0xFF161210);
                g.fill(x, y, x + w, y + h, color);
            }
            case CYBER -> {
                Shapes.chamfer(g, x, y, w, h, Math.min(4, h / 3), color);
                if (!acc) Shapes.chamferRing(g, x, y, w, h, Math.min(4, h / 3), argb(t.accentRgb, hov ? 200 : 90));
            }
            case GLASS -> {
                Shapes.fill(g, x, y, w, h, r, color);
                Shapes.ring(g, x, y, w, h, r, argb(0xFFFFFF, hov ? 120 : 70));
                g.fill(x + r, y, x + w - r, y + 1, argb(0xFFFFFF, 130));
            }
            case VK -> {
                if (inHead(y)) { g.fill(x + 3, y + h - 3, x + w - 3, y + h - 2, argb(0xFFFFFF, hov ? 230 : 130)); return; }
                Shapes.fill(g, x, y, w, h, 3, acc ? (hov ? 0xFF5B8BC4 : 0xFF5181B8) : (hov ? 0xFFDAE2EA : 0xFFE5EBF1));
            }
            case CRT -> {
                if (acc) { notch(g, x, y, w, h, color); return; }
                notch(g, x, y, w, h, argb(0x0C2016, 210));
                outline(g, x, y, w, h, argb(0x5CE09A, hov ? 255 : 150));
            }
            case PROGRAM -> {
                g.fill(x + 2, y + 2, x + w + 2, y + h + 2, 0xFF32322F);
                g.fill(x, y, x + w, y + h, acc ? color : hov ? 0xFFF4EEDC : 0xFFEAE2C9);
                Shapes.ring(g, x, y, w, h, 0, 0xFF32322F);
            }
            case WEB -> {
                if (inHead(y) || !acc) {
                    // серая объёмная кнопка старого браузера
                    boolean head = inHead(y);
                    g.fill(x, y, x + w, y + h, head ? (hov ? 0xFFEAEAEA : 0xFFD4D4D4) : color);
                    g.fill(x, y, x + w, y + 1, head ? 0xFFFFFFFF : argb(0xFFFFFF, 90));
                    g.fill(x, y, x + 1, y + h, head ? 0xFFFFFFFF : argb(0xFFFFFF, 90));
                    g.fill(x, y + h - 1, x + w, y + h, 0xFF404040);
                    g.fill(x + w - 1, y, x + w, y + h, 0xFF404040);
                    if (hov && !head) outline(g, x, y, w, h, argb(t.accentRgb, 200));
                    return;
                }
                pixelFace(g, t, x, y, w, h, color, acc, hov);
            }
            case CASINO -> {
                pixelFace(g, t, x, y, w, h, color, acc, hov);
                outline(g, x, y, w, h, acc || hov ? 0xFFF4C430 : 0xFFB8860B);
            }
            default -> pixelFace(g, t, x, y, w, h, color, acc, hov);
        }
    }

    /** Как кнопка самой игры: контур без углов, светлая кромка сверху, тёмная снизу. */
    private static void pixelFace(Canvas g, PlayerTheme t, int x, int y, int w, int h, int color, boolean acc, boolean hov) {
        int rgb = color & 0xFFFFFF, a = Math.max(200, color >>> 24);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, argb(rgb, a));
        outline(g, x, y, w, h, argb(mix(rgb, 0x000000, 0.55f), a));
        g.fill(x + 1, y + 1, x + w - 1, y + 2, argb(0xFFFFFF, hov ? 90 : 55));
        g.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, argb(0x000000, 60));
        if (hov && !acc) outline(g, x, y, w, h, argb(t.accentRgb, 200));
    }

    /** Прямоугольник со срезанными угловыми пикселями. */
    private static void notch(Canvas g, int x, int y, int w, int h, int c) {
        g.fill(x + 1, y, x + w - 1, y + h, c);
        g.fill(x, y + 1, x + 1, y + h - 1, c);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, c);
    }

    /** Контур в пиксель без угловых пикселей. */
    private static void outline(Canvas g, int x, int y, int w, int h, int c) {
        g.fill(x + 1, y, x + w - 1, y + 1, c);
        g.fill(x + 1, y + h - 1, x + w - 1, y + h, c);
        g.fill(x, y + 1, x + 1, y + h - 1, c);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, c);
    }

    private static boolean isFace(PlayerTheme t, int color) {
        return color == t.trackBg || color == t.hover || color == t.accent || color == t.accentHover;
    }

    static int argb(int rgb, int alpha) {
        return ((Math.max(0, Math.min(255, alpha)) & 0xFF) << 24) | (rgb & 0xFFFFFF);
    }

    static int mix(int from, int to, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int r = Math.round(((from >> 16) & 0xFF) + (((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * t);
        int g = Math.round(((from >> 8) & 0xFF) + (((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * t);
        int b = Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * t);
        return (r << 16) | (g << 8) | b;
    }

    static void rrect(Canvas g, int x, int y, int w, int h, int r, int color) {
        PlayerTheme t = current();
        // кнопки, вкладки и переключатели (цвета кнопок, высота от 9 px) рисуются в духе стиля; полоски и плашки — как есть
        if (t.style != PlayerConfig.Style.CLASSIC && h >= 9 && w >= 9 && isFace(t, color)) { face(g, t, x, y, w, h, small(r), color); return; }
        Shapes.fill(g, x, y, w, h, small(r), color);
    }

    static void ring(Canvas g, int x, int y, int w, int h, int r, int color) {
        Shapes.ring(g, x, y, w, h, small(r), color);
    }

    /** Круги в пиксельной сетке выглядят рвано, поэтому это квадраты: в стилях — кнопки в духе стиля. */
    static void circle(Canvas g, int cx, int cy, int r, int color) {
        if (r <= 0) return;
        PlayerTheme t = current();
        if (t.style != PlayerConfig.Style.CLASSIC && t.style != PlayerConfig.Style.GLASS && r >= 5 && isFace(t, color)) {
            face(g, t, cx - r, cy - r, r * 2, r * 2, small(4), color);
            return;
        }
        if (t.radius == 0 && t.style != PlayerConfig.Style.CLASSIC) { notch(g, cx - r, cy - r, r * 2, r * 2, color); return; }
        Shapes.fill(g, cx - r, cy - r, r * 2, r * 2, Math.max(1, Math.min(3, r / 3)), color);
        if (r >= 7 && t.style == PlayerConfig.Style.GLASS)
            Shapes.fill(g, cx - r + 1, cy - r + 1, r * 2 - 2, r - 1, Math.max(1, Math.min(3, r / 3)), argb(0xFFFFFF, 40));
    }

    static void tri(Canvas g, int x, int cy, int w, int h, boolean right, int color) {
        if (h <= 0) return;
        int top = cy - h / 2, start = 0, runW = triWidth(w, h, 0);
        for (int r = 1; r <= h; r++) {
            int cw = r < h ? triWidth(w, h, r) : -1;
            if (cw == runW) continue;
            if (right) g.fill(x, top + start, x + runW, top + r, color);
            else g.fill(x + w - runW, top + start, x + w, top + r, color);
            start = r; runW = cw;
        }
    }

    private static int triWidth(int w, int h, int r) {
        float t = 1f - Math.abs((r + 0.5f) / h * 2f - 1f);
        return Math.max(1, Math.round(w * t));
    }

    static void iconPlay(Canvas g, int cx, int cy, int h, int color) {
        int w = Math.round(h * 0.8f);
        tri(g, cx - w / 2 + 1, cy, w, h, true, color);
    }

    static void iconPause(Canvas g, int cx, int cy, int h, int color) {
        int bw = Math.max(2, h / 4), gap = Math.max(2, h / 4);
        int x0 = cx - (bw * 2 + gap) / 2;
        g.fill(x0, cy - h / 2, x0 + bw, cy - h / 2 + h, color);
        g.fill(x0 + bw + gap, cy - h / 2, x0 + bw * 2 + gap, cy - h / 2 + h, color);
    }

    static void iconSkip(Canvas g, int cx, int cy, int h, int color, boolean forward) {
        int w = Math.round(h * 0.7f), bar = 2;
        int x0 = cx - (w + bar + 1) / 2;
        if (forward) {
            tri(g, x0, cy, w, h, true, color);
            g.fill(x0 + w + 1, cy - h / 2, x0 + w + 1 + bar, cy - h / 2 + h, color);
        } else {
            g.fill(x0, cy - h / 2, x0 + bar, cy - h / 2 + h, color);
            tri(g, x0 + bar + 1, cy, w, h, false, color);
        }
    }

    static void iconVolume(Canvas g, int cx, int cy, int waves, int color) {
        g.fill(cx - 5, cy - 2, cx - 2, cy + 2, color);
        for (int i = 0; i < 4; i++) g.fill(cx - 2 + i, cy - 2 - i, cx - 1 + i, cy + 2 + i, color);
        if (waves >= 1) g.fill(cx + 4, cy - 2, cx + 5, cy + 2, color);
        if (waves >= 2) g.fill(cx + 6, cy - 4, cx + 7, cy + 4, color);
        if (waves == 0) {
            for (int i = 0; i < 4; i++) {
                g.fill(cx + 3 + i, cy - 2 + i, cx + 4 + i, cy - 1 + i, color);
                g.fill(cx + 3 + i, cy + 1 - i, cx + 4 + i, cy + 2 - i, color);
            }
        }
    }

    /** Чётная ширина: в чётной кнопке (18 px) сердечко встаёт ровно по центру, а не на полпикселя вбок. */
    private static final String[] HEART = {
            ".XX..XX.",
            "XXXXXXXX",
            "XXXXXXXX",
            "XXXXXXXX",
            ".XXXXXX.",
            "..XXXX..",
            "...XX..."};

    static final int HEART_W = 8, HEART_H = 7;

    static void iconHeart(Canvas g, int x, int y, int color) {
        for (int row = 0; row < HEART.length; row++) {
            int rows = 1;
            while (row + rows < HEART.length && HEART[row + rows].equals(HEART[row])) rows++;
            String line = HEART[row];
            for (int col = 0; col < line.length(); col++) {
                if (line.charAt(col) != 'X') continue;
                int end = col;
                while (end < line.length() && line.charAt(end) == 'X') end++;
                g.fill(x + col, y + row, x + end, y + row + rows, color);
                col = end;
            }
            row += rows - 1;
        }
    }

    static void miniPreview(Canvas g, Font font, int x, int y, int w, int h) {
        PlayerTheme th = current();
        PlayerConfig pc = PlayerConfig.get();
        th.window(g, x, y, w, h);

        final int pad = 7;
        int cs = pc.showCover ? h - pad * 2 - 2 : 0;
        int cy = y + h / 2 + 1;
        if (cs > 0) {
            Track t = PlayerController.I.current;
            Tex art = t == null ? null : CoverArt.getBig(t.id());
            int cx0 = x + pad, cy0 = y + pad + 1;
            if (art != null) {
                g.texture(art, cx0, cy0, cs, cs, CoverArt.BIG_SIZE, 1f);
            } else {
                rrect(g, cx0, cy0, cs, cs, 4, th.trackBg);
                g.text(font, "♪", cx0 + (cs - font.width("♪")) / 2, cy0 + (cs - font.lineHeight) / 2 + 1, TEXT_DIM);
            }
        }

        int textX = x + pad + (cs > 0 ? cs + 8 : 0);
        int controlsLeft = x + w - pad - 44 - 24 - 7;
        int textW = controlsLeft - 8 - textX;
        g.text(font, font.plainSubstrByWidth(T.get("demo.title"), textW), textX, y + 9,
                pc.accentText ? th.accentInk : TEXT_MAIN);
        g.text(font, font.plainSubstrByWidth(T.get("demo.artist"), textW), textX, y + 20, TEXT_DIM);

        int by = y + h - 11;
        rrect(g, textX, by, textW, 4, 2, th.trackBg);
        int fill = textW * 4 / 10;
        rrect(g, textX, by, Math.max(4, fill), 4, 2, th.accent);
        circle(g, textX + fill, by + 2, 4, TEXT_MAIN);

        int cxPlay = x + w - pad - 44;
        circle(g, cxPlay - 24, cy, 7, th.trackBg);
        iconSkip(g, cxPlay - 24, cy, 6, TEXT_MID, false);
        circle(g, cxPlay, cy, 10, th.accent);
        iconPlay(g, cxPlay, cy, 9, ON_ACCENT);
        circle(g, cxPlay + 24, cy, 7, th.trackBg);
        iconSkip(g, cxPlay + 24, cy, 6, TEXT_MID, true);
    }
}
