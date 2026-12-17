package dev.musicplayer.ui;

import dev.musicplayer.compat.Canvas;
import dev.musicplayer.compat.Game;
import dev.musicplayer.compat.Keys;
import dev.musicplayer.compat.KeyInput;
import dev.musicplayer.compat.ModScreen;
import dev.musicplayer.MusicPlayerMod;
import dev.musicplayer.input.Hotkeys;
import dev.musicplayer.model.Platform;
import dev.musicplayer.provider.SpotifyProvider;
import dev.musicplayer.util.T;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

/**
 * Пошаговая инструкция: быстрый старт, затем по странице на каждую площадку (вход, что работает без аккаунта,
 * где взять ссылку или ключ), клавиши и частые проблемы. Показывает реальные клавиши игрока.
 */
public class HelpScreen extends ModScreen {
    private enum Ill { NONE, KEY_M, CARDS, SEARCH, KEYS, BUTTON, ADDRESS, PASTE, DROP, DEVTOOLS, FIELD, ICON, HEART, TOGGLE }

    /** arg — текст для иллюстрации (подпись кнопки, адрес) или id площадки для значка. */
    private record Step(String id, Ill ill, String arg) {
        Step(String id, Ill ill) { this(id, ill, null); }
    }

    private static final String[] PAGE_IDS = {"quick", "yandex", "spotify", "youtube", "apple", "deezer", "soundcloud", "local", "keys", "faq"};
    private static final Step[][] PAGES = {
            {new Step("quick.1", Ill.KEY_M), new Step("quick.2", Ill.CARDS), new Step("quick.3", Ill.SEARCH), new Step("quick.4", Ill.KEYS)},
            {new Step("yandex.1", Ill.BUTTON, "login.code_button"), new Step("yandex.2", Ill.FIELD, "ya.ru/device"),
                    new Step("yandex.3", Ill.ADDRESS, "…#access_token=y0_AgA…"), new Step("yandex.4", Ill.PASTE, "…access_token=…")},
            {new Step("spotify.1", Ill.BUTTON, "login.open_spotify"), new Step("spotify.2", Ill.FIELD, SpotifyProvider.REDIRECT),
                    new Step("spotify.3", Ill.PASTE, "Client ID"), new Step("spotify.4", Ill.ICON, "spotify"), new Step("spotify.5", Ill.TOGGLE, "player.smart")},
            {new Step("youtube.1", Ill.ICON, "youtube"), new Step("youtube.2", Ill.PASTE, "youtube.com/playlist?list=…"),
                    new Step("youtube.3", Ill.BUTTON, "player.yt_link"), new Step("youtube.4", Ill.NONE)},
            {new Step("apple.1", Ill.ICON, "apple"), new Step("apple.2", Ill.FIELD, "music.apple.com/…/album/…"),
                    new Step("apple.3", Ill.TOGGLE, "help.ill.full"), new Step("apple.4", Ill.HEART)},
            {new Step("deezer.1", Ill.ICON, "deezer"), new Step("deezer.2", Ill.ADDRESS, "deezer.com/profile/123456"),
                    new Step("deezer.3", Ill.NONE), new Step("deezer.4", Ill.TOGGLE, "help.ill.full")},
            {new Step("soundcloud.1", Ill.ICON, "soundcloud"), new Step("soundcloud.2", Ill.ADDRESS, "soundcloud.com/your-name"),
                    new Step("soundcloud.3", Ill.DEVTOOLS), new Step("soundcloud.4", Ill.NONE)},
            {new Step("local.1", Ill.DROP), new Step("local.2", Ill.NONE), new Step("local.3", Ill.NONE), new Step("local.4", Ill.NONE)},
            null,
            {new Step("faq.1", Ill.NONE), new Step("faq.2", Ill.NONE), new Step("faq.5", Ill.NONE), new Step("faq.3", Ill.NONE), new Step("faq.4", Ill.NONE)},
    };
    private static final int ILL_W = 118;

    private final Screen parent;
    private int page;
    private PlayerTheme th;
    private int px, py, pw, ph, mouseX, mouseY;
    private final int[] backBtn = new int[4], nextBtn = new int[4];
    // Невидимые ванильные кнопки под нарисованными: клик принимают они (как в окне плеера).
    private Button nextHit, backHit;
    private final Button[] dotHits = new Button[PAGES.length];

    public HelpScreen(Screen parent) { this(parent, null); }

