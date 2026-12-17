package dev.musicplayer.hud;

import dev.musicplayer.compat.Tex;
import dev.musicplayer.compat.Canvas;
import dev.musicplayer.config.HudConfig;
import dev.musicplayer.model.LyricLine;
import dev.musicplayer.ui.Shapes;

import java.util.List;

import static dev.musicplayer.hud.Draw.a255;
import static dev.musicplayer.hud.Draw.argb;

/**
 * Виджет «Сейчас играет» в десяти стилях. Все строки обрезаются по ширине ДО расчёта размеров панели,
 * а блок времени имеет фиксированную ширину, поэтому текст не вылезает за границы и панель не «дрожит».
 */
public final class WidgetRenderer {
    private WidgetRenderer() {}

    /** Мини-эквалайзер карточки показывает реальный звук, если он есть. */
    private static final dev.musicplayer.viz.Visualizer EQ = new dev.musicplayer.viz.Visualizer();

    private static final int PAD = 5, COVER = 32, GAP = 7, LINE = 11, MAX_TEXT = 140;
    private static final int BAR_COUNT = 5, BAR_W = 2, BAR_GAP = 2, BARS_W = BAR_COUNT * BAR_W + (BAR_COUNT - 1) * BAR_GAP;

    private static final int C_TITLE = 0xFFFFFF, C_ARTIST = 0xB3B3B3, C_TIME = 0x8C8C8C, C_BARS = 0xDCDCDC;
    /** Второстепенные цвета этого кадра: при стиле «Своя картинка» подкрашены её цветом. */
    private static int cArtist = C_ARTIST, cTime = C_TIME, cBars = C_BARS;


    private static float alpha;
    private static boolean cardLyricsHidden;
    private static long lastNanos;
    private static String lastId;
    private static long changedAt;
    /** Секунды, которые трек реально играл: по ним крутятся пластинка и катушки (на паузе стоят). */
    private static float spin;

    public static void render(Canvas c, boolean preview) {
        HudConfig cfg = HudConfig.get();
        HudBounds.widget = null;
        Snapshot s = preview ? Snapshot.liveOrDemo() : Snapshot.live();
        long now = System.nanoTime();
        float delta = lastNanos == 0 ? 0 : Math.min(0.1f, (now - lastNanos) / 1_000_000_000f);
        lastNanos = now;

        if (s != null && !s.id.equals(lastId)) { lastId = s.id; changedAt = now; }
        if (s != null && s.playing) spin += delta;

        boolean wanted = s != null && (preview || (cfg.master && cfg.enabled && shouldShow(cfg, s, now)));
        alpha += ((wanted ? 1f : 0f) - alpha) * Math.min(1f, delta * (wanted ? 4.5f : 3f));
        float a = preview ? 1f : alpha;
        if (a < 0.02f) { if (!preview) alpha = 0f; return; }
        if (s == null) return;

        if (cfg.showCover && s.coverUrl != null) CoverArt.offerRemote(s.id, s.coverUrl);
        cArtist = Draw.soft(C_ARTIST);
        cTime = Draw.soft(C_TIME);
        cBars = Draw.soft(C_BARS);

        Draw.lastBox = null;
        cardLyricsHidden = !preview && WorldLyricsRenderer.hidesHud();   // текст уже летает в мире
        switch (cfg.layout) {
            case CLASSIC -> drawClassic(c, cfg, s, a, now);
            case BAR -> drawBar(c, cfg, s, a, now);
            case COMPACT -> drawCompact(c, cfg, s, a);
            case HOTBAR -> drawHotbar(c, cfg, s, a, now);
            case VANILLA -> drawVanilla(c, cfg, s, a, now);
            case VINYL -> drawVinyl(c, cfg, s, a, now);
            case CASSETTE -> drawCassette(c, cfg, s, a, now);
            case ISLAND -> drawIsland(c, cfg, s, a, now);
            case NEON -> drawNeon(c, cfg, s, a, now);
            default -> drawCard(c, cfg, s, a, now);
        }
        HudBounds.widget = Draw.lastBox;
    }

