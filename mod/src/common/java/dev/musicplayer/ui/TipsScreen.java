package dev.musicplayer.ui;

import dev.musicplayer.compat.Canvas;
import dev.musicplayer.compat.Game;
import dev.musicplayer.compat.KeyInput;
import dev.musicplayer.compat.Keys;
import dev.musicplayer.compat.ModScreen;
import dev.musicplayer.config.PlayerConfig;
import dev.musicplayer.input.Hotkeys;
import dev.musicplayer.model.Platform;
import dev.musicplayer.util.T;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Подсказки «для самых маленьких»: каждая подсказка — комикс из 2–3 кадров. В кадре уменьшенная копия настоящего
 * окна мода (плеер, настройки, редактор, игра с HUD), нужная кнопка обведена, курсор сам подлетает и кликает,
 * под кадром короткая подпись «что сделать». Кадры проигрываются по очереди, ниже — подробное объяснение.
 * Тексты: tip.&lt;id&gt;.t (заголовок), tip.&lt;id&gt;.1…3 (подписи кадров), tip.&lt;id&gt;.d (подробно).
 */
public final class TipsScreen extends ModScreen {
    private static final int W = 560, H = 340, ROW = 11, LIST_W = 166, BOARD_H = 138, STEP_MS = 2600;

    /** Что нарисовано в кадре. */
    enum M { KEY, MENU, PLAYER, SETTINGS, BROWSER, DEVTOOLS, FOLDER, DOWNLOAD, EDITOR, GAME, DISCORD, DONE, STYLES, SCALE, SNOW, FONT, DUET }

    /** Кадр: что рисовать и что в нём обвести (смысл arg зависит от вида кадра). */
    record Step(M m, String arg) {}

    record Tip(String id, String cat, Step... steps) {}

    private static Step s(M m, String arg) { return new Step(m, arg); }
    private static Step s(M m) { return new Step(m, ""); }

    static final String[] CATS = {"start", "platforms", "player", "lyrics", "hud", "world", "sound", "trouble"};

    static final Tip[] TIPS = {
            new Tip("open", "start", s(M.KEY, "OPEN_PLAYER"), s(M.MENU), s(M.PLAYER, "none")),
            new Tip("pick", "start", s(M.PLAYER, "platforms"), s(M.PLAYER, "login"), s(M.PLAYER, "row")),
            new Tip("search", "start", s(M.PLAYER, "search"), s(M.KEY, "=Enter"), s(M.PLAYER, "row")),
            new Tip("keys", "start", s(M.KEY, "PAUSE"), s(M.KEY, "NEXT"), s(M.KEY, "VOL_UP")),
            new Tip("settings", "start", s(M.KEY, "HUD_SETTINGS"), s(M.PLAYER, "gear"), s(M.SETTINGS, "widget:set.layout:choice")),
            new Tip("updates", "start", s(M.PLAYER, "update"), s(M.BROWSER, "curseforge.com/minecraft/mc-mods/overtone:tips.art.download"), s(M.DONE)),
            new Tip("yandex", "platforms", s(M.PLAYER, "login"), s(M.BROWSER, "ya.ru/device:code"), s(M.BROWSER, "ya.ru/device:tips.art.allow")),
            new Tip("spotify", "platforms", s(M.BROWSER, "developer.spotify.com:tips.art.create_app"), s(M.PLAYER, "login"), s(M.DONE)),
            new Tip("youtube", "platforms", s(M.BROWSER, "music.youtube.com:tips.art.copy_link"), s(M.PLAYER, "search"), s(M.PLAYER, "row")),
            new Tip("ytdlp", "platforms", s(M.SETTINGS, "general:set.ytdlp:choice"), s(M.DOWNLOAD), s(M.DONE)),
            new Tip("soundcloud", "platforms", s(M.BROWSER, "soundcloud.com/you:tips.art.copy_link"), s(M.DEVTOOLS, "Application"), s(M.PLAYER, "login")),
            new Tip("apple_deezer", "platforms", s(M.PLAYER, "platforms"), s(M.SETTINGS, "general:set.full_tracks:toggle"), s(M.DONE)),
            new Tip("local", "platforms", s(M.FOLDER, ".mp3"), s(M.SETTINGS, "general:btn.open_folder:button"), s(M.PLAYER, "row")),
            new Tip("accounts", "platforms", s(M.PLAYER, "accounts"), s(M.PLAYER, "add"), s(M.DONE)),
            new Tip("queue", "player", s(M.PLAYER, "rowadd"), s(M.PLAYER, "queue"), s(M.PLAYER, "shuffle")),
            new Tip("likes", "player", s(M.PLAYER, "heart"), s(M.PLAYER, "liked"), s(M.DONE)),
            new Tip("wave", "player", s(M.PLAYER, "wave"), s(M.PLAYER, "shuffle"), s(M.DONE)),
            new Tip("styles", "player", s(M.SETTINGS, "player:set.style:choice"), s(M.STYLES), s(M.GAME, "widget")),
            new Tip("custombg", "player", s(M.FOLDER, ".png"), s(M.FOLDER, ".gif"), s(M.STYLES)),
            new Tip("scale", "player", s(M.SETTINGS, "player:set.ui_scale:choice"), s(M.SCALE), s(M.DONE)),
            new Tip("share", "player", s(M.GAME, "share"), s(M.PLAYER, "share"), s(M.KEY, "SHARE_ACCEPT")),
            new Tip("snow", "player", s(M.SNOW, "fall"), s(M.SNOW, "play"), s(M.SETTINGS, "player:set.snow_mode:choice")),
            new Tip("lyrics_where", "lyrics", s(M.PLAYER, "lyrics"), s(M.GAME, "subs"), s(M.GAME, "world")),
            new Tip("lyrics_shift", "lyrics", s(M.PLAYER, "shift"), s(M.SETTINGS, "lyrics:set.shift:slider"), s(M.PLAYER, "edit")),
            new Tip("lyrics_own", "lyrics", s(M.FOLDER, ".lrc"), s(M.PLAYER, "lyrics"), s(M.PLAYER, "ownx")),
            new Tip("lyrics_editor", "lyrics", s(M.PLAYER, "edit"), s(M.EDITOR, "marker"), s(M.EDITOR, "save")),
            new Tip("lyrics_tap", "lyrics", s(M.EDITOR, "word"), s(M.KEY, "=Enter"), s(M.EDITOR, "next")),
            new Tip("lyrics_colors", "lyrics", s(M.EDITOR, "word"), s(M.EDITOR, "color"), s(M.GAME, "subscolor")),
            new Tip("lyrics_duet", "lyrics", s(M.EDITOR, "voice"), s(M.EDITOR, "bg"), s(M.DUET)),
            new Tip("fonts", "lyrics", s(M.SETTINGS, "lyrics:btn.lyrics_font:button"), s(M.FONT), s(M.FOLDER, ".ttf")),
            new Tip("hud_widget", "hud", s(M.GAME, "widget"), s(M.SETTINGS, "widget:set.layout:choice"), s(M.SETTINGS, "widget:set.show_mode:choice")),
            new Tip("hud_editor", "hud", s(M.SETTINGS, "footer"), s(M.GAME, "drag"), s(M.GAME, "wheel")),
            new Tip("hud_lyrics", "hud", s(M.SETTINGS, "lyrics:set.lyrics_mode:choice"), s(M.GAME, "subs"), s(M.GAME, "karaoke")),
            new Tip("volume", "hud", s(M.KEY, "VOL_UP"), s(M.GAME, "volume"), s(M.SETTINGS, "volume:set.volume_style:choice")),
            new Tip("viz", "hud", s(M.GAME, "viz"), s(M.SETTINGS, "visualizer:set.viz_style:choice"), s(M.DONE)),
            new Tip("world", "world", s(M.KEY, "WORLD_LYRICS"), s(M.GAME, "world"), s(M.SETTINGS, "world:btn.demo:button")),
            new Tip("cinema", "world", s(M.KEY, "CINEMATIC"), s(M.GAME, "cinema"), s(M.DONE)),
            new Tip("discord", "world", s(M.DISCORD), s(M.SETTINGS, "general:set.discord:toggle")),
            new Tip("output", "sound", s(M.SETTINGS, "general:set.audio_backend:choice"), s(M.SETTINGS, "general:set.audio_device:choice"), s(M.DONE)),
            new Tip("game_volume", "sound", s(M.SETTINGS, "general:set.game_volume:toggle"), s(M.DONE)),
            new Tip("cache", "sound", s(M.SETTINGS, "general:set.prefetch:toggle"), s(M.SETTINGS, "general:set.disk_cache:toggle"), s(M.SETTINGS, "general:btn.clear_cache:button")),
            new Tip("logs", "trouble", s(M.SETTINGS, "general:btn.copy_logs:button"), s(M.KEY, "=Ctrl+V"), s(M.SETTINGS, "info:btn.link_support:button")),
            new Tip("no_sound", "trouble", s(M.PLAYER, "volume"), s(M.SETTINGS, "general:set.audio_backend:choice"), s(M.SETTINGS, "general:btn.copy_logs:button")),
            new Tip("no_lyrics", "trouble", s(M.SETTINGS, "general:set.online_lyrics:toggle"), s(M.FOLDER, ".lrc"), s(M.PLAYER, "edit")),
            new Tip("sc_broken", "trouble", s(M.DEVTOOLS, "Application"), s(M.PLAYER, "login"), s(M.DONE)),
    };