    /** pageId — сразу открыть страницу (например, площадки, с экрана входа которой пришли); null — с начала. */
    public HelpScreen(Screen parent, String pageId) {
        super(Component.literal(MusicPlayerMod.NAME));
        this.parent = parent;
        for (int i = 0; i < PAGE_IDS.length; i++) if (PAGE_IDS[i].equals(pageId)) page = i;
    }

    /** Страница инструкции для площадки. */
    public static String pageFor(Platform p) {
        return switch (p) {
            case YANDEX -> "yandex";
            case SPOTIFY -> "spotify";
            case YOUTUBE -> "youtube";
            case APPLE -> "apple";
            case DEEZER -> "deezer";
            case SOUNDCLOUD -> "soundcloud";
            case LOCAL -> "local";
        };
    }

    @Override
    protected void init() {
        GuiFit.fit(this, 476, 336);
        pw = Math.min(width - 16, 460);
        ph = Math.min(height - 16, 320);
        px = (width - pw) / 2;
        py = (height - ph) / 2;

        nextHit = Hit.make(() -> go(1));
        backHit = Hit.make(() -> go(-1));
        addWidget(nextHit);
        addWidget(backHit);
        for (int i = 0; i < dotHits.length; i++) {
            int n = i;
            dotHits[i] = Hit.make(() -> page = n);
            addWidget(dotHits[i]);
        }
    }

    private int dotsX0() { return px + (pw - PAGES.length * 12) / 2; }

    private void syncHits() {
        Hit.place(nextHit, nextBtn, true);
        Hit.place(backHit, backBtn, page > 0);
        int y = py + ph - 22 - 4, x0 = dotsX0();
        for (int i = 0; i < dotHits.length; i++) Hit.place(dotHits[i], x0 + i * 12, y, 12, 14, true);
    }

    private boolean in(int[] r) { return mouseX >= r[0] && mouseX < r[0] + r[2] && mouseY >= r[1] && mouseY < r[1] + r[3]; }

    private void go(int delta) {
        int n = page + delta;
        if (n < 0) return;
        if (n >= PAGES.length) { onClose(); return; }
        page = n;
    }

    @Override
    protected boolean onClick(double ex, double ey, int button, boolean doubleClick) {
        mouseX = (int) ex;
        mouseY = (int) ey;
        if (in(nextBtn)) { go(1); return true; }
        if (in(backBtn)) { go(-1); return true; }
        int dotsY = py + ph - 22, x0 = dotsX0(), i = (mouseX - x0) / 12;
        if (mouseY >= dotsY - 4 && mouseY < dotsY + 10 && mouseX >= x0 && i < PAGES.length) { page = i; return true; }
        return super.onClick(ex, ey, button, doubleClick);
    }

    @Override
    protected boolean onKey(KeyInput event) {
        int k = event.key();
        if (k == Keys.RIGHT || k == Keys.ENTER) { go(1); return true; }
        if (k == Keys.LEFT) { go(-1); return true; }
        if (k == Keys.SPACE || k == Keys.KP_ENTER) return false;   // пробел не должен жать невидимую кнопку в фокусе
        return super.onKey(event);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        go(sy < 0 ? 1 : -1);
        return true;
    }

    @Override
    protected void draw(Canvas g, int mx, int my, float delta) {
        mouseX = mx; mouseY = my;
        th = PlayerTheme.current();
        drawWidgets(g, mx, my, delta);

        th.window(g, px, py, pw, ph);

        g.text(font, "♪ " + MusicPlayerMod.NAME, px + 14, py + 8, th.title);
        String title = font.plainSubstrByWidth(T.get("help.page." + PAGE_IDS[page]), pw - 40 - font.width("♪ " + MusicPlayerMod.NAME));
        g.text(font, title, px + pw - 14 - font.width(title), py + 10, PlayerTheme.TEXT_MAIN);
        g.fill(px + 10, py + 26, px + pw - 10, py + 27, PlayerTheme.argb(0xFFFFFF, 16));

        int top = py + 34, bottom = py + ph - 36;
        if (PAGES[page] == null) drawKeys(g, top, bottom);
        else drawSteps(g, PAGES[page], top, bottom);
        drawFooter(g);
        syncHits();
    }