    private static boolean shouldShow(HudConfig cfg, Snapshot s, long now) {
        if (Draw.hidden(cfg)) return false;
        if (!cfg.showMode.timed()) return true;
        long window = cfg.showMode.seconds * 1000L;
        if (cfg.showOnSongStart) {
            if (s.posMs <= window) return true;
            if ((now - changedAt) / 1_000_000L <= window) return true;
        }
        return cfg.showOnSongEnd && s.durationMs > 0 && (s.durationMs - s.posMs) <= window;
    }

    private static void drawCard(Canvas c, HudConfig cfg, Snapshot s, float a, long now) {
        final int cover = cfg.showCover ? 40 : 0;
        final int pad = 6, tw = 150;
        final int innerX = pad + (cover > 0 ? cover + 8 : 0);
        int w = innerX + tw + pad;

        int lyricIdx = s.lyricIndex();
        boolean lyr = cfg.cardLyrics && s.synced && lyricIdx >= 0 && !cardLyricsHidden;

        int top = Math.max(cover, 24);
        int barY = pad + top + 6;
        int h = barY + 3 + (cfg.showTimestamps ? 4 + c.lineHeight() : 0) + pad;
        int lyrH = lyr ? 30 : 0;

        int[] o = Draw.begin(c, cfg.anchor, cfg.offsetX, cfg.offsetY, cfg.scale, w, h + lyrH, a);
        int x = o[0], y = o[1];
        int accent = Draw.accent(cfg);

        Draw.panel(c, x, y, w, h + lyrH, cfg.backgroundOpacity, a);
        c.rect(x + 1, y + 4, 2, h + lyrH - 8, argb(accent, a255(a)));

        if (cover > 0) artwork(c, s, x + pad, y + pad, cover, a);

        int textW = tw - (cfg.showWaveform ? BARS_W + 6 : 0);
        c.text(c.trim(s.title, textW), x + innerX, y + pad + 4, argb(C_TITLE, a255(a)), true);
        c.text(c.trim(s.artist, textW), x + innerX, y + pad + 4 + LINE + 2, argb(cArtist, a255(a)), true);
        if (cfg.showWaveform) equaliser(c, x + w - pad - BARS_W, y + pad + 12, s, a, now, accent);

        Draw.progress(c, x + pad, y + barY, w - pad * 2, 3, s.fraction(), accent, a);
        if (cfg.showTimestamps) {
            int ty = y + barY + 6;
            c.text(Snapshot.fmt(s.posMs), x + pad, ty, argb(cTime, a255(a)), true);
            String total = Snapshot.fmt(s.durationMs);
            c.text(total, x + w - pad - c.textWidth(total), ty, argb(cTime, a255(a)), true);
            if (!s.playing) {
                String p = "II";
                c.text(p, x + w / 2 - c.textWidth(p) / 2, ty, argb(Draw.ink(accent), a255(a)), true);
            }
        }

        if (lyr) {
            int ly = y + h;
            c.rect(x + pad, ly - 1, w - pad * 2, 1, argb(0xFFFFFF, Math.round(40 * a)));
            int lw = w - pad * 2;
            c.lyricMode(true);   // строки песни идут выбранным шрифтом, остальное в карточке обычным
            try {
                String cur = lyricText(s.lyrics, lyricIdx);
                c.text(c.trim(cur, lw), x + pad, ly + 4, argb(0xFFFFFF, a255(a)), true);
                if (lyricIdx + 1 < s.lyrics.size()) {
                    String nx = lyricText(s.lyrics, lyricIdx + 1);
                    c.text(c.trim(nx, lw), x + pad, ly + 16, argb(cTime, a255(a)), true);
                }
            } finally {
                c.lyricMode(false);
            }
        }
        c.pop();
    }