    private final Screen parent;
    private int selected;
    private final List<Integer> shown = new ArrayList<>();
    /** Строки списка: индекс подсказки или -1-k для заголовка раздела k. */
    private final List<Integer> rows = new ArrayList<>();
    private int first;
    private String query = "";
    private EditBox search;
    private PlayerTheme th;
    private int px, py, lx, ly, lh, rx, rw;
    /** Когда выбрана подсказка: комикс начинается с первого кадра. */
    private long pickedAt = System.currentTimeMillis();
    /** Кадр, выбранный кликом (-1 — проигрывать по очереди). */
    private int pinned = -1;
    private final int[][] frames = new int[3][4];

    public TipsScreen(Screen parent, String cat) {
        super(Component.literal(T.get("tips.title")));
        this.parent = parent;
        if (cat != null) for (int i = 0; i < TIPS.length; i++) if (TIPS[i].cat.equals(cat)) { selected = i; break; }
    }

    @Override
    protected void init() {
        GuiFit.fit(this, W + 16, H + 16);
        px = (width - W) / 2;
        py = (height - H) / 2;
        lx = px + 10; ly = py + 30; lh = H - 30 - 10;
        rx = px + 10 + LIST_W + 12; rw = W - LIST_W - 32;
        search = PlayerTheme.field(new EditBox(font, px + W - 10 - 170 + 4, py + 8, 162, 10, Component.empty()));
        search.setBordered(false);
        search.setMaxLength(40);
        search.setHint(Component.literal(T.get("tips.search")));
        search.setValue(query);
        search.setResponder(s -> { query = s; refilter(); });
        addRenderableWidget(search);
        refilter();
        reveal();
    }

    private static Object[] keyArgs() {
        Hotkeys.Action[] keys = {Hotkeys.Action.OPEN_PLAYER, Hotkeys.Action.HUD_SETTINGS, Hotkeys.Action.PREV, Hotkeys.Action.PAUSE,
                Hotkeys.Action.NEXT, Hotkeys.Action.VOL_DOWN, Hotkeys.Action.VOL_UP, Hotkeys.Action.WORLD_LYRICS, Hotkeys.Action.CINEMATIC};
        Object[] names = new Object[keys.length];
        for (int i = 0; i < keys.length; i++) names[i] = Hotkeys.keyName(keys[i]);
        return names;
    }

    private static String title(Tip t) { return T.get("tip." + t.id + ".t"); }
    /** Текст подсказки; %1$s… — текущие клавиши игрока (их можно переназначить). */
    private static String text(Tip t) { return T.get("tip." + t.id + ".d", keyArgs()); }
    private static String caption(Tip t, int i) { return T.get("tip." + t.id + "." + (i + 1), keyArgs()); }

    private void select(int i) {
        if (i == selected) return;
        selected = i;
        pickedAt = System.currentTimeMillis();
        pinned = -1;
    }

    private void refilter() {
        shown.clear();
        rows.clear();
        String q = query.strip().toLowerCase(Locale.ROOT);
        for (int c = 0; c < CATS.length; c++) {
            boolean head = false;
            String catName = T.get("tips.cat." + CATS[c]).toLowerCase(Locale.ROOT);
            for (int i = 0; i < TIPS.length; i++) {
                Tip t = TIPS[i];
                if (!t.cat.equals(CATS[c])) continue;
                if (!q.isEmpty() && !searchable(t, catName).contains(q)) continue;
                if (!head) { rows.add(-1 - c); head = true; }
                rows.add(i);
                shown.add(i);
            }
        }
        if (!shown.isEmpty() && !shown.contains(selected)) select(shown.get(0));
        first = 0;
        reveal();
    }

    private static String searchable(Tip t, String catName) {
        StringBuilder sb = new StringBuilder(title(t)).append(' ').append(text(t)).append(' ').append(catName);
        for (int i = 0; i < t.steps.length; i++) sb.append(' ').append(caption(t, i));
        return sb.toString().toLowerCase(Locale.ROOT);
    }

    private void reveal() {
        int vis = lh / ROW, at = rows.indexOf(selected);
        if (at < 0) return;
        if (at < first) first = Math.max(0, at - 1);
        if (at >= first + vis) first = at - vis + 1;
        first = Math.max(0, Math.min(first, Math.max(0, rows.size() - vis)));
    }

    private void step(int d) {
        int i = shown.indexOf(selected);
        if (i < 0) return;
        int n = Math.max(0, Math.min(shown.size() - 1, i + d));
        select(shown.get(n));
        reveal();
    }

    @Override
    protected void draw(Canvas g, int mx, int my, float delta) {
        th = PlayerTheme.current();
        th.window(g, px, py, W, H);
        g.text(font, "? " + T.get("tips.title"), px + 12, py + 8, th.title);
        int sx = px + W - 10 - 170;
        PlayerTheme.rrect(g, sx, py + 4, 170, 15, 3, search != null && search.isFocused() ? th.accent : th.trackBg);
        PlayerTheme.rrect(g, sx + 1, py + 5, 168, 13, 2, th.fieldBg);

        PlayerTheme.rrect(g, lx - 2, ly - 2, LIST_W + 4, lh + 4, 4, th.panel2);
        int vis = lh / ROW;
        for (int r = 0; r < vis; r++) {
            int k = first + r;
            if (k >= rows.size()) break;
            int id = rows.get(k), y = ly + r * ROW;
            if (id < 0) {
                String c = T.get("tips.cat." + CATS[-1 - id]).toUpperCase(Locale.ROOT);
                g.text(font, font.plainSubstrByWidth(c, LIST_W - 8), lx + 3, y + 2, th.accentInk);
                continue;
            }
            boolean hover = mx >= lx && mx < lx + LIST_W && my >= y && my < y + ROW;
            if (id == selected) PlayerTheme.rrect(g, lx, y, LIST_W, ROW, 2, th.rowCurrent);
            else if (hover) PlayerTheme.rrect(g, lx, y, LIST_W, ROW, 2, th.hover);
            g.text(font, font.plainSubstrByWidth(title(TIPS[id]), LIST_W - 12), lx + 7, y + 2,
                    id == selected ? PlayerTheme.TEXT_MAIN : PlayerTheme.TEXT_MID);
        }
        if (rows.isEmpty()) g.text(font, T.get("tips.nothing"), lx + 4, ly + 4, PlayerTheme.TEXT_DIM);
        if (rows.size() > vis) {
            int bh = Math.max(10, lh * vis / rows.size());
            int by = ly + (lh - bh) * first / Math.max(1, rows.size() - vis);
            g.fill(lx + LIST_W + 1, by, lx + LIST_W + 2, by + bh, PlayerTheme.argb(PlayerTheme.TEXT_MAIN, 70));
        }

        if (!shown.isEmpty()) drawTip(g, TIPS[selected], mx, my);
        if (!transitioning()) drawWidgets(g, mx, my, delta);
    }

