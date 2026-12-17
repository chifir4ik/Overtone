package dev.musicplayer.ui;

import dev.musicplayer.compat.Canvas;
import dev.musicplayer.compat.Game;
import dev.musicplayer.compat.KeyInput;
import dev.musicplayer.compat.Keys;
import dev.musicplayer.compat.ModScreen;
import dev.musicplayer.controller.PlayerController;
import dev.musicplayer.lyrics.TrackLyrics;
import dev.musicplayer.lyrics.WordTimings;
import dev.musicplayer.model.LyricLine;
import dev.musicplayer.model.Track;
import dev.musicplayer.util.T;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Редактор текста песни: время каждой строки и каждого слова, сам текст строки и свой цвет любого слова.
 * Слева строки, справа выбранная строка: её слова, шкала времени с метками слов (метки можно тащить) и цвета.
 * Enter ставит выбранное слово на текущий момент и переходит к следующему — так текст можно «простучать» под музыку.
 * Сохраняется как свой текст песни: расширенный LRC с тегами слов и цветами {@code {#RRGGBB}}.
 */
public final class LyricsEditorScreen extends ModScreen {
    private static final int W = 520, H = 320, ROW = 12;
    private static final int[] SWATCHES = {0xFFFFFF, 0xFF4F6B, 0xFF8A3D, 0xFFDB4D, 0x6BE86B, 0x3FD0FF, 0x4F7BFF, 0xA06BFF, 0xFF6BD6};

    private static final class EWord {
        String text;
        long t;
        int color = -1;

        EWord(String text, long t, int color) { this.text = text; this.t = t; this.color = color; }
    }

    private static final class ELine {
        long t;
        String text;
        List<EWord> words = new ArrayList<>();
        /** Кто поёт: основной голос, второй (дуэт) или оба. */
        int singer = LyricLine.MAIN;
        /** Бэк-вокал строки (не редактируется по словам, но двигается вместе со строкой) или null. */
        LyricLine bg;
    }

    /** Кнопка, нарисованная вручную; клик ловит onClick. */
    private record B(int x, int y, int w, int h, String label, Runnable act, boolean on) {
        boolean in(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }
    }

    private final Screen parent;
    private final Track track;
    private final List<ELine> lines = new ArrayList<>();
    private final List<B> buttons = new ArrayList<>();
    private final List<int[]> chips = new ArrayList<>();      // {x, y, w, h, index слова}
    private int line, word, listFirst;
    private boolean dirty, exitArmed;
    private String note = "";
    private int dragWord = -1;
    private long rangeStart, rangeEnd;

    private PlayerTheme th;
    private int px, py, lx, ly, lw, lh, rx, rw;
    private int tlx, tly, tlw, tlh;
    private EditBox field;
    private int fieldLine = -1;

    public LyricsEditorScreen(Screen parent, Track track, List<LyricLine> src) {
        super(Component.literal(T.get("editor.title")));
        this.parent = parent;
        this.track = track;
        load(src);
    }

    private void load(List<LyricLine> src) {
        for (int i = 0; i < src.size(); i++) {
            LyricLine l = src.get(i);
            ELine e = new ELine();
            e.t = l.timeMs() == LyricLine.UNSYNCED ? -1 : l.timeMs();
            e.text = l.text() == null ? "" : l.text();
            e.singer = l.singer();
            e.bg = l.hasBg() ? l.bg() : null;
            if (l.hasWordTimings()) {
                for (LyricLine.Word w : l.words()) e.words.add(new EWord(w.text(), w.timeMs(), w.color()));
            } else if (e.t >= 0) {
                WordTimings wt = WordTimings.of(l, i + 1 < src.size() ? src.get(i + 1) : null);
                if (wt != null) for (int k = 0; k < wt.words.length; k++) e.words.add(new EWord(wt.words[k], wt.start[k], -1));
            } else {
                for (String p : e.text.trim().split("\\s+")) if (!p.isEmpty()) e.words.add(new EWord(p, -1, -1));
            }
            lines.add(e);
        }
    }

    @Override
    protected void init() {
        GuiFit.fit(this, W + 16, H + 16);
        th = PlayerTheme.current();
        px = (width - W) / 2;
        py = (height - H) / 2;
        lx = px + 10; ly = py + 28; lw = 196; lh = H - 28 - 34;
        rx = px + 216; rw = W - 216 - 10;
        field = PlayerTheme.field(new EditBox(font, rx + 4, ly + 34, rw - 72, 10, Component.empty()));
        field.setBordered(false);
        field.setMaxLength(400);
        addRenderableWidget(field);
        fieldLine = -1;
        syncField();
    }

    // ---------- модель ----------

    private ELine sel() { return line >= 0 && line < lines.size() ? lines.get(line) : null; }

    private EWord selWord() {
        ELine l = sel();
        return l == null || word < 0 || word >= l.words.size() ? null : l.words.get(word);
    }

    private boolean playingThis() {
        Track c = PlayerController.I.current;
        return c != null && track != null && c.id().equals(track.id()) && !PlayerController.I.idle;
    }

    /** Текущее время песни в тех же координатах, что и строки (без общего и личного сдвига). */
    private long nowMs() { return PlayerController.I.engine().positionMs() - TrackLyrics.totalShift(); }

    private void changed() { dirty = true; exitArmed = false; }

    /** У строки без времени появляется время, а у её слов — примерная разметка от него. */
    private void ensureTimed(ELine l, long at) {
        if (l.t < 0) l.t = Math.max(0, at);
        long step = 350;
        for (int i = 0; i < l.words.size(); i++) if (l.words.get(i).t < 0) l.words.get(i).t = l.t + step * i;
    }

    private void shiftLine(ELine l, long d) {
        if (l == null) return;
        if (l.t < 0) { if (!playingThis()) return; ensureTimed(l, nowMs()); changed(); return; }
        l.t = Math.max(0, l.t + d);
        for (EWord w : l.words) if (w.t >= 0) w.t = Math.max(0, w.t + d);
        l.bg = shifted(l.bg, d);
        changed();
    }

    private static LyricLine shifted(LyricLine b, long d) {
        if (b == null) return null;
        List<LyricLine.Word> ws = null;
        if (b.hasWordTimings()) {
            ws = new ArrayList<>();
            for (LyricLine.Word w : b.words()) ws.add(new LyricLine.Word(Math.max(0, w.timeMs() + d), w.text(), w.color()));
        }
        long t = b.timeMs() == LyricLine.UNSYNCED ? b.timeMs() : Math.max(0, b.timeMs() + d);
        return new LyricLine(t, b.text(), ws);
    }

    private void cycleSinger() {
        ELine l = sel();
        if (l == null) return;
        l.singer = (l.singer + 1) % 3;
        changed();
    }

    /** Выбранная строка становится бэк-вокалом предыдущей (часто «(ooh)» идёт отдельной строкой). */
    private void mergeIntoBg() {
        ELine l = sel();
        if (l == null || line == 0) return;
        ELine prev = lines.get(line - 1);
        String text = lineText(l);
        if (text.isBlank()) return;
        List<LyricLine.Word> ws = new ArrayList<>();
        for (EWord w : l.words) if (w.t >= 0) ws.add(new LyricLine.Word(w.t, w.text, w.color));
        boolean timed = ws.size() == l.words.size() && !ws.isEmpty();
        long t = l.t >= 0 ? l.t : prev.t >= 0 ? prev.t : LyricLine.UNSYNCED;
        String joined = prev.bg != null ? prev.bg.text() + " " + text : text;
        List<LyricLine.Word> all = new ArrayList<>();
        if (prev.bg != null && prev.bg.hasWordTimings() && timed) all.addAll(prev.bg.words());
        if (timed) all.addAll(ws);
        long bt = prev.bg != null && prev.bg.timeMs() != LyricLine.UNSYNCED ? Math.min(prev.bg.timeMs(), t) : t;
        prev.bg = new LyricLine(bt, joined, timed && (prev.bg == null || prev.bg.hasWordTimings()) ? all : null);
        lines.remove(line);
        line--;
        word = 0;
        fieldLine = -1;
        syncField();
        changed();
    }

    private void shiftWord(long d) {
        ELine l = sel();
        EWord w = selWord();
        if (l == null || w == null) return;
        if (w.t < 0) ensureTimed(l, l.t >= 0 ? l.t : nowMs());
        w.t = Math.max(0, w.t + d);
        if (word == 0 || w.t < l.t) l.t = Math.min(l.t, w.t);
        changed();
    }

    private void lineNow() {
        ELine l = sel();
        if (l == null || !playingThis()) return;
        if (l.t < 0) ensureTimed(l, nowMs());
        else shiftLine(l, nowMs() - l.t);
        changed();
    }

    private void wordNow() {
        ELine l = sel();
        EWord w = selWord();
        if (l == null || w == null || !playingThis()) return;
        long now = Math.max(0, nowMs());
        ensureTimed(l, now);
        w.t = now;
        if (word == 0 || now < l.t) l.t = now;
        changed();
    }

    /**
     * «Простукивание»: выбранное слово встаёт на текущий момент, следующие сдвигаются вместе с ним (их потом тоже
     * простучат), и выбор переходит дальше. Первое слово заодно ставит время строки.
     */
    private void tap() {
        ELine l = sel();
        if (l == null || !playingThis()) return;
        long now = Math.max(0, nowMs());
        if (l.words.isEmpty()) {
            l.t = now;
            changed();
            nextLine();
            return;
        }
        int wi = Math.max(0, Math.min(word, l.words.size() - 1));
        ensureTimed(l, now);
        long d = now - l.words.get(wi).t;
        for (int i = wi; i < l.words.size(); i++) l.words.get(i).t = Math.max(0, l.words.get(i).t + d);
        if (wi == 0) l.t = now;
        changed();
        if (wi + 1 < l.words.size()) word = wi + 1;
        else nextLine();
    }

    private void nextLine() {
        if (line + 1 < lines.size()) { line++; word = 0; syncField(); reveal(); }
    }

    private void moveWord(int dir) {
        ELine l = sel();
        if (l == null) return;
        int nw = word + dir;
        if (nw >= 0 && nw < l.words.size()) { word = nw; return; }
        int nl = line + dir;
        if (nl < 0 || nl >= lines.size()) return;
        line = nl;
        word = dir > 0 ? 0 : Math.max(0, lines.get(nl).words.size() - 1);
        syncField();
        reveal();
    }

    private void selectLine(int i) {
        if (i < 0 || i >= lines.size()) return;
        line = i;
        word = 0;
        syncField();
        reveal();
    }

    private void reveal() {
        int rows = lh / ROW;
        if (line < listFirst) listFirst = line;
        if (line >= listFirst + rows) listFirst = line - rows + 1;
        listFirst = Math.max(0, Math.min(listFirst, Math.max(0, lines.size() - rows)));
    }

    private void syncField() {
        if (field == null || fieldLine == line) return;
        ELine l = sel();
        field.setValue(l == null ? "" : lineText(l));
        field.setCursorPosition(0);
        field.setHighlightPos(0);
        fieldLine = line;
    }

    private static String lineText(ELine l) {
        if (l.words.isEmpty()) return l.text;
        StringBuilder sb = new StringBuilder();
        for (EWord w : l.words) { if (sb.length() > 0) sb.append(' '); sb.append(w.text); }
        return sb.toString();
    }

    /** Новый текст строки: время и цвет остаются у слов на тех же местах, новые слова встают после предыдущего. */
    private void applyText() {
        ELine l = sel();
        if (l == null || field == null) return;
        String v = field.getValue().strip();
        if (v.equals(lineText(l))) return;
        List<EWord> nw = new ArrayList<>();
        String[] parts = v.isEmpty() ? new String[0] : v.split("\\s+");
        for (int i = 0; i < parts.length; i++) {
            if (i < l.words.size()) {
                EWord old = l.words.get(i);
                nw.add(new EWord(parts[i], old.t, old.color));
            } else {
                long prev = nw.isEmpty() ? l.t : nw.get(i - 1).t;
                nw.add(new EWord(parts[i], prev < 0 ? -1 : prev + 300, -1));
            }
        }
        l.words = nw;
        l.text = v;
        word = Math.min(word, Math.max(0, nw.size() - 1));
        changed();
    }

    private void setColor(int rgb) {
        EWord w = selWord();
        if (w == null) return;
        w.color = rgb;
        changed();
    }

    private void colorLine() {
        ELine l = sel();
        EWord w = selWord();
        if (l == null || w == null) return;
        for (EWord x : l.words) x.color = w.color;
        changed();
    }

    private void listen(long t) {
        if (!playingThis() || t < 0) return;
        PlayerController ctl = PlayerController.I;
        ctl.seekTo(Math.max(0, t + TrackLyrics.totalShift() - 600));
        if (!ctl.engine().isPlaying()) ctl.togglePause();
    }

    // ---------- сохранение ----------

    private String toLrc() {
        int n = lines.size();
        long[] times = new long[n];
        boolean any = false;
        for (int i = 0; i < n; i++) { times[i] = lines.get(i).t; any |= times[i] >= 0; }
        StringBuilder sb = new StringBuilder();
        if (!any) {
            for (ELine l : lines) sb.append(lineText(l)).append('\n');
            return sb.toString();
        }
        for (int i = 0; i < n; i++) {
            if (times[i] >= 0) continue;
            int p = i - 1, q = i + 1;
            while (p >= 0 && lines.get(p).t < 0) p--;
            while (q < n && lines.get(q).t < 0) q++;
            if (p >= 0 && q < n) times[i] = lines.get(p).t + (lines.get(q).t - lines.get(p).t) * (i - p) / (q - p);
            else if (p >= 0) times[i] = lines.get(p).t + 2500L * (i - p);
            else times[i] = Math.max(0, lines.get(q).t - 2500L * (q - i));
        }
        sb.append("[ti:").append(track == null ? "" : track.title()).append("]\n");
        sb.append("[ar:").append(track == null ? "" : track.artist()).append("]\n");
        sb.append("[re:Overtone lyrics editor]\n");
        boolean duet = false;
        for (ELine l : lines) duet |= l.singer != LyricLine.MAIN;
        for (int i = 0; i < n; i++) {
            ELine l = lines.get(i);
            long lt = times[i];
            sb.append('[').append(ts(lt)).append(']');
            // голос дуэта — как у Lyricify и AMLL: v1, v2, v1000 (все вместе)
            if (duet) sb.append(l.singer == LyricLine.SECOND ? "v2:" : l.singer == LyricLine.BOTH ? "v1000:" : "v1:");
            if (l.words.isEmpty()) { sb.append(l.text).append('\n'); appendBg(sb, l.bg); continue; }
            long nextT = i + 1 < n ? times[i + 1] : -1;
            WordTimings est = null;
            for (EWord w : l.words) {
                if (w.t >= 0) continue;
                est = WordTimings.of(new LyricLine(lt, lineText(l)), nextT >= 0 ? new LyricLine(nextT, "") : null);
                break;
            }
            long prev = lt;
            for (int k = 0; k < l.words.size(); k++) {
                EWord w = l.words.get(k);
                long t = w.t >= 0 ? w.t : est != null && k < est.start.length ? est.start[k] : prev;
                t = Math.max(prev, Math.max(lt, t));
                prev = t;
                if (k > 0) sb.append(' ');
                sb.append('<').append(ts(t)).append('>');
                if (w.color >= 0) sb.append(String.format(Locale.ROOT, "{#%06X}", w.color & 0xFFFFFF));
                sb.append(w.text);
            }
            sb.append('\n');
            appendBg(sb, l.bg);
        }
        return sb.toString();
    }

    /** Бэк-вокал — отдельной строкой [bg: …] сразу после своей строки. */
    private static void appendBg(StringBuilder sb, LyricLine bg) {
        if (bg == null || bg.text() == null || bg.text().isBlank()) return;
        sb.append("[bg:");
        if (bg.hasWordTimings()) {
            for (int k = 0; k < bg.words().size(); k++) {
                LyricLine.Word w = bg.words().get(k);
                if (k > 0) sb.append(' ');
                sb.append('<').append(ts(w.timeMs())).append('>');
                if (w.color() >= 0) sb.append(String.format(Locale.ROOT, "{#%06X}", w.color() & 0xFFFFFF));
                sb.append(w.text());
            }
        } else {
            sb.append(bg.text().replace("]", ")"));
        }
        sb.append("]\n");
    }

    private static String ts(long ms) {
        ms = Math.max(0, ms);
        return String.format(Locale.ROOT, "%02d:%02d.%03d", ms / 60000, ms / 1000 % 60, ms % 1000);
    }

    private static String fmt(long ms) {
        if (ms < 0) return "--:--";
        return String.format(Locale.ROOT, "%d:%02d.%03d", ms / 60000, ms / 1000 % 60, ms % 1000);
    }

    private void save() {
        applyText();
        if (PlayerController.I.saveEditedLyrics(track, toLrc())) {
            dirty = false;
            closeAnimated(() -> Game.open(parent));
        } else {
            note = PlayerController.I.status;
        }
    }

    // ---------- отрисовка ----------

    @Override
    protected void draw(Canvas g, int mx, int my, float delta) {
        th = PlayerTheme.current();
        buttons.clear();
        th.window(g, px, py, W, H);
        String head = T.get("editor.title");
        g.text(font, head, px + 10, py + 8, th.title);
        String sub = track == null ? "" : track.artist() + " — " + track.title();
        int hx = px + 16 + font.width(head);
        g.text(font, font.plainSubstrByWidth(sub, W - (hx - px) - 30), hx, py + 8, th.headDim());
        if (dirty) g.text(font, "●", px + W - 16, py + 9, th.accentInk);

        if (lines.isEmpty()) {
            String e = T.get("editor.empty");
            g.text(font, e, px + (W - font.width(e)) / 2, py + H / 2 - 4, PlayerTheme.TEXT_DIM);
            footer(g, mx, my);
            return;
        }
        drawList(g, mx, my);
        drawLine(g, mx, my);
        footer(g, mx, my);
        if (!transitioning()) drawWidgets(g, mx, my, delta);
    }

    private int playingLine() {
        if (!playingThis()) return -1;
        long now = nowMs();
        int best = -1;
        long bt = -1;
        for (int i = 0; i < lines.size(); i++) {
            long t = lines.get(i).t;
            if (t >= 0 && t <= now && t >= bt) { bt = t; best = i; }
        }
        return best;
    }

    private void drawList(Canvas g, int mx, int my) {
        PlayerTheme.rrect(g, lx - 2, ly - 2, lw + 4, lh + 4, 4, th.panel2);
        int rows = lh / ROW;
        int playing = playingLine();
        int tw = font.width("0:00.0") + 4;
        for (int r = 0; r < rows; r++) {
            int i = listFirst + r;
            if (i >= lines.size()) break;
            ELine l = lines.get(i);
            int y = ly + r * ROW;
            boolean hover = mx >= lx && mx < lx + lw && my >= y && my < y + ROW;
            if (i == line) PlayerTheme.rrect(g, lx, y, lw, ROW, 2, th.rowCurrent);
            else if (hover) PlayerTheme.rrect(g, lx, y, lw, ROW, 2, th.hover);
            if (i == playing) g.fill(lx, y + 2, lx + 2, y + ROW - 2, th.accent);
            String t = l.t < 0 ? "--:--" : fmt(l.t).substring(0, fmt(l.t).length() - 2);
            g.text(font, t, lx + 4, y + 2, l.t < 0 ? PlayerTheme.WARN : PlayerTheme.TEXT_DIM);
            String text = lineText(l);
            if (text.isBlank()) text = "♪";
            g.text(font, font.plainSubstrByWidth(text, lw - tw - 8), lx + 4 + tw, y + 2, i == line ? PlayerTheme.TEXT_MAIN : PlayerTheme.TEXT_MID);
        }
        if (lines.size() > rows) {
            int bh = Math.max(10, lh * rows / lines.size());
            int by = ly + (lh - bh) * listFirst / Math.max(1, lines.size() - rows);
            g.fill(lx + lw + 1, by, lx + lw + 2, by + bh, PlayerTheme.argb(0xFFFFFF, 60));
        }
    }

    private void drawLine(Canvas g, int mx, int my) {
        ELine l = sel();
        if (l == null) return;
        int y = ly;
        g.text(font, T.get("editor.line", line + 1, lines.size()) + "  ·  " + fmt(l.t), rx, y + 1, PlayerTheme.TEXT_MID);
        String voice = T.get("editor.voice", T.get("editor.voice." + l.singer));
        int vw = font.width(voice) + 8;
        btnAt(g, mx, my, rx + rw - vw, y - 2, vw, voice, this::cycleSinger, true);
        y += 12;
        int bx = rx;
        bx = btn(g, mx, my, bx, y, "−1s", () -> shiftLine(sel(), -1000), l.t >= 0);
        bx = btn(g, mx, my, bx, y, "−0.1", () -> shiftLine(sel(), -100), l.t >= 0);
        bx = btn(g, mx, my, bx, y, "−0.01", () -> shiftLine(sel(), -10), l.t >= 0);
        bx = btn(g, mx, my, bx, y, T.get("editor.now"), this::lineNow, playingThis());
        bx = btn(g, mx, my, bx, y, "+0.01", () -> shiftLine(sel(), 10), l.t >= 0);
        bx = btn(g, mx, my, bx, y, "+0.1", () -> shiftLine(sel(), 100), l.t >= 0);
        bx = btn(g, mx, my, bx, y, "+1s", () -> shiftLine(sel(), 1000), l.t >= 0);
        btn(g, mx, my, bx, y, T.get("editor.listen"), () -> listen(sel().t), playingThis() && l.t >= 0);
        y += 18;

        PlayerTheme.rrect(g, rx, y, rw - 66, 14, 3, field != null && field.isFocused() ? th.accent : th.trackBg);
        PlayerTheme.rrect(g, rx + 1, y + 1, rw - 68, 12, 2, th.fieldBg);
        if (field != null) { field.setX(rx + 4); field.setY(y + 3); }
        btnAt(g, mx, my, rx + rw - 62, y + 1, 62, T.get("editor.apply"), this::applyText, true);
        y += 20;

        // слова
        chips.clear();
        int cx = rx, cy = y, row = 0, selRow = 0;
        List<int[]> all = new ArrayList<>();
        for (int i = 0; i < l.words.size(); i++) {
            int w = font.width(l.words.get(i).text) + 8;
            if (cx + w > rx + rw && cx > rx) { cx = rx; row++; }
            all.add(new int[]{cx, row, Math.min(w, rw), 12, i});
            if (i == word) selRow = row;
            cx += Math.min(w, rw) + 3;
        }
        int firstRow = Math.max(0, selRow - 3);
        for (int[] c : all) {
            if (c[1] < firstRow || c[1] > firstRow + 3) continue;
            int yy = cy + (c[1] - firstRow) * 15;
            EWord w = l.words.get(c[4]);
            boolean on = c[4] == word, hover = mx >= c[0] && mx < c[0] + c[2] && my >= yy && my < yy + 12;
            PlayerTheme.rrect(g, c[0], yy, c[2], 12, 3, on ? PlayerTheme.argb(th.accentRgb, 90) : hover ? th.hover : th.trackBg);
            if (on) PlayerTheme.ring(g, c[0], yy, c[2], 12, 3, th.accent);
            int col = w.color >= 0 ? 0xFF000000 | w.color : PlayerTheme.TEXT_MAIN;
            g.text(font, font.plainSubstrByWidth(w.text, c[2] - 6), c[0] + 4, yy + 2, col);
            chips.add(new int[]{c[0], yy, c[2], 12, c[4]});
        }
        if (l.words.isEmpty()) g.text(font, T.get("editor.no_words"), rx, cy + 2, PlayerTheme.TEXT_DIM);
        y = cy + 4 * 15 + 2;

        drawTimeline(g, mx, my, l, y);
        y += tlh + 8;

        EWord w = selWord();
        String wl = w == null ? T.get("editor.no_word") : T.get("editor.word", word + 1, l.words.size()) + "  «" + w.text + "»  ·  " + fmt(w.t);
        g.text(font, font.plainSubstrByWidth(wl, rw), rx, y + 1, PlayerTheme.TEXT_MID);
        y += 12;
        boolean wok = w != null;
        bx = rx;
        bx = btn(g, mx, my, bx, y, "−0.1", () -> shiftWord(-100), wok);
        bx = btn(g, mx, my, bx, y, "−0.01", () -> shiftWord(-10), wok);
        bx = btn(g, mx, my, bx, y, T.get("editor.now"), this::wordNow, wok && playingThis());
        bx = btn(g, mx, my, bx, y, "+0.01", () -> shiftWord(10), wok);
        bx = btn(g, mx, my, bx, y, "+0.1", () -> shiftWord(100), wok);
        btn(g, mx, my, bx, y, T.get("editor.listen"), () -> { EWord x = selWord(); if (x != null) listen(x.t); }, wok && playingThis() && w.t >= 0);
        y += 18;

        g.text(font, T.get("editor.color"), rx, y + 2, PlayerTheme.TEXT_MID);
        int sx = rx + font.width(T.get("editor.color")) + 6;
        for (int rgb : SWATCHES) {
            boolean on = w != null && w.color == rgb;
            boolean hover = mx >= sx && mx < sx + 12 && my >= y && my < y + 12;
            PlayerTheme.rrect(g, sx, y, 12, 12, 2, 0xFF000000 | rgb);
            if (on || hover) PlayerTheme.ring(g, sx - 1, y - 1, 14, 14, 3, on ? PlayerTheme.TEXT_MAIN : PlayerTheme.TEXT_MID);
            final int c = rgb;
            buttons.add(new B(sx, y, 12, 12, "", () -> setColor(c), wok));
            sx += 15;
        }
        sx += 3;
        sx = btn(g, mx, my, sx, y, T.get("editor.custom"), () -> {
            EWord x = selWord();
            if (x == null) return;
            Game.open(new ColorPickerScreen(this, x.color >= 0 ? x.color : 0xFFFFFF, this::setColor));
        }, wok);
        sx = btn(g, mx, my, sx, y, "×", () -> setColor(-1), wok && w.color >= 0);
        y += 16;
        int after = btn(g, mx, my, rx, y, T.get("editor.whole_line"), this::colorLine, wok);
        btn(g, mx, my, after, y, T.get("editor.to_bg"), this::mergeIntoBg, line > 0 && !lineText(l).isBlank());
        y += 17;
        if (l.bg != null) {
            String b = T.get("editor.bg", l.bg.text());
            g.text(font, font.plainSubstrByWidth(b, rw - 20), rx, y + 2, PlayerTheme.TEXT_DIM);
            btnAt(g, mx, my, rx + rw - 14, y, 14, "×", () -> { ELine x = sel(); if (x != null) { x.bg = null; changed(); } }, true);
        }
    }

    private void drawTimeline(Canvas g, int mx, int my, ELine l, int y) {
        tlx = rx; tly = y; tlw = rw; tlh = 26;
        long start = l.t >= 0 ? l.t : -1;
        for (EWord w : l.words) if (w.t >= 0 && (start < 0 || w.t < start)) start = w.t;
        long end = -1;
        for (int i = line + 1; i < lines.size(); i++) if (lines.get(i).t >= 0) { end = lines.get(i).t; break; }
        long lastW = start;
        for (EWord w : l.words) lastW = Math.max(lastW, w.t);
        if (end < 0 || end <= start) end = Math.max(lastW + 1500, start + 4000);
        end = Math.max(end, lastW + 400);
        start = Math.max(0, start - 300);
        if (dragWord < 0) { rangeStart = start; rangeEnd = Math.max(start + 1000, end); }
        PlayerTheme.rrect(g, tlx, tly, tlw, tlh, 3, th.panel2);
        if (l.t < 0 && l.words.stream().allMatch(w -> w.t < 0)) {
            String s = T.get("editor.unsynced");
            g.text(font, s, tlx + (tlw - font.width(s)) / 2, tly + 9, PlayerTheme.TEXT_DIM);
            return;
        }
        for (int i = 0; i < l.words.size(); i++) {
            EWord w = l.words.get(i);
            if (w.t < 0) continue;
            int x0 = tx(w.t);
            int x1 = i + 1 < l.words.size() && l.words.get(i + 1).t >= 0 ? tx(l.words.get(i + 1).t) : Math.min(tlx + tlw - 1, x0 + 30);
            int col = w.color >= 0 ? w.color : th.accentRgb;
            if (x1 > x0) {
                g.fill(x0, tly + tlh - 6, x1 - 1, tly + tlh - 2, PlayerTheme.argb(col, i == word ? 230 : 120));
                String t = font.plainSubstrByWidth(w.text, Math.max(0, x1 - x0 - 4));
                if (!t.isEmpty()) g.text(font, t, x0 + 3, tly + 6, i == word ? PlayerTheme.TEXT_MAIN : PlayerTheme.TEXT_MID);
            }
            boolean hot = i == word || i == dragWord || Math.abs(mx - x0) <= 2 && my >= tly && my < tly + tlh;
            g.fill(x0, tly + 1, x0 + 1, tly + tlh - 1, hot ? th.accent : PlayerTheme.argb(0xFFFFFF, 110));
            g.fill(x0 - 1, tly + 1, x0 + 2, tly + 4, hot ? th.accent : PlayerTheme.argb(0xFFFFFF, 150));
        }
        if (playingThis()) {
            long now = nowMs();
            if (now >= rangeStart && now <= rangeEnd) {
                int x = tx(now);
                g.fill(x, tly - 2, x + 1, tly + tlh + 2, 0xFFFFFFFF);
            }
        }
    }

    private int tx(long t) {
        double f = (t - rangeStart) / (double) Math.max(1, rangeEnd - rangeStart);
        return tlx + 1 + (int) Math.round(Math.max(0, Math.min(1, f)) * (tlw - 3));
    }

    private long tAt(double x) {
        double f = (x - tlx - 1) / Math.max(1.0, tlw - 3);
        return rangeStart + Math.round(Math.max(0, Math.min(1, f)) * (rangeEnd - rangeStart));
    }

    private void footer(Canvas g, int mx, int my) {
        int y = py + H - 24;
        String tip = !note.isEmpty() ? note
                : exitArmed ? T.get("editor.unsaved")
                : !playingThis() && track != null ? T.get("editor.other_track")
                : T.get("editor.hint");
        int color = exitArmed || !note.isEmpty() ? PlayerTheme.WARN : PlayerTheme.TEXT_DIM;
        int sw = font.width(T.get("editor.save")) + 16, cw = font.width(T.get("editor.cancel")) + 16;
        int tipW = W - 20 - sw - cw - 10;
        List<net.minecraft.util.FormattedCharSequence> ls = font.split(Component.literal(tip), tipW);
        for (int i = 0; i < Math.min(2, ls.size()); i++) g.text(font, ls.get(i), px + 10, y + (ls.size() > 1 ? i * 10 : 5), color);
        btnAt(g, mx, my, px + W - 10 - sw - cw - 4, y + 2, cw, T.get("editor.cancel"), this::onClose, true);
        int bx = px + W - 10 - sw;
        boolean hover = mx >= bx && mx < bx + sw && my >= y + 2 && my < y + 16;
        PlayerTheme.rrect(g, bx, y + 2, sw, 14, 3, lines.isEmpty() ? th.trackBg : hover ? th.accentHover : th.accent);
        String s = T.get("editor.save");
        g.text(font, s, bx + (sw - font.width(s)) / 2, y + 5, lines.isEmpty() ? PlayerTheme.TEXT_DIM : PlayerTheme.ON_ACCENT);
        buttons.add(new B(bx, y + 2, sw, 14, s, this::save, !lines.isEmpty() && track != null));
    }

    private int btn(Canvas g, int mx, int my, int x, int y, String label, Runnable act, boolean on) {
        int w = font.width(label) + 8;
        btnAt(g, mx, my, x, y, w, label, act, on);
        return x + w + 3;
    }

    private void btnAt(Canvas g, int mx, int my, int x, int y, int w, String label, Runnable act, boolean on) {
        boolean hover = on && mx >= x && mx < x + w && my >= y && my < y + 13;
        PlayerTheme.rrect(g, x, y, w, 13, 3, hover ? th.hover : th.trackBg);
        g.text(font, label, x + (w - font.width(label)) / 2, y + 3, on ? PlayerTheme.TEXT_MAIN : PlayerTheme.TEXT_DIM);
        buttons.add(new B(x, y, w, 13, label, act, on));
    }

    // ---------- ввод ----------

    @Override
    protected boolean onClick(double x, double y, int button, boolean doubleClick) {
        note = "";
        if (super.onClick(x, y, button, doubleClick) && field != null && field.isFocused()) return true;
        if (field != null && field.isFocused() && !(x >= field.getX() && x < field.getX() + field.getWidth() && y >= field.getY() - 2 && y < field.getY() + 12)) {
            applyText();
            field.setFocused(false);
            setFocused(null);
        }
        for (B b : List.copyOf(buttons)) {
            if (b.in(x, y)) { if (b.on()) b.act().run(); return true; }
        }
        for (int[] c : chips) {
            if (x >= c[0] && x < c[0] + c[2] && y >= c[1] && y < c[1] + c[3]) {
                word = c[4];
                if (doubleClick) { EWord w = selWord(); if (w != null) listen(w.t); }
                return true;
            }
        }
        ELine l = sel();
        if (l != null && x >= tlx && x < tlx + tlw && y >= tly && y < tly + tlh) {
            int best = -1, bd = 4;
            for (int i = 0; i < l.words.size(); i++) {
                if (l.words.get(i).t < 0) continue;
                int d = Math.abs((int) x - tx(l.words.get(i).t));
                if (d <= bd) { bd = d; best = i; }
            }
            if (best >= 0) { word = best; dragWord = best; return true; }
            listen(tAt(x) + 600);
            return true;
        }
        if (x >= lx && x < lx + lw && y >= ly && y < ly + lh) {
            int i = listFirst + (int) ((y - ly) / ROW);
            if (i < lines.size()) {
                selectLine(i);
                if (doubleClick) listen(lines.get(i).t);
            }
            return true;
        }
        return false;
    }

    @Override
    protected boolean onDrag(double x, double y, int button, double dx, double dy) {
        ELine l = sel();
        if (dragWord >= 0 && l != null && dragWord < l.words.size()) {
            EWord w = l.words.get(dragWord);
            w.t = Math.max(0, tAt(x));
            if (dragWord == 0 || w.t < l.t) l.t = dragWord == 0 ? w.t : Math.min(l.t, w.t);
            changed();
            return true;
        }
        return super.onDrag(x, y, button, dx, dy);
    }

    @Override
    protected boolean onRelease(double x, double y, int button) {
        dragWord = -1;
        return super.onRelease(x, y, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (mx >= lx && mx < lx + lw && my >= ly && my < ly + lh) {
            int rows = lh / ROW;
            listFirst = Math.max(0, Math.min(Math.max(0, lines.size() - rows), listFirst - (int) Math.signum(sy) * 3));
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override
    protected boolean onKey(KeyInput in) {
        int k = in.key();
        if (field != null && field.isFocused()) {
            if (k == Keys.ENTER || k == Keys.KP_ENTER) {
                applyText();
                field.setFocused(false);
                setFocused(null);
                return true;
            }
            if (k == Keys.ESCAPE) { field.setFocused(false); setFocused(null); return true; }
            return super.onKey(in);
        }
        note = "";
        if (k == Keys.ENTER || k == Keys.KP_ENTER) { tap(); return true; }
        if (k == Keys.SPACE) { PlayerController.I.togglePause(); return true; }
        if (k == Keys.UP) { selectLine(line - 1); return true; }
        if (k == Keys.DOWN) { selectLine(line + 1); return true; }
        if (k == Keys.LEFT) { moveWord(-1); return true; }
        if (k == Keys.RIGHT) { moveWord(1); return true; }
        return super.onKey(in);
    }

    @Override
    public void onClose() {
        if (dirty && !exitArmed) { exitArmed = true; return; }
        closeAnimated(() -> Game.open(parent));
    }

    @Override
    protected boolean animated() { return true; }

    @Override
    protected void backdrop(Canvas g, float visible) {
        int dim = PlayerTheme.current().dim;
        g.fill(0, 0, width, height, (Math.round((dim >>> 24) * visible) << 24) | (dim & 0xFFFFFF));
    }

    @Override
    public boolean isPauseScreen() { return parent != null && parent.isPauseScreen(); }
}