    private static void drawClassic(Canvas c, HudConfig cfg, Snapshot s, float a, long now) {
        int timeW = cfg.showTimestamps ? c.textWidth("88:88 / 88:88") : 0;
        String title = c.trim(s.title, MAX_TEXT);
        String artist = c.trim(s.artist, MAX_TEXT);
        int textW = Math.min(MAX_TEXT, Math.max(Math.max(c.textWidth(title), c.textWidth(artist)), timeW));

        int w = PAD * 2 + textW;
        if (cfg.showCover) w += COVER + GAP;
        if (cfg.showWaveform) w += BARS_W + GAP;
        int h = PAD * 2 + COVER;

        int[] o = Draw.begin(c, cfg.anchor, cfg.offsetX, cfg.offsetY, cfg.scale, w, h, a);
        int x = o[0], y = o[1];
        Draw.panel(c, x, y, w, h, cfg.backgroundOpacity, a);

        int cx = x + PAD;
        if (cfg.showCover) { artwork(c, s, cx, y + PAD, COVER, a); cx += COVER + GAP; }

        int ty = y + PAD + 1;
        c.text(title, cx, ty, argb(C_TITLE, a255(a)), true);
        c.text(artist, cx, ty + LINE, argb(cArtist, a255(a)), true);
        if (cfg.showTimestamps) c.text(s.timeLabel(), cx, ty + LINE * 2, argb(cTime, a255(a)), true);
        if (cfg.showWaveform) equaliser(c, x + w - PAD - BARS_W, y + h / 2, s, a, now, cBars);
        c.pop();
    }

    private static void drawBar(Canvas c, HudConfig cfg, Snapshot s, float a, long now) {
        int timeW = cfg.showTimestamps ? c.textWidth("88:88 / 88:88") : 0;
        String title = c.trim(s.title, MAX_TEXT);
        String artist = c.trim(s.artist, Math.max(40, MAX_TEXT - (timeW > 0 ? timeW + GAP : 0)));
        int second = c.textWidth(artist) + (timeW > 0 ? GAP + timeW : 0);
        int textW = Math.min(MAX_TEXT, Math.max(c.textWidth(title), Math.max(second, 80)));

        int w = PAD * 2 + textW;
        if (cfg.showCover) w += COVER + GAP;
        if (cfg.showWaveform) w += BARS_W + GAP;
        int h = PAD * 2 + COVER;

        int[] o = Draw.begin(c, cfg.anchor, cfg.offsetX, cfg.offsetY, cfg.scale, w, h, a);
        int x = o[0], y = o[1];
        Draw.panel(c, x, y, w, h, cfg.backgroundOpacity, a);

        int cx = x + PAD;
        if (cfg.showCover) { artwork(c, s, cx, y + PAD, COVER, a); cx += COVER + GAP; }
        int right = x + w - PAD - (cfg.showWaveform ? BARS_W + GAP : 0);

        c.text(title, cx, y + PAD + 2, argb(C_TITLE, a255(a)), true);
        c.text(artist, cx, y + PAD + 2 + LINE, argb(cArtist, a255(a)), true);
        if (cfg.showTimestamps) {
            String t = s.timeLabel();
            c.text(t, right - c.textWidth(t), y + PAD + 2 + LINE, argb(cTime, a255(a)), true);
        }
        if (cfg.showWaveform) equaliser(c, x + w - PAD - BARS_W, y + PAD + 8, s, a, now, cBars);
        Draw.progress(c, cx, y + h - PAD - 4, x + w - PAD - cx, 4, s.fraction(), Draw.accent(cfg), a);
        c.pop();
    }