    private void drawTip(Canvas g, Tip t, int mx, int my) {
        th.content(g, rx - 5, ly - 4, rw + 10, py + H - 8 - ly + 4);
        g.text(font, font.plainSubstrByWidth(title(t), rw), rx, ly, PlayerTheme.TEXT_MAIN);

        int n = t.steps.length, gap = 14, top = ly + 13;
        int fw = (rw - (n - 1) * gap) / n, fh = 90;
        long el = System.currentTimeMillis() - pickedAt;
        int cur = pinned >= 0 ? pinned : (int) ((el / STEP_MS) % n);
        float u = pinned >= 0 ? Math.min(1f, el / (float) STEP_MS) : (el % STEP_MS) / (float) STEP_MS;
        Board b = new Board(g, font, th);
        for (int i = 0; i < 3; i++) frames[i][2] = 0;
        for (int i = 0; i < n; i++) {
            int fx = rx + i * (fw + gap);
            frames[i][0] = fx; frames[i][1] = top; frames[i][2] = fw; frames[i][3] = fh;
            boolean active = i == cur;
            PlayerTheme.rrect(g, fx, top, fw, fh, 4, th.panel2);
            if (active) PlayerTheme.ring(g, fx - 1, top - 1, fw + 2, fh + 2, 5, th.accent);
            int[] target = b.frame(t.steps[i], fx + 3, top + 3, fw - 6, fh - 6, active ? u : 0f);
            if (active && target != null) b.pointAt(target, fx + fw / 2, top + fh - 4, u);
            if (!active) PlayerTheme.rrect(g, fx, top, fw, fh, 4, th.light ? PlayerTheme.argb(0xFFFFFF, 120) : PlayerTheme.argb(0x000000, 105));
            // номер шага: круглая плашка в углу кадра, пройденные — с галочкой
            boolean done = i < cur;
            PlayerTheme.circle(g, fx + 7, top + 7, 6, active ? th.accent : done ? 0xFF3FAF5A : th.trackBg);
            String num = done ? "✔" : String.valueOf(i + 1);
            g.text(font, num, fx + 7 - font.width(num) / 2 + 1, top + 3, active ? PlayerTheme.ON_ACCENT : done ? 0xFFFFFFFF : PlayerTheme.TEXT_MID, false);
            if (i < n - 1) PlayerTheme.tri(g, fx + fw + 4, top + fh / 2, 6, 9, true, i < cur ? th.accent : PlayerTheme.argb(PlayerTheme.TEXT_DIM, 160));

            List<FormattedCharSequence> cap = font.split(Component.literal(caption(t, i)), Math.round(fw / 0.8f));
            for (int k = 0; k < Math.min(3, cap.size()); k++) {
                g.pushMatrix();
                g.translate(fx, top + fh + 4 + k * 8);
                g.scale(0.8f, 0.8f);
                g.text(font, cap.get(k), 0, 0, active ? PlayerTheme.TEXT_MAIN : PlayerTheme.TEXT_MID);
                g.popMatrix();
            }
        }

        int y = top + BOARD_H - 4;
        g.fill(rx, y - 4, rx + rw, y - 3, th.line);
        g.text(font, T.get("tips.more"), rx, y, th.accentInk);
        y += 12;
        List<FormattedCharSequence> ls = font.split(Component.literal(text(t)), rw);
        int max = (py + H - 12 - y) / (font.lineHeight + 1);
        for (int i = 0; i < Math.min(max, ls.size()); i++) g.text(font, ls.get(i), rx, y + i * (font.lineHeight + 1), PlayerTheme.TEXT_MID);
        if (mx >= rx && mx < rx + rw && my >= top && my < top + fh) {
            String hint = T.get("tips.click_frame");
            g.text(font, hint, rx + rw - font.width(hint), ly, PlayerTheme.TEXT_DIM);
        }
    }