    private void drawSteps(Canvas g, Step[] steps, int top, int bottom) {
        boolean faq = PAGE_IDS[page].equals("faq");
        boolean ill = pw >= 400;
        int rowH = Math.min(66, (bottom - top) / steps.length);
        int textX = px + 46, textW = pw - 46 - 16 - (ill ? ILL_W + 8 : 0);
        int maxLines = Math.max(1, (rowH - font.lineHeight - 6) / (font.lineHeight + 1));
        for (int i = 0; i < steps.length; i++) {
            Step s = steps[i];
            int y = top + i * rowH;
            PlayerTheme.circle(g, px + 27, y + 11, 10, th.accent);
            String num = faq ? "?" : String.valueOf(i + 1);
            g.text(font, num, px + 27 - font.width(num) / 2, y + 7, PlayerTheme.TEXT_MAIN);
            g.text(font, font.plainSubstrByWidth(T.get("help." + s.id + ".t"), textW), textX, y + 3, PlayerTheme.TEXT_MAIN);
            List<FormattedCharSequence> lines = font.split(Component.literal(T.get("help." + s.id + ".d")), textW);
            for (int k = 0; k < Math.min(maxLines, lines.size()); k++) {
                FormattedCharSequence line = lines.get(k);
                // последняя влезающая строка обрывается многоточием, если текст длиннее
                if (k == maxLines - 1 && lines.size() > maxLines) {
                    g.text(font, font.plainSubstrByWidth(flat(line), textW - font.width("…")) + "…", textX, y + 3 + font.lineHeight + 3 + k * (font.lineHeight + 1), PlayerTheme.TEXT_MID);
                } else {
                    g.text(font, line, textX, y + 3 + font.lineHeight + 3 + k * (font.lineHeight + 1), PlayerTheme.TEXT_MID);
                }
            }
            if (ill && s.ill != Ill.NONE) drawIllustration(g, s, px + pw - 16 - ILL_W, y, ILL_W, rowH - 6);
            if (i < steps.length - 1) g.fill(textX, y + rowH - 3, px + pw - 16, y + rowH - 2, PlayerTheme.argb(0xFFFFFF, 10));
        }
    }

    private static String flat(FormattedCharSequence seq) {
        StringBuilder sb = new StringBuilder();
        seq.accept((index, style, cp) -> { sb.appendCodePoint(cp); return true; });
        return sb.toString();
    }

    private void drawKeys(Canvas g, int top, int bottom) {
        Hotkeys.Action[] all = java.util.Arrays.stream(Hotkeys.Action.values()).filter(a -> !a.contextual()).toArray(Hotkeys.Action[]::new);
        int rowH = Math.min(22, (bottom - top - 30) / all.length);
        int colW = pw - 56;
        for (int i = 0; i < all.length; i++) {
            int y = top + i * rowH;
            String name = Hotkeys.keyName(all[i]);
            int capW = Math.max(22, Math.min(colW / 2, font.width(name) + 12));
            g.text(font, font.plainSubstrByWidth(all[i].label(), colW - capW - 16), px + 28, y + 6, PlayerTheme.TEXT_MID);
            keycap(g, px + 28 + colW - capW, y + 1, capW, 18, name);
        }
        List<FormattedCharSequence> lines = font.split(Component.literal(T.get("help.keys.note")), pw - 56);
        int ny = top + all.length * rowH + 6;
        for (int k = 0; k < Math.min(2, lines.size()); k++)
            g.text(font, lines.get(k), px + 28, ny + k * (font.lineHeight + 1), PlayerTheme.TEXT_DIM);
    }

    private void keycap(Canvas g, int x, int y, int w, int h, String text) {
        PlayerTheme.rrect(g, x, y + 2, w, h, 4, PlayerTheme.argb(0x000000, 120));
        PlayerTheme.rrect(g, x, y, w, h, 4, th.border);
        PlayerTheme.rrect(g, x + 1, y + 1, w - 2, h - 2, 3, th.trackBg);
        String t = font.plainSubstrByWidth(text, w - 4);
        g.text(font, t, x + (w - font.width(t)) / 2, y + (h - font.lineHeight) / 2 + 1, PlayerTheme.TEXT_MAIN);
    }

    /** Подпись иллюстрации: ключ перевода или текст как есть. */
    private static String arg(Step s) {
        if (s.arg == null) return "";
        return s.arg.matches("[a-z_]+\\.[a-z_.]+") ? T.get(s.arg) : s.arg;
    }