    private static void drawCompact(Canvas c, HudConfig cfg, Snapshot s, float a) {
        final int art = 16, pad = 3, h = 22;
        final String dot = "·";
        String title = c.trim(s.title, 120);
        String artist = c.trim(s.artist, 90);
        String rest = "-" + Snapshot.fmt(Math.max(0, s.durationMs - s.posMs));
        int restW = cfg.showTimestamps ? c.textWidth("-88:88") : 0;

        int textW = c.textWidth(title);
        if (!artist.isEmpty()) textW += 5 + c.textWidth(dot) + 5 + c.textWidth(artist);
        int w = pad * 2 + textW + (restW > 0 ? 8 + restW : 0) + (cfg.showCover ? art + 5 : 0);

        int[] o = Draw.begin(c, cfg.anchor, cfg.offsetX, cfg.offsetY, cfg.scale, w, h, a);
        int x = o[0], y = o[1];
        Draw.panel(c, x, y, w, h, cfg.backgroundOpacity, a);

        int cx = x + pad;
        if (cfg.showCover) { artwork(c, s, cx, y + pad, art, a); cx += art + 5; }
        int ty = y + 5;
        c.text(title, cx, ty, argb(s.playing ? C_TITLE : 0xC6C6CC, a255(a)), true);
        int after = cx + c.textWidth(title);
        if (!artist.isEmpty()) {
            c.text(dot, after + 5, ty, argb(0x63636F, a255(a)), true);
            c.text(artist, after + 5 + c.textWidth(dot) + 5, ty, argb(cArtist, a255(a)), true);
        }
        if (cfg.showTimestamps) c.text(rest, x + w - pad - c.textWidth(rest), ty, argb(cTime, a255(a)), true);
        Draw.progress(c, x + pad, y + h - pad - 1, w - pad * 2, 2, s.fraction(), Draw.accent(cfg), a);
        c.pop();
    }

    private static void drawHotbar(Canvas c, HudConfig cfg, Snapshot s, float a, long now) {
        final String dot = "·";
        float sc = Draw.clampScale(cfg.scale);
        int avail = Math.round(c.screenWidth() / sc) - 20;
        String title = c.trim(s.title, Math.min(200, Math.round(avail * 0.40f)));
        String artist = c.trim(s.artist, Math.min(160, Math.round(avail * 0.25f)));
        String time = s.timeLabel();
        int titleW = c.textWidth(title), dotW = c.textWidth(dot);
        int artistW = artist.isEmpty() ? 0 : 5 + dotW + 5 + c.textWidth(artist);
        int timeW = cfg.showTimestamps ? 8 + c.textWidth("88:88 / 88:88") : 0;
        int w = titleW + artistW + timeW;
        int barsW = cfg.showWaveform ? BARS_W + 6 : 0;

        float scale = Draw.clampScale(cfg.scale);
        c.push(scale);
        int sw = Math.round(c.screenWidth() / scale), sh = Math.round(c.screenHeight() / scale);
        int x = (sw - (w + barsW)) / 2;
        int y = sh - (Canvas.statusBarsVisible() ? 72 : 58) - cfg.offsetY + Math.round((1f - a) * 4f);

        int ta = a255(a);
        if (cfg.showWaveform) { equaliser(c, x, y + 4, s, a, now, cBars); x += barsW; }
        c.text(title, x, y, argb(s.playing ? C_TITLE : 0xC6C6CC, ta), true);
        int after = x + titleW;
        if (!artist.isEmpty()) {
            c.text(dot, after + 5, y, argb(0x8A8A96, ta), true);
            c.text(artist, after + 5 + dotW + 5, y, argb(cArtist, ta), true);
        }
        if (cfg.showTimestamps) {
            int tw = c.textWidth(time);
            c.text(time, x + w - tw, y, argb(cTime, ta), true);
        }
        c.pop();
    }

    private static void drawVanilla(Canvas c, HudConfig cfg, Snapshot s, float a, long now) {
        final int icon = 16, line = 10;
        String title = c.trim(s.title, MAX_TEXT);
        String artist = c.trim(s.artist, MAX_TEXT);
        int timeW = cfg.showTimestamps ? c.textWidth("88:88 / 88:88") : 0;
        int lines = 2 + (cfg.showTimestamps ? 1 : 0);
        int textW = Math.max(Math.max(c.textWidth(title), c.textWidth(artist)), timeW);

        int cw = textW;
        if (cfg.showCover) cw += icon + 4;
        if (cfg.showWaveform) cw += BARS_W + 6;
        int ch = Math.max(lines * line - 2, cfg.showCover ? icon : 0);
        int w = cw + 8, h = ch + 8;

        int[] o = Draw.begin(c, cfg.anchor, cfg.offsetX, cfg.offsetY, cfg.scale, w, h, a);
        int cx = o[0] + 4, cy = o[1] + 4;
        tooltipFrame(c, cx, cy, cw, ch, a);

        int tx = cx;
        if (cfg.showCover) { artwork(c, s, cx, cy, icon, a); tx += icon + 4; }
        int ta = a255(a);
        c.text(title, tx, cy, argb(0xFFFFFF, ta), true);
        c.text(artist, tx, cy + line, argb(Draw.soft(0xAAAAAA), ta), true);
        if (cfg.showTimestamps) c.text(s.timeLabel(), tx, cy + line * 2, argb(0x555555, ta), true);
        if (cfg.showWaveform) equaliser(c, cx + cw - BARS_W, cy + ch / 2, s, a, now, cBars);
        c.pop();
    }