    @Override
    protected boolean onClick(double x, double y, int button, boolean doubleClick) {
        if (x >= lx && x < lx + LIST_W && y >= ly && y < ly + lh) {
            int k = first + (int) ((y - ly) / ROW);
            if (k < rows.size() && rows.get(k) >= 0) select(rows.get(k));
            return true;
        }
        for (int i = 0; i < frames.length; i++) {
            int[] f = frames[i];
            if (f[2] > 0 && x >= f[0] && x < f[0] + f[2] && y >= f[1] && y < f[1] + f[3]) {
                // клик по кадру: показать его ещё раз; повторный клик — снова по очереди
                pinned = pinned == i ? -1 : i;
                pickedAt = System.currentTimeMillis();
                return true;
            }
        }
        return super.onClick(x, y, button, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (mx < rx) {
            int vis = lh / ROW;
            first = Math.max(0, Math.min(Math.max(0, rows.size() - vis), first - (int) Math.signum(sy) * 3));
        } else {
            step(sy < 0 ? 1 : -1);
        }
        return true;
    }

    @Override
    protected boolean onKey(KeyInput in) {
        int k = in.key();
        if (k == Keys.UP) { step(-1); return true; }
        if (k == Keys.DOWN) { step(1); return true; }
        return super.onKey(in);
    }

    @Override
    public void onClose() { closeAnimated(() -> Game.open(parent)); }

    @Override
    protected boolean animated() { return true; }

    @Override
    protected void backdrop(Canvas g, float visible) {
        int dim = PlayerTheme.current().dim;
        g.fill(0, 0, width, height, (Math.round((dim >>> 24) * visible) << 24) | (dim & 0xFFFFFF));
    }

    @Override
    public boolean isPauseScreen() { return parent != null && parent.isPauseScreen(); }

    // ============================================================================================================

    /** Рисует кадры комикса: маленькие копии окон мода и игры. Каждый кадр возвращает прямоугольник, куда «кликнуть». */
    private static final class Board {
        private final Canvas g;
        private final Font font;
        private final PlayerTheme th;
        private final float t = (System.nanoTime() % 3_600_000_000_000L) / 1e9f;

        Board(Canvas g, Font font, PlayerTheme th) { this.g = g; this.font = font; this.th = th; }

        // ---- мелкие кирпичики ----

        private void tiny(String s, int x, int y, int c, float k) {
            g.pushMatrix();
            g.translate(x, y);
            g.scale(k, k);
            g.text(font, s, 0, 0, c);
            g.popMatrix();
        }

        private int tw(String s, float k) { return Math.round(font.width(s) * k); }

        private String fit(String s, int w, float k) {
            int max = Math.round(w / k);
            if (font.width(s) <= max) return s;
            return font.plainSubstrByWidth(s, Math.max(0, max - font.width("…"))) + "…";
        }

        private void label(String s, int x, int y, int w, int c, float k) { tiny(fit(s, w, k), x, y, c, k); }

        private void centerLabel(String s, int cx, int y, int w, int c, float k) {
            String f = fit(s, w, k);
            tiny(f, cx - tw(f, k) / 2, y, c, k);
        }

        private void bar(int x, int y, int w, int h, int c) { if (w > 0 && h > 0) g.fill(x, y, x + w, y + h, c); }

        /** Мини-окно мода в текущем стиле: фон, рамка и шапка. */
        private void win(int x, int y, int w, int h, String title) {
            Shapes.fill(g, x, y, w, h, 3, PlayerTheme.argb(th.panelTop & 0xFFFFFF, 245));
            boolean bar = th.look != null || th.style == PlayerConfig.Style.SOVIET;
            if (bar) Shapes.fill(g, x, y, w, 9, th.radius == 0 ? 0 : 3, th.look != null ? 0xFF000000 | th.look.lo() : 0xFFC8231B);
            Shapes.ring(g, x, y, w, h, 3, th.border);
            if (title != null) tiny(title, x + 4, y + 2, bar ? th.title : th.accentInk, 0.6f);
            if (!bar) bar(x + 3, y + 9, w - 6, 1, th.line);
        }

        private int[] btn(int x, int y, int w, int h, String s, boolean accent) {
            PlayerTheme.rrect(g, x, y, w, h, 3, accent ? th.accent : th.trackBg);
            if (s != null) centerLabel(s, x + w / 2, y + (h - 5) / 2, w - 2, accent ? PlayerTheme.ON_ACCENT : PlayerTheme.TEXT_MAIN, 0.6f);
            return new int[]{x, y, w, h};
        }

        private int[] rect(int x, int y, int w, int h) { return new int[]{x, y, w, h}; }

        /** Курсор подлетает к цели, кликает (круги расходятся), цель подсвечена пульсирующей рамкой. */
        void pointAt(int[] r, int fromX, int fromY, float u) {
            float pulse = 0.5f + 0.5f * (float) Math.sin(t * 6f);
            int a = Math.round(140 + 115 * pulse);
            Shapes.ring(g, r[0] - 2, r[1] - 2, r[2] + 4, r[3] + 4, 3, PlayerTheme.argb(0xFFE04A, a));
            Shapes.ring(g, r[0] - 3, r[1] - 3, r[2] + 6, r[3] + 6, 4, PlayerTheme.argb(0xFFE04A, a / 3));
            float k = Math.min(1f, u / 0.4f);
            k = 1f - (1f - k) * (1f - k) * (1f - k);
            int tx = r[0] + r[2] / 2, ty = r[1] + r[3] / 2;
            int cx = Math.round(fromX + (tx - fromX) * k), cy = Math.round(fromY + (ty - fromY) * k);
            if (u > 0.45f && u < 0.85f) {
                float c = (u - 0.45f) / 0.4f;
                Shapes.circleRing(g, tx, ty, 2 + c * 9, 1f, PlayerTheme.argb(0xFFFFFF, Math.round(230 * (1 - c))));
            }
            boolean press = u > 0.42f && u < 0.55f;
            cursor(cx, cy + (press ? 1 : 0));
        }

        private void cursor(int x, int y) {
            for (int i = 0; i < 9; i++) g.fill(x - 1, y + i - 1, x + i / 2 + 3, y + i + 1, 0xFF000000);
            for (int i = 0; i < 8; i++) g.fill(x, y + i, x + i / 2 + 1, y + i + 1, 0xFFFFFFFF);
            g.fill(x + 1, y + 7, x + 3, y + 11, 0xFF000000);
            g.fill(x + 2, y + 8, x + 3, y + 10, 0xFFFFFFFF);
        }

        /** Кусочек мира Minecraft: небо, облако, трава и земля. */
        private void scene(int x, int y, int w, int h) {
            Shapes.vgrad(g, x, y, w, h, 3, 0xFF6FB6E8, 0xFFBFE3FA);
            bar(x + w / 5, y + 6, 18, 4, 0xEEFFFFFF);
            bar(x + w / 5 + 4, y + 4, 10, 2, 0xEEFFFFFF);
            int gy = y + h * 72 / 100;
            bar(x, gy, w, 3, 0xFF5DA130);
            bar(x, gy + 3, w, y + h - gy - 3, 0xFF7A5230);
            for (int i = x + 4; i < x + w - 4; i += 8) bar(i, gy + 6 + (i * 7 % 5), 2, 2, 0xFF6A4528);
        }

        private void miniWidget(int x, int y) {
            Shapes.fill(g, x, y, 54, 17, 2, 0xE0111115);
            bar(x + 1, y + 3, 1, 11, th.accent);
            Shapes.fill(g, x + 3, y + 3, 11, 11, 2, PlayerTheme.argb(th.accentRgb, 170));
            bar(x + 17, y + 4, 30, 2, 0xFFFFFFFF);
            bar(x + 17, y + 8, 20, 2, 0xFF9A9AA6);
            bar(x + 17, y + 12, 33, 1, 0xFF3A3A44);
            bar(x + 17, y + 12, Math.round(33 * ((t * 0.1f) % 1f)), 1, th.accent);
        }

        private void keycap(int x, int y, int w, int h, String label, boolean down) {
            int dy = down ? 2 : 0;
            Shapes.fill(g, x, y + 3, w, h, 4, 0xFF2A2A32);
            Shapes.fill(g, x, y + dy, w, h, 4, 0xFFE9E9EF);
            Shapes.fill(g, x + 2, y + dy + 1, w - 4, h - 5, 3, 0xFFFFFFFF);
            String s = font.plainSubstrByWidth(label, w - 4);
            g.text(font, s, x + (w - font.width(s)) / 2, y + dy + (h - 9) / 2 + 1, 0xFF1A1A20, false);
        }

        // ---- кадры ----

        int[] frame(Step s, int x, int y, int w, int h, float u) {
            return switch (s.m()) {
                case KEY -> key(s.arg(), x, y, w, h, u);
                case MENU -> menu(x, y, w, h);
                case PLAYER -> player(s.arg(), x, y, w, h);
                case SETTINGS -> settings(s.arg(), x, y, w, h);
                case BROWSER -> browser(s.arg(), x, y, w, h);
                case DEVTOOLS -> devtools(s.arg(), x, y, w, h);
                case FOLDER -> folder(s.arg(), x, y, w, h, u);
                case DOWNLOAD -> download(x, y, w, h);
                case EDITOR -> editor(s.arg(), x, y, w, h);
                case GAME -> game(s.arg(), x, y, w, h, u);
                case DISCORD -> discord(x, y, w, h);
                case DONE -> done(x, y, w, h);
                case STYLES -> styles(x, y, w, h);
                case SCALE -> scale(x, y, w, h);
                case SNOW -> snow(s.arg(), x, y, w, h);
                case FONT -> fontList(x, y, w, h);
                case DUET -> duet(x, y, w, h);
            };
        }

        private int[] key(String arg, int x, int y, int w, int h, float u) {
            String label;
            if (arg.startsWith("=")) label = arg.substring(1);
            else {
                try { label = Hotkeys.keyName(Hotkeys.Action.valueOf(arg)); }
                catch (IllegalArgumentException e) { label = arg; }
            }
            int kw = Math.min(w - 10, Math.max(30, font.width(label) + 16)), kh = 26;
            int kx = x + (w - kw) / 2, ky = y + (h - kh) / 2 - 4;
            boolean down = u > 0.42f && u < 0.62f;
            keycap(kx, ky, kw, kh, label, down);
            if (down) {
                for (int i = 0; i < 3; i++) {
                    float a = (float) (i * Math.PI / 4 - Math.PI * 0.75);
                    int sx = kx + kw / 2 + Math.round((float) Math.cos(a) * (kw / 2f + 6)), sy = ky + Math.round((float) Math.sin(a) * 12) + 2;
                    bar(sx, sy, 2, 2, th.accent);
                }
            }
            return rect(kx, ky, kw, kh);
        }

        private int[] menu(int x, int y, int w, int h) {
            scene(x, y, w, h);
            g.fill(x, y, x + w, y + h, 0x88000000);
            int bw = Math.min(70, w - 30), bx = x + (w - bw) / 2;
            String[] names = {"Back to Game", "Options…", "Quit"};
            for (int i = 0; i < 3; i++) {
                int by = y + 24 + i * 15;
                bar(bx, by, bw, 12, 0xFF000000);
                bar(bx + 1, by + 1, bw - 2, 10, 0xFF6F6F6F);
                bar(bx + 1, by + 1, bw - 2, 1, 0xFFA0A0A0);
                centerLabel(names[i], bx + bw / 2, by + 4, bw - 4, 0xFFFFFFFF, 0.55f);
            }
            String ot = "♪ Overtone";
            int ow = tw(ot, 0.6f) + 8;
            bar(x + 3, y + 3, ow, 11, 0xFF000000);
            bar(x + 4, y + 4, ow - 2, 9, 0xFF6F6F6F);
            tiny(ot, x + 7, y + 6, 0xFFFFFFFF, 0.6f);
            return rect(x + 3, y + 3, ow, 11);
        }

        /** Мини-плеер: шапка с площадками, слева поиск и треки, справа обложка, кнопки и текст песни. */
        private int[] player(String tgt, int x, int y, int w, int h) {
            win(x, y, w, h, "♪ Overtone");
            int[] r = null;
            Platform[] pl = {Platform.YANDEX, Platform.SPOTIFY, Platform.YOUTUBE, Platform.SOUNDCLOUD};
            int cx = x + 4 + tw("♪ Overtone", 0.6f) + 4;
            int fitN = 0;
            for (int i = 0; i < pl.length; i++) {
                if (cx + i * 9 + 7 > x + w - 22) break;
                PlatformIcons.draw(g, pl[i], cx + i * 9, y + 1, 7);
                fitN++;
            }
            if (tgt.equals("platforms")) r = rect(cx - 1, y, Math.max(8, fitN * 9), 9);
            int gear = x + w - 9, share = x + w - 19;
            tiny("⚙", gear, y + 1, PlayerTheme.TEXT_MID, 0.7f);
            ShareHud.headphones(g, share, y + 1, 1, th.accent);
            if (tgt.equals("gear")) r = rect(gear - 1, y, 8, 9);
            if (tgt.equals("share")) r = rect(share - 1, y, 10, 9);

            if (tgt.equals("login") || tgt.equals("accounts") || tgt.equals("add")) return login(tgt, x, y, w, h);

            int lw = Math.max(30, w * 38 / 100), top = y + 12;
            Shapes.fill(g, x + 3, top, lw, h - 15, 2, th.panel2);
            PlayerTheme.rrect(g, x + 5, top + 2, lw - 4, 8, 2, th.fieldBg);
            tiny(tgt.equals("search") ? "Daft P" + ((int) (t * 2) % 2 == 0 ? "_" : "") : "⌕", x + 7, top + 4, PlayerTheme.TEXT_DIM, 0.5f);
            if (tgt.equals("search")) r = rect(x + 5, top + 2, lw - 4, 8);
            for (int i = 0; i < 4; i++) {
                int ry = top + 13 + i * 10;
                if (ry + 9 > y + h - 12) break;
                if (i == 0) Shapes.fill(g, x + 4, ry - 1, lw - 2, 9, 2, th.rowCurrent);
                Shapes.fill(g, x + 6, ry, 7, 7, 1, PlayerTheme.argb(i % 2 == 0 ? th.accentRgb : 0x8A6BFF, 180));
                bar(x + 15, ry + 1, lw - 26, 2, PlayerTheme.TEXT_MAIN);
                bar(x + 15, ry + 4, (lw - 26) * 2 / 3, 1, PlayerTheme.TEXT_DIM);
                if (i == 0 && tgt.equals("row")) r = rect(x + 4, ry - 1, lw - 2, 9);
                if (i == 1 && tgt.equals("rowadd")) {
                    tiny("+", x + lw - 6, ry, th.accent, 0.7f);
                    r = rect(x + lw - 7, ry - 1, 6, 8);
                }
            }
            int nb = y + h - 11;
            r = pick(r, tgt, "queue", btn(x + 5, nb, lw / 2 - 3, 8, "≡", false));
            r = pick(r, tgt, "liked", btn(x + 5 + lw / 2, nb, lw / 2 - 3, 8, "♥", false));
            if (tgt.equals("wave")) r = btn(x + 5, top + 13, lw - 4, 9, T.get("player.wave"), true);

            int rx = x + lw + 7, rw = x + w - 4 - rx;
            int cs = Math.min(22, rw / 2);
            Shapes.fill(g, rx, top + 1, cs, cs, 2, PlayerTheme.argb(th.accentRgb, 200));
            tiny("♪", rx + cs / 2 - 2, top + cs / 2 - 2, 0xFFFFFFFF, 0.8f);
            bar(rx + cs + 4, top + 3, rw - cs - 6, 2, PlayerTheme.TEXT_MAIN);
            bar(rx + cs + 4, top + 7, (rw - cs - 6) / 2, 1, PlayerTheme.TEXT_DIM);
            PlayerTheme.iconHeart(g, rx + cs + 4, top + 11, th.accent);
            if (tgt.equals("heart")) r = rect(rx + cs + 3, top + 10, 10, 9);
            int pyb = top + cs + 4;
            bar(rx, pyb, rw, 2, th.trackBg);
            bar(rx, pyb, Math.round(rw * ((t * 0.05f) % 1f)), 2, th.accent);
            int ccx = rx + rw / 2, ccy = pyb + 9;
            PlayerTheme.circle(g, ccx - 12, ccy, 3, th.trackBg);
            PlayerTheme.circle(g, ccx, ccy, 5, th.accent);
            PlayerTheme.iconPlay(g, ccx, ccy, 5, PlayerTheme.ON_ACCENT);
            PlayerTheme.circle(g, ccx + 12, ccy, 3, th.trackBg);
            if (tgt.equals("shuffle")) r = btn(rx, ccy + 7, rw / 2 - 1, 7, T.get("player.shuffle"), false);
            if (tgt.equals("volume")) {
                bar(rx + rw / 2 + 2, ccy + 10, rw / 2 - 2, 2, th.trackBg);
                bar(rx + rw / 2 + 2, ccy + 10, 3, 2, th.accent);
                r = rect(rx + rw / 2 + 1, ccy + 8, rw / 2, 6);
            }
            int lyY = ccy + 17;
            if (lyY + 14 < y + h) {
                for (int i = 0; i < 2 && lyY + 4 + i * 5 < y + h - 9; i++)
                    bar(rx + (i == 0 ? 0 : 4), lyY + i * 5, rw - 8 - i * 6, 2, i == 0 ? th.accent : PlayerTheme.TEXT_DIM);
                if (tgt.equals("lyrics")) r = rect(rx - 1, lyY - 2, rw + 2, 11);
            }
            int bb = y + h - 10, bw = Math.max(8, (rw - 6) / 4);
            r = pick(r, tgt, "shift", btn(rx, bb, bw, 7, "−", false));
            btn(rx + bw + 2, bb, bw, 7, "+", false);
            r = pick(r, tgt, "ownx", btn(rx + (bw + 2) * 2, bb, bw, 7, "×", false));
            r = pick(r, tgt, "edit", btn(rx + (bw + 2) * 3, bb, Math.max(8, rw - (bw + 2) * 3), 7, "✎", true));
            if (tgt.equals("update")) {
                String s = "✦ " + T.get("update.available", "0.3.0");
                int uw = Math.min(w - 8, tw(s, 0.55f) + 8), ux = x + (w - uw) / 2;
                Shapes.fill(g, ux, y - 1, uw, 9, 3, 0xF00E0E12);
                Shapes.ring(g, ux, y - 1, uw, 9, 3, th.accent);
                label(s, ux + 4, y + 1, uw - 6, 0xFFFFFFFF, 0.55f);
                r = rect(ux, y - 1, uw, 9);
            }
            return r;
        }

        private int[] pick(int[] cur, String tgt, String want, int[] rect) { return tgt.equals(want) ? rect : cur; }

        private int[] login(String tgt, int x, int y, int w, int h) {
            int cx = x + w / 2;
            if (tgt.equals("login")) {
                centerLabel(T.get("login.ya_title"), cx, y + 15, w - 8, PlayerTheme.TEXT_MAIN, 0.6f);
                PlayerTheme.rrect(g, x + 8, y + 26, w - 16, 10, 2, th.fieldBg);
                tiny("••••••••", x + 11, y + 29, PlayerTheme.TEXT_DIM, 0.6f);
                return btn(x + 12, y + 42, w - 24, 11, T.get("login.code_button"), true);
            }
            centerLabel(T.get("login.choose"), cx, y + 13, w - 8, PlayerTheme.TEXT_MAIN, 0.6f);
            String[] names = {"meloman_2010", "alt_acc"};
            int[] row = null;
            for (int i = 0; i < 2; i++) {
                int ry = y + 22 + i * 13;
                PlayerTheme.rrect(g, x + 8, ry, w - 16, 11, 3, th.trackBg);
                PlayerTheme.circle(g, x + 14, ry + 5, 3, PlayerTheme.argb(i == 0 ? th.accentRgb : 0x8A6BFF, 255));
                label(names[i], x + 20, ry + 3, w - 32, PlayerTheme.TEXT_MAIN, 0.6f);
                if (i == 0) row = rect(x + 8, ry, w - 16, 11);
            }
            int[] add = btn(x + 8, y + 50, w - 16, 10, "+ " + T.get("tips.art.add_account"), false);
            return tgt.equals("add") ? add : row;
        }

        /** Мини-настройки: вкладки сверху, строки, у нужной строки настоящий текст и контрол справа. */
        private int[] settings(String arg, int x, int y, int w, int h) {
            win(x, y, w, h, "⚙");
            String[] p = arg.split(":");
            String tab = p[0], key = p.length > 1 ? p[1] : "", kind = p.length > 2 ? p[2] : "";
            String[] tabs = {"widget", "lyrics", "player", "general", "info"};
            boolean other = !List.of(tabs).contains(tab) && !tab.equals("footer");
            int tabW = (w - 8 - (tabs.length - 1) * 2) / tabs.length;
            int[] r = null;
            for (int i = 0; i < tabs.length; i++) {
                int tx = x + 4 + i * (tabW + 2);
                boolean on = tabs[i].equals(tab) || other && i == 0;
                String name = T.get("tab." + (other && i == 0 ? tab : tabs[i]));
                PlayerTheme.rrect(g, tx, y + 12, tabW, 8, 2, on ? th.accent : th.trackBg);
                centerLabel(name, tx + tabW / 2, y + 14, tabW - 2, on ? PlayerTheme.ON_ACCENT : PlayerTheme.TEXT_MID, 0.45f);
                if (on && key.isEmpty()) r = rect(tx, y + 12, tabW, 8);
            }
            th.content(g, x + 3, y + 23, w - 6, h - 37);
            int rowY = y + 25;
            for (int i = 0; i < 4; i++) {
                int ry = rowY + i * 11;
                boolean target = i == 1 && !key.isEmpty();
                if (!target) {
                    bar(x + 6, ry + 3, w * 35 / 100 - (i * 7 % 13), 2, PlayerTheme.TEXT_MID);
                    PlayerTheme.rrect(g, x + w - 20, ry + 1, 14, 7, 3, i % 2 == 0 ? th.accent : th.trackBg);
                    continue;
                }
                String lab = T.get(key, "12");
                if (kind.equals("button")) { r = btn(x + 6, ry, w - 12, 9, lab, false); continue; }
                int cw = Math.max(18, w * 36 / 100);
                label(lab, x + 6, ry + 2, w - cw - 16, PlayerTheme.TEXT_MAIN, 0.6f);
                int bx = x + w - 6 - cw;
                switch (kind) {
                    case "toggle" -> {
                        int sx = x + w - 20;
                        boolean on = ((int) (t * 0.8f)) % 2 == 0;
                        PlayerTheme.rrect(g, sx, ry + 1, 14, 7, 3, on ? th.accent : th.trackBg);
                        PlayerTheme.rrect(g, on ? sx + 8 : sx + 1, ry + 2, 5, 5, 2, on ? PlayerTheme.ON_ACCENT : PlayerTheme.TEXT_MAIN);
                        r = rect(sx, ry + 1, 14, 7);
                    }
                    case "slider" -> {
                        bar(bx, ry + 4, cw, 2, th.trackBg);
                        int k = Math.round(cw * (0.5f + 0.3f * (float) Math.sin(t)));
                        bar(bx, ry + 4, k, 2, th.accent);
                        bar(bx + k - 1, ry + 1, 3, 7, PlayerTheme.TEXT_MAIN);
                        r = rect(bx, ry, cw, 9);
                    }
                    default -> {
                        PlayerTheme.rrect(g, bx, ry, cw, 9, 2, th.trackBg);
                        centerLabel("‹ … ›", bx + cw / 2, ry + 2, cw - 2, PlayerTheme.TEXT_MAIN, 0.6f);
                        r = rect(bx, ry, cw, 9);
                    }
                }
            }
            int fy = y + h - 11;
            int fw = (w - 12) / 3;
            btn(x + 4, fy, fw, 8, "‹", false);
            int[] ed = btn(x + 4 + fw + 2, fy, fw, 8, T.get("btn.hud_editor"), false);
            btn(x + 4 + (fw + 2) * 2, fy, fw, 8, "↺", false);
            if (tab.equals("footer")) r = ed;
            return r;
        }

        private int[] browser(String arg, int x, int y, int w, int h) {
            String[] p = arg.split(":");
            String url = p[0], btnKey = p.length > 1 ? p[1] : "tips.art.allow";
            Shapes.fill(g, x, y, w, h, 3, 0xFFF2F2F5);
            bar(x, y, w, 10, 0xFFDCDCE2);
            int[] dots = {0xFFFF5F57, 0xFFFEBC2E, 0xFF28C840};
            for (int i = 0; i < 3; i++) Shapes.fill(g, x + 3 + i * 5, y + 3, 3, 3, 1, dots[i]);
            Shapes.fill(g, x + 20, y + 2, w - 24, 6, 3, 0xFFFFFFFF);
            label(url, x + 23, y + 3, w - 28, 0xFF202024, 0.5f);
            bar(x + 8, y + 16, w * 45 / 100, 3, 0xFF202024);
            bar(x + 8, y + 22, w - 16, 2, 0xFFB0B0BA);
            bar(x + 8, y + 26, w * 60 / 100, 2, 0xFFB0B0BA);
            if (btnKey.equals("code")) {
                Shapes.fill(g, x + 10, y + 34, w - 20, 13, 2, 0xFFFFFFFF);
                Shapes.ring(g, x + 10, y + 34, w - 20, 13, 2, 0xFF9090A0);
                String code = "ABCD-1234";
                int n = Math.min(code.length(), (int) (t * 5) % (code.length() + 8));
                g.text(font, code.substring(0, n), x + 14, y + 37, 0xFF202024, false);
                return rect(x + 10, y + 34, w - 20, 13);
            }
            String b = T.get(btnKey);
            int bw = Math.min(w - 16, tw(b, 0.7f) + 14);
            Shapes.fill(g, x + (w - bw) / 2, y + 52, bw, 13, 3, 0xFF2B6FE0);
            centerLabel(b, x + w / 2, y + 56, bw - 4, 0xFFFFFFFF, 0.7f);
            return rect(x + (w - bw) / 2, y + 52, bw, 13);
        }

        private int[] devtools(String tab, int x, int y, int w, int h) {
            Shapes.fill(g, x, y, w, h, 3, 0xFF1E1E24);
            String[] tabs = {"Elements", "Network", "Application"};
            int tx = x + 4;
            for (String s : tabs) {
                int tww = tw(s, 0.5f) + 4;
                if (tx + tww > x + w - 26) break;
                boolean on = s.equals(tab);
                if (on) Shapes.fill(g, tx - 1, y + 3, tww, 8, 2, 0xFF3A3A48);
                tiny(s, tx + 1, y + 5, on ? 0xFFFFFFFF : 0xFF8A8A9A, 0.5f);
                tx += tww + 3;
            }
            keycap(x + w - 24, y + 2, 20, 12, "F12", false);
            boolean net = tab.equals("Network");
            String[][] kv = net
                    ? new String[][]{{"cookie:", "SAPISID=AbC…"}, {"user-agent:", "Mozilla/5.0"}, {"accept:", "*/*"}}
                    : new String[][]{{"oauth_token", "2-29…"}, {"oauth_refresh_token", "c2Vj…"}, {"sc_anonymous_id", "4567…"}};
            for (int i = 0; i < kv.length; i++) {
                int ry = y + 20 + i * 11;
                boolean hot = i == 0 || (i == 1 && !net);
                if (hot) bar(x + 2, ry - 2, w - 4, 9, PlayerTheme.argb(th.accentRgb, 70));
                label(kv[i][0], x + 4, ry, w / 2 - 4, hot ? 0xFFFFD27A : 0xFF8A8A9A, 0.5f);
                label(kv[i][1], x + w / 2, ry, w / 2 - 4, 0xFFC8C8D0, 0.5f);
            }
            keycap(x + 4, y + h - 16, 22, 13, "Ctrl", false);
            keycap(x + 28, y + h - 16, 13, 13, "C", false);
            return rect(x + 2, y + 18, w - 4, net ? 9 : 20);
        }

        private int[] folder(String ext, int x, int y, int w, int h, float u) {
            int half = w / 2;
            Shapes.fill(g, x, y, half - 3, h, 3, 0xFFF4F4F6);
            bar(x, y, half - 3, 8, 0xFFDCDCE2);
            for (int i = 0; i < 3; i++) {
                int fy = y + 12 + i * 13;
                Shapes.fill(g, x + 4, fy, 9, 7, 1, 0xFFF0C04A);
                bar(x + 16, fy + 2, half - 26, 2, 0xFF606070);
            }
            win(x + half, y, w - half, h, "♪");
            centerLabel(T.get("tips.art.drop_here"), x + half + (w - half) / 2, y + h / 2 + 10, w - half - 4, PlayerTheme.TEXT_DIM, 0.55f);
            float p = Math.min(1f, u / 0.5f);
            int fx = Math.round(x + 6 + ((x + half + (w - half) / 2f - 14) - (x + 6)) * p);
            int fy = Math.round(y + 40 - (float) Math.sin(p * Math.PI) * 14);
            Shapes.fill(g, fx, fy + 3, 24, 16, 2, 0xFF34D399);
            Shapes.fill(g, fx, fy, 10, 5, 2, 0xFF34D399);
            centerLabel(ext, fx + 12, fy + 9, 22, 0xFF0B3D2A, 0.6f);
            cursor(fx + 18, fy + 12);
            return rect(x + half + 4, y + 12, w - half - 8, h - 16);
        }

        private int[] download(int x, int y, int w, int h) {
            int cy = y + h / 2;
            Shapes.fill(g, x + 2, cy - 12, w / 3, 24, 3, 0xFF24292F);
            centerLabel("GitHub", x + 2 + w / 6, cy - 3, w / 3 - 4, 0xFFFFFFFF, 0.6f);
            Shapes.fill(g, x + w - w / 3 - 2, cy - 12, w / 3, 24, 3, 0xFFF0C04A);
            centerLabel("config/", x + w - w / 6 - 2, cy - 3, w / 3 - 4, 0xFF3A2A00, 0.6f);
            float p = (t * 0.6f) % 1f;
            int ax0 = x + w / 3 + 6, ax1 = x + w - w / 3 - 8;
            bar(ax0, cy - 1, ax1 - ax0, 2, th.trackBg);
            int ax = ax0 + Math.round(p * Math.max(0, ax1 - ax0 - 6));
            PlayerTheme.tri(g, ax, cy, 6, 8, true, th.accent);
            centerLabel("yt-dlp", x + w / 2, cy + 8, w / 3, PlayerTheme.TEXT_MID, 0.6f);
            return null;
        }

        /** Мини-редактор текста: слева строки, справа слова, шкала времени, цвета и кнопки. */
        private int[] editor(String tgt, int x, int y, int w, int h) {
            win(x, y, w, h, "✎");
            int lw = w * 30 / 100;
            for (int i = 0; i < 5; i++) {
                int ry = y + 12 + i * 8;
                if (i == 1) Shapes.fill(g, x + 3, ry - 1, lw, 7, 1, th.rowCurrent);
                bar(x + 5, ry + 1, lw - 6 - i * 3 % 7, 2, i == 1 ? PlayerTheme.TEXT_MAIN : PlayerTheme.TEXT_DIM);
            }
            int rx = x + lw + 6, rw = x + w - 4 - rx;
            String[] words = {T.get("tips.art.lyric1"), T.get("tips.art.lyric2"), T.get("tips.art.lyric3")};
            int wx = rx, wy = y + 13;
            int[] wr = null, nr = null;
            int sel = tgt.equals("next") ? 1 : 0;
            int[] colors = {0xFFFF5A7A, 0xFFFFC94A, 0xFF4AD9FF, 0xFF8AFF6A, 0xFFC08AFF};
            for (int i = 0; i < 3; i++) {
                String wd = fit(words[i], rw / 3, 0.55f);
                int ww = tw(wd, 0.55f) + 5;
                if (wx + ww > rx + rw) break;
                boolean on = i == sel;
                PlayerTheme.rrect(g, wx, wy, ww, 9, 2, on ? th.accent : th.trackBg);
                int col = tgt.equals("color") && i == 0 ? colors[(int) (t * 1.5f) % colors.length] : on ? PlayerTheme.ON_ACCENT : PlayerTheme.TEXT_MAIN;
                tiny(wd, wx + 3, wy + 2, col, 0.55f);
                if (i == 0) wr = rect(wx, wy, ww, 9);
                if (i == 1) nr = rect(wx, wy, ww, 9);
                wx += ww + 2;
            }
            int ty = y + 27;
            bar(rx, ty + 3, rw, 1, PlayerTheme.TEXT_DIM);
            for (int i = 0; i <= 6; i++) bar(rx + i * rw / 6, ty + 1, 1, 5, PlayerTheme.argb(PlayerTheme.TEXT_DIM, 140));
            int mk = rx + rw / 4 + (tgt.equals("marker") ? Math.round((float) Math.sin(t * 2) * rw / 6) : 0);
            bar(mk, ty - 1, 2, 9, th.accent);
            bar(rx + rw * 2 / 3, ty - 1, 2, 9, PlayerTheme.TEXT_MID);
            int[] mr = rect(mk - 2, ty - 2, 6, 11);
            int cy = y + 41;
            int[] cr = null;
            for (int i = 0; i < colors.length; i++) {
                int sx = rx + i * 8;
                if (sx + 6 > rx + rw) break;
                Shapes.fill(g, sx, cy, 6, 6, 1, colors[i]);
                if (i == 0) cr = rect(sx, cy, 6, 6);
            }
            int by = y + h - 12, bw = (rw - 4) / 3;
            int[] vr = btn(rx, by, bw, 9, T.get("editor.voice", "2"), false);
            int[] br = btn(rx + bw + 2, by, bw, 9, "bg ↑", false);
            int[] sr = btn(rx + (bw + 2) * 2, by, bw, 9, T.get("editor.save"), true);
            return switch (tgt) {
                case "word" -> wr;
                case "next" -> nr;
                case "marker" -> mr;
                case "color" -> cr;
                case "voice" -> vr;
                case "bg" -> br;
                case "save" -> sr;
                default -> null;
            };
        }

        private void steve(int cx, int ground, int shirt) {
            bar(cx - 2, ground - 10, 4, 10, shirt);
            bar(cx - 2, ground - 14, 4, 4, 0xFFE0B090);
        }

        private int[] game(String what, int x, int y, int w, int h, float u) {
            scene(x, y, w, h);
            int cx = x + w / 2, ground = y + h * 72 / 100;
            switch (what) {
                case "widget" -> { miniWidget(x + 3, y + 3); return rect(x + 3, y + 3, 54, 17); }
                case "drag", "wheel" -> {
                    boolean drag = what.equals("drag");
                    float p = drag ? Math.min(1f, u / 0.7f) : 0f;
                    int wx = Math.round(x + 4 + (w - 62) * p), wy = y + 4 + Math.round(20 * p);
                    if (!drag) {
                        float k = 1f + 0.25f * (float) Math.sin(t * 3);
                        g.pushMatrix();
                        g.translate(wx, wy);
                        g.scale(k, k);
                        miniWidget(0, 0);
                        g.popMatrix();
                        tiny("⇕", wx + 62, wy + 4, 0xFFFFFFFF, 0.8f);
                    } else miniWidget(wx, wy);
                    Shapes.ring(g, wx - 1, wy - 1, 56, 19, 2, 0xAAFFFFFF);
                    bar(cx, y, 1, h, 0x55FFFFFF);
                    cursor(wx + 30, wy + 10);
                    return null;
                }
                case "subs", "subscolor", "karaoke" -> {
                    boolean kar = what.equals("karaoke");
                    int by = y + h - 22, bh = kar ? 20 : 15;
                    Shapes.fill(g, x + 8, by, w - 16, bh, 2, 0x99000000);
                    String a = fit(T.get("tips.art.lyric4"), w - 22, 0.6f);
                    int ax = cx - tw(a, 0.6f) / 2;
                    if (what.equals("subscolor")) {
                        String[] parts = a.split(" ", 2);
                        tiny(parts[0], ax, by + 3, 0xFFFF5A7A, 0.6f);
                        if (parts.length > 1) tiny(parts[1], ax + tw(parts[0] + " ", 0.6f), by + 3, 0xFF4AD9FF, 0.6f);
                    } else {
                        tiny(a, ax, by + 3, 0xFFFFFFFF, 0.6f);
                        if (kar) bar(ax, by + 9, Math.round(tw(a, 0.6f) * ((t * 0.3f) % 1f)), 1, th.accent);
                    }
                    centerLabel(T.get("tips.art.lyric5"), cx, by + (kar ? 12 : 9), w - 22, 0xFF9A9AA6, 0.5f);
                    return rect(x + 8, by, w - 16, bh);
                }
                case "volume" -> {
                    Shapes.fill(g, cx - 30, y + 8, 60, 12, 3, 0xDD111115);
                    PlayerTheme.iconVolume(g, cx - 22, y + 14, 2, 0xFFFFFFFF);
                    bar(cx - 12, y + 13, 36, 2, 0xFF3A3A44);
                    bar(cx - 12, y + 13, Math.round(36 * (0.4f + 0.4f * (float) Math.sin(t))), 2, th.accent);
                    return rect(cx - 30, y + 8, 60, 12);
                }
                case "viz" -> {
                    int bx = x + 8, bw = w - 16, by = y + h - 30;
                    for (int i = 0; i < bw / 4; i++) {
                        float v = 0.3f + 0.7f * Math.abs((float) Math.sin(t * 3 + i * 0.7f) * (float) Math.cos(t * 1.7f + i * 0.31f));
                        int bh = Math.round(18 * v);
                        bar(bx + i * 4, by + 18 - bh, 3, bh, Shapes.lerpArgb(th.accent, 0xFFFFFFFF, v * 0.4f));
                    }
                    return rect(bx, by, bw, 18);
                }
                case "world" -> {
                    String[] ws = {T.get("tips.art.lyric1"), T.get("tips.art.lyric2"), T.get("tips.art.lyric3")};
                    for (int i = 0; i < ws.length; i++) {
                        float ph = (t * 0.7f + i * 0.33f) % 1f;
                        float k = 0.5f + ph * 0.6f;
                        int wy = y + h / 2 - Math.round(ph * 16) - 4;
                        int wx = x + 8 + i * (w - 16) / 3;
                        int al = Math.round(255 * Math.min(1f, (1f - ph) * 3f));
                        tiny(fit(ws[i], (w - 16) / 3, k), wx, wy, PlayerTheme.argb(th.accentRgb, al), k);
                    }
                    steve(cx, ground, 0xFF3A5FCD);
                    return rect(x + 6, y + h / 2 - 24, w - 12, 22);
                }
                case "cinema" -> {
                    g.fill(x, y, x + w, y + 12, 0xFF000000);
                    g.fill(x, y + h - 12, x + w, y + h, 0xFF000000);
                    float a = t * 0.8f;
                    steve(cx + Math.round((float) Math.sin(a) * 6), ground, 0xFF3A5FCD);
                    int camX = x + 6 + Math.round((float) (Math.cos(a) * 0.5 + 0.5) * (w - 24));
                    Shapes.fill(g, camX, y + 16, 10, 7, 1, 0xFF202028);
                    bar(camX + 10, y + 17, 3, 5, 0xFF202028);
                    bar(camX + 2, y + 18, 2, 2, 0xFFFF4040);
                    return rect(x, y + 12, w, h - 24);
                }
                case "share" -> {
                    steve(x + w / 4, ground, 0xFF3A5FCD);
                    steve(x + w * 3 / 4, ground, 0xFFB03A3A);
                    ShareHud.headphones(g, x + w * 3 / 4 - 2, ground - 26, 1, th.accent);
                    for (int i = 0; i < 4; i++) bar(x + w / 4 + 8 + i * (w / 2 - 16) / 4, ground - 10, 3, 1, 0xCCFFFFFF);
                    keycap(x + 4, y + 4, 28, 13, "Shift", false);
                    String rmb = T.get("tips.art.rmb");
                    keycap(x + 34, y + 4, Math.max(18, font.width(rmb) + 6), 13, rmb, false);
                    return rect(x + w * 3 / 4 - 4, ground - 28, 12, 28);
                }
                default -> { return null; }
            }
        }

        private int[] discord(int x, int y, int w, int h) {
            Shapes.fill(g, x, y, w, h, 3, 0xFF313338);
            PlayerTheme.circle(g, x + 12, y + 12, 7, 0xFF5865F2);
            bar(x + 22, y + 8, w / 3, 2, 0xFFFFFFFF);
            label(T.get("tips.art.discord"), x + 6, y + 24, w - 12, 0xFFB5BAC1, 0.55f);
            Shapes.fill(g, x + 6, y + 33, 22, 22, 2, PlayerTheme.argb(th.accentRgb, 220));
            bar(x + 32, y + 36, w - 40, 2, 0xFFFFFFFF);
            bar(x + 32, y + 41, (w - 40) * 2 / 3, 2, 0xFFB5BAC1);
            bar(x + 32, y + 48, w - 40, 2, 0xFF4E5058);
            bar(x + 32, y + 48, Math.round((w - 40) * ((t * 0.05f) % 1f)), 2, 0xFFFFFFFF);
            return rect(x + 4, y + 22, w - 8, 35);
        }

        private int[] done(int x, int y, int w, int h) {
            int cx = x + w / 2, cy = y + h / 2 - 2;
            int r = Math.round(14 * (0.85f + 0.15f * (float) Math.sin(t * 3)));
            PlayerTheme.circle(g, cx, cy, r + 3, 0x553FAF5A);
            PlayerTheme.circle(g, cx, cy, r, 0xFF3FAF5A);
            for (int i = 0; i < 4; i++) g.fill(cx - 6 + i, cy + i - 1, cx - 4 + i, cy + i + 1, 0xFFFFFFFF);
            for (int i = 0; i < 8; i++) g.fill(cx - 2 + i, cy + 2 - i, cx + i, cy + 4 - i, 0xFFFFFFFF);
            int[] cols = {0xFFFF5A7A, 0xFFFFC94A, 0xFF4AD9FF, 0xFF8AFF6A};
            for (int i = 0; i < 10; i++) {
                float a = (float) (i * Math.PI * 2 / 10 + t);
                float d = r + 8 + 4 * (float) Math.sin(t * 4 + i);
                int qx = cx + Math.round((float) Math.cos(a) * d), qy = cy + Math.round((float) Math.sin(a) * d);
                g.fill(qx, qy, qx + 2, qy + 2, cols[i % 4]);
            }
            return null;
        }

        private int[] styles(int x, int y, int w, int h) {
            PlayerConfig.Style[] all = PlayerConfig.Style.values();
            int cols = 7, rowsN = (all.length + cols - 1) / cols, gap = 2;
            int cw = (w - gap * (cols - 1)) / cols, ch = (h - gap * (rowsN - 1)) / rowsN;
            int hot = (int) (t * 1.2f) % all.length;
            for (int i = 0; i < all.length; i++) {
                int cx = x + (i % cols) * (cw + gap), cy = y + (i / cols) * (ch + gap);
                Skin.Look l = Skin.look(all[i]);
                Skin.Img im = l == null ? null : Skin.img(l.hud(), all[i].accent);
                if (im != null) {
                    Skin.strip(g, im, cx, cy, cw, ch, l.mirror() ? Skin.MIRROR : Skin.COVER, 0xFFFFFFFF);
                    Skin.frame(g, cx, cy, cw, ch, 0xFF000000 | l.outline(), 0xFF000000 | l.hi(), 0xFF000000 | l.lo());
                } else {
                    int[] c = swatch(all[i]);
                    Shapes.vgrad(g, cx, cy, cw, ch, 0, c[0], c[1]);
                    bar(cx + 3, cy + ch - 5, cw - 6, 2, c[2]);
                }
                if (i == hot) Shapes.ring(g, cx - 1, cy - 1, cw + 2, ch + 2, 0, 0xFFFFE04A);
                String name = T.get("opt.style." + all[i].name().toLowerCase(Locale.ROOT));
                bar(cx + 1, cy + 1, Math.min(cw - 2, tw(fit(name, cw - 3, 0.45f), 0.45f) + 3), 5, 0xB0000000);
                label(name, cx + 2, cy + 2, cw - 3, 0xFFFFFFFF, 0.45f);
            }
            return null;
        }

        /** Цвета миниатюры стиля без баннера: верх, низ, полоска. */
        private static int[] swatch(PlayerConfig.Style s) {
            return switch (s) {
                case GLASS -> new int[]{0x66FFFFFF, 0x22FFFFFF, 0xFF0A84FF};
                case CYBER -> new int[]{0xFF07070D, 0xFF1A1030, 0xFFFCEE0A};
                case SOVIET -> new int[]{0xFFC8231B, 0xFFDCD6C8, 0xFF161210};
                case CUSTOM -> new int[]{0xFF8A6AD8, 0xFF2A9AD8, 0xFFFFFFFF};
                default -> new int[]{0xFF1A1A20, 0xFF0E0E12, 0xFF1DB954};
            };
        }

        private int[] scale(int x, int y, int w, int h) {
            boolean big = ((int) (t * 0.7f)) % 2 == 0;
            g.fill(x, y, x + w, y + h, 0xFF202028);
            int ww = big ? w - 6 : w / 2, wh = big ? h - 6 : h / 2;
            win(x + (w - ww) / 2, y + (h - wh) / 2, ww, wh, "♪");
            String s = big ? "×3" : "×2";
            g.text(font, s, x + w - font.width(s) - 4, y + h - 12, big ? 0xFFFF6B6B : 0xFF3FD07A, true);
            return null;
        }

        private int[] snow(String what, int x, int y, int w, int h) {
            win(x, y, w, h, "♪");
            for (int i = 0; i < 26; i++) {
                float ph = (t * (0.15f + i % 4 * 0.05f) + i * 0.17f) % 1f;
                int fx = x + 3 + Math.round(((i * 0.618f) % 1f) * (w - 6) + (float) Math.sin(t + i) * 3);
                int fy = y + 10 + Math.round(ph * (h - 18));
                bar(fx, fy, 1 + i % 2, 1 + i % 2, 0xFFFFFFFF);
            }
            Shapes.fill(g, x + 2, y + h - 7, w - 4, 5, 2, 0xFFEAF3FF);
            if (what.equals("play")) {
                int sx = x + w / 2;
                PlayerTheme.circle(g, sx, y + h - 11, 5, 0xFFF4F8FF);
                PlayerTheme.circle(g, sx, y + h - 19, 4, 0xFFF4F8FF);
                bar(sx - 2, y + h - 21, 1, 1, 0xFF000000);
                bar(sx + 1, y + h - 21, 1, 1, 0xFF000000);
                bar(sx, y + h - 19, 2, 1, 0xFFFF8A3A);
                return rect(sx - 6, y + h - 24, 12, 18);
            }
            return rect(x + 2, y + 9, w - 4, 8);
        }

        private int[] fontList(int x, int y, int w, int h) {
            win(x, y, w, h, "Aa");
            String[] names = {"Comfortaa", "JetBrains Mono", "Pacifico", "Roboto"};
            boolean[] ru = {true, true, false, true};
            int[] r = null;
            for (int i = 0; i < names.length; i++) {
                int ry = y + 13 + i * 12;
                boolean on = i == 1;
                if (on) Shapes.fill(g, x + 3, ry - 1, w - 6, 11, 2, th.rowCurrent);
                label(names[i], x + 6, ry + 2, w - 30, on ? PlayerTheme.TEXT_MAIN : PlayerTheme.TEXT_MID, 0.6f);
                if (ru[i]) {
                    Shapes.fill(g, x + w - 19, ry + 1, 14, 7, 2, PlayerTheme.argb(0x3FAF5A, 220));
                    tiny("RU", x + w - 17, ry + 2, 0xFFFFFFFF, 0.5f);
                }
                if (on) r = rect(x + 3, ry - 1, w - 6, 11);
            }
            return r;
        }

        private int[] duet(int x, int y, int w, int h) {
            Shapes.fill(g, x, y, w, h, 3, 0xEE0E0E12);
            label(T.get("tips.art.duet1"), x + 4, y + 8, w * 2 / 3, th.accentInk, 0.6f);
            String bb = fit(T.get("tips.art.duet2"), w * 2 / 3, 0.6f);
            tiny(bb, x + w - 4 - tw(bb, 0.6f), y + 24, 0xFFFF8AD8, 0.6f);
            String bg = fit(T.get("tips.art.duet_bg"), w * 2 / 3, 0.5f);
            tiny(bg, x + w - 4 - tw(bg, 0.5f), y + 32, 0xFF9A9AA6, 0.5f);
            centerLabel(T.get("tips.art.duet3"), x + w / 2, y + 48, w - 8, 0xFFFFFFFF, 0.6f);
            return rect(x + w / 3, y + 21, w * 2 / 3 - 2, 18);
        }
    }
}