    private void drawIllustration(Canvas g, Step s, int x, int y, int w, int h) {
        PlayerTheme.rrect(g, x, y, w, h, 5, th.panel2);
        int cy = y + h / 2;
        switch (s.ill) {
            case KEY_M -> {
                keycap(g, x + 10, cy - 9, 24, 18, Hotkeys.keyName(Hotkeys.Action.OPEN_PLAYER));
                g.text(font, T.get("help.or"), x + 40, cy - 4, PlayerTheme.TEXT_DIM);
                String b = "♪ " + MusicPlayerMod.NAME;
                int bw = Math.min(w - 66, font.width(b) + 10);
                PlayerTheme.rrect(g, x + 56, cy - 8, bw, 16, 3, th.trackBg);
                g.text(font, font.plainSubstrByWidth(b, bw - 6), x + 59, cy - 4, PlayerTheme.TEXT_MID);
            }
            case CARDS -> {
                Platform[] all = Platform.values();
                int size = Math.min(14, (w - 12) / all.length - 2), step = size + 2;
                int x0 = x + (w - all.length * step + 2) / 2;
                for (int i = 0; i < all.length; i++) PlatformIcons.draw(g, all[i], x0 + i * step, cy - size / 2, size);
            }
            case SEARCH -> {
                PlayerTheme.rrect(g, x + 8, cy - 18, w - 16, 14, 3, th.fieldBg);
                g.text(font, font.plainSubstrByWidth("Daft Punk", w - 26), x + 12, cy - 15, PlayerTheme.TEXT_MID);
                PlayerTheme.rrect(g, x + 8, cy, w - 16, 12, 3, th.rowCurrent);
                PlayerTheme.circle(g, x + w - 18, cy + 6, 5, th.accent);
                PlayerTheme.iconPlay(g, x + w - 18, cy + 6, 6, PlayerTheme.TEXT_MAIN);
                g.fill(x + 12, cy + 5, x + w - 38, cy + 7, th.accent);
            }
            case KEYS -> {
                Hotkeys.Action[] row = {Hotkeys.Action.PREV, Hotkeys.Action.NEXT, Hotkeys.Action.PAUSE, Hotkeys.Action.VOL_DOWN, Hotkeys.Action.VOL_UP};
                int cx = x + 8;
                for (Hotkeys.Action a : row) {
                    String n = Hotkeys.keyName(a);
                    int cw = Math.max(16, font.width(n) + 8);
                    if (cx + cw > x + w - 4) break;
                    keycap(g, cx, cy - 9, cw, 18, n);
                    cx += cw + 3;
                }
            }
            case BUTTON -> {
                PlayerTheme.rrect(g, x + 8, cy - 10, w - 16, 20, 4, th.accent);
                String b = font.plainSubstrByWidth(arg(s), w - 24);
                g.text(font, b, x + (w - font.width(b)) / 2, cy - 4, PlayerTheme.TEXT_MAIN);
            }
            case FIELD -> {
                PlayerTheme.rrect(g, x + 6, cy - 9, w - 12, 18, 4, th.fieldBg);
                String t = font.plainSubstrByWidth(arg(s), w - 20);
                g.text(font, t, x + 10, cy - 4, PlayerTheme.TEXT_MAIN);
            }
            case ADDRESS -> {
                PlayerTheme.rrect(g, x + 6, cy - 9, w - 12, 18, 9, th.fieldBg);
                PlayerTheme.rrect(g, x + 9, cy - 6, w - 18, 12, 6, PlayerTheme.argb(th.accentRgb, 90));
                g.text(font, font.plainSubstrByWidth(arg(s), w - 28), x + 14, cy - 4, PlayerTheme.TEXT_MAIN);
                if (cy + 26 <= y + h) {
                    keycap(g, x + 10, cy + 12, 28, 14, "Ctrl");
                    keycap(g, x + 42, cy + 12, 14, 14, "C");
                }
            }
            case PASTE -> {
                keycap(g, x + 8, cy - 22, 28, 14, "Ctrl");
                keycap(g, x + 40, cy - 22, 14, 14, "V");
                PlayerTheme.rrect(g, x + 8, cy - 4, w - 16, 12, 3, th.fieldBg);
                g.text(font, font.plainSubstrByWidth(arg(s), w - 24), x + 12, cy - 2, PlayerTheme.TEXT_DIM);
                PlayerTheme.rrect(g, x + 8, cy + 11, w - 16, 12, 3, th.accent);
                String b = "2. " + T.get("help.btn.confirm");
                g.text(font, font.plainSubstrByWidth(b, w - 24), x + 12, cy + 13, PlayerTheme.TEXT_MAIN);
            }
            case DEVTOOLS -> {
                keycap(g, x + 8, cy - 22, 26, 14, "F12");
                PlayerTheme.rrect(g, x + 8, cy - 4, w - 16, 26, 3, th.fieldBg);
                String tab = font.plainSubstrByWidth(T.get("help.ill.network"), w - 30);
                PlayerTheme.rrect(g, x + 10, cy - 2, font.width(tab) + 6, 10, 2, th.trackBg);
                g.text(font, tab, x + 13, cy - 1, PlayerTheme.TEXT_MID);
                g.text(font, font.plainSubstrByWidth("cookie: …", w - 24), x + 12, cy + 11, th.accentInk);
            }
            case ICON -> {
                Platform p = Platform.byIdOrNull(s.arg);
                if (p != null) PlatformIcons.draw(g, p, x + 10, cy - 12, 24);
                String ok = font.plainSubstrByWidth("✓ " + T.get("help.ill.no_account"), w - 44);
                g.text(font, ok, x + 40, cy - 4, 0xFF4ADE80);
            }
            case HEART -> {
                PlayerTheme.circle(g, x + 20, cy, 9, th.trackBg);
                PlayerTheme.iconHeart(g, x + 16, cy - 4, th.accentInk);
                g.text(font, font.plainSubstrByWidth(T.get("liked.favorites"), w - 40), x + 36, cy - 4, PlayerTheme.TEXT_MID);
            }
            case TOGGLE -> {
                int sx = x + w - 30, sy = cy - 5;
                PlayerTheme.rrect(g, sx, sy, 22, 10, 5, th.accent);
                PlayerTheme.rrect(g, sx + 14, sy + 2, 6, 6, 2, PlayerTheme.TEXT_MAIN);
                g.text(font, font.plainSubstrByWidth(arg(s), w - 44), x + 8, cy - 4, PlayerTheme.TEXT_MID);
            }
            case DROP -> {
                PlayerTheme.rrect(g, x + 14, cy - 14, 30, 24, 3, PlayerTheme.argb(0x34D399, 200));
                PlayerTheme.rrect(g, x + 14, cy - 17, 14, 5, 2, PlayerTheme.argb(0x34D399, 200));
                for (int i = 0; i < 5; i++) g.fill(x + 58 + i, cy - 6 + i, x + 59 + i, cy - 5 + i + 1, PlayerTheme.TEXT_MID);
                g.fill(x + 58, cy - 6, x + 59, cy + 6, PlayerTheme.TEXT_MID);
                PlayerTheme.rrect(g, x + 70, cy - 12, w - 80, 22, 3, th.trackBg);
                g.text(font, "♪", x + 70 + (w - 80 - font.width("♪")) / 2, cy - 4, th.accentInk);
            }
            default -> { }
        }
    }