    /** Пластинка выезжает из конверта-обложки и крутится, пока играет музыка. */
    private static void drawVinyl(Canvas c, HudConfig cfg, Snapshot s, float a, long now) {
        final int pad = 6, sleeve = 40, discR = 19, tw = 128;
        int discCx = pad + sleeve / 2 + 18;
        int textX = discCx + discR + 8;
        int w = textX + tw + pad, h = pad * 2 + sleeve;
        int[] o = Draw.begin(c, cfg.anchor, cfg.offsetX, cfg.offsetY, cfg.scale, w, h, a);
        int x = o[0], y = o[1];
        int accent = Draw.accent(cfg);
        Draw.panel(c, x, y, w, h, cfg.backgroundOpacity, a);

        float cx = x + discCx, cy = y + h / 2f;
        Shapes.disc(c, cx, cy, discR, argb(0x0C0C0E, a255(a)));
        for (int r = discR - 2; r > 8; r -= 3) Shapes.circleRing(c, cx, cy, r, 1f, argb(0x2A2A30, a255(a * 0.9f)));
        Shapes.disc(c, cx, cy, 7, argb(accent, a255(a)));
        Shapes.disc(c, cx, cy, 1.2f, argb(0x0C0C0E, a255(a)));
        double ang = spin * Math.PI * 2 * 0.55;
        for (int k = 0; k < 2; k++) {
            double an = ang + k * Math.PI;
            for (int r = 9; r < discR - 1; r += 2) {
                int gx = (int) Math.round(cx + Math.cos(an) * r), gy = (int) Math.round(cy + Math.sin(an) * r);
                c.rect(gx, gy, 1, 1, argb(0xFFFFFF, Math.round(70 * a)));
            }
        }
        int mx = (int) Math.round(cx + Math.cos(ang) * 4), my = (int) Math.round(cy + Math.sin(ang) * 4);
        c.rect(mx, my, 1, 1, argb(0xFFFFFF, a255(a)));

        artwork(c, s, x + pad, y + pad, sleeve, a);
        c.rect(x + pad + sleeve, y + pad, 1, sleeve, argb(0x000000, Math.round(90 * a)));

        int tx = x + textX;
        c.text(c.trim(s.title, tw), tx, y + pad + 2, argb(C_TITLE, a255(a)), true);
        c.text(c.trim(s.artist, tw), tx, y + pad + 13, argb(cArtist, a255(a)), true);
        if (cfg.showTimestamps) c.text(s.timeLabel(), tx, y + pad + 24, argb(cTime, a255(a)), true);
        Draw.progress(c, tx, y + h - pad - 3, tw, 3, s.fraction(), accent, a);
        c.pop();
    }

