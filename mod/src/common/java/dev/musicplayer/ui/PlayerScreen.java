package dev.musicplayer.ui;

import dev.musicplayer.local.LocalPlaylists;
import dev.musicplayer.font.LyricFonts;
import dev.musicplayer.fx.SnowFx;
import dev.musicplayer.fx.SnowStore;
import dev.musicplayer.compat.Tex;
import dev.musicplayer.compat.Game;
import dev.musicplayer.compat.Keys;
import dev.musicplayer.compat.KeyInput;
import dev.musicplayer.compat.ModScreen;
import dev.musicplayer.MusicPlayerMod;
import dev.musicplayer.compat.Canvas;
import dev.musicplayer.config.PlayerConfig;
import dev.musicplayer.config.HudConfig;
import dev.musicplayer.config.SavedPlaylists;
import dev.musicplayer.config.SessionState;
import dev.musicplayer.config.TokenStore;
import dev.musicplayer.controller.PlayerController;
import dev.musicplayer.hud.CoverArt;
import dev.musicplayer.input.Hotkeys;
import dev.musicplayer.lyrics.LrcParser;
import dev.musicplayer.model.LyricLine;
import dev.musicplayer.model.MusicEntity;
import dev.musicplayer.model.Page;
import dev.musicplayer.model.Platform;
import dev.musicplayer.model.Track;
import dev.musicplayer.provider.MusicProvider;
import dev.musicplayer.provider.YandexMusicProvider;
import dev.musicplayer.share.ShareClient;
import dev.musicplayer.lyrics.TrackLyrics;
import dev.musicplayer.lyrics.Translation;
import dev.musicplayer.util.Browser;
import dev.musicplayer.util.T;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;

/**
 * Окно плеера. Цвета берутся из {@link PlayerTheme} (акцент как у HUD-виджета), кнопки и ползунки
 * нарисованы вручную — ванильными остались только текстовые поля. Клики обрабатываются в
 * невидимые ванильные кнопки, поэтому внешний вид кнопок ничем не ограничен.
 */
public class PlayerScreen extends ModScreen {
    private enum Kind { RECAP, PRIMARY, GHOST, CIRCLE, CIRCLE_BIG, BAR, WAVE, CARD, CHIP }
    private enum Mode { PICKER, LOGIN, MAIN, LISTEN }
    private enum Icon { NONE, PLAY, PREV, NEXT, VOL, HEART, LEFT, RIGHT, LIKE, SHUFFLE, REPEAT, QUEUE, WAVE, DISLIKE, SHARE, HISTORY, TUNE }

    private static final class Btn {
        final Kind kind;
        int x, y;
        final int w, h;
        Button hit;
        String label = "";
        Icon icon = Icon.NONE;
        Platform plat;
        float glow;
        int order;
        DoubleConsumer click = mx -> { };
        BooleanSupplier enabled = () -> true;
        BooleanSupplier visible = () -> true;
        BooleanSupplier on = () -> false;
        /** Подпись, которая меняется на лету (вкл/выкл); null — постоянная label. */
        java.util.function.Supplier<String> text;

        Btn(Kind kind, int x, int y, int w, int h) { this.kind = kind; this.x = x; this.y = y; this.w = w; this.h = h; }

        boolean contains(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }

        /** Кнопки, положение которых зависит от содержимого (сердечко у названия), двигаются вместе с подложкой. */
        void move(int nx, int ny) {
            if (nx == x && ny == y) return;
            x = nx; y = ny;
            if (hit != null) { hit.setX(nx); hit.setY(ny); }
        }
    }

    private static final int BASE_W = 560, BASE_H = 330;
    private static final int ROW_H = 24;
    /** Ползунок громкости короче, если окно узкое: иначе кнопки перемотки заезжали на него. */
    private int volBarW = 64, volGroupW = 120;
    private Btn likeBtn, dislikeBtn;

    private final PlayerController ctl = PlayerController.I;
    private final List<Btn> btns = new ArrayList<>();
    private PlayerConfig pc;
    private PlayerTheme th;

    private EditBox searchBox, tokenBox, field;
    /** Имя открытого плейлиста из своих файлов: правится прямо на его странице. */
    private EditBox nameBox;
    private boolean focusName;
    /** id плейлиста, в который сейчас накликивают треки из библиотеки; null — обычный список. */
    private String pickFor;
    private long deleteArmedAt;
    private int fx, fy, fw, fh;
    private int px, py, pw, ph, lw, rx, rw;
    private int lx, listTop, rows;
    private int by, cy, coverPx, lyTop, lyBottom;
    private int volGroupX, volBarX;
    private int page = 0;
    private boolean queueMode, historyMode;
    private final SnowFx snow = SnowFx.player();
    private Mode built = Mode.PICKER;
    /** true — пользователь сам открыл выбор площадки, хотя одна из них уже выбрана. */
    private boolean pickerOpen;
    /** true — открыта форма привязки аккаунта (SoundCloud): аккаунт нужен не для работы, а для лайков. */
    private boolean linkOpen;
    /** 0 — аккаунт SoundCloud не привязан, 1 — только профиль, 2 — есть токен для лайков. */
    private int accountBuilt;
    private boolean draggingVolume, draggingSeek;
    private boolean addAccountMode;
    private boolean codeBuilt;
    private int chipEnd;
    /** Список сохранённых аккаунтов читается с диска один раз при построении экрана, а не каждый кадр. */
    private java.util.List<TokenStore.Account> savedAccounts = java.util.List.of();
    private String animTrackId;
    private long animStart;
    private double seekFrac;
    private int mouseX, mouseY;
    private int builtSig, pageHeaderY;
    private final int[] artistRect = new int[4], albumRect = new int[4];
    private Button artistHit, albumHit;

    private List<LyricLine> wrappedFor;
    private List<List<FormattedCharSequence>> wrapped = List.of();
    /** Та же раскладка, но со своими цветами слов (null — строка не покрашена). Ими рисуется текущая строка. */
    private List<List<FormattedCharSequence>> wrappedColored = List.of();
    /** Бэк-вокал строки (курсивом под ней) или null. */
    private List<List<FormattedCharSequence>> wrappedBg = List.of();
    /** В тексте есть второй голос: строки дуэта разводятся по сторонам. */
    private boolean duet;

    private List<String> translation=List.of();
    private List<List<FormattedCharSequence>> translatedRows=List.of();
    private int rowsOf(int i) {
        List<FormattedCharSequence> bg = wrappedBg.size() > i ? wrappedBg.get(i) : null;
        return wrapped.get(i).size() + (bg == null ? 0 : bg.size()) + translatedRows.get(i).size();
    }

    /** Основной голос — слева, второй — справа, оба — по центру. */
    private int alignX(FormattedCharSequence row, int singer) {
        int w = rw - 8;
        return switch (singer) {
            case LyricLine.SECOND -> rx + 4 + Math.max(0, w - font.width(row));
            case LyricLine.BOTH -> rx + 4 + Math.max(0, (w - font.width(row)) / 2);
            default -> rx + 4;
        };
    }
    private int[] tops = new int[0];
    private int totalH, wrapW = -1, wrapStamp;
    private double scrollSpeed;
    private double scrollPx = 0, manualPx = 0;

    private final long openStart = System.nanoTime();
    private long builtAt = openStart;
    private long lastFrameNs;
    private float dt = 0.016f;
    private final float[] rowGlow = new float[64];
    private float seekGlow;

    private final Screen parent;
    private boolean helpChecked;
    private int recapYear;