    private void drawFooter(Canvas g) {
        int y = py + ph - 28;
        boolean last = page == PAGES.length - 1;
        String back = "‹ " + T.get("btn.back"), next = last ? T.get("btn.done") : T.get("btn.next") + " ›";
        int bw = font.width(back) + 20, nw = font.width(next) + 20;
        backBtn[0] = px + 12; backBtn[1] = y; backBtn[2] = bw; backBtn[3] = 20;
        nextBtn[0] = px + pw - 12 - nw; nextBtn[1] = y; nextBtn[2] = nw; nextBtn[3] = 20;
        if (page > 0) {
            PlayerTheme.rrect(g, backBtn[0], y, bw, 20, 5, in(backBtn) ? th.hover : th.trackBg);
            g.text(font, back, backBtn[0] + 10, y + 6, PlayerTheme.TEXT_MID);
        } else {
            backBtn[2] = 0;
        }
        PlayerTheme.rrect(g, nextBtn[0], y, nw, 20, 5, in(nextBtn) ? th.accentHover : th.accent);
        g.text(font, next, nextBtn[0] + 10, y + 6, PlayerTheme.ON_ACCENT);

        int x0 = dotsX0();
        for (int i = 0; i < PAGES.length; i++)
            PlayerTheme.circle(g, x0 + i * 12 + 5, y + 10, i == page ? 4 : 3, i == page ? th.accent : PlayerTheme.TEXT_DIM);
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
}