    /** Кассета: название на наклейке, катушки крутятся, плёнка перематывается с левой на правую по ходу трека. */
    private static void drawCassette(Canvas c, HudConfig cfg, Snapshot s, float a, long now) {
        final int w = 164, h = 76;
        int[] o = Draw.begin(c, cfg.anchor, cfg.offsetX, cfg.offsetY, cfg.scale, w, h, a);
        int x = o[0], y = o[1];
        int accent = Draw.accent(cfg);
        int body = argb(Draw.body(0x1E1E24), Math.round(255 * Math.max(0.35f, cfg.backgroundOpacity / 100f) * a));
        if (!Draw.customFill(c, x, y, w, h, 3, 0, Math.max(35, cfg.backgroundOpacity), a)) Draw.roundedRect(c, x, y, w, h, 3, body);
        Draw.roundedOutline(c, x, y, w, h, 3, argb(0xFFFFFF, Math.round(30 * a)));
        for (int[] sc : new int[][]{{4, 4}, {w - 6, 4}, {4, h - 6}, {w - 6, h - 6}}) c.rect(x + sc[0], y + sc[1], 2, 2, argb(0x55555F, a255(a)));

        int lx = x + 9, ly = y + 7, lw = w - 18, lh = 24;
        Draw.roundedRect(c, lx, ly, lw, lh, 2, argb(0xEDE6D3, a255(a)));
        c.rect(lx, ly + lh - 5, lw, 3, argb(accent, a255(a)));
        c.text(c.trim(s.title, lw - 8), lx + 4, ly + 3, argb(0x1A1A1A, a255(a)), false);
        c.text(c.trim(s.artist, lw - 8), lx + 4, ly + 11, argb(0x55524A, a255(a)), false);

        int wx = x + 30, wy = y + 36, ww = w - 60, wh = 22;
        Draw.roundedRect(c, wx, wy, ww, wh, 3, argb(0x0B0B0E, a255(a)));
        float f = (float) Math.max(0, Math.min(1, s.fraction()));
        float lcx = wx + 13, rcx = wx + ww - 13, ccy = wy + wh / 2f;
        float maxR = 10.5f, minR = 5.5f;
        float rl = minR + (maxR - minR) * (1f - f), rr = minR + (maxR - minR) * f;
        c.rect(Math.round(lcx), Math.round(ccy + rl) - 1, Math.round(rcx - lcx), 1, argb(0x4A3426, a255(a)));
        reel(c, lcx, ccy, rl, spin * 2.2f, a);
        reel(c, rcx, ccy, rr, spin * 2.2f + 0.7f, a);

        int by = y + h - 13;
        if (cfg.showTimestamps) {
            String t = s.timeLabel();
            c.text(t, x + (w - c.textWidth(t)) / 2, by, argb(cTime, a255(a)), true);
        }
        c.rect(x + 12, by + 3, 12, 2, argb(s.playing ? accent : 0x55555F, a255(a)));
        c.pop();
    }

    private static void reel(Canvas c, float cx, float cy, float tape, float turns, float a) {
        Shapes.disc(c, cx, cy, tape, argb(0x3B2A20, a255(a)));
        Shapes.circleRing(c, cx, cy, tape, 1f, argb(0x5A4232, a255(a)));
        Shapes.disc(c, cx, cy, 4.5f, argb(0xDADADF, a255(a)));
        Shapes.disc(c, cx, cy, 1.6f, argb(0x0B0B0E, a255(a)));
        for (int k = 0; k < 3; k++) {
            double an = turns * Math.PI * 2 + k * Math.PI * 2 / 3;
            int px = (int) Math.round(cx + Math.cos(an) * 3.2), py = (int) Math.round(cy + Math.sin(an) * 3.2);
            c.rect(px, py, 1, 1, argb(0x0B0B0E, a255(a)));
        }
    }