    /** parent — экран, поверх которого открыт плеер (меню, пауза, кик): на него вернёмся при закрытии. */
    public PlayerScreen(Screen parent) {
        super(Component.translatable("screen.musicplayer.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        dev.musicplayer.controller.UpdateChecker.checkOnce();
        pc = PlayerConfig.get();
        float k = pc.windowScale / 100f;
        GuiFit.fit(this, Math.round(BASE_W * k) + 16, Math.round(BASE_H * k) + 16);
        pw = Math.min(width - 16, Math.round(BASE_W * k));
        ph = Math.min(height - 16, Math.round(BASE_H * k));
        px = (width - pw) / 2;
        py = (height - ph) / 2;
        lw = Math.min(Math.round(pw * 0.29f), pw / 3);
        rx = px + lw + 32;
        rw = pw - lw - 32 - 14;

        built = modeNow();
        recapYear = RecapSeason.year(java.time.LocalDate.now());
        // после входа экран уже не LOGIN; без сброса флаг навсегда расходился с tick() и окно пересобиралось каждый тик
        codeBuilt = built == Mode.LOGIN && ctl.yandexCode != null;
        builtAt = System.nanoTime();
        accountBuilt = accountState();
        String oldQuery = searchBox != null ? searchBox.getValue() : SessionState.get().query;
        searchBox = null; tokenBox = null; field = null; nameBox = null;
        btns.clear();

        // Имя артиста и альбом: клик принимают невидимые ванильные кнопки (добавлены первыми, чтобы ничто не перекрыло).
        artistHit = Hit.make(() -> { if (ctl.current != null) { page = 0; queueMode = false; historyMode = false; ctl.openArtistOf(ctl.current); } });
        albumHit = Hit.make(() -> { if (ctl.current != null) { page = 0; queueMode = false; historyMode = false; ctl.openAlbumOf(ctl.current); } });
        addWidget(artistHit);
        addWidget(albumHit);

        switch (built) {
            case MAIN -> buildMain(oldQuery);
            case LOGIN -> buildLogin();
            case PICKER -> buildPicker();
            case LISTEN -> buildListen();
        }
        if (built != Mode.MAIN || ctl.platform != Platform.YANDEX) tuning = false;
        if (tuning) {
            clearWidgets();
            addWidget(Button.builder(Component.empty(), press -> tuneClick(mouseX, mouseY))
                    .bounds(0, 0, width, height).build());
        }
    }

    /** Меняется, когда привязали или отвязали необязательный аккаунт (SoundCloud, Deezer) или открылась ссылка YouTube. */
    private int accountState() {
        return (ctl.soundcloud.canLike() ? 2 : ctl.soundcloud.isLinked() ? 1 : 0)
                + (ctl.deezer.isLinked() ? 4 : 0) + ctl.youtubeOpened * 8;
    }

    private Mode modeNow() {
        if (ShareClient.I.listening()) return Mode.LISTEN;
        if (ctl.platform == null || pickerOpen) return Mode.PICKER;
        if (linkOpen) return Mode.LOGIN;
        return ctl.ready() ? Mode.MAIN : Mode.LOGIN;
    }

    private Btn btn(Kind kind, int x, int y, int w, int h, String label, Icon icon, DoubleConsumer click) {
        Btn b = new Btn(kind, x, y, w, h);
        b.label = label; b.icon = icon; b.click = click;
        btns.add(b);
        // Клик принимает невидимая ванильная кнопка (этот путь ввода гарантированно работает), а вид рисуем сами.
        Button hit = Button.builder(Component.empty(), press -> { if (b.visible.getAsBoolean() && b.enabled.getAsBoolean()) b.click.accept(mouseX); })
                .bounds(x, y, w, h).build();
        addWidget(hit);
        b.hit = hit;
        return b;
    }

    private EditBox styledField(int x, int y, int w, int h, String hint) {
        fx = x; fy = y; fw = w; fh = h;
        EditBox box = PlayerTheme.field(new EditBox(font, x + 6, y + (h - 9) / 2, w - 12, 10, Component.empty()));
        box.setBordered(false);
        box.setHint(Component.literal(hint));
        return box;
    }

    private static final int MAX_ACCOUNT_ROWS = 4;
    private static final int CARD_H = 52, CARD_GAP = 10;

    private void buildLogin() {
        if (ctl.platform == Platform.YANDEX) {
            java.util.List<TokenStore.Account> saved = ctl.yandex.savedAccounts();
            savedAccounts = saved;
            if (saved.isEmpty()) addAccountMode = true;
            if (codeBuilt) {
                buildCodeWait();
            } else if (addAccountMode) {
                int cx = px + pw / 2, w = 280;
                btn(Kind.PRIMARY, cx - w / 2, py + 62, w, 24, T.get("login.code_button"), Icon.NONE, mx -> ctl.loginYandexByCode());
                buildTokenForm(T.get("login.open_yandex"), YandexMusicProvider.OAUTH_URL,
                        T.get("login.paste_hint"), ctl::submitToken,
                        saved.isEmpty() ? null : "‹ " + T.get("login.back_saved"), () -> { addAccountMode = false; rebuildWidgets(); }, py + 112);
            } else buildAccountList(saved);
        } else if (ctl.platform != null) {
            buildAccountLogin(ctl.platform);
        }
        addSettingsButton();
    }

    /** Строка пояснения на экране входа; bright — то, что надо скопировать как есть (Redirect URI). */
    private record IntroLine(FormattedCharSequence text, boolean bright) {}
    private List<IntroLine> loginIntro = List.of();

    private static List<String> introKeys(Platform pl) {
        return switch (pl) {
            case SOUNDCLOUD -> List.of("login.sc_1", "login.sc_2");
            case SPOTIFY -> List.of("login.sp_1", "!Redirect URI: " + dev.musicplayer.provider.SpotifyProvider.REDIRECT, "login.sp_2", "login.sp_3");
            case YOUTUBE -> List.of("login.yt_1", "login.yt_2");
            case DEEZER -> List.of("login.dz_1", "login.dz_2");
            default -> List.of();
        };
    }

    private static String loginKey(Platform pl, String part) {
        String id = switch (pl) {
            case SOUNDCLOUD -> "sc";
            case SPOTIFY -> "sp";
            case YOUTUBE -> "yt";
            case DEEZER -> "dz";
            default -> "ya";
        };
        return "login." + id + "_" + part;
    }

    /** Вход или привязка аккаунта (всё, кроме Яндекса): пояснение переносится по словам, форма встаёт под ним. */
    private void buildAccountLogin(Platform pl) {
        int w = Math.min(280, pw - 40), cx = px + pw / 2, x = cx - w / 2;
        int wrapW = Math.min(pw - 40, 380);
        List<IntroLine> lines = new ArrayList<>();
        for (String k : introKeys(pl)) {
            boolean bright = k.startsWith("!");
            String text = bright ? k.substring(1) : T.get(k);
            for (FormattedCharSequence l : font.split(Component.literal(text), wrapW)) lines.add(new IntroLine(l, bright));
        }
        loginIntro = lines;
        int top = Math.max(py + 84, py + 46 + lines.size() * 11 + 6);
        String openLabel, openUrl, hint;
        Consumer<String> submit;
        switch (pl) {
            case SOUNDCLOUD -> { openLabel = "login.open_soundcloud"; openUrl = "https://soundcloud.com/"; hint = "login.sc_hint"; submit = ctl::linkSoundCloud; }
            case SPOTIFY -> { openLabel = "login.open_spotify"; openUrl = "https://developer.spotify.com/dashboard"; hint = "login.sp_hint"; submit = ctl::loginSpotify; }
            case YOUTUBE -> { openLabel = "login.open_youtube"; openUrl = "https://music.youtube.com/"; hint = "login.yt_hint"; submit = s -> ctl.openYouTubeLink(s, true); }
            case DEEZER -> { openLabel = "login.open_deezer"; openUrl = "https://www.deezer.com/"; hint = "login.dz_hint"; submit = ctl::linkDeezer; }
            default -> { return; }
        }
        btn(Kind.GHOST, x, top, w, 20, "1. " + T.get(openLabel), Icon.NONE, mx -> Browser.open(openUrl));
        tokenBox = styledField(x, top + 26, w, 22, T.get(hint));
        tokenBox.setMaxLength(16384);
        field = tokenBox;
        addRenderableWidget(tokenBox);
        if (pl == Platform.SPOTIFY) tokenBox.setValue(ctl.spotify.savedClientId());
        btn(Kind.PRIMARY, x, top + 54, w, 20, "2. " + T.get("login.confirm"), Icon.NONE, mx -> submit.accept(tokenBox.getValue()));
        int half = (w - 4) / 2;
        Runnable back = pl.needsLogin ? () -> { pickerOpen = true; rebuildWidgets(); } : () -> { linkOpen = false; rebuildWidgets(); };
        btn(Kind.GHOST, x, top + 80, half, 18, "‹ " + T.get("btn.back"), Icon.NONE, mx -> back.run());
        btn(Kind.GHOST, x + half + 4, top + 80, w - half - 4, 18, "? " + T.get("btn.guide_short"), Icon.NONE,
                mx -> Game.open(new HelpScreen(this, HelpScreen.pageFor(pl))));
    }

    private void buildPicker() {
        addSettingsButton();
        Platform[] all = Platform.values();
        // площадок больше, чем помещается в столбик: раскладываем в две колонки, и все карточки остаются внутри окна
        int cols = all.length > 4 ? 2 : 1, gap = 8;
        int x0 = px + 14, y0 = py + 60;
        int cardW = (pw - 28 - (cols - 1) * gap) / cols;
        int rowsN = (all.length + cols - 1) / cols;
        int bottom = py + ph - 32;
        int step = Math.max(28, Math.min(CARD_H + CARD_GAP, (bottom - y0) / rowsN));
        int cardH = Math.min(CARD_H, step - 6);
        for (int i = 0; i < all.length; i++) {
            Platform pl = all[i];
            int x = x0 + (i % cols) * (cardW + gap), y = y0 + (i / cols) * step;
            Btn card = btn(Kind.CARD, x, y, cardW, cardH, "", Icon.NONE, mx -> choose(pl));
            card.plat = pl;
            card.order = i;
            card.enabled = () -> ctl.has(pl);
        }
        if (ctl.platform != null) {
            btn(Kind.GHOST, px + 14, py + ph - 28, 70, 16, "‹ " + T.get("btn.back"), Icon.NONE, mx -> { pickerOpen = false; rebuildWidgets(); });
        }
    }

    private void buildSoundCloudAccountButtons(int lx, int lw) {
        boolean linked = ctl.soundcloud.isLinked(), canLike = ctl.soundcloud.canLike();
        if (!linked) {
            btn(Kind.GHOST, lx, py + 78, lw, 22, T.get("player.sc_login"), Icon.NONE, mx -> { linkOpen = true; rebuildWidgets(); });
        } else if (canLike) {
            btn(Kind.GHOST, lx, py + 78, lw, 22, T.get("player.sc_logout"), Icon.NONE, mx -> { ctl.soundcloud.logout(); rebuildWidgets(); });
        } else {
            int half = (lw - 4) / 2;
            btn(Kind.GHOST, lx, py + 78, half, 22, T.get("player.logout"), Icon.NONE, mx -> { ctl.soundcloud.logout(); rebuildWidgets(); });
            btn(Kind.GHOST, lx + half + 4, py + 78, lw - half - 4, 22, T.get("player.likes"), Icon.NONE, mx -> { linkOpen = true; rebuildWidgets(); });
        }
    }

    private void choose(Platform pl) {
        pickFor = null;
        pickerOpen = false;
        linkOpen = false;
        page = 0;
        queueMode = false; historyMode = false;
        addAccountMode = false;
        ctl.selectPlatform(pl);
        rebuildWidgets();
    }

    private void buildAccountList(java.util.List<TokenStore.Account> saved) {
        int cx = px + pw / 2, w = 280, xBtn = 24, gap = 4;
        int mainW = w - xBtn - gap, left = cx - w / 2;
        int y = py + 56;
        int n = Math.min(MAX_ACCOUNT_ROWS, saved.size());
        for (int i = 0; i < n; i++) {
            TokenStore.Account a = saved.get(i);
            String label = font.plainSubstrByWidth(a.displayName(), mainW - 16);
            btn(Kind.PRIMARY, left, y, mainW, 20, label, Icon.NONE, mx -> ctl.loginSaved(a));
            btn(Kind.GHOST, left + mainW + gap, y, xBtn, 20, "x", Icon.NONE, mx -> {
                ctl.yandex.forgetAccount(a);
                rebuildWidgets();
            });
            y += 26;
        }
        btn(Kind.GHOST, left, y + 6, w, 20, "+ " + T.get("login.add_account"), Icon.NONE, mx -> {
            addAccountMode = true;
            rebuildWidgets();
        });
    }

    private void buildTokenForm(String openLabel, String openUrl, String hint, Consumer<String> submit, String backLabel, Runnable back) {
        buildTokenForm(openLabel, openUrl, hint, submit, backLabel, back, py + 92);
    }

    private void buildTokenForm(String openLabel, String openUrl, String hint, Consumer<String> submit, String backLabel, Runnable back, int top) {
        int cx = px + pw / 2, w = 280;
        boolean compact = top > py + 92;
        Kind kind = compact ? Kind.GHOST : Kind.PRIMARY;
        btn(kind, cx - w / 2, top, w, 20, "1. " + openLabel, Icon.NONE, mx -> Browser.open(openUrl));

        tokenBox = styledField(cx - w / 2, top + (compact ? 26 : 46), w, 22, hint);
        tokenBox.setMaxLength(4096);
        field = tokenBox;
        addRenderableWidget(tokenBox);

        btn(kind, cx - w / 2, top + (compact ? 54 : 76), w, 20, "2. " + T.get("login.confirm"), Icon.NONE, mx -> submit.accept(tokenBox.getValue()));
        if (back != null) btn(Kind.GHOST, cx - w / 2, top + (compact ? 82 : 122), w, 18, backLabel, Icon.NONE, mx -> back.run());
    }

    private void buildCodeWait() {
        int cx = px + pw / 2, w = 280;
        btn(Kind.PRIMARY, cx - w / 2, py + 144, w, 20, T.get("login.code_reopen"), Icon.NONE, mx -> {
            YandexMusicProvider.DeviceCode c = ctl.yandexCode;
            if (c != null) Browser.open(c.url());
        });
        btn(Kind.GHOST, cx - w / 2, py + 168, w, 18, T.get("login.code_copy"), Icon.NONE, mx -> {
            YandexMusicProvider.DeviceCode c = ctl.yandexCode;
            if (c != null) PlayerController.copyToClipboard(c.userCode());
        });
        btn(Kind.GHOST, cx - w / 2, py + 190, w, 18, "‹ " + T.get("login.code_cancel"), Icon.NONE, mx -> ctl.cancelYandexCode());
    }

    private int headerLeft;
    private Btn shareButton;

    // Sharing is the outermost button. A hidden button never occupies the account/status area.
    private int headerTextEnd() {
        return (shareButton != null && shareButton.visible.getAsBoolean() ? shareButton.x : headerLeft) - 8;
    }

    private void addSettingsButton() {
        boolean main = built == Mode.MAIN;
        boolean recap = main && recapYear != 0;
        Platform pl = main || built == Mode.LOGIN ? ctl.platform : null;
        MusicProvider ap = ctl.active();
        boolean optionalLinked = ap == ctl.soundcloud && ctl.soundcloud.isLinked()
                || ap == ctl.deezer && ctl.deezer.isLinked();
        boolean logout = main && ap != null && (ap.platform().needsLogin || optionalLinked);
        int titleEnd = px + 14 + PlayerTheme.current().titleW(font, "♪ " + MusicPlayerMod.NAME);
        int chipX = titleEnd + 8;
        int right = px + pw - 12;
        int y = py + 5;
        String settings = T.get("settings");
        String out = T.get("player.logout");
        int settingsW = font.width(settings) + 16;
        int logoutW = logout ? font.width(out) + 16 : 0;
        // Leave enough space for the platform, headphones and star even at 70% scale.
        int budget = right - chipX - 8 - (pl == null ? 0 : 18) - (main ? 24 : 0)
                - (recap ? 22 : 0) - 20 - (logout ? 4 : 0);
        if (settingsW + logoutW > budget) {
            if (logout) logoutW = Math.max(24, Math.min(logoutW, budget * 2 / 5));
            settingsW = Math.max(24, Math.min(settingsW, budget - logoutW));
        }

        // Anchor the permanent actions to the right edge. Their positions never depend on the roster.
        right -= settingsW;
        btn(Kind.GHOST, right, y, settingsW, 16, settings, Icon.NONE,
                mx -> Game.open(HudConfigScreen.fromPlayer(this)));
        right -= 20;
        btn(Kind.GHOST, right, y, 16, 16, "?", Icon.NONE,
                mx -> Game.open(new HelpScreen(this, ctl.platform == null || pickerOpen ? null : HelpScreen.pageFor(ctl.platform))));
        if (logout) {
            right -= logoutW + 4;
            btn(Kind.GHOST, right, y, logoutW, 16, out, Icon.NONE,
                    mx -> { page = 0; queueMode = false; historyMode = false; addAccountMode = false; ctl.logout(); });
        }

        int chipW = pl == null ? 0 : font.width(pl.title()) + 28;
        int nick = main && ap != null && !ap.accountName().isEmpty()
                ? 16 + Math.clamp(font.width("· " + ap.accountName()), 24, 64) : 0;
        int room = right - chipX - 8;
        if (recap) {
            int available = room - chipW - nick - 24 - 4;
            String title = T.get("year.open", recapYear);
            if (font.width(title) + 23 > available) title = Integer.toString(recapYear);
            if (font.width(title) + 23 > available) title = "";
            int size = title.isEmpty() ? 18 : font.width(title) + 23;
            right -= size + 4;
            room -= size + 4;
            btn(Kind.RECAP, right, y, size, 16, title, Icon.NONE,
                    mx -> {
                        int year = RecapSeason.year(java.time.LocalDate.now());
                        if (year != 0) Game.open(new YearScreen(this, year));
                        else rebuildWidgets();
                    });
        }
        headerLeft = right;
        chipEnd = titleEnd;
        if (pl != null) {
            int cap = room - (main ? 24 : 0);
            if (cap - nick < chipW) chipW = Math.max(18, cap - nick);
            String name = chipW >= 40 ? ellipsize(pl.title(), chipW - 24) : "";
            if (name.isEmpty()) chipW = 18;
            Btn chip = btn(Kind.CHIP, chipX, y, chipW, 16, name, Icon.NONE,
                    mx -> { pickerOpen = true; rebuildWidgets(); });
            chip.plat = pl;
            chipEnd = chipX + chipW;
        }
        shareButton = null;
        if (main) {
            int sw = Math.max(font.width(T.get("share.button")), font.width(shareLabel())) + 29;
            if (sw + 4 > right - chipEnd - 8 - nick) sw = 20;
            shareButton = btn(Kind.GHOST, right - 4 - sw, y, sw, 16, "", Icon.SHARE,
                    mx -> Game.open(new ShareScreen(this)));
            shareButton.on = () -> !ShareClient.I.listeners().isEmpty();
            shareButton.visible = () -> ShareClient.I.available()
                    && (ShareClient.I.anyoneElse() || !ShareClient.I.listeners().isEmpty());
        }
    }

    private String shareLabel() {
        int n = ShareClient.I.listeners().size();
        return n == 0 ? T.get("share.button") : T.get("share.button_n", n);
    }

    /** Слушаем чужой трек: обложка, текст и прогресс как обычно, а управлять можно только паузой и громкостью. */
    private void buildListen() {
        addSettingsButton();
        rx = px + 20;
        rw = pw - 40;
        coverPx = pc.showCover ? Math.min(pc.coverPx, Math.max(40, ph - 190)) : 0;
        by = py + ph - 62;
        cy = py + ph - 24;
        lyTop = py + 30 + Math.max(coverPx, 44) + 10;
        lyBottom = by - 12;
        if (pc.showLyrics) {
            lyBottom = by - 32;
            buildLyricsRow(by - 26);
        }
        String leave = T.get("share.leave");
        btn(Kind.GHOST, rx, cy - 9, font.width(leave) + 20, 18, leave, Icon.NONE, mx -> ShareClient.I.leave());
        btn(Kind.CIRCLE_BIG, rx + rw / 2 - 14, cy - 14, 28, 28, "", Icon.PLAY, mx -> ctl.togglePause());
        layoutVolume();
        btn(Kind.CIRCLE, volGroupX, cy - 9, 18, 18, "", Icon.VOL, mx -> ctl.toggleMute());
        btn(Kind.BAR, volBarX, cy - 7, volBarW, 14, "", Icon.NONE, mx -> { draggingVolume = true; setVolumeFromMouse(mx); });
    }

    private void renderListen(Canvas g) {
        drawVolume(g);
        Track t = ctl.current;
        if (t == null) {
            center(g, T.get("share.waiting", ShareClient.I.hostName()), rx + rw / 2, py + ph / 2 - 8, PlayerTheme.TEXT_MID);
            return;
        }
        renderNowPlaying(g, t);
        if (ShareClient.I.localPaused()) {
            String s = T.get("share.paused_here");
            center(g, s, rx + rw / 2, cy + 16, PlayerTheme.TEXT_DIM);
        }
    }

    /** Плашка «Слушаешь с …» в шапке вместо выбора площадки. */
    private void drawListenPill(Canvas g) {
        String s = T.get("share.with", ShareClient.I.hostName());
        int x = chipEnd + 8, w = font.width(s) + 36, h = 16, y = py + 5;
        PlayerTheme.rrect(g, x, y, w, h, Math.min(th.radius + 1, h / 2), th.trackBg);
        ShareHud.headphones(g, x + 5, y + 4, 1, th.accent);
        g.text(font, s, x + 17, y + (h - font.lineHeight) / 2 + 1, PlayerTheme.TEXT_MAIN);
        drawEqualizer(g, x + w - 13, y + 4, 8, ctl.engine().isPlaying());
    }

    private void buildMain(String oldQuery) {
        addSettingsButton();
        lx = px + 12;

        int sbW = 50;
        MusicProvider ap = ctl.active();
        boolean likes = ap.supportsLikes();
        searchBox = styledField(lx, py + 34, lw - sbW - 4, 18, T.get(ctl.platform == Platform.LOCAL ? "player.search_local" : ctl.platform == Platform.YOUTUBE ? "player.search_yt" : "player.search"));
        searchBox.setMaxLength(400);   // сюда вставляют и ссылки
        searchBox.setValue(oldQuery == null ? "" : oldQuery);
        field = searchBox;
        addRenderableWidget(searchBox);
        btn(Kind.PRIMARY, lx + lw - sbW, py + 34, sbW, 18, T.get("player.find"), Icon.NONE, mx -> doSearch());
        // Раньше ширины были зашиты: «Любимые» с сердечком не влезали в свои 36 px и залезали на «Историю».
        // Теперь ширины считаются по тексту, а если места мало, «История» и «Очередь» становятся значками.
        int needL = (likes ? PlayerTheme.HEART_W + 6 : 0) + font.width(ap.likedLabel()) + 14;
        int needH = font.width(T.get("player.history")) + 14;
        int needQ = font.width(T.get("player.queue") + " 99") + 14;
        compactRow = needL + needH + needQ + 8 > lw;
        int qW = compactRow ? 34 : needQ, hW = compactRow ? 22 : needH;
        btn(Kind.GHOST, lx, py + 56, lw - qW - hW - 8, 18, ap.likedLabel(), likes ? Icon.HEART : Icon.NONE, mx -> { page = 0; queueMode = false; historyMode = false; pickFor = null; ctl.loadLiked(); });
        Btn hist = btn(Kind.GHOST, lx + lw - qW - hW - 4, py + 56, hW, 18, T.get("player.history"), compactRow ? Icon.HISTORY : Icon.NONE, mx -> { page = 0; historyMode = !historyMode; queueMode = false; });
        hist.on = () -> historyMode;
        btn(Kind.GHOST, lx + lw - qW, py + 56, qW, 18, T.get("player.queue"), Icon.QUEUE, mx -> { page = 0; queueMode = !queueMode; historyMode = false; });

        if (ctl.platform == Platform.YANDEX) {
            btn(Kind.WAVE, lx, py + 78, lw - 26, 22, "", Icon.WAVE, mx -> { page = 0; queueMode = false; historyMode = false; ctl.toggleWave(); });
            Btn tune = btn(Kind.GHOST, lx + lw - 22, py + 78, 22, 22, "", Icon.TUNE, mx -> {
                mood = pc.ymMood;
                mix = pc.ymMix;
                language = pc.ymLanguage;
                custom = pc.ymTune;
                wavePage=0;
                tuning = true;
                rebuildWidgets();
            });
            tune.on = () -> pc.ymTune;
        } else if (ctl.platform == Platform.SOUNDCLOUD) {
            buildSoundCloudAccountButtons(lx, lw);
        } else if (ctl.platform == Platform.YOUTUBE) {
            int half = (lw - 4) / 2;
            btn(Kind.GHOST, lx, py + 78, half, 22, T.get("entity.mine"), Icon.NONE,
                    mx -> { page = 0; queueMode = false; historyMode = false; ctl.open(MusicEntity.MINE); });
            btn(Kind.GHOST, lx + half + 4, py + 78, lw - half - 4, 22, T.get("player.yt_link"), Icon.NONE, mx -> { linkOpen = true; rebuildWidgets(); });
        } else if (ctl.platform == Platform.DEEZER) {
            if (!ctl.deezer.isLinked()) {
                btn(Kind.GHOST, lx, py + 78, lw, 22, T.get("player.dz_link"), Icon.NONE,
                        mx -> { linkOpen = true; rebuildWidgets(); });
            } else {
                btn(Kind.GHOST, lx, py + 78, lw, 22, T.get("entity.mine"), Icon.NONE,
                        mx -> { page = 0; queueMode = false; historyMode = false; ctl.open(MusicEntity.MINE); });
            }
        } else if (ctl.platform == Platform.APPLE) {
            Btn full = btn(Kind.GHOST, lx, py + 78, lw, 22, "", Icon.NONE, mx -> { pc.fullTracksViaYoutube = !pc.fullTracksViaYoutube; pc.save(); });
            full.on = () -> pc.fullTracksViaYoutube;
            full.text = () -> T.get("player.full_tracks", T.get(pc.fullTracksViaYoutube ? "opt.on" : "opt.off"));
        } else if (ctl.platform == Platform.SPOTIFY) {
            Btn smart = btn(Kind.GHOST, lx, py + 78, lw, 22, "", Icon.NONE, mx -> ctl.setSmartShuffle(!ctl.smartShuffle || !ctl.shuffle));
            smart.on = () -> ctl.smartShuffle && ctl.shuffle;
            smart.text = () -> "✦ " + T.get("player.smart_btn", T.get(ctl.smartShuffle && ctl.shuffle ? "opt.on" : "opt.off"));
        } else if (ctl.platform == Platform.LOCAL) {
            // на узком окне «Обновить» становится значком: три подписи в ряд не влезают
            String again = T.get("player.refresh");
            int fW = font.width(T.get("player.folder")) + 10, rW = font.width(again) + 10;
            if (font.width(T.get("entity.mine")) + 10 + fW + rW + 8 > lw) { again = "↻"; rW = 20; }
            btn(Kind.GHOST, lx, py + 78, lw - fW - rW - 8, 22, T.get("entity.mine"), Icon.NONE,
                    mx -> { page = 0; queueMode = false; historyMode = false; pickFor = null; ctl.openLocalPlaylist(""); });
            btn(Kind.GHOST, lx + lw - rW - fW - 4, py + 78, fW, 22, T.get("player.folder"), Icon.NONE, mx -> ctl.openLocalFolder());
            btn(Kind.GHOST, lx + lw - rW, py + 78, rW, 22, again, Icon.NONE, mx -> ctl.local.refresh());
        }

        builtSig = viewSig();
        int top = py + 106;
        Page pg = ctl.page();
        pageHeaderY = top;
        if (pg != null) {
            btn(Kind.GHOST, lx, top, 54, 18, "‹ " + T.get("btn.back"), Icon.NONE, mx -> ctl.back());
            if (!pg.tracks().isEmpty()) btn(Kind.PRIMARY, lx + lw - 74, top, 74, 18, "▶ " + T.get("browse.play_all"), Icon.NONE, mx -> ctl.playAll(ctl.page()));
            if (savable(pg)) {
                Btn save = btn(Kind.GHOST, lx + lw - 74 - 20, top, 18, 18, "", Icon.NONE,
                        mx -> ctl.savePlaylist(pg.source(), !SavedPlaylists.contains(pg.source().id())));
                save.on = () -> SavedPlaylists.contains(pg.source().id());
                save.text = () -> SavedPlaylists.contains(pg.source().id()) ? "✔" : "+";
            }
            top += 22;
            if (pg == localPlaylist()) {
                String id = pg.source().id();
                Btn del = btn(Kind.GHOST, lx + lw - 74 - 20, top - 22, 18, 18, "", Icon.NONE, mx -> {
                    if (deleteArmed()) { deleteArmedAt = 0; page = 0; ctl.deleteLocalPlaylist(id); return; }
                    deleteArmedAt = System.currentTimeMillis();
                    ctl.status = T.get("pl.delete_sure");
                });
                del.on = this::deleteArmed;
                del.text = () -> deleteArmed() ? "?" : "×";
                int addW = Math.min(lw / 2, font.width(T.get("pl.add")) + 12);
                nameBox = PlayerTheme.field(new EditBox(font, lx + 6, top + 5, lw - addW - 4 - 12, 10, Component.empty()));
                nameBox.setBordered(false);
                nameBox.setMaxLength(60);
                nameBox.setHint(Component.literal(T.get("pl.name")));
                LocalPlaylists.Info info = LocalPlaylists.get(id);
                nameBox.setValue(info == null ? pg.source().title() : info.name());
                nameBox.setResponder(s -> LocalPlaylists.rename(id, s));
                addRenderableWidget(nameBox);
                if (focusName) { setFocused(nameBox); nameBox.setFocused(true); nameBox.setHighlightPos(0); }
                focusName = false;
                btn(Kind.GHOST, lx + lw - addW, top, addW, 18, T.get("pl.add"), Icon.NONE,
                        mx -> { page = 0; queueMode = false; historyMode = false; pickFor = id; ctl.loadLiked(); });
                top += 22;
            }
        } else if (picking()) {
            String id = pickFor;
            int allW = Math.min(lw / 2, font.width(T.get("pl.all_remove")) + 14);
            btn(Kind.PRIMARY, lx, top, lw - allW - 4, 18, "✔ " + T.get("pl.done"), Icon.NONE, mx -> { page = 0; pickFor = null; ctl.openLocalPlaylist(id); });
            Btn all = btn(Kind.GHOST, lx + lw - allW, top, allW, 18, "", Icon.NONE,
                    mx -> ctl.setInPlaylist(id, ctl.results, !allPicked()));
            all.enabled = () -> !ctl.results.isEmpty();
            all.text = () -> T.get(allPicked() ? "pl.all_remove" : "pl.all_add");
            top += 34;
        }
        List<PlayerController.Tab> tabs = visibleTabs();
        if (!tabs.isEmpty()) {
            int cols = 2, tw = (lw - 2) / cols;
            for (int i = 0; i < tabs.size(); i++) {
                PlayerController.Tab tb = tabs.get(i);
                Btn b = btn(Kind.GHOST, lx + (i % cols) * (tw + 2), top + (i / cols) * 18, tw, 16, tabLabel(tb), Icon.NONE, mx -> { ctl.tab = tb; page = 0; if (tb == PlayerController.Tab.STATIONS) ctl.loadStations(); });
                b.on = () -> ctl.tab == tb;
            }
            top += ((tabs.size() + cols - 1) / cols) * 18 + 2;
        }
        listTop = top;
        int listBottom = py + ph - 34;
        rows = Math.max(1, (listBottom - listTop) / ROW_H);
        boolean removable = localRows();
        int acts = removable ? 3 : 2;
        for (int i = 0; i < rows; i++) {
            final int row = i;
            int ry = listTop + i * ROW_H;
            if (removable) rowButton(lx + lw - ACT_W * 3 - 4, ry, ACT_W, () -> {
                Track t = trackAt(page * rows + row);
                if (t != null) removeRow(t);
            });
            rowButton(lx, ry, lw - ACT_W * acts - 4 - (removable ? 2 : 0), () -> {
                int idx = page * rows + row;
                if (pick(idx)) return;
                if (historyMode) { ctl.playHistory(idx); return; }
                if (queueMode) { ctl.playQueued(idx); return; }
                if (waveShown()) { ctl.playWaveIndex(idx); return; }
                List<?> list = items();
                if (idx >= list.size()) return;
                if (list.get(idx) instanceof MusicEntity e) {
                    if (e.kind() == MusicEntity.Kind.STATION) ctl.startStation(e);
                    else if (e.isNew()) { page = 0; focusName = true; ctl.createLocalPlaylist(); }
                    else ctl.open(e);
                }
                else {
                    Page pg2 = ctl.page();
                    List<Track> source = pg2 != null && pg2.tracks() == list ? pg2.tracks() : ctl.results;
                    ctl.playFrom(source, idx);
                }
            });
            rowButton(lx + lw - ACT_W * 2 - 2, ry, ACT_W, () -> {
                int idx = page * rows + row;
                if (pick(idx)) return;
                if (queueMode) ctl.queueMoveUp(idx);
                else if (localPlaylist() != null) ctl.playlistMoveUp(idx);
                else if (trackAt(idx) != null) ctl.addToQueue(trackAt(idx));
            });
            rowButton(lx + lw - ACT_W, ry, ACT_W, () -> {
                int idx = page * rows + row;
                if (pick(idx)) return;
                if (queueMode) ctl.queueRemove(idx);
                else if (trackAt(idx) != null) ctl.playNext(trackAt(idx));
            });
        }
        Btn prevPage = btn(Kind.GHOST, lx, py + ph - 28, 34, 18, "", Icon.LEFT, mx -> page = Math.max(0, page - 1));
        prevPage.enabled = () -> page > 0;
        Btn nextPage = btn(Kind.GHOST, lx + lw - 34, py + ph - 28, 34, 18, "", Icon.RIGHT, mx -> page = Math.min(maxPage(), page + 1));
        nextPage.enabled = () -> page < maxPage();

        coverPx = pc.showCover ? Math.min(pc.coverPx, Math.max(40, ph - 190)) : 0;
        by = py + ph - 62;
        cy = py + ph - 24;
        lyTop = py + 30 + Math.max(coverPx, 44) + 10;
        lyBottom = by - 12;
        if (pc.showLyrics) {
            lyBottom = by - 32;
            buildLyricsRow(by - 26);
            // Клик по строке принимает такая же невидимая ванильная кнопка, как у остальных элементов: до onClick он не доходит
            addWidget(Button.builder(Component.empty(), press -> {
                int li = lyricLineAt(mouseX, mouseY);
                if (li >= 0) ctl.seekTo(ctl.lyrics.get(li).timeMs() + TrackLyrics.totalShift() + 1);
            }).bounds(rx - 4, lyTop, rw + 8, lyBottom - lyTop).build());
        }

        Btn seek = btn(Kind.BAR, rx, by - 6, rw, 14, "", Icon.NONE, mx -> {
            Track t = ctl.current;
            if (t != null) { draggingSeek = true; seekFrac = clamp01((mx - rx) / rw); }
        });
        seek.enabled = () -> ctl.current != null && !ctl.idle;

        // ширины по тексту («✦ Smart Shuffle» длиннее «Случайно»), но не шире места между временем слева и справа
        int timeRoom = font.width("00:00") + 8;
        int mw1 = Math.max(font.width(T.get("player.shuffle")), font.width("✦ " + T.get("player.smart"))) + 12;
        int mw2 = font.width(T.get("player.repeat", T.get("repeat.one"))) + 12;
        for (PlayerController.Repeat rp : PlayerController.Repeat.values())
            mw2 = Math.max(mw2, font.width(T.get("player.repeat", T.get("repeat." + rp.name().toLowerCase()))) + 12);
        int mgap = 6, room = rw - timeRoom * 2;
        if (mw1 + mw2 + mgap > room) { int k = Math.max(40, (room - mgap) / 2); mw1 = Math.min(mw1, k); mw2 = Math.min(mw2, k); }
        int mx0 = rx + (rw - mw1 - mw2 - mgap) / 2;
        btn(Kind.GHOST, mx0, by + 8, mw1, 12, "", Icon.SHUFFLE, mx -> ctl.toggleShuffle());
        btn(Kind.GHOST, mx0 + mw1 + mgap, by + 8, mw2, 12, "", Icon.REPEAT, mx -> ctl.cycleRepeat());

        // положение по вертикали уточняется при отрисовке: сердечко стоит вровень с названием трека
        likeBtn = btn(Kind.CIRCLE, rx + rw - 18, py + 32, 18, 18, "", Icon.LIKE, mx -> ctl.toggleLike());
        likeBtn.enabled = () -> ctl.canLike(ctl.current);
        likeBtn.visible = () -> ctl.canLike(ctl.current);
        dislikeBtn = btn(Kind.CIRCLE, rx + rw - 40, py + 32, 18, 18, "", Icon.DISLIKE, mx -> ctl.waveDislike());
        dislikeBtn.enabled = () -> ctl.current != null && ctl.waveActive;
        dislikeBtn.visible = () -> ctl.waveActive;

        layoutVolume();
        // кнопки −10/+10 только если влезают: на узком окне они заезжали на громкость и на список слева
        int avail = volGroupX - 8 - rx;
        boolean seekBtns = avail >= 172;
        int groupW = seekBtns ? 164 : 88;
        int x = rx + Math.max(0, (avail - groupW) / 2);
        BooleanSupplier hasTrack = () -> ctl.current != null;
        BooleanSupplier playing = () -> ctl.current != null && !ctl.idle;
        if (seekBtns) {
            btn(Kind.GHOST, x, cy - 9, 30, 18, "-10", Icon.NONE, mx -> ctl.seekBy(-10_000)).enabled = playing;
            x += 38;
        }
        btn(Kind.CIRCLE, x, cy - 11, 22, 22, "", Icon.PREV, mx -> ctl.prev()).enabled = hasTrack;
        x += 30;
        btn(Kind.CIRCLE_BIG, x, cy - 14, 28, 28, "", Icon.PLAY, mx -> ctl.togglePause()).enabled = hasTrack;
        x += 36;
        btn(Kind.CIRCLE, x, cy - 11, 22, 22, "", Icon.NEXT, mx -> ctl.next()).enabled = hasTrack;
        x += 30;
        if (seekBtns) btn(Kind.GHOST, x, cy - 9, 30, 18, "+10", Icon.NONE, mx -> ctl.seekBy(10_000)).enabled = playing;

        btn(Kind.CIRCLE, volGroupX, cy - 9, 18, 18, "", Icon.VOL, mx -> ctl.toggleMute());
        btn(Kind.BAR, volBarX, cy - 7, volBarW, 14, "", Icon.NONE, mx -> { draggingVolume = true; setVolumeFromMouse(mx); });
    }

    /** Группа громкости справа: ползунок короче на узком окне, подпись «100%» всегда внутри окна. */
    private void layoutVolume() {
        volBarW = rw < 300 ? 44 : 64;
        volGroupW = 24 + volBarW + 6 + font.width("100%") + 2;
        volGroupX = rx + rw - volGroupW;
        volBarX = volGroupX + 24;
    }

    private boolean compactRow;

    private static final int ACT_W = 16;

    private void rowButton(int x, int y, int w, Runnable action) {
        Button b = Button.builder(Component.empty(), press -> action.run()).bounds(x, y, w, ROW_H - 2).build();
        addWidget(b);
    }

    /** То, что сейчас в списке: треки, а на вкладках поиска и страницах артистов ещё и артисты, альбомы, плейлисты. */
    private List<?> items() {
        if (historyMode) return ctl.historySnapshot();
        if (queueMode) return ctl.queueSnapshot();
        if (waveShown()) return ctl.waveSnapshot();
        Page pg = ctl.page();
        if (pg != null) {
            if (pg.tracks().isEmpty()) return pg.entities();
            if (pg.entities().isEmpty()) return pg.tracks();
            return ctl.tab == PlayerController.Tab.ALBUMS ? pg.entities() : pg.tracks();
        }
        MusicProvider ap = ctl.active();
        if (ap != null && !ap.searchKinds().isEmpty()) {
            return switch (ctl.tab) {
                case ARTISTS -> ctl.artists;
                case ALBUMS -> ctl.albums;
                case PLAYLISTS -> ctl.playlists;
                case STATIONS -> ctl.stations;
                default -> ctl.results;
            };
        }
        return ctl.results;
    }

    /** Свои файлы: у строки есть ещё кнопка «×» — убрать трек из библиотеки (сам файл остаётся на диске). */
    private boolean localRows() {
        return ctl.platform == Platform.LOCAL && !queueMode && !historyMode && !waveShown()
                && (localPlaylist() != null || ctl.page() == null && !picking());
    }

    /** Открытый плейлист из своих файлов или null. */
    private Page localPlaylist() {
        Page pg = ctl.page();
        return ctl.platform == Platform.LOCAL && pg != null && !pg.source().isMine() && !queueMode && !historyMode ? pg : null;
    }

    private boolean picking() {
        return pickFor != null && ctl.platform == Platform.LOCAL && ctl.page() == null && !queueMode && !historyMode;
    }

    private boolean picked(Track t) { return LocalPlaylists.containsAll(pickFor, List.of(t.id())); }

    private boolean allPicked() { return pickFor != null && LocalPlaylists.containsAll(pickFor, ctl.results.stream().map(Track::id).toList()); }

    /** Режим «+ Треки»: клик по строке кладёт трек в плейлист или убирает из него. */
    private boolean pick(int idx) {
        if (!picking()) return false;
        Track t = trackAt(idx);
        if (t != null) ctl.setInPlaylist(pickFor, List.of(t), !picked(t));
        return true;
    }

    private boolean deleteArmed() { return System.currentTimeMillis() - deleteArmedAt < 3000; }

    /** «×» в строке: из плейлиста, если он открыт, иначе из библиотеки. */
    private void removeRow(Track t) {
        Page pl = localPlaylist();
        if (pl != null) ctl.setInPlaylist(pl.source().id(), List.of(t), false);
        else ctl.removeLocal(t);
    }

    private Track hoveredTrack() {
        if (mouseX < lx || mouseX >= lx + lw || mouseY < listTop) return null;
        return trackAt(page * rows + (mouseY - listTop) / ROW_H);
    }

    private Track trackAt(int idx) {
        List<?> list = items();
        return idx >= 0 && idx < list.size() && list.get(idx) instanceof Track t ? t : null;
    }

    private List<PlayerController.Tab> visibleTabs() {
        MusicProvider ap = ctl.active();
        if (queueMode || historyMode || waveShown() || ap == null || ap.searchKinds().isEmpty()) return List.of();
        Page pg = ctl.page();
        if (pg != null) {
            return !pg.tracks().isEmpty() && !pg.entities().isEmpty()
                    ? List.of(PlayerController.Tab.TRACKS, PlayerController.Tab.ALBUMS) : List.of();
        }
        java.util.Set<MusicEntity.Kind> kinds = ap.searchKinds();
        List<PlayerController.Tab> out = new ArrayList<>();
        out.add(PlayerController.Tab.TRACKS);
        if (kinds.contains(MusicEntity.Kind.ARTIST)) out.add(PlayerController.Tab.ARTISTS);
        if (kinds.contains(MusicEntity.Kind.ALBUM)) out.add(PlayerController.Tab.ALBUMS);
        if (kinds.contains(MusicEntity.Kind.PLAYLIST)) out.add(PlayerController.Tab.PLAYLISTS);
        if (kinds.contains(MusicEntity.Kind.STATION)) out.add(PlayerController.Tab.STATIONS);
        return out;
    }

    private String tabLabel(PlayerController.Tab tb) {
        boolean inPage = ctl.page() != null;
        return switch (tb) {
            case TRACKS -> T.get(inPage ? "browse.popular" : "browse.tracks");
            case ARTISTS -> T.get("browse.artists");
            case ALBUMS -> T.get("browse.albums");
            case PLAYLISTS -> T.get("browse.playlists");
            case STATIONS -> T.get("browse.stations");
        };
    }

    /** Меняется, когда нужно пересобрать кнопки: открылась страница, пропали или появились вкладки. */
    private int viewSig() {
        return System.identityHashCode(ctl.page()) * 31 + visibleTabs().size() * 7 + (queueMode ? 1 : 0) + (waveShown() ? 2 : 0) + (historyMode ? 4 : 0) + (picking() ? 16 : 0)
                + (ctl.platform == null ? 0 : ctl.platform.ordinal() * 1000);
    }

    /** Плейлист или альбом YouTube можно сохранить в «Мои плейлисты» кнопкой «+» в шапке страницы. */
    private boolean savable(Page pg) {
        return ctl.platform == Platform.YOUTUBE && !pg.tracks().isEmpty() && !pg.source().isMine()
                && (pg.source().kind() == MusicEntity.Kind.PLAYLIST || pg.source().kind() == MusicEntity.Kind.ALBUM);
    }

    private boolean waveShown() { return ctl.waveActive && ctl.waveView; }

    private void doSearch() {
        if (searchBox == null) return;
        page = 0;
        SessionState.get().query = searchBox.getValue();
        SessionState.markDirty();
        ctl.search(searchBox.getValue());
    }

    private int maxPage() { return Math.max(0, (items().size() - 1) / Math.max(1, rows)); }

    private void setVolumeFromMouse(double mx) { ctl.setVolume((float) clamp01((mx - volBarX) / volBarW)); }

    private static boolean hit(int mx, int my, int x, int y, int w, int h) { return w > 0 && mx >= x && mx < x + w && my >= y && my < y + h; }

    private static void setRect(int[] r, int x, int y, int w, int h) { r[0] = x; r[1] = y; r[2] = w; r[3] = h; }

    private final int[] updRect = new int[4];

    /**
     * Вышла новая версия на CurseForge: аккуратная плашка над окном (или под ним, если сверху нет места).
     * Клик открывает страницу с файлами, «×» прячет до следующего запуска.
     */
    private void drawUpdate(Canvas g) {
        String v = dev.musicplayer.controller.UpdateChecker.available();
        updRect[2] = 0;
        if (v == null || transitioning()) return;
        String s = "✦ " + T.get("update.available", v);
        int w = Math.min(pw, font.width(s) + 30), h = 13;
        int y = py >= 17 ? py - 16 : py + ph + 3;
        if (y + h > height) return;
        int x = px + (pw - w) / 2;
        setRect(updRect, x, y, w, h);
        boolean hov = hit(mouseX, mouseY, x, y, w, h);
        float pulse = 0.5f + 0.5f * (float) Math.sin(System.nanoTime() / 4e8);
        Shapes.fill(g, x, y, w, h, 4, PlayerTheme.argb(0x0E0E12, 220));
        Shapes.ring(g, x, y, w, h, 4, PlayerTheme.argb(th.accentRgb, Math.round(110 + 120 * pulse)));
        g.text(font, ellipsize(s, w - 26), x + 8, y + 3, hov ? th.accentHover : 0xFFFFFFFF, true);
        boolean xh = hit(mouseX, mouseY, x + w - 14, y, 14, h);
        g.text(font, "×", x + w - 11, y + 2, xh ? 0xFFFF6B6B : 0xFF9A9AA6, true);
    }

    /** Клик по имени артиста или названию альбома под обложкой открывает его страницу. */
    @Override
    protected boolean onClick(double ex, double ey, int button, boolean doubleClick) {
        mouseX = (int) ex;
        mouseY = (int) ey;
        if (tuning) return super.onClick(ex, ey, button, doubleClick);
        if (updRect[2] > 0 && hit(mouseX, mouseY, updRect[0], updRect[1], updRect[2], updRect[3])) {
            if (mouseX >= updRect[0] + updRect[2] - 14) dev.musicplayer.controller.UpdateChecker.dismiss();
            else dev.musicplayer.util.Browser.open(dev.musicplayer.controller.UpdateChecker.PAGE);
            return true;
        }
        if (Slots.hit(mouseX, mouseY)) { Slots.spin(); return true; }   // однорукий бандит стиля «Казино»
        snow.press(true);   // любая кнопка: в некоторых версиях левая приходит под другим номером
        if (built == Mode.MAIN && ctl.current != null) {
            if (hit(mouseX, mouseY, artistRect[0], artistRect[1], artistRect[2], artistRect[3])) { page = 0; queueMode = false; historyMode = false; ctl.openArtistOf(ctl.current); return true; }
            if (hit(mouseX, mouseY, albumRect[0], albumRect[1], albumRect[2], albumRect[3])) { page = 0; queueMode = false; historyMode = false; ctl.openAlbumOf(ctl.current); return true; }
        }
        return super.onClick(ex, ey, button, doubleClick);
    }

    /** Строка синхронизированного текста под курсором (клик по ней перематывает трек) или -1. Геометрия та же, что в renderLyrics. */
    private int lyricLineAt(int mx, int my) {
        List<LyricLine> src = ctl.lyrics;
        if (ctl.idle || ctl.current == null || src.isEmpty() || src != wrappedFor || wrapped == null) return -1;
        if (src.get(0).timeMs() == LyricLine.UNSYNCED) return -1;
        if (mx < rx - 4 || mx >= rx + rw + 4 || my < lyTop || my >= lyBottom) return -1;
        int lh = font.lineHeight + 2, origin = lyTop + (lyBottom - lyTop) / 2;
        for (int i = 0; i < wrapped.size(); i++) {
            int y = origin + tops[i] - (int) scrollPx;
            int h = rowsOf(i) * lh;
            if (y < lyTop || y + h > lyBottom) continue;
            if (my >= y - 4 && my < y + h + 4) return i;
        }
        return -1;
    }

    private static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }

    @Override
    public void removed() {
        SnowStore.save();
        if (searchBox != null) { SessionState.get().query = searchBox.getValue(); SessionState.markDirty(); }
        GuiFit.restore();
        super.removed();
    }

    @Override
    public void tick() {
        if (!helpChecked) {
            helpChecked = true;
            SessionState st = SessionState.get();
            if (!st.helpSeen) {
                st.helpSeen = true;
                SessionState.markDirty();
                Game.open(new HelpScreen(this));
                return;
            }
        }
        int account = accountState();
        if (linkOpen && account != accountBuilt) linkOpen = false;
        if (ctl.platform != Platform.LOCAL) pickFor = null;
        boolean codeNow = ctl.yandexCode != null && built == Mode.LOGIN;
        if (modeNow() != built || account != accountBuilt || codeNow != codeBuilt
                || (built == Mode.MAIN && (viewSig() != builtSig || recapYear != RecapSeason.year(java.time.LocalDate.now())))) rebuildWidgets();
    }

    @Override
    protected boolean onDrag(double ex, double ey, int button, double dragX, double dragY) {
        mouseX = (int) ex;
        mouseY = (int) ey;
        if (draggingVolume) { setVolumeFromMouse(mouseX); return true; }
        if (draggingSeek) { seekFrac = clamp01((mouseX - rx) / rw); return true; }
        return super.onDrag(ex, ey, button, dragX, dragY);
    }

    @Override
    protected boolean onRelease(double ex, double ey, int button) {
        snow.press(false);
        draggingVolume = false;
        if (draggingSeek) {   // перемотка один раз при отпускании — не дёргаем аудио во время перетаскивания
            draggingSeek = false;
            Track t = ctl.current;
            if (t != null) ctl.seekTo((long) (seekFrac * t.durationMs()));
            return true;
        }
        return super.onRelease(ex, ey, button);
    }

    /**
     * Колесо: над громкостью — громкость, над списком — страницы, над текстом — прокрутка
     * (для несинхронизированного текста).
     */
    @Override
    public boolean mouseScrolled(double mx0, double my0, double sx, double sy) {
        if (tuning) return true;
        double mx = mouseX, my = mouseY;
        if (built == Mode.LISTEN && mx >= volGroupX && mx < volGroupX + volGroupW && my >= cy - 12 && my < cy + 12) {
            ctl.changeVolume(sy > 0 ? 0.05f : -0.05f);
            return true;
        }
        if (built == Mode.MAIN) {
            if (mx >= volGroupX && mx < volGroupX + volGroupW && my >= cy - 12 && my < cy + 12) {
                ctl.changeVolume(sy > 0 ? 0.05f : -0.05f);
                return true;
            }
            if (mx < rx - 8) {
                if (sy < 0) page = Math.min(maxPage(), page + 1); else if (sy > 0) page = Math.max(0, page - 1);
                return true;
            }
        }
        int viewH = lyBottom - lyTop;
        manualPx = Math.max(0, Math.min(Math.max(0, totalH - viewH), manualPx - sy * 30));
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override
    protected boolean onKey(KeyInput event) {
        if (tuning) return super.onKey(event);
        int key = event.key();
        boolean searching = searchBox != null && searchBox.isFocused();
        boolean naming = nameBox != null && nameBox.isFocused();
        boolean typing = searching || naming || (tokenBox != null && tokenBox.isFocused());
        if (typing) {
            if (searching && (key == Keys.ENTER || key == Keys.KP_ENTER)) { doSearch(); return true; }
            if (naming && (key == Keys.ENTER || key == Keys.KP_ENTER)) { nameBox.setFocused(false); setFocused(null); return true; }
            return super.onKey(event);
        }
        if (key == Keys.DELETE && localRows()) {
            Track hovered = hoveredTrack();
            if (hovered != null) { removeRow(hovered); return true; }
        }
        Hotkeys.Action a = Hotkeys.actionFor(event);
        if (a == Hotkeys.Action.OPEN_PLAYER) { onClose(); return true; }
        if (a != null && (built == Mode.MAIN || built == Mode.LISTEN || !a.isTransport())) { Hotkeys.perform(a, this); return true; }
        return super.onKey(event);
    }

    @Override
    protected void draw(Canvas g, int mx, int my, float delta) {
        mouseX = tuning ? -100 : mx; mouseY = tuning ? -100 : my;
        long frameNs = System.nanoTime();
        dt = lastFrameNs == 0 ? 0.016f : Math.min(0.1f, (frameNs - lastFrameNs) / 1e9f);
        lastFrameNs = frameNs;
        th = PlayerTheme.current();
        int r = th.radius;

        th.window(g, px, py, pw, ph);
        g.fill(px + 10, py + 24, px + pw - 10, py + 25, th.line);
        boolean snowing = pc.snowOn() && !transitioning();
        if (snowing) {
            snow.shelf(Slots.shelf());
            snow.update(dt, px, py, pw, ph, mx, my, snow.pressed(), pc.snowPlay);
            snow.drawFlakes(g::rect);   // за содержимым окна: на текст не ложится
        }

        String title = "♪ " + MusicPlayerMod.NAME;
        th.drawTitle(g, font, title, px + 14, py + 9);
        int leftEnd = chipEnd;
        MusicProvider ap = ctl.active();
        String acc = ap == null || built == Mode.PICKER ? "" : ap.accountName();
        int accRoom = headerTextEnd() - (chipEnd + 6) - 10;
        if (!acc.isEmpty() && accRoom >= 24) {
            // раньше ширина была не меньше 30 px даже без места, и имя аккаунта залезало под кнопки шапки
            String shownAcc = ellipsize("· " + acc, accRoom);
            g.text(font, shownAcc, chipEnd + 6, py + 9, th.headDim());
            leftEnd = chipEnd + 6 + font.width(shownAcc);
        }
        boolean longStatus = !drawShortStatus(g, leftEnd);

        switch (built) {
            case PICKER -> renderPicker(g);
            case LOGIN -> renderLogin(g);
            case MAIN -> renderMain(g);
            case LISTEN -> { drawListenPill(g); renderListen(g); }
        }

        boolean mainNow = built == Mode.MAIN && ctl.current != null;
        Hit.place(artistHit, artistRect, mainNow);
        Hit.place(albumHit, albumRect, mainNow);

        drawField(g);
        for (Btn b : btns) {
            // скрытая кнопка не должна ловить клик: иначе она съедает его у кнопки, что нарисована на её месте
            if (b.hit != null) b.hit.visible = b.visible.getAsBoolean();
            drawBtn(g, b);
        }

        if (!transitioning()) drawWidgets(g, mx, my, delta);
        drawUpdate(g);
        if (longStatus) drawLongStatus(g);
        if (snowing) snow.drawGround(new SnowPaint(g), th.accent);

        float shown = Math.min(1f, (System.nanoTime() - builtAt) / 180_000_000f);
        if (!transitioning() && shown < 1f && built != Mode.PICKER)
            PlayerTheme.rrect(g, px, py + 26, pw, ph - 26, r, PlayerTheme.argb(th.panelTop, Math.round(200 * (1f - shown) * (1f - shown))));
        if (tuning) {
            mouseX = mx; mouseY = my;
            drawTune(g);
        }
    }

    private float smooth(float current, boolean on) {
        return current + ((on ? 1f : 0f) - current) * (1f - (float) Math.exp(-dt * 16f));
    }

    /** С прозрачностью: у «Жидкого стекла» кнопки полупрозрачные. */
    private static int blend(int from, int to, float t) { return Shapes.lerpArgb(from, to, t); }

    private static int fade(int argb, float k) {
        return (Math.round((argb >>> 24) * Math.max(0f, Math.min(1f, k))) << 24) | (argb & 0xFFFFFF);
    }

    private void drawField(Canvas g) {
        if (field != null) drawField(g, fx, fy, fw, fh, field.isFocused());
        if (nameBox != null) drawField(g, nameBox.getX() - 6, nameBox.getY() - 5, nameBox.getWidth() + 12, 18, nameBox.isFocused());
    }

    private void drawField(Canvas g, int x, int y, int w, int h, boolean focused) {
        int br = Math.min(th.radius, 4);
        PlayerTheme.rrect(g, x - 1, y - 1, w + 2, h + 2, br + 1, focused ? th.accent : th.trackBg);
        PlayerTheme.rrect(g, x, y, w, h, br, th.fieldBg);
    }

    private String ellipsize(String text, int maxW) {
        if (font.width(text) <= maxW) return text;
        String dots = "…";
        return font.plainSubstrByWidth(text, Math.max(0, maxW - font.width(dots))).stripTrailing() + dots;
    }

    private String statusText() {
        if (pc.translateLyrics && !Translation.status().isEmpty() && (ctl.status==null || ctl.status.isBlank()))
            return T.get(Translation.status());
        String st = ctl.status;
        if (st.isEmpty()) return st;
        int pct = ctl.loadingPercent();
        if (pct >= 0 && st.equals(T.get("status.loading_track"))) st = st + " " + pct + "%";
        return st;
    }

    /** false — не влез, рисуется над окном. */
    private boolean drawShortStatus(Canvas g, int leftEnd) {
        String st = statusText();
        if (st.isEmpty()) return true;
        int rightEdge = headerTextEnd();
        int room = rightEdge - leftEnd - 10;
        if (room < 20 || font.width(st) > room) return false;
        g.text(font, st, rightEdge - font.width(st), py + 9, PlayerTheme.WARN);
        return true;
    }

    /** Над окном и поверх всего: под шапкой ошибки перекрывали кнопки. */
    private void drawLongStatus(Canvas g) {
        String st = statusText();
        if (st.isEmpty()) return;
        List<FormattedCharSequence> lines = font.split(Component.literal(st), pw - 40);
        int shownLines = Math.min(3, lines.size());
        int boxH = shownLines * (font.lineHeight + 1) + 6;
        int boxY = Math.max(2, py - boxH - 4);
        PlayerTheme.rrect(g, px + 14, boxY, pw - 28, boxH, 4, PlayerTheme.argb(0x000000, 200));
        for (int i = 0; i < shownLines; i++)
            g.text(font, lines.get(i), px + 20, boxY + 4 + i * (font.lineHeight + 1), PlayerTheme.WARN);
    }

    private void renderPicker(Canvas g) {
        int cx = px + pw / 2;
        center(g, T.get("picker.title"), cx, py + 34, PlayerTheme.TEXT_MAIN);
        center(g, T.get("picker.sub"), cx, py + 46, PlayerTheme.TEXT_DIM);
        center(g, T.get("picker.privacy"), cx, py + ph - 20, PlayerTheme.TEXT_DIM);
    }

    private void renderLogin(Canvas g) {
        int cx = px + pw / 2;
        if (ctl.platform != null && ctl.platform != Platform.YANDEX) {
            center(g, T.get(loginKey(ctl.platform, "title")), cx, py + 32, PlayerTheme.TEXT_MAIN);
            int y = py + 46;
            for (IntroLine l : loginIntro) {
                g.text(font, l.text(), cx - font.width(l.text()) / 2, y, l.bright() ? PlayerTheme.TEXT_MAIN : PlayerTheme.TEXT_MID);
                y += 11;
            }
            center(g, T.get(loginKey(ctl.platform, "privacy")), cx, py + ph - 16, PlayerTheme.TEXT_DIM);
            return;
        }
        if (ctl.platform != Platform.YANDEX) return;
        if (!addAccountMode && ctl.yandexCode == null) {
            center(g, T.get("login.choose"), cx, py + 36, PlayerTheme.TEXT_MAIN);
            center(g, T.get("login.saved_sub"), cx, py + 46, PlayerTheme.TEXT_DIM);
            int n = Math.min(MAX_ACCOUNT_ROWS, savedAccounts.size());
            int more = savedAccounts.size() - n;
            if (more > 0) center(g, T.get("login.more", more, n), cx, py + 56 + n * 26 + 34, PlayerTheme.TEXT_DIM);
            center(g, T.get("login.forget"), cx, py + ph - 20, PlayerTheme.TEXT_DIM);
            return;
        }
        center(g, T.get("login.ya_title"), cx, py + 34, PlayerTheme.TEXT_MAIN);
        YandexMusicProvider.DeviceCode code = ctl.yandexCode;
        if (code != null) {
            center(g, T.get("login.code_1"), cx, py + 50, PlayerTheme.TEXT_MID);
            center(g, T.get("login.code_2"), cx, py + 62, PlayerTheme.TEXT_MID);
            String shown = code.userCode().toUpperCase(java.util.Locale.ROOT);
            float k = 2.5f;
            g.push(k);
            g.text(font, shown, Math.round((cx - font.width(shown) * k / 2) / k), Math.round((py + 78) / k), th.accentInk);
            g.pop();
            long left = Math.max(0, (code.expiresAt() - System.currentTimeMillis()) / 1000);
            center(g, T.get("login.code_3"), cx, py + 108, PlayerTheme.TEXT_MID);
            center(g, T.get("login.code_4", left / 60 + ":" + String.format("%02d", left % 60)), cx, py + 122, PlayerTheme.TEXT_DIM);
            return;
        }
        center(g, T.get("login.code_hint"), cx, py + 50, PlayerTheme.TEXT_MID);
        center(g, T.get("login.or_link"), cx, py + 98, PlayerTheme.TEXT_DIM);
        center(g, T.get("login.ya_privacy"), cx, py + ph - 16, PlayerTheme.TEXT_DIM);
    }

    private void renderMain(Canvas g) {
        th.panel(g, px + 8, py + 26, lw + 8, ph - 34, PlayerTheme.P_LIST);
        th.panel(g, rx - 8, py + 26, rw + 16, ph - 34, PlayerTheme.P_MAIN);
        drawList(g);
        center(g, (page + 1) + " / " + (maxPage() + 1), lx + lw / 2, py + ph - 24, PlayerTheme.TEXT_DIM);
        drawVolume(g);

        Track t = ctl.current;
        if (t != null) { renderNowPlaying(g, t); return; }
        {
            setRect(artistRect, 0, 0, 0, 0);
            setRect(albumRect, 0, 0, 0, 0);
            int midY = py + 40 + (by - py - 40) / 2 - 8;
            if (ctl.platform == Platform.LOCAL) {
                center(g, T.get("player.drop"), rx + rw / 2, midY, PlayerTheme.TEXT_MID);
                center(g, T.get("player.drop2"), rx + rw / 2, midY + 12, PlayerTheme.TEXT_DIM);
            } else {
                center(g, T.get("player.empty"), rx + rw / 2, midY, PlayerTheme.TEXT_MID);
            }
            drawProgress(g, null);
        }
    }

    private void renderNowPlaying(Canvas g, Track t) {
        long nowNs = System.nanoTime();
        if (t.id() != null && !t.id().equals(animTrackId)) { animTrackId = t.id(); animStart = nowNs; }
        float ap = Math.min(1f, (nowNs - animStart) / 450_000_000f);
        float ae = 1f - (1f - ap) * (1f - ap) * (1f - ap);
        int slide = Math.round((1f - ae) * 14);
        int aa = Math.max(5, Math.round(255 * ae));
        double secs = nowNs / 1_000_000_000.0;
        boolean wave = ctl.waveActive;

        Canvas c = g;
        int textX = rx;
        if (coverPx > 0) {
            CoverArt.offerBig(t.id(), t.coverUrl());
            Tex art = CoverArt.getBig(t.id());
            int cs = Math.round(coverPx * (0.9f + 0.1f * ae));
            int cx0 = rx + (coverPx - cs) / 2, cy0 = py + 32 + (coverPx - cs) / 2;
            if (wave && ctl.engine().isPlaying()) drawWaveGlow(g, rx, py + 32, coverPx, secs);
            PlayerTheme.rrect(g, cx0 + 2, cy0 + 4, cs, cs, 8, PlayerTheme.argb(0x000000, Math.round(0x55 * ae)));
            if (art != null && th.coverTint() != 0) {
                g.blit(art, cx0, cy0, cs, cs, 0, 0, CoverArt.BIG_SIZE, CoverArt.BIG_SIZE, CoverArt.BIG_SIZE, PlayerTheme.argb(th.coverTint(), Math.round(255 * ae)));
                th.coverFrame(g, cx0, cy0, cs);
            } else if (art != null) {
                c.texture(art, cx0, cy0, cs, cs, CoverArt.BIG_SIZE, ae);
                th.coverFrame(g, cx0, cy0, cs);
            } else {
                PlayerTheme.rrect(g, cx0, cy0, cs, cs, 8, th.trackBg);
                center(g, "♪", cx0 + cs / 2, cy0 + (cs - font.lineHeight) / 2 + 1, PlayerTheme.TEXT_DIM);
            }
            textX = rx + coverPx + 14;
        }

        int availW = rx + rw - textX - (wave ? 46 : 24);
        float ts = coverPx >= 60 ? 1.5f : 1f;
        int titleColor = PlayerTheme.argb(pc.accentText ? th.accentInk : PlayerTheme.TEXT_MAIN, aa);
        int midColor = PlayerTheme.argb(PlayerTheme.TEXT_MID, aa);
        int dimColor = PlayerTheme.argb(PlayerTheme.TEXT_DIM, aa);
        boolean smartPick = ctl.isRecommended(t);
        boolean showBadge = (wave || smartPick) && coverPx >= 60;
        int blockH = Math.round(font.lineHeight * ts) + 4 + font.lineHeight + (coverPx >= 60 ? 2 + font.lineHeight : 0) + (showBadge ? 16 : 0);
        int ty = py + 32 + Math.max(0, (Math.max(coverPx, 44) - blockH) / 2);
        // сердечко и «не нравится» — вровень с названием, а не в углу над ним
        int titleH = Math.round(font.lineHeight * ts);
        int iconY = Math.max(py + 28, ty + (titleH - 18) / 2);
        if (likeBtn != null) likeBtn.move(likeBtn.x, iconY);
        if (dislikeBtn != null) dislikeBtn.move(dislikeBtn.x, iconY);
        c.push(ts);
        c.text(c.trim(nz(t.title()), Math.round(availW / ts)), Math.round((textX + slide) / ts), Math.round(ty / ts), titleColor, !th.light);
        c.pop();
        int ay = ty + Math.round(font.lineHeight * ts) + 4;
        String artistText = font.plainSubstrByWidth(nz(t.artist()), availW);
        boolean yandexTrack = built == Mode.MAIN && (t.provider() == null || "yandex".equals(t.provider()));
        boolean overArtist = yandexTrack && hit(mouseX, mouseY, textX, ay, font.width(artistText), font.lineHeight);
        g.text(font, artistText, textX + slide, ay, overArtist ? th.accentInk : midColor);
        setRect(artistRect, yandexTrack && !artistText.isEmpty() ? textX : 0, ay, font.width(artistText), font.lineHeight);
        int nextY = ay + font.lineHeight + 2;
        setRect(albumRect, 0, 0, 0, 0);
        if (coverPx >= 60 && t.album() != null && !t.album().isBlank()) {
            String albumText = font.plainSubstrByWidth(t.album(), availW);
            boolean overAlbum = yandexTrack && hit(mouseX, mouseY, textX, nextY, font.width(albumText), font.lineHeight);
            g.text(font, albumText, textX + slide, nextY, overAlbum ? th.accentInk : dimColor);
            if (yandexTrack) setRect(albumRect, textX, nextY, font.width(albumText), font.lineHeight);
            nextY += font.lineHeight + 2;
        }
        if (showBadge) {
            String bl = wave ? T.get("player.wave") : "✦ " + T.get("player.smart");
            int bw = Math.min(availW, font.width(bl) + 14);
            int bg = wave ? wavePaletteAt(secs * 0.35 * WAVE_PALETTE.length) : th.accentRgb;
            Shapes.fill(g, textX + slide, nextY + 3, bw, 11, 3, PlayerTheme.argb(bg, aa));
            g.text(font, ellipsize(bl, bw - 10), textX + slide + 7, nextY + 5, PlayerTheme.argb(wave ? 0x111111 : PlayerTheme.ON_ACCENT, aa));
        }

        if (pc.showLyrics && lyBottom - lyTop > 24) renderLyrics(g);
        if (pc.showLyrics) drawShiftLabel(g);

        drawProgress(g, t);
    }

    private void timedRows(Canvas g,List<FormattedCharSequence> rows,int singer,int y,int lh,
                           dev.musicplayer.lyrics.WordTimings times,long pos) {
        int[] cursor={0,0};
        for(int k=0;k<rows.size();k++) {
            FormattedCharSequence row=rows.get(k);
            int x=alignX(row,singer), top=y+k*lh;
            int[] advance={0};
            row.accept((idx,style,cp) -> {
                String ch=new String(Character.toChars(cp));
                if(!Character.isWhitespace(cp)) {
                    while(cursor[0]<times.words.length && cursor[1]>=times.words[cursor[0]].strip().codePointCount(0,times.words[cursor[0]].strip().length())) {
                        cursor[0]++; cursor[1]=0;
                    }
                    int i=Math.min(cursor[0],times.words.length-1);
                    String word=times.words[i].strip();
                    float f=(pos-times.start[i])/(float)Math.max(1,times.end[i]-times.start[i]);
                    float q=Math.max(0,Math.min(1,f*word.codePointCount(0,word.length())-cursor[1]++));
                    int ink=times.colors[i]>=0?times.colors[i]:th.accentInk;
                    int rgb=PlayerTheme.mix(PlayerTheme.TEXT_MID,ink,q*q*(3-2*q));
                    g.text(font,LyricFonts.seq(ch),x+advance[0],top,0xFF000000|rgb);
                }
                advance[0]+=LyricFonts.width(font,ch);
                return true;
            });
        }
    }

    private void renderLyrics(Canvas g) {
        th.panel(g, rx - 4, lyTop - 4, rw + 8, lyBottom - lyTop + 8, PlayerTheme.P_LYRICS);
        int midX = rx + rw / 2;

        if (ctl.idle) { center(g, T.get("player.press_play"), midX, (lyTop + lyBottom) / 2 - 4, PlayerTheme.TEXT_DIM); return; }
        List<LyricLine> src = ctl.lyrics;
        if (dev.musicplayer.hud.MusicNotes.visible()) {
            int mid=(lyTop+lyBottom)/2;
            boolean loading=src.isEmpty() && ctl.lyricsLoading && lyBottom-lyTop>48;
            dev.musicplayer.hud.MusicNotes.draw(g,midX,mid-(loading?6:0),th.accentRgb,Math.min(20,lyBottom-lyTop-15));
            if(loading)center(g,T.get("player.lyrics_loading"),midX,lyBottom-10,PlayerTheme.TEXT_DIM);
            return;
        }
        if (src.isEmpty()) {
            center(g, T.get(ctl.lyricsLoading ? "player.lyrics_loading" : "player.lyrics_none"), midX, (lyTop + lyBottom) / 2 - 4, PlayerTheme.TEXT_DIM);
            return;
        }
        ensureWrapped(src);
        long pos = ctl.engine().positionMs();
        boolean synced = src.get(0).timeMs() != LyricLine.UNSYNCED;
        int cur = synced ? LrcParser.currentIndex(src, pos) : -1;
        int lh = font.lineHeight + 2;
        int viewH = lyBottom - lyTop;

        double target = synced ? (cur >= 0 ? tops[cur] + rowsOf(cur) * lh / 2.0 : 0) : manualPx;
        if (synced && pc.smoothLyrics && Math.abs(target-scrollPx)<viewH*1.5) {
            double diff=scrollPx-target, decay=Math.exp(-14*dt), step=(scrollSpeed+14*diff)*dt;
            scrollPx=target+(diff+step)*decay;
            scrollSpeed=(scrollSpeed-14*step)*decay;
        } else {
            scrollSpeed=0;
            scrollPx=synced?target:scrollPx+(target-scrollPx)*(1-Math.exp(-dt*12));
        }
        int origin = synced ? lyTop + viewH / 2 : lyTop + 4;
        int hovered = built == Mode.MAIN && synced ? lyricLineAt(mouseX, mouseY) : -1;

        for (int i = 0; i < wrapped.size(); i++) {
            int y = origin + tops[i] - (int) scrollPx;
            int h = rowsOf(i) * lh;
            if (y < lyTop || y + h > lyBottom) continue;
            int color;
            if (!synced) color = PlayerTheme.TEXT_MID;
            else if (i == cur) color = th.accentInk;
            else {
                float near = Math.max(0f, 1f - Math.abs(i - cur) / 4f);
                color = 0xFF000000 | PlayerTheme.mix(PlayerTheme.TEXT_DIM, PlayerTheme.TEXT_MID, near);
            }
            if (i == hovered && i != cur) color = 0xFF000000 | PlayerTheme.mix(PlayerTheme.TEXT_MID, PlayerTheme.TEXT_MAIN, 0.85f);
            List<FormattedCharSequence> rows = i == cur && wrappedColored.get(i) != null
                    && wrappedColored.get(i).size() == wrapped.get(i).size() ? wrappedColored.get(i) : wrapped.get(i);
            int singer = duet ? src.get(i).singer() : LyricLine.MAIN;
            if (i==cur && src.get(i).hasWordTimings() && HudConfig.get().lyricsWordKaraoke) {
                var times=dev.musicplayer.lyrics.WordTimings.of(src.get(i),i+1<src.size()?src.get(i+1):null);
                timedRows(g,rows,singer,y,lh,times,pos-TrackLyrics.totalShift());
            } else for (int k = 0; k < rows.size(); k++)
                g.text(font, rows.get(k), alignX(rows.get(k), singer), y + k * lh, color);
            List<FormattedCharSequence> bg = wrappedBg.get(i);
            if (bg != null) {
                // бэк-вокал тише основной строки: приглушённый цвет той же строки
                int bc = 0xFF000000 | PlayerTheme.mix(color & 0xFFFFFF, PlayerTheme.TEXT_DIM & 0xFFFFFF, i == cur ? 0.45f : 0.6f);
                int by = y + rows.size() * lh;
                for (int k = 0; k < bg.size(); k++) g.text(font, bg.get(k), alignX(bg.get(k), singer), by + k * lh, bc);
            }
            var sub=translatedRows.get(i);
            int subY=y+(rows.size()+(bg==null?0:bg.size()))*lh;
            for(int k=0;k<sub.size();k++) g.text(font,sub.get(k),alignX(sub.get(k),singer),subY+k*lh,
                    i==cur?PlayerTheme.TEXT_MAIN:PlayerTheme.TEXT_DIM);
        }
    }

    private void drawProgress(Canvas g, Track t) {
        long dur = t == null ? 0 : Math.max(1, t.durationMs());
        long pos = t == null || ctl.idle ? 0 : ctl.engine().positionMs();
        if (draggingSeek) pos = (long) (seekFrac * dur);
        boolean hover = built == Mode.MAIN && t != null && !ctl.idle
                && (draggingSeek || mouseX >= rx && mouseX < rx + rw && mouseY >= by - 6 && mouseY < by + 10);

        seekGlow = smooth(seekGlow, hover);
        int bh = 4 + Math.round(seekGlow * 2f);
        int barY = by + 2 - bh / 2;
        PlayerTheme.rrect(g, rx, barY, rw, bh, bh / 2, th.trackBg);
        int fill = dur == 0 ? 0 : (int) (rw * Math.min(1.0, pos / (double) dur));
        if (fill > 0) PlayerTheme.rrect(g, rx, barY, Math.max(bh, fill), bh, bh / 2, th.accent);
        if (t != null) {
            int kx = Math.max(rx + 4, Math.min(rx + rw - 4, rx + fill));
            PlayerTheme.circle(g, kx, by + 2, 5 + Math.round(seekGlow), th.accent);
            PlayerTheme.circle(g, kx, by + 2, 2 + Math.round(seekGlow), PlayerTheme.TEXT_MAIN);
        }

        g.text(font, fmt(pos), rx, by + 10, PlayerTheme.TEXT_MID);
        String d = fmt(dur);
        g.text(font, d, rx + rw - font.width(d), by + 10, PlayerTheme.TEXT_DIM);

        if (hover) {
            long hoverMs = (long) (clamp01((mouseX - rx) / (double) rw) * dur);
            String s = fmt(hoverMs);
            int sx = Math.max(rx, Math.min(rx + rw - font.width(s) - 8, mouseX - font.width(s) / 2 - 4));
            PlayerTheme.rrect(g, sx, by - 20, font.width(s) + 8, 12, 3, th.fieldBg);
            g.text(font, s, sx + 4, by - 18, PlayerTheme.TEXT_MAIN);
        }
    }

    private void drawVolume(Canvas g) {
        int bh = 4;
        int barY = cy - bh / 2;
        PlayerTheme.rrect(g, volBarX, barY, volBarW, bh, 2, th.trackBg);
        int fill = Math.round(volBarW * ctl.volume);
        if (fill > 0) PlayerTheme.rrect(g, volBarX, barY, Math.max(bh, fill), bh, 2, th.accent);
        PlayerTheme.circle(g, Math.max(volBarX + 3, Math.min(volBarX + volBarW - 3, volBarX + fill)), cy, 4, PlayerTheme.TEXT_MAIN);
        g.text(font, Math.round(ctl.volume * 100) + "%", volBarX + volBarW + 6, cy - font.lineHeight / 2 + 1, PlayerTheme.TEXT_DIM);
    }

    private void drawList(Canvas g) {
        List<?> res = items();
        Page pg = ctl.page();
        boolean picking = picking();
        if (picking) {
            LocalPlaylists.Info into = LocalPlaylists.get(pickFor);
            if (into != null) g.text(font, ellipsize(T.get("pl.into", into.name(), into.tracks().size()), lw - 4), lx + 2, pageHeaderY + 22, PlayerTheme.TEXT_MID);
        }
        if (pg != null && nameBox == null) {
            String title = font.plainSubstrByWidth(pg.source().isMine() ? T.get("entity.mine") : pg.source().title(), lw - 54 - (pg.tracks().isEmpty() ? 0 : 74) - (savable(pg) ? 20 : 0) - 12);
            g.text(font, title, lx + 60, pageHeaderY + 5, PlayerTheme.TEXT_MAIN);
        }
        if (res.isEmpty()) {
            boolean local = ctl.platform == Platform.LOCAL;
            if (localPlaylist() != null) {
                center(g, T.get("pl.empty"), lx + lw / 2, listTop + 14, PlayerTheme.TEXT_DIM);
                center(g, ellipsize(T.get("pl.empty_hint"), lw), lx + lw / 2, listTop + 28, PlayerTheme.TEXT_DIM);
                return;
            }
            center(g, T.get(historyMode ? "player.history_empty" : queueMode ? "player.queue_empty" : ctl.waveLoading || ctl.stationsLoading ? "player.wave_loading" : local ? "player.no_files" : "player.tracks_here"), lx + lw / 2, listTop + 14, PlayerTheme.TEXT_DIM);
            if (queueMode) center(g, T.get("player.queue_hint"), lx + lw / 2, listTop + 28, PlayerTheme.TEXT_DIM);
            else if (local) center(g, T.get("player.drop_short"), lx + lw / 2, listTop + 28, PlayerTheme.TEXT_DIM);
            return;
        }
        page = Math.max(0, Math.min(page, maxPage()));
        Track cur = ctl.current;
        boolean removable = localRows();
        int textW = lw - 18 - ACT_W * (removable ? 3 : 2) - (removable ? 2 : 0);
        for (int i = 0; i < rows; i++) {
            int idx = page * rows + i;
            if (idx >= res.size()) break;
            Object item = res.get(idx);
            Track t = item instanceof Track tr ? tr : null;
            int y = listTop + i * ROW_H;
            boolean isCur = t != null && t.sameRecording(cur);
            boolean hov = mouseX >= lx && mouseX < lx + lw && mouseY >= y && mouseY < y + ROW_H - 2;
            rowGlow[i] = smooth(rowGlow[i], hov && !isCur);
            if (isCur) {
                PlayerTheme.rrect(g, lx, y, lw, ROW_H - 2, 4, th.rowCurrent);
                drawEqualizer(g, lx + 5, y + 4, ROW_H - 10, ctl.engine().isPlaying());
            } else if (rowGlow[i] > 0.02f) {
                PlayerTheme.rrect(g, lx, y, lw, ROW_H - 2, 4, blend(th.panel2, th.hover, rowGlow[i]));
            }
            if (t == null) {
                drawEntityRow(g, (MusicEntity) item, y, hov);
                continue;
            }
            int tx = isCur ? lx + 16 : lx + 8, tw = isCur ? textW - 8 : textW;
            g.text(font, font.plainSubstrByWidth(nz(t.title()), tw), tx, y + 3,
                    isCur ? th.accentInk : PlayerTheme.TEXT_MAIN);
            g.text(font, font.plainSubstrByWidth(nz(t.artist()), tw), tx, y + 3 + font.lineHeight,
                    PlayerTheme.TEXT_DIM);
            if (picking) {
                boolean in = picked(t);
                PlayerTheme.rrect(g, lx + lw - ACT_W, y + 3, ACT_W - 2, ROW_H - 8, 3, in ? th.accent : th.trackBg);
                center(g, in ? "✔" : "+", lx + lw - ACT_W / 2 - 1, y + (ROW_H - 2 - font.lineHeight) / 2 + 1, in ? PlayerTheme.ON_ACCENT : PlayerTheme.TEXT_MID);
                continue;
            }
            if (!hov && !isCur && ctl.provider(t).isCached(t.id()))
                PlayerTheme.circle(g, lx + lw - ACT_W - 4, y + (ROW_H - 2) / 2, 2, PlayerTheme.argb(th.accentRgb, 150));
            if (hov || isCur) {
                String a1 = queueMode || localPlaylist() != null ? "^" : "+", a2 = queueMode ? "x" : ">";
                int ax1 = lx + lw - ACT_W * 2 - 2, ax2 = lx + lw - ACT_W;
                boolean h1 = mouseX >= ax1 && mouseX < ax1 + ACT_W && mouseY >= y && mouseY < y + ROW_H - 2;
                boolean h2 = mouseX >= ax2 && mouseX < ax2 + ACT_W && mouseY >= y && mouseY < y + ROW_H - 2;
                PlayerTheme.rrect(g, ax1 + 1, y + 3, ACT_W - 2, ROW_H - 8, 3, h1 ? th.accent : th.trackBg);
                PlayerTheme.rrect(g, ax2 + 1, y + 3, ACT_W - 2, ROW_H - 8, 3, h2 ? th.accent : th.trackBg);
                center(g, a1, ax1 + ACT_W / 2, y + (ROW_H - 2 - font.lineHeight) / 2 + 1, h1 ? PlayerTheme.ON_ACCENT : PlayerTheme.TEXT_MAIN);
                center(g, a2, ax2 + ACT_W / 2, y + (ROW_H - 2 - font.lineHeight) / 2 + 1, h2 ? PlayerTheme.ON_ACCENT : PlayerTheme.TEXT_MAIN);
                if (removable) {
                    int ax0 = lx + lw - ACT_W * 3 - 4;
                    boolean h0 = mouseX >= ax0 && mouseX < ax0 + ACT_W && mouseY >= y && mouseY < y + ROW_H - 2;
                    PlayerTheme.rrect(g, ax0 + 1, y + 3, ACT_W - 2, ROW_H - 8, 3, h0 ? 0xFFD04848 : th.trackBg);
                    center(g, "×", ax0 + ACT_W / 2, y + (ROW_H - 2 - font.lineHeight) / 2 + 1, h0 ? 0xFFFFFFFF : PlayerTheme.TEXT_MAIN);
                }
            }
        }
    }

    /** Артист, альбом или плейлист: значок-плитка с буквой, название и пояснение. */
    private void drawEntityRow(Canvas g, MusicEntity e, int y, boolean hov) {
        int size = ROW_H - 6;
        boolean artist = e.kind() == MusicEntity.Kind.ARTIST;
        boolean playing = e.kind() == MusicEntity.Kind.STATION && ctl.waveActive && e.id().equals(ctl.waveSeed);
        int box = e.isMine() || e.isNew() || playing ? th.accent : PlayerTheme.argb(th.accentRgb, hov ? 160 : 110);
        if (artist) PlayerTheme.circle(g, lx + 4 + size / 2, y + 2 + size / 2, size / 2, box);
        else PlayerTheme.rrect(g, lx + 4, y + 2, size, size, 4, box);
        String letter = e.isMine() ? "★" : e.isNew() ? "+" : e.title().isEmpty() ? "?" : e.title().substring(0, 1).toUpperCase();
        g.text(font, letter, lx + 4 + (size - font.width(letter)) / 2, y + 2 + (size - font.lineHeight) / 2 + 1,
                e.isMine() || e.isNew() || playing ? PlayerTheme.ON_ACCENT : th.onTint(hov ? 160 : 110));
        int tx = lx + size + 10, tw = lw - size - 16;
        String title = e.isMine() ? T.get("entity.mine") : e.isNew() ? T.get("pl.new") : e.title();
        String sub = e.isMine() ? T.get("entity.mine_sub") : e.isNew() ? T.get("pl.new_sub") : e.subtitle();
        g.text(font, font.plainSubstrByWidth(title, tw), tx, y + 3, hov ? th.accentInk : PlayerTheme.TEXT_MAIN);
        g.text(font, font.plainSubstrByWidth(sub, tw), tx, y + 3 + font.lineHeight, PlayerTheme.TEXT_DIM);
    }

    private void drawBtn(Canvas g, Btn b) {
        if (b.kind == Kind.BAR) return;
        if (!b.visible.getAsBoolean()) return;
        if (b.kind == Kind.WAVE) { drawWaveButton(g, b); return; }
        if (b.kind == Kind.CARD) { drawCard(g, b); return; }
        if (b.kind == Kind.CHIP) { drawChip(g, b); return; }
        boolean enabled = b.enabled.getAsBoolean();
        boolean hov = enabled && b.contains(mouseX, mouseY);
        b.glow = smooth(b.glow, hov);
        int br = Math.min(th.radius + 1, b.h / 2);
        int cxB = b.x + b.w / 2, cyB = b.y + b.h / 2;

        switch (b.kind) {
            case RECAP -> {
                int bg=blend(th.accent,th.accentHover,b.glow),fg=PlayerTheme.ON_ACCENT;
                PlayerTheme.button(g,b.x,b.y,b.w,b.h,br,bg,true,b.glow);
                int sx=b.x+8;
                g.rect(sx-3,cyB,7,1,fg);
                g.rect(sx,cyB-3,1,7,fg);
                g.rect(sx-1,cyB-1,3,3,fg);
                g.rect(sx+3,cyB-3,1,1,fg);
                g.rect(sx-3,cyB+3,1,1,fg);
                if(!b.label.isEmpty())g.text(font,b.label,b.x+16,b.y+(b.h-font.lineHeight)/2+1,fg,false);
            }
            case PRIMARY -> {
                int bg = !enabled ? th.trackBg : blend(th.accent, th.accentHover, b.glow);
                Shapes.shadow(g, b.x, b.y, b.w, b.h, br, 1, 0xFF000000 | PlayerTheme.mix(enabled ? th.accentRgb : 0x24242A, 0x000000, 0.45f));
                PlayerTheme.button(g, b.x, b.y, b.w, b.h, br, bg, enabled, b.glow);
                center(g, ellipsize(b.label, b.w - 8), cxB, b.y + (b.h - font.lineHeight) / 2 + 1, enabled ? PlayerTheme.ON_ACCENT : PlayerTheme.TEXT_DIM);
            }
            case GHOST -> {
                PlayerTheme.button(g, b.x, b.y, b.w, b.h, br, blend(th.trackBg, th.hover, b.glow), false, b.glow);
                int fg = !enabled ? PlayerTheme.TEXT_DIM : blend(PlayerTheme.TEXT_MID, PlayerTheme.TEXT_MAIN, b.glow);
                if (b.on.getAsBoolean()) fg = th.accentInk;
                fg = th.headText(b.y, fg, b.glow);
                String label = b.text != null ? b.text.get() : b.label;
                switch (b.icon) {
                    case SHUFFLE -> {
                        label = ctl.smartActive() ? "✦ " + T.get("player.smart") : T.get("player.shuffle");
                        if (ctl.shuffle) fg = th.accentInk;
                    }
                    case REPEAT -> { label = T.get("player.repeat", T.get("repeat." + ctl.repeat.name().toLowerCase())); if (ctl.repeat != PlayerController.Repeat.OFF) fg = th.accentInk; }
                    case QUEUE -> { label = (compactRow ? "" : T.get("player.queue") + " ") + ctl.queueSnapshot().size(); if (queueMode) fg = th.accentInk; }
                    default -> { }
                }
                if (b.icon == Icon.TUNE) {
                    for (int i = -1; i <= 1; i++) {
                        int y = cyB + 4*i, x = cxB + (i == 0 ? 2 : -3);
                        g.fill(cxB-6, y, cxB+6, y+1, fg);
                        g.fill(x-1, y-1, x+2, y+2, fg);
                    }
                } else if (b.icon == Icon.QUEUE && compactRow) {
                    // значок списка (три полоски) и число треков
                    String n = label;
                    int gw = 7 + 4 + font.width(n), gx = cxB - gw / 2;
                    for (int i = 0; i < 3; i++) g.fill(gx, cyB - 3 + i * 3, gx + 7, cyB - 2 + i * 3, fg);
                    g.text(font, n, gx + 11, b.y + (b.h - font.lineHeight) / 2 + 1, fg);
                } else if (b.icon == Icon.HISTORY) {
                    // часы: кольцо и две стрелки
                    Shapes.ring(g, cxB - 4, cyB - 4, 9, 9, 3, fg);
                    g.fill(cxB, cyB - 2, cxB + 1, cyB + 1, fg);
                    g.fill(cxB + 1, cyB, cxB + 3, cyB + 1, fg);
                } else if (b.icon == Icon.SHARE) {
                    if(b.w==20){ShareHud.headphones(g,cxB-4,cyB-4,1,th.accent);return;}
                    String sl = ellipsize(shareLabel(), b.w - 21);
                    int gx = cxB - (8 + 5 + font.width(sl)) / 2;
                    ShareHud.headphones(g, gx, cyB - 4, 1, th.accent);
                    g.text(font, sl, gx + 13, b.y + (b.h - font.lineHeight) / 2 + 1, fg);
                } else if (b.icon == Icon.HEART) {
                    // сердечко и подпись всегда внутри кнопки: подпись укорачивается, а если места нет совсем — одно сердечко
                    int room = b.w - 10 - PlayerTheme.HEART_W - 5;
                    String text = room >= font.width("…") + 6 ? ellipsize(b.label, room) : "";
                    int tw = text.isEmpty() ? 0 : font.width(text);
                    int gx = cxB - (PlayerTheme.HEART_W + (tw > 0 ? 5 + tw : 0)) / 2;
                    PlayerTheme.iconHeart(g, gx, cyB - 4, th.accent);
                    if (tw > 0) g.text(font, text, gx + PlayerTheme.HEART_W + 5, b.y + (b.h - font.lineHeight) / 2 + 1, fg);
                } else if (b.icon == Icon.LEFT || b.icon == Icon.RIGHT) {
                    PlayerTheme.tri(g, cxB - 2, cyB, 5, 9, b.icon == Icon.RIGHT, fg);
                } else {
                    center(g, ellipsize(label, b.w - 6), cxB, b.y + (b.h - font.lineHeight) / 2 + 1, fg);
                }
            }
            case CIRCLE, CIRCLE_BIG -> {
                boolean big = b.kind == Kind.CIRCLE_BIG;
                int r = b.w / 2;
                int bg = big ? (!enabled ? th.trackBg : blend(th.accent, th.accentHover, b.glow)) : blend(th.trackBg, th.hover, b.glow);
                if (big) Shapes.shadow(g, cxB - r, cyB - r, r * 2, r * 2, 3, 2, 0xFF000000 | PlayerTheme.mix(th.accentRgb, 0x000000, 0.45f));
                PlayerTheme.circle(g, cxB, cyB, r, bg);
                int fg = big ? (enabled ? PlayerTheme.ON_ACCENT : PlayerTheme.TEXT_DIM) : hov ? PlayerTheme.TEXT_MAIN : (enabled ? PlayerTheme.TEXT_MID : PlayerTheme.TEXT_DIM);
                drawIcon(g, b.icon, cxB, cyB, fg);
            }
            default -> { }
        }
    }

    private void drawChip(Canvas g, Btn b) {
        b.glow = smooth(b.glow, b.contains(mouseX, mouseY));
        PlayerTheme.button(g, b.x, b.y, b.w, b.h, Math.min(th.radius + 1, b.h / 2), blend(th.trackBg, th.hover, b.glow), false, b.glow);
        PlatformIcons.draw(g, b.plat, b.x + 3, b.y + 2, 12);
        if (!b.label.isEmpty()) g.text(font, b.label, b.x + 19, b.y + (b.h - font.lineHeight) / 2 + 1, th.headText(b.y, blend(PlayerTheme.TEXT_MID, PlayerTheme.TEXT_MAIN, b.glow), b.glow));
    }

    private float cardEnter(int order) {
        float ms = (System.nanoTime() - builtAt) / 1e6f - order * 60f;
        float e = Math.max(0f, Math.min(1f, ms / 240f));
        return 1f - (1f - e) * (1f - e) * (1f - e);
    }

    private void drawCard(Canvas g, Btn b) {
        Platform pl = b.plat;
        b.glow = smooth(b.glow, b.contains(mouseX, mouseY));
        float enter = cardEnter(b.order);
        if (enter < 0.06f) return;
        boolean sliding = enter < 1f;
        if (sliding) {
            g.pushMatrix();
            g.translate(0f, (1f - enter) * 10f);
        }

        int y = b.y - Math.round(b.glow * 2f);
        int br = Math.min(th.radius + 3, 10);
        if (pl == ctl.platform) PlayerTheme.rrect(g, b.x - 1, y - 1, b.w + 2, b.h + 2, br + 1, fade(th.accent, enter));
        else if (b.glow > 0.03f) PlayerTheme.rrect(g, b.x - 1, y - 1, b.w + 2, b.h + 2, br + 1, PlayerTheme.argb(th.accentRgb, Math.round(120 * b.glow)));
        PlayerTheme.rrect(g, b.x, y, b.w, b.h, br, fade(blend(th.trackBg, th.hover, b.glow), enter));

        int size = Math.max(12, Math.min(30, b.h - 8)), ix = b.x + Math.max(6, (b.h - size) / 2 + 2);
        PlatformIcons.draw(g, pl, ix, y + (b.h - size) / 2, size);

        int tx = ix + size + 11, tw = b.w - (tx - b.x) - 20;
        int ty = y + (b.h - font.lineHeight * 2 - 3) / 2;
        g.text(font, font.plainSubstrByWidth(pl.title(), tw), tx, ty, fade(PlayerTheme.TEXT_MAIN, enter));
        g.text(font, ellipsize(cardSubtitle(pl), tw), tx, ty + font.lineHeight + 3, fade(PlayerTheme.TEXT_DIM, enter));

        if (cardReady(pl)) {
            boolean live = ctl.current != null && ctl.provider(ctl.current) == ctl.provider(pl) && ctl.engine().isPlaying();
            int alpha = live ? 170 + (int) (85 * Math.sin(System.nanoTime() / 1e9 * 4)) : 255;
            PlayerTheme.circle(g, b.x + b.w - 12, y + b.h / 2, 3, PlayerTheme.argb(0x4ADE80, alpha));
        }
        if (sliding) g.popMatrix();
    }

    private boolean cardReady(Platform pl) {
        MusicProvider pr = ctl.provider(pl);
        return pr != null && pr.isLoggedIn();
    }

    private String cardSubtitle(Platform pl) {
        MusicProvider pr = ctl.provider(pl);
        if (pr == null) return "";
        if (!pl.needsLogin) return pr.accountName().isBlank() ? T.get("card.no_account") : pr.accountName();
        if (!pr.isLoggedIn()) return T.get("card.need_login");
        return pr.accountName().isBlank() ? T.get("card.logged_in") : pr.accountName();
    }

    private void drawIcon(Canvas g, Icon icon, int cx, int cy, int color) {
        switch (icon) {
            case PLAY -> {
                if (ctl.engine().isPlaying()) PlayerTheme.iconPause(g, cx, cy, 11, color);
                else PlayerTheme.iconPlay(g, cx, cy, 12, color);
            }
            // сердечко 8×7 в кругу 18×18: по горизонтали ровно по центру, по вертикали чуть выше — у сердца тонкий низ
            case LIKE -> PlayerTheme.iconHeart(g, cx - PlayerTheme.HEART_W / 2, cy - 4,
                    ctl.isLiked(ctl.current) ? th.accent : color);
            case DISLIKE -> {
                for (int i = 0; i < 6; i++) {
                    g.fill(cx - 3 + i, cy - 3 + i, cx - 2 + i, cy - 2 + i, color);
                    g.fill(cx - 3 + i, cy + 2 - i, cx - 2 + i, cy + 3 - i, color);
                }
            }
            case PREV -> PlayerTheme.iconSkip(g, cx, cy, 8, color, false);
            case NEXT -> PlayerTheme.iconSkip(g, cx, cy, 8, color, true);
            case VOL -> {
                float v = ctl.volume;
                PlayerTheme.iconVolume(g, cx - 1, cy, v <= 0f ? 0 : v < 0.5f ? 1 : 2, color);
            }
            default -> { }
        }
    }

    private static final int[] WAVE_PALETTE = {0xFF8A3D, 0xFF4D8D, 0xA05CFF, 0x3D8BFF, 0x2FD6C3};

    private static int wavePaletteAt(double t) {
        int n = WAVE_PALETTE.length;
        t = t - Math.floor(t / n) * n;
        int i = (int) t;
        return PlayerTheme.mix(WAVE_PALETTE[i], WAVE_PALETTE[(i + 1) % n], (float) (t - i));
    }

    private boolean tuning, custom;
    private PlayerConfig.YmMood mood;
    private PlayerConfig.YmMix mix;
    private PlayerConfig.YmLanguage language;
    private final List<TuneHit> tuneHits = new ArrayList<>();
    private record TuneHit(int x, int y, int w, int h, Runnable action) {}
    private int tuneW() { return Math.min(382, width - 12); }
    private int tuneX() { return (width - tuneW()) / 2; }
    private int tuneY() { return (height - 208) / 2; }

    private void closeTune() {
        tuning = false;
        tuneHits.clear();
        rebuildWidgets();
    }

    private void tuneClick(int x, int y) {
        if (!tuning) return;
        if (!hit(x,y,tuneX(),tuneY(),tuneW(),208)) { closeTune(); return; }
        for (TuneHit b : tuneHits) if (hit(x,y,b.x,b.y,b.w,b.h)) { b.action.run(); return; }
    }

    private void saveTune(boolean play) {
        if (play && ctl.waveLoading) return;
        pc.ymTune = custom;
        pc.ymMood = mood;
        pc.ymMix = mix;
        pc.ymLanguage = language;
        pc.save();
        if (play && ctl.platform == Platform.YANDEX) {
            page = 0;
            queueMode = historyMode = false;
            if (ctl.waveActive) ctl.stopWave();
            ctl.startWave();
        }
        closeTune();
    }

    private void tuneButton(Canvas g, int x, int y, int w, String label, boolean selected, Runnable action) {
        boolean hover = action != null && hit(mouseX, mouseY, x,y,w,18);
        int bg = selected ? (hover ? th.accentHover : th.accent) : (hover ? th.hover : th.trackBg);
        PlayerTheme.rrect(g,x,y,w,18,Math.min(5,th.radius+1),bg);
        int fg = action == null ? PlayerTheme.TEXT_DIM : selected ? PlayerTheme.ON_ACCENT : PlayerTheme.TEXT_MAIN;
        center(g,ellipsize(label,w-6),x+w/2,y+(18-font.lineHeight)/2+1,fg);
        if (action != null) tuneHits.add(new TuneHit(x,y,w,18,action));
    }

    private <E extends Enum<E>> void tuneRow(Canvas g, int y, String key, E current, Consumer<E> choose) {
        int x = tuneX()+12, w = tuneW()-24;
        g.text(font,T.get("set."+key),x,y,PlayerTheme.TEXT_MID);
        E[] values = current.getDeclaringClass().getEnumConstants();
        for (int i=0; i<values.length; i++) {
            E value = values[i];
            int a = (w+3)*i/values.length, b = (w+3)*(i+1)/values.length;
            tuneButton(g,x+a,y+12,b-a-3,HudConfig.label(value),custom && current==value,
                    () -> { custom=true; choose.accept(value); });
        }
    }

    private int wavePage, roomIndex;
    private List<YandexMusicProvider.Room> rooms=List.of();
    private boolean roomBusy;
    private String roomMessage="";
    private void roomRequest(String action,String id) {
        if(roomBusy) return;
        roomBusy=true;
        roomMessage=T.get("status.loading");
        var future=action.equals("list") ? ctl.yandex.rooms() :
                ctl.yandex.roomAction(action,id).thenApply(room -> {
                    List<YandexMusicProvider.Room> updated=new ArrayList<>(rooms);
                    updated.removeIf(r -> r.id().equals(id) || room!=null && r.id().equals(room.id()));
                    if(room!=null) updated.add(0,room);
                    return updated;
                });
        future.whenComplete((list,error) -> Minecraft.getInstance().execute(() -> {
            roomBusy=false;
            if(error!=null) { roomMessage=T.get("status.error",String.valueOf(error.getCause())); return; }
            rooms=list;
            roomIndex=0;
            roomMessage=T.get(rooms.isEmpty()?"wave.empty":"wave.invite");
        }));
    }
    private void waveAction(Runnable action) {
        page=0;
        queueMode=historyMode=false;
        closeTune();
        action.run();
    }
    private void drawWaveTools(Canvas g,int x,int y,int w) {
        int half=(w-30)/2, left=x+12, right=x+18+half;
        tuneButton(g,left,y+7,80,"‹ "+T.get("player.wave"),false,() -> wavePage=0);
        tuneButton(g,x+w-32,y+7,20,"×",false,this::closeTune);
        if(wavePage==2) {
            center(g,T.get("wave.rooms"),x+w/2,y+12,PlayerTheme.TEXT_MAIN);
            tuneButton(g,left,y+36,half,T.get("wave.create"),true,roomBusy?null:() -> roomRequest("create",""));
            tuneButton(g,right,y+36,half,T.get("wave.join"),false,roomBusy?null:() -> {
                String id=Minecraft.getInstance().keyboardHandler.getClipboard().trim();
                if(id.matches("[A-Za-z0-9_-]{1,128}")) roomRequest("enter",id);
                else roomMessage=T.get("wave.invalid");
            });
            if(!rooms.isEmpty() && !roomBusy) {
                var room=rooms.get(roomIndex);
                tuneButton(g,left,y+65,22,"‹",false,() -> roomIndex=Math.floorMod(roomIndex-1,rooms.size()));
                tuneButton(g,x+w-34,y+65,22,"›",false,() -> roomIndex=(roomIndex+1)%rooms.size());
                center(g,ellipsize((roomIndex+1)+"/"+rooms.size()+"  "+room.label(),w-80),x+w/2,y+70,PlayerTheme.TEXT_MAIN);
                tuneButton(g,left,y+93,half,T.get("wave.copy"),false,() -> {
                    PlayerController.copyToClipboard(room.id()); roomMessage=T.get("wave.copied");
                });
                tuneButton(g,right,y+93,half,T.get("wave.leave"),false,() -> roomRequest("exit",room.id()));
                tuneButton(g,left,y+119,half,T.get("wave.refresh"),false,() -> roomRequest("refresh",room.id()));
                tuneButton(g,right,y+119,half,T.get("wave.play"),true,room.seed().isBlank()?null:
                        () -> waveAction(() -> ctl.seededWave(room.seed())));
            }
            center(g,ellipsize(roomMessage,w-22),x+w/2,y+152,PlayerTheme.TEXT_MID);
            tuneButton(g,left,y+178,w-24,T.get("wave.tools"),false,() -> wavePage=1);
            return;
        }
        Track t=ctl.current;
        boolean valid=t!=null && ctl.provider(t)==ctl.yandex;
        center(g,ellipsize(valid?t.title()+" · "+t.artist():T.get("wave.select"),w-24),x+w/2,y+36,PlayerTheme.TEXT_MID);
        tuneButton(g,left,y+53,half,T.get("wave.track"),false,valid?() -> waveAction(() -> ctl.seededWave("track:"+t.id())):null);
        tuneButton(g,right,y+53,half,T.get("wave.artist"),false,valid?() -> waveAction(() -> ctl.artistWave(t)):null);
        tuneButton(g,left,y+80,half,T.get("wave.cloud"),false,() -> waveAction(ctl::showCloudHistory));
        tuneButton(g,right,y+80,half,T.get("wave.rooms"),false,() -> {wavePage=2; roomRequest("list","");});
        tuneButton(g,left,y+112,w-24,T.get("wave.adaptive")+" · "+T.get(pc.ymAdaptive?"wave.on":"wave.off"),
                pc.ymAdaptive,() -> {pc.ymAdaptive=!pc.ymAdaptive;pc.save();});
        center(g,ellipsize(T.get("wave.ambient"),w-20),x+w/2,y+140,PlayerTheme.TEXT_MID);
        center(g,ellipsize(T.get("wave.ambient2"),w-20),x+w/2,y+154,PlayerTheme.TEXT_MID);
        if(pc.ymAdaptive && !ctl.adaptiveMood().isEmpty())
            center(g,T.get("opt.ymmood."+ctl.adaptiveMood()),x+w/2,y+178,th.accentInk);
    }

    private void drawTune(Canvas g) {
        tuneHits.clear();
        int x=tuneX(), y=tuneY(), w=tuneW(), r=Math.min(9,th.radius+3);
        g.fill(0,0,width,height,0x99000000);
        Shapes.fill(g,x,y,w,208,r,0xFF000000 | th.panelTop);
        Shapes.ring(g,x,y,w,208,r,th.border);
        if(wavePage!=0) { drawWaveTools(g,x,y,w); return; }
        tuneButton(g,x+12,y+6,Math.min(w-156,124),T.get("wave.tools")+" ›",false,() -> wavePage=1);
        tuneButton(g,x+w-135,y+6,98,T.get("wave.account"),!custom,() -> custom=false);
        tuneButton(g,x+w-32,y+6,20,"×",false,this::closeTune);
        tuneRow(g,y+32,"ymmood",mood,v -> mood=v);
        tuneRow(g,y+69,"ymmix",mix,v -> mix=v);
        tuneRow(g,y+106,"ymlanguage",language,v -> language=v);
        g.text(font,ellipsize(T.get(custom ? "wave.sync" : "wave.original"),w-24),x+12,y+147,PlayerTheme.TEXT_MID);
        int half=(w-30)/2;
        tuneButton(g,x+12,y+177,half,T.get("wave.save"),false,() -> saveTune(false));
        tuneButton(g,x+18+half,y+177,w-30-half,T.get(ctl.waveLoading ? "player.wave_starting" :
                ctl.waveActive ? "wave.restart" : "wave.play"),!ctl.waveLoading,ctl.waveLoading ? null : () -> saveTune(true));
    }

    private void drawWaveButton(Canvas g, Btn b) {
        boolean hov = b.contains(mouseX, mouseY);
        boolean on = ctl.waveActive;
        double secs = System.nanoTime() / 1_000_000_000.0;
        int r = Math.min(th.radius + 3, b.h / 2);
        PlayerConfig wc = PlayerConfig.get();
        int waveRgb = wc.waveCustom ? wc.waveAccent.rgb : wavePaletteAt(secs * 0.18 * WAVE_PALETTE.length);
        int fillRgb = PlayerTheme.mix(waveRgb, 0x111115, hov ? 0.25f : 0.38f);
        Shapes.shadow(g, b.x, b.y, b.w, b.h, r, 1, 0xFF000000 | PlayerTheme.mix(fillRgb, 0x000000, 0.45f));
        Shapes.fill(g, b.x, b.y, b.w, b.h, r, 0xFF000000 | fillRgb);
        // переливающейся волне цвет текста не меняем: мигал бы вместе с ней
        int fg = wc.waveCustom ? PlayerTheme.on(fillRgb) : 0xFFFFFFFF;
        if (on) Shapes.ring(g, b.x, b.y, b.w, b.h, r, PlayerTheme.argb(0xFFFFFF, 60));

        boolean playing = on && ctl.engine().isPlaying();
        int bx = b.x + 9, base = b.y + b.h - 6;
        for (int i = 0; i < 4; i++) {
            double k = playing ? 0.5 + 0.5 * Math.sin(secs * (5.0 + i * 1.7) + i * 1.3) : 0.25;
            int bh = 3 + (int) Math.round(k * (b.h - 12));
            g.fill(bx + i * 3, base - bh, bx + i * 3 + 2, base, fg);
        }

        String label;
        if (ctl.waveLoading) {
            int dots = (int) (secs * 3) % 4;
            label = T.get("player.wave_starting") + ".".repeat(dots);
        } else label = T.get(on && ctl.waveView ? "player.wave_stop" : "player.wave");
        label = ellipsize(label, Math.max(0, b.w - 34));
        int tx = b.x + b.w / 2 + 6;
        int ty = b.y + (b.h - font.lineHeight) / 2 + 1;
        g.text(font, label, tx - font.width(label) / 2, ty, fg);
    }

    private void drawWaveGlow(Canvas g, int x, int y, int size, double secs) {
        float pulse = (float) (0.5 + 0.5 * Math.sin(secs * 2.0));
        int rgb = wavePaletteAt(secs * 0.5);
        Shapes.ring(g, x - 2, y - 2, size + 4, size + 4, 3, PlayerTheme.argb(rgb, Math.round(90 + 90 * pulse)));
        Shapes.ring(g, x - 3, y - 3, size + 6, size + 6, 3, PlayerTheme.argb(rgb, Math.round(30 + 40 * pulse)));
    }

    private void drawEqualizer(Canvas g, int x, int y, int h, boolean playing) {
        double secs = System.nanoTime() / 1_000_000_000.0;
        for (int i = 0; i < 3; i++) {
            double k = playing ? 0.5 + 0.5 * Math.sin(secs * (6.0 + i * 2.1) + i * 1.9) : 0.2;
            int bh = 2 + (int) Math.round(k * (h - 2));
            g.fill(x + i * 3, y + h - bh, x + i * 3 + 2, y + h, th.accent);
        }
    }

    private void ensureWrapped(List<LyricLine> src) {
        int w = rw - 8;
        var translated=Translation.lines(src);
        if (src == wrappedFor && w == wrapW && wrapStamp == LyricFonts.stamp() && translated==translation) return;
        boolean newTrack=wrappedFor!=src;
        translation=translated;
        translatedRows=new ArrayList<>();
        wrapStamp = LyricFonts.stamp();
        wrapped = new ArrayList<>();
        wrappedColored = new ArrayList<>();
        wrappedBg = new ArrayList<>();
        duet = LyricLine.isDuet(src);
        tops = new int[src.size()];
        int y = 0, lh = font.lineHeight + 2;
        for (int i = 0; i < src.size(); i++) {
            List<FormattedCharSequence> l = new ArrayList<>(font.split(LyricFonts.component(src.get(i).text()), w));
            if (l.isEmpty()) l.add(FormattedCharSequence.EMPTY);
            wrapped.add(l);
            wrappedColored.add(src.get(i).hasColors() ? font.split(colored(src.get(i)), w) : null);
            LyricLine bgl = src.get(i).bg();
            wrappedBg.add(src.get(i).hasBg()
                    ? font.split(LyricFonts.component(bgl.text()).copy().withStyle(net.minecraft.ChatFormatting.ITALIC), w) : null);
            String tr=i<translated.size()?translated.get(i):"";
            translatedRows.add(tr.isBlank()?List.of():font.split(LyricFonts.component(tr),w));
            tops[i] = y;
            y += rowsOf(i) * lh + 8;
        }
        totalH = y; wrappedFor = src; wrapW = w;
        if(newTrack){manualPx = 0; scrollPx = 0;scrollSpeed=0;}
    }

    /** Строка из слов со своими цветами; непокрашенные слова берут цвет, которым рисуется строка. */
    private static Component colored(LyricLine line) {
        net.minecraft.network.chat.MutableComponent root = Component.empty();
        List<LyricLine.Word> ws = line.words();
        for (int i = 0; i < ws.size(); i++) {
            LyricLine.Word w = ws.get(i);
            net.minecraft.network.chat.MutableComponent part = LyricFonts.component(w.text() + (i + 1 < ws.size() ? " " : "")).copy();
            if (w.color() >= 0) {
                int rgb = w.color();
                part = part.withStyle(st -> st.withColor(rgb));
            }
            root.append(part);
        }
        return root;
    }

    private void center(Canvas g, String s, int cx, int y, int color) {
        String fit = font.width(s) > pw - 24 ? font.plainSubstrByWidth(s, pw - 24) : s;
        g.text(font, fit, cx - font.width(fit) / 2, y, color);
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private int shiftLabelX, shiftLabelW, shiftRowY;

    /** Сдвиг текста именно этой песни и свой файл текста для неё. */
    private void buildLyricsRow(int y) {
        BooleanSupplier hasTrack = () -> ctl.current != null;
        shiftRowY = y;
        shiftLabelW = Math.max(font.width(T.get("player.shift", "+0.0")) + 8, 70);
        btn(Kind.GHOST, rx, y, 18, 12, "−", Icon.NONE, mx -> TrackLyrics.addShift(ctl.current, -100)).enabled = hasTrack;
        shiftLabelX = rx + 20;
        btn(Kind.GHOST, shiftLabelX + shiftLabelW + 2, y, 18, 12, "+", Icon.NONE, mx -> TrackLyrics.addShift(ctl.current, 100)).enabled = hasTrack;
        Btn reset = btn(Kind.GHOST, shiftLabelX + shiftLabelW + 22, y, 14, 12, "×", Icon.NONE, mx -> TrackLyrics.resetShift(ctl.current));
        reset.visible = () -> TrackLyrics.shiftMs(ctl.current) != 0;

        String add = T.get("player.lyrics_own"), remove = T.get("player.lyrics_own_remove");
        int space = rx+rw-(shiftLabelX+shiftLabelW+40);
        int lw = Math.min(50, Math.max(28,space/3));
        int w = Math.min(Math.max(28,space-lw-24),Math.max(font.width(add), font.width(remove)) + 14);
        Btn own = btn(Kind.GHOST, rx + rw - w, y, w, 12, add, Icon.NONE, mx -> ctl.status = T.get("status.lyrics_drop_hint"));
        own.visible = () -> ctl.current != null && !TrackLyrics.hasCustom(ctl.current);
        Btn drop = btn(Kind.GHOST, rx + rw - w, y, w, 12, remove, Icon.NONE, mx -> ctl.removeCustomLyrics());
        drop.visible = () -> TrackLyrics.hasCustom(ctl.current);
        String edit = T.get("player.lyrics_edit");
        int ew = font.width(edit) + 14;
        if (rx + rw - w - 8 - ew - lw < shiftLabelX + shiftLabelW + 40) { edit = "✎"; ew = 16; }
        Btn editor = btn(Kind.GHOST, rx + rw - w - 4 - ew, y, ew, 12, edit, Icon.NONE,
                mx -> { if (ctl.current != null) Game.open(new LyricsEditorScreen(this, ctl.current, ctl.lyrics)); });
        editor.visible = () -> ctl.current != null && !ctl.lyrics.isEmpty();
        Btn versions=btn(Kind.GHOST,rx+rw-w-ew-lw-8,y,lw,12,lw<45?"LRC":"LRCLIB",Icon.NONE,
                mx -> { if(ctl.current!=null) Game.open(new LrcVersionsScreen(this,ctl.current)); });
        versions.visible=() -> ctl.current!=null;
    }

    private void drawShiftLabel(Canvas g) {
        int ms = TrackLyrics.shiftMs(ctl.current);
        String v = (ms > 0 ? "+" : "") + String.format(java.util.Locale.ROOT, "%.1f", ms / 1000f);
        String s = T.get("player.shift", v);
        g.text(font, s, shiftLabelX + (shiftLabelW - font.width(s)) / 2, shiftRowY + 2, ms == 0 ? PlayerTheme.TEXT_DIM : th.accentInk);
    }

    private static String fmt(long ms) {
        long s = Math.max(0, ms) / 1000;
        return (s / 60) + ":" + String.format("%02d", s % 60);
    }

    public void onFilesDrop(List<Path> files) {
        // картинка — новый фон окон и виджетов
        if (!files.isEmpty() && files.stream().allMatch(CustomBg::isImage)) {
            CustomBg.importFile(files.get(0));
            return;
        }
        if (!files.isEmpty() && ctl.current != null && files.stream().allMatch(TrackLyrics::isLyricsFile)) {
            ctl.importLyrics(files.get(0));
            return;
        }
        String into = picking() ? pickFor : localPlaylist() != null ? localPlaylist().source().id() : null;
        if (into != null && built == Mode.MAIN) { ctl.addFilesToPlaylist(files, into); return; }
        if (!ctl.addLocalPaths(files)) return;
        pickerOpen = false;
        addAccountMode = false;
        queueMode = false; historyMode = false;
        page = 0;
    }

    @Override
    public void onClose() {
        if (tuning) { closeTune(); return; }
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