    /** Чёрная «пилюля»: обложка, название и эквалайзер. При смене трека раздувается и возвращается обратно. */
    private static void drawIsland(Canvas c, HudConfig cfg, Snapshot s, float a, long now) {
        final int h = 24, art = 16;
        String title = c.trim(s.title, 150);
        String artist = c.trim(s.artist, 90);
        int textW = c.textWidth(title) + (artist.isEmpty() ? 0 : 8 + c.textWidth(artist));
        int w = 4 + (cfg.showCover ? art + 6 : 6) + textW + 8 + BARS_W + 10;
        float since = (now - changedAt) / 1e9f;
        float pop = since < 0.9f ? (float) Math.sin(Math.min(1f, since / 0.9f) * Math.PI) : 0f;
        int grow = Math.round(pop * 10);
        int[] o = Draw.begin(c, cfg.anchor, cfg.offsetX, cfg.offsetY, cfg.scale, w, h, a);
        int x = o[0] - grow / 2, y = o[1] - grow / 4, ww = w + grow, hh = h + grow / 2;
        if (!Draw.customFill(c, x, y, ww, hh, hh / 2, 0, Math.max(60, cfg.backgroundOpacity), a))
            Shapes.fill(c, x, y, ww, hh, hh / 2, argb(Draw.body(0x000000), Math.round(255 * Math.max(0.6f, cfg.backgroundOpacity / 100f) * a)));
        int accent = Draw.accent(cfg);
        int cx = x + 4 + grow / 2, cy = y + (hh - art) / 2;
        if (cfg.showCover) { artwork(c, s, cx, cy, art, a); cx += art + 6; } else cx += 6;
        int ty = y + (hh - 8) / 2;
        c.text(title, cx, ty, argb(C_TITLE, a255(a)), false);
        if (!artist.isEmpty()) c.text(artist, cx + c.textWidth(title) + 8, ty, argb(Draw.soft(0x8E8E98), a255(a)), false);
        equaliser(c, x + ww - 8 - BARS_W - grow / 2, y + hh / 2, s, a, now, accent);
        int pw = ww - hh;
        int fill = (int) Math.round(pw * Math.max(0, Math.min(1, s.fraction())));
        if (fill > 0) c.rect(x + hh / 2, y + hh - 2, fill, 1, argb(accent, Math.round(200 * a)));
        c.pop();
    }

    /** Неон: срезанные углы, светящаяся рамка, двоящееся название при смене трека и сегментная полоса. */
    private static void drawNeon(Canvas c, HudConfig cfg, Snapshot s, float a, long now) {
        final int pad = 7, cover = cfg.showCover ? 34 : 0, tw = 140;
        int textX = pad + (cover > 0 ? cover + 8 : 0);
        int w = textX + tw + pad, h = pad * 2 + Math.max(cover, 34);
        int[] o = Draw.begin(c, cfg.anchor, cfg.offsetX, cfg.offsetY, cfg.scale, w, h, a);
        int x = o[0], y = o[1];
        int accent = Draw.accent(cfg), pink = 0xFF2A6D;
        // голубой неона при своей картинке — светлый вариант её цвета, чтобы рамка и подписи были одной гаммы
        int cyan = Draw.customLook() ? Draw.lerpRgb(accent, 0xFFFFFF, 0.55f) : 0x00F0FF;
        for (int i = 3; i >= 1; i--) Shapes.chamferRing(c, x - i, y - i, w + i * 2, h + i * 2, 7 + i, argb(accent, Math.round(40f / i * a)));
        if (!Draw.customFill(c, x, y, w, h, 0, 7, Math.max(50, cfg.backgroundOpacity), a))
            Shapes.chamfer(c, x, y, w, h, 7, argb(Draw.body(0x07070C), Math.round(255 * Math.max(0.5f, cfg.backgroundOpacity / 100f) * a)));
        for (int yy = y + 7; yy < y + h - 7; yy += 3) c.rect(x + 1, yy, w - 2, 1, argb(0x000000, Math.round(50 * a)));
        Shapes.chamferRing(c, x, y, w, h, 7, argb(accent, a255(a)));
        c.rect(x + 10, y + 2, 30, 1, argb(cyan, a255(a)));

        if (cover > 0) {
            artwork(c, s, x + pad, y + pad, cover, a);
            Shapes.ring(c, x + pad - 1, y + pad - 1, cover + 2, cover + 2, 0, argb(cyan, Math.round(160 * a)));
        }
        int tx = x + textX;
        String title = c.trim(s.title, tw);
        float since = (now - changedAt) / 1e9f;
        long beat = (now / 1_000_000L) % 3200;
        boolean glitch = since < 0.5f || beat < 90;
        if (glitch) {
            int j = since < 0.5f ? 2 : 1;
            c.text(title, tx - j, y + pad + 1, argb(cyan, Math.round(170 * a)), false);
            c.text(title, tx + j, y + pad + 1, argb(pink, Math.round(170 * a)), false);
        }
        c.text(title, tx, y + pad + 1, argb(0xFFFFFF, a255(a)), !glitch);
        int timeW = cfg.showTimestamps ? c.textWidth(s.timeLabel()) + 6 : 0;
        c.text(c.trim(s.artist, tw - timeW), tx, y + pad + 12, argb(Draw.ink(accent), a255(a)), true);

        int segs = tw / 5, lit = (int) Math.round(segs * Math.max(0, Math.min(1, s.fraction())));
        int sy = y + h - pad - 4;
        for (int i = 0; i < segs; i++) c.rect(tx + i * 5, sy, 4, 3, i < lit ? argb(accent, a255(a)) : argb(Draw.track(), a255(a)));
        if (cfg.showTimestamps) {
            String t = s.timeLabel();
            c.text(t, tx + tw - c.textWidth(t), y + pad + 12, argb(cyan, Math.round(200 * a)), true);
        }
        c.pop();
    }

    private static void tooltipFrame(Canvas c, int x, int y, int w, int h, float a) {
        boolean custom = Draw.customLook();
        if (!Draw.customFill(c, x - 4, y - 4, w + 8, h + 8, 2, 0, HudConfig.get().backgroundOpacity, a))
            Draw.roundedRect(c, x - 4, y - 4, w + 8, h + 8, 2, scaleAlpha(0xF0000000 | Draw.body(0x111115), a));
        Draw.roundedOutline(c, x - 4, y - 4, w + 8, h + 8, 2, scaleAlpha(custom ? 0x70000000 | Draw.accent(HudConfig.get()) : 0x26FFFFFF, a));
    }

    private static void artwork(Canvas c, Snapshot s, int x, int y, int size, float a) {
        Tex art = CoverArt.get(s.id);
        if (art != null) {
            c.texture(art, x, y, size, size, CoverArt.TEXTURE_SIZE, a);
        } else {
            Draw.roundedRect(c, x, y, size, size, Math.max(3, size / 8), argb(0x2A2A32, a255(a)));
            if (size >= 16) {
                String note = "♪";
                c.text(note, x + (size - c.textWidth(note)) / 2, y + (size - c.lineHeight()) / 2 + 1,
                        argb(0x6A6A78, a255(a)), false);
            }
        }
    }

    private static void equaliser(Canvas c, int x, int centerY, Snapshot s, float a, long nanos, int rgb) {
        double t = nanos / 1_000_000_000.0;
        HudConfig cfg = HudConfig.get();
        EQ.update(BAR_COUNT, cfg.vizSensitivity, 40, true, false, false);
        if (s.playing && EQ.live()) {
            float[] lv = EQ.levels();
            for (int i = 0; i < BAR_COUNT; i++) {
                int bh = 3 + Math.round(lv[i] * 13f);
                c.rect(x + i * (BAR_W + BAR_GAP), centerY - bh / 2, BAR_W, bh, argb(rgb, Math.round(230 * a)));
            }
            return;
        }
        for (int i = 0; i < BAR_COUNT; i++) {
            double ph = t * 6.0 + i * 1.3;
            double wave = s.playing ? (Math.sin(ph) * 0.5 + Math.sin(ph * 0.6 + 1.1) * 0.5) : 0.0;
            int bh = s.playing ? (int) Math.round(5 + Math.abs(wave) * 11) : 4 + (i % 2) * 2;
            c.rect(x + i * (BAR_W + BAR_GAP), centerY - bh / 2, BAR_W, bh, argb(rgb, Math.round(230 * a)));
        }
    }

    static String lyricText(List<LyricLine> lines, int idx) {
        if (idx < 0 || idx >= lines.size()) return "";
        String t = lines.get(idx).text();
        return t == null || t.isBlank() ? "♪" : t;
    }

    private static int scaleAlpha(int argb, float a) {
        int al = Math.round(((argb >>> 24) & 0xFF) * Math.max(0f, Math.min(1f, a)));
        return (al << 24) | (argb & 0xFFFFFF);
    }

}
