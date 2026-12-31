package dev.musicplayer.ui;

import dev.musicplayer.fx.SnowFx;
import dev.musicplayer.fx.SnowStore;
import dev.musicplayer.compat.Game;
import dev.musicplayer.compat.Keys;
import dev.musicplayer.compat.KeyInput;
import dev.musicplayer.compat.ModScreen;
import dev.musicplayer.MusicPlayerMod;
import dev.musicplayer.compat.Canvas;
import dev.musicplayer.config.HudConfig;
import dev.musicplayer.config.HudConfig.Tab;
import dev.musicplayer.config.PlayerConfig;
import dev.musicplayer.controller.PlayerController;
import dev.musicplayer.hud.LyricsRenderer;
import dev.musicplayer.hud.VisualizerRenderer;
import dev.musicplayer.hud.VolumeRenderer;
import dev.musicplayer.hud.WidgetRenderer;
import dev.musicplayer.hud.WorldLyricsRenderer;
import dev.musicplayer.hud.SceneText;
import dev.musicplayer.font.LyricFonts;
import dev.musicplayer.model.LyricLine;
import dev.musicplayer.input.Hotkeys;
import dev.musicplayer.util.T;
import net.minecraft.locale.Language;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import dev.musicplayer.audio.Mp3Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;
import java.util.function.DoubleSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Настройки мода. Сверху — вкладки-«таблетки» в одну строку (на узком окне в две), ниже список: название слева,
 * переключатель, значение или ползунок справа. Внизу «Назад», «Редактор HUD» и «Сбросить» (вкладку целиком).
 * Подсказка к настройке под курсором — внизу между кнопками. Двойной клик по ползунку — значение по умолчанию.
 * Поиск в шапке ищет по всем вкладкам сразу: по названию, подсказке, разделу и вариантам значений.
 */
public class HudConfigScreen extends ModScreen {
    /** Пока экран открыт, обычный HUD не рисуется — вместо него предпросмотр. */
    public static volatile boolean OPEN;

    private static final int PAD = 12, ROW_H = 19, TAB_H = 18, TAB_GAP = 4, FOOTER_H = 24, BAR_W = 3;
    private static final HudConfig D = HudConfig.DEFAULTS;
    private static final PlayerConfig PD = PlayerConfig.DEFAULTS;
    private static final boolean LINUX = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux");

    private final Screen parent;
    private Tab tab;
    private EditBox search;
    private String query = "";
    private int searchX, searchW;
    /** Вкладка, строку которой последней трогали в результатах поиска: её предпросмотр и показываем. */
    private Tab foundTab;
    private final List<Row> rows = new ArrayList<>();
    private final List<Row> shown = new ArrayList<>();
    private int first;
    private int maxFirst;
    private Row dragRow;
    private boolean dragBar;
    private Hotkeys.Action listening;
    private boolean resetArmed;
    private long resetArmedAt;

    private int px, py, pw, ph, cx, cw, bodyTop, bodyBottom;
    private int mouseX, mouseY;
    private PlayerTheme th;
    private final int[][] tabRects = new int[Tab.values().length][4];
    private final int[] backBtn = new int[4], editorBtn = new int[4], resetBtn = new int[4];

    // Невидимые ванильные кнопки под нарисованными элементами: клик принимают они (как в окне плеера).
    private Button backHit, editorHit, resetHit;
    private final Button[] tabHits = new Button[Tab.values().length];
    private final Button[] rowHits = new Button[32];

    public HudConfigScreen(Screen parent) {
        this(parent, Tab.WIDGET);
    }

    public static HudConfigScreen fromPlayer(Screen parent) {
        return new HudConfigScreen(parent, Tab.PLAYER);
    }

    private HudConfigScreen(Screen parent, Tab initial) {
        super(Component.literal(MusicPlayerMod.NAME));
        this.parent = parent;
        Tab remembered = cfg().settingsTab;
        tab = remembered == null ? initial : remembered;
    }

    private static HudConfig cfg() { return HudConfig.get(); }
    private static PlayerConfig pcfg() { return PlayerConfig.get(); }

    /** Картинку (PNG, JPG, GIF) можно просто перетащить в окно настроек: она станет фоном окон и виджетов. */
    public void onFilesDrop(List<java.nio.file.Path> files) {
        for (java.nio.file.Path f : files) {
            if (CustomBg.isImage(f) && CustomBg.importFile(f)) { touched(); return; }
        }
    }

    @Override
    protected void init() {
        OPEN = true;
        GuiFit.fit(this, 456, 316);
        rebuild();
        buildHits();
        search = PlayerTheme.field(new EditBox(font, searchX + 6, py + 7, searchW - 12, 10, Component.empty()));
        search.setBordered(false);
        search.setMaxLength(60);
        search.setHint(Component.literal(T.get("settings.search")));
        search.setValue(query);
        search.setResponder(s -> { if (!s.equals(query)) { query = s; foundTab = null; rebuild(); } });
        addRenderableWidget(search);
    }

    private boolean searching() { return !query.isBlank(); }

    /** Вкладка, к которой относится то, что сейчас меняют: в поиске она своя у каждой строки. */
    private Tab activeTab() { return searching() ? foundTab : tab; }

    private Button hit(Button b) { addWidget(b); return b; }

    /** Первый клик во время ожидания клавиши только отменяет ожидание. */
    private boolean calm() {
        if (listening != null) { listening = null; return false; }
        return true;
    }

    private void buildHits() {
        backHit = hit(Hit.make(() -> { if (calm()) onClose(); }));
        editorHit = hit(Hit.make(() -> { if (calm()) openEditor(); }));
        resetHit = hit(Hit.make(() -> { if (calm()) pressReset(); }));
        Tab[] tabs = Tab.values();
        for (int i = 0; i < tabs.length; i++) {
            Tab t = tabs[i];
            tabHits[i] = hit(Hit.make(() -> { if (calm()) selectTab(t); }));
        }
        for (int i = 0; i < rowHits.length; i++) {
            int k = i;
            rowHits[i] = hit(Hit.make(() -> {
                if (!calm() || k >= shown.size()) return;
                Row r = shown.get(k);
                foundTab = r.tab;
                if (r.press(0)) dragRow = r;
            }));
        }
    }

    private void syncHits() {
        Hit.place(backHit, backBtn, true);
        Hit.place(editorHit, editorBtn, true);
        Hit.place(resetHit, resetBtn, true);
        for (int i = 0; i < tabHits.length; i++) Hit.place(tabHits[i], tabRects[i], true);
        for (int i = 0; i < rowHits.length; i++) {
            if (i < shown.size()) {
                Row r = shown.get(i);
                Hit.place(rowHits[i], r.x, r.y, r.w, r.h, r.clickable());
            } else {
                Hit.place(rowHits[i], 0, 0, 0, 0, false);
            }
        }
    }

    private void selectTab(Tab t) {
        if (tab == t && !searching()) return;
        tab = t;
        query = "";
        if (search != null) search.setValue("");
        rebuild();
    }

    private void openEditor() { Game.open(new HudEditScreen(this)); }

    /** «Сбросить» с подтверждением: первый клик взводит кнопку, второй (в течение 3 с) сбрасывает вкладку. */
    private void pressReset() {
        if (searching()) return;   // сбрасывается вкладка целиком, а не то, что нашлось
        if (!resetArmed) { resetArmed = true; resetArmedAt = System.currentTimeMillis(); return; }
        resetArmed = false;
        if (tab == Tab.KEYS) { Hotkeys.resetAll(); listening = null; }
        for (Row r : rows) if (r.reset != null) r.reset.run();
        if(tab==Tab.WORLD){
            cfg().worldScene = D.worldScene;
            cfg().worldSide = D.worldSide;
            cfg().worldSpread = D.worldSpread;
            cfg().sceneTempo = D.sceneTempo;
            cfg().sceneLight = D.sceneLight;
            cfg().sceneRadius = D.sceneRadius;
            rebuild();
        }
        if (tab == Tab.GENERAL) PlayerController.I.reopenAudio();
        if (tab == Tab.PLAYER) { pcfg().save(); GuiFit.fit(this, 456, 316); rebuild(); }
        touched();
    }

    private void rebuild() {
        pw = Math.min(width - 16, 506);
        ph = Math.min(height - 16, 336);
        py = (height - ph) / 2;
        px = (width - pw) / 2;   // всегда по центру
        searchW = Math.min(150, pw / 2 - PAD);
        searchX = px + pw - PAD - searchW;
        if (search != null) { search.setX(searchX + 6); search.setY(py + 7); }
        layoutTabs();
        cx = px + PAD;
        cw = pw - PAD * 2 - BAR_W - 4;
        bodyBottom = py + ph - FOOTER_H - 2;
        rows.clear();
        shown.clear();
        first = 0;
        dragRow = null;
        listening = null;
        resetArmed = false;
        if (searching()) buildFound();
        else build(tab);
        updateScrollLimit();
    }

    /** Строки всех вкладок, в которых встретились все слова запроса; над каждой группой — её вкладка (по клику откроется). */
    private void buildFound() {
        String[] words = plain(query).split("\\s+");
        List<Row> found = new ArrayList<>();
        for (Tab t : Tab.values()) {
            rows.clear();
            build(t);
            String section = "";
            boolean head = false;
            for (Row r : rows) {
                if (r.section != null) section = r.section;
                String words1 = r.words();
                if (words1.isEmpty()) continue;
                String hay = plain(words1 + " " + section + " " + tabName(t));
                boolean hit = true;
                for (String w : words) if (!hay.contains(w)) { hit = false; break; }
                if (!hit) continue;
                if (!head) { found.add(tabHeader(t)); head = true; }
                r.tab = t;
                found.add(r);
            }
        }
        rows.clear();
        rows.addAll(found);
        if (rows.isEmpty()) rows.add(note(T.get("settings.search_empty", query.strip())));
    }

    private static String plain(String s) { return s.toLowerCase(Locale.ROOT).replace('ё', 'е').strip(); }

    private String tabName(Tab t) { return T.get("tab." + t.name().toLowerCase(Locale.ROOT)); }

    /**
     * Вкладки растягиваются на всю ширину, как в окне на скриншоте. Если подписи не влезают, сначала ужимаются
     * отступы, потом вкладки переносятся во вторую строку — текст никогда не вылезает за таблетку.
     */
    private void layoutTabs() {
        Tab[] tabs = Tab.values();
        int avail = pw - PAD * 2;
        int[] tw = new int[tabs.length];
        int textSum = 0;
        for (int i = 0; i < tabs.length; i++) { tw[i] = font.width(tabName(tabs[i])); textSum += tw[i]; }
        int pad = 8;
        while (pad > 3 && textSum + tabs.length * pad * 2 + (tabs.length - 1) * TAB_GAP > avail) pad--;
        int widest = 0;
        for (int v : tw) widest = Math.max(widest, v);
        boolean oneRow = (widest + 19) * tabs.length + (tabs.length - 1) * TAB_GAP <= avail;
        int top = py + 22;
        if (oneRow) {
            placeTabRow(0, tabs.length, tw, pad, top, avail);
            bodyTop = top + TAB_H + 6;
        } else {
            int half = (tabs.length + 1) / 2;
            placeTabRow(0, half, tw, 4, top, avail);
            placeTabRow(half, tabs.length, tw, 4, top + TAB_H + 3, avail);
            bodyTop = top + TAB_H * 2 + 3 + 6;
        }
    }

    private void placeTabRow(int from, int to, int[] tw, int pad, int y, int avail) {
        int n=to-from, usable=avail-(n-1)*TAB_GAP;
        int need=0;
        for(int i=from;i<to;i++)need+=tw[i]+19;
        int x=px+PAD, used=0;
        for(int i=from;i<to;i++){
            int remain=to-i;
            int w=remain==1?usable-used:Math.max(28,tw[i]+19+(usable-used-need)/remain);
            w=Math.min(w,usable-used-28*(remain-1));
            used+=w;
            need-=tw[i]+19;
            tabRects[i][0] = x; tabRects[i][1] = y; tabRects[i][2] = w; tabRects[i][3] = TAB_H;
            x += w + TAB_GAP;
        }
    }

    private void updateScrollLimit() {
        int room = bodyBottom - bodyTop, sum = 0, f = rows.size();
        while (f > 0 && sum + rows.get(f - 1).h <= room) { sum += rows.get(f - 1).h; f--; }
        maxFirst = f;
        first = Math.max(0, Math.min(first, maxFirst));
    }

    private void build(Tab which) {
        HudConfig c = cfg();
        PlayerConfig p = pcfg();
        switch (which) {
            case WIDGET -> {
                rows.add(toggle("widget_enabled", D.enabled, () -> c.enabled, v -> c.enabled = v));
                rows.add(choice("layout", D.layout, () -> c.layout, v -> c.layout = v));
                rows.add(choice("show_mode", D.showMode, () -> c.showMode, v -> c.showMode = v));
                rows.add(toggle("show_on_start", D.showOnSongStart, () -> c.showOnSongStart, v -> c.showOnSongStart = v));
                rows.add(toggle("show_on_end", D.showOnSongEnd, () -> c.showOnSongEnd, v -> c.showOnSongEnd = v));
                rows.add(header("look"));
                rows.add(swatches("accent", D.accent, D.customAccent, () -> c.accent, v -> { c.accent = v; c.customAccent = -1; },
                        () -> c.customAccent, v -> c.customAccent = v));
                rows.add(slider("scale", 0.5, 2.0, 0.05, D.scale, () -> c.scale, v -> c.scale = (float) v, HudConfigScreen::pct));
                rows.add(slider("background", 0, 100, 5, D.backgroundOpacity, () -> c.backgroundOpacity, v -> c.backgroundOpacity = (int) v, HudConfigScreen::percent));
                rows.add(toggle("cover", D.showCover, () -> c.showCover, v -> c.showCover = v));
                rows.add(toggle("time", D.showTimestamps, () -> c.showTimestamps, v -> c.showTimestamps = v));
                rows.add(toggle("equalizer", D.showWaveform, () -> c.showWaveform, v -> c.showWaveform = v));
                rows.add(header("position"));
                rows.add(anchors("position", D.anchor, () -> c.anchor, v -> c.anchor = v));
                rows.add(slider("offset_x", -100, 400, 1, D.offsetX, () -> c.offsetX, v -> c.offsetX = (int) v, HudConfigScreen::px));
                rows.add(slider("offset_y", -100, 400, 1, D.offsetY, () -> c.offsetY, v -> c.offsetY = (int) v, HudConfigScreen::px));
            }
            case SOUND -> {
                rows.add(header("mixing"));
                rows.add(toggle("crossfade",false,()->p.crossfade,v->p.crossfade=v));
                rows.add(slider("fade_seconds",1,12,1,5,()->p.fadeSeconds,v->p.fadeSeconds=(int)v,HudConfigScreen::seconds));
                rows.add(toggle("normalize",false,()->p.normalize,v->p.normalize=v));
                rows.add(header("equalizer"));
                rows.add(toggle("audio_eq",false,()->p.equalizer,v->p.equalizer=v));
                for(int i=0;i<10;i++) {
                    int band=i;
                    rows.add(slider("band"+band,-12,12,1,0,()->p.eqDb[band],v->p.setBand(band,(int)v),
                            v->(v>0?"+":"")+(int)v+" dB"));
                }
                rows.add(button("eq_flat",()->p.eqDb=new int[10],false));
                rows.add(header("stats"));
                rows.add(toggle("local_stats",true,()->p.localStats,v->p.localStats=v));
                rows.add(button("stats",()->Game.open(new StatsScreen(this)),false));
            }
            case LYRICS -> {
                rows.add(toggle("music_notes",true,()->p.musicNotes,v->p.musicNotes=v));
                rows.add(toggle("smooth_lyrics",true,()->p.smoothLyrics,v->p.smoothLyrics=v));
                rows.add(toggle("translate_lyrics",false,()->p.translateLyrics,v->p.translateLyrics=v));
                rows.add(choice("translator",PD.translator,()->p.translator,v->p.translator=v));
                rows.add(note(T.get("translation.disclosure")));
                rows.add(choice("lyrics_mode", D.lyricsMode, () -> c.lyricsMode, v -> c.lyricsMode = v));
                rows.add(toggle("card_lyrics", D.cardLyrics, () -> c.cardLyrics, v -> c.cardLyrics = v));
                rows.add(toggle("word_karaoke", D.lyricsWordKaraoke, () -> c.lyricsWordKaraoke, v -> c.lyricsWordKaraoke = v));
                rows.add(toggle("lyrics_on_f1", D.lyricsOnF1, () -> c.lyricsOnF1, v -> c.lyricsOnF1 = v));
                rows.add(header("animation"));
                rows.add(choice("lyrics_enter", D.lyricsEnter, () -> c.lyricsEnter, v -> c.lyricsEnter = v));
                rows.add(choice("world_exit", D.lyricsExit, () -> c.lyricsExit, v -> c.lyricsExit = v));
                rows.add(slider("world_linger", 1, 15, 1, D.lyricsLinger, () -> c.lyricsLinger, v -> c.lyricsLinger = (int) v, HudConfigScreen::seconds));
                rows.add(slider("world_letter_ms", 0, 120, 5, D.lyricsLetterMs, () -> c.lyricsLetterMs, v -> c.lyricsLetterMs = (int) v, HudConfigScreen::ms));
                rows.add(slider("shift", -3000, 3000, 50, D.lyricsShiftMs, () -> c.lyricsShiftMs, v -> c.lyricsShiftMs = (int) v, HudConfigScreen::ms));
                rows.add(header("look"));
                rows.add(slider("scale", 0.5, 2.0, 0.05, D.lyricsScale, () -> c.lyricsScale, v -> c.lyricsScale = (float) v, HudConfigScreen::pct));
                rows.add(slider("width", 200, 600, 10, D.lyricsWidth, () -> c.lyricsWidth, v -> c.lyricsWidth = (int) v, HudConfigScreen::px));
                rows.add(slider("lines", 2, 9, 1, D.lyricsLines, () -> c.lyricsLines, v -> c.lyricsLines = (int) v, HudConfigScreen::num));
                rows.add(toggle("lyrics_past", D.lyricsShowPast, () -> c.lyricsShowPast, v -> c.lyricsShowPast = v));
                rows.add(slider("background", 0, 100, 5, D.lyricsBackground, () -> c.lyricsBackground, v -> c.lyricsBackground = (int) v, HudConfigScreen::percent));
                rows.add(toggle("lyrics_accent", D.lyricsAccent, () -> c.lyricsAccent, v -> c.lyricsAccent = v));
                rows.add(toggle("text_shadow", D.lyricsShadow, () -> c.lyricsShadow, v -> c.lyricsShadow = v));
                rows.add(button("lyrics_font", () -> Game.open(new FontScreen(this)), false));
                rows.add(header("position"));
                rows.add(anchors("position", D.lyricsAnchor, () -> c.lyricsAnchor, v -> c.lyricsAnchor = v));
                rows.add(slider("offset_x", -100, 400, 1, D.lyricsOffsetX, () -> c.lyricsOffsetX, v -> c.lyricsOffsetX = (int) v, HudConfigScreen::px));
                rows.add(slider("offset_y", -100, 400, 1, D.lyricsOffsetY, () -> c.lyricsOffsetY, v -> c.lyricsOffsetY = (int) v, HudConfigScreen::px));
            }
            case WORLD -> {
                rows.add(toggle("world_enabled", D.worldLyrics, () -> c.worldLyrics, v -> c.worldLyrics = v));
                rows.add(new WorldStyleRow(c));
                boolean manual = c.worldScene == HudConfig.WorldScene.MANUAL;
                if (!manual) rows.add(new ChoiceRow<>("world_side", D.worldSide, () -> c.worldSide, v -> c.worldSide = v) {
                    @Override void changed() { refreshConditionalRows(); touched(); }
                });
                rows.add(button("demo", () -> { exampleStart = System.nanoTime(); WorldLyricsRenderer.demo(); }, false));
                rows.add(toggle("world_with_hud", D.lyricsWithWorld, () -> c.lyricsWithWorld, v -> c.lyricsWithWorld = v));
                rows.add(choice("world_mode", D.worldMode, () -> c.worldMode, v -> c.worldMode = v));
                rows.add(choice("follow", D.worldFollowStyle, () -> c.worldFollowStyle, v -> c.worldFollowStyle = v));
                if(manual)rows.add(choice("word_layout", D.worldLayout, () -> c.worldLayout, v -> c.worldLayout = v));
                rows.add(header("look"));
                rows.add(slider("size", 0.5, 2.5, 0.1, D.worldScale, () -> c.worldScale, v -> c.worldScale = (float) v, HudConfigScreen::pct));
                rows.add(slider("distance", 3, 30, 0.5, D.worldDistance, () -> c.worldDistance, v -> c.worldDistance = (float) v, HudConfigScreen::blocks));
                rows.add(slider("height", -1.5, 3, 0.1, D.worldHeight, () -> c.worldHeight, v -> c.worldHeight = (float) v, HudConfigScreen::blocksSigned));
                if (manual) rows.add(slider("world_spread", 15, 90, 1, D.worldSpread, () -> c.worldSpread, v -> c.worldSpread = (float) v, HudConfigScreen::degrees));
                else if (c.worldSide != HudConfig.WorldSide.CENTER)
                    rows.add(slider("world_offset", 15, 90, 1, D.worldSpread, () -> c.worldSpread, v -> c.worldSpread = (float) v,
                            v -> percent(Math.round(35 * v / 57))));
                rows.add(toggle("see_through", D.worldSeeThrough, () -> c.worldSeeThrough, v -> c.worldSeeThrough = v));
                rows.add(toggle("text_shadow", D.worldShadow, () -> c.worldShadow, v -> c.worldShadow = v));
                rows.add(button("lyrics_font", () -> Game.open(new FontScreen(this)), false));
                if(!manual){
                    rows.add(slider("world_speed", 25, 300, 5, D.sceneTempo, () -> c.sceneTempo, v -> c.sceneTempo = (int) v, HudConfigScreen::percent));
                    if (c.worldScene != HudConfig.WorldScene.FILM) {
                        rows.add(slider("world_glow_strength", 0, 100, 5, D.sceneLight, () -> c.sceneLight, v -> c.sceneLight = (int) v, HudConfigScreen::percent));
                        rows.add(slider("world_glow_size", 50, 250, 10, D.sceneRadius, () -> c.sceneRadius, v -> c.sceneRadius = (int) v, HudConfigScreen::percent));
                    }
                    break;
                }
                rows.add(header("animation"));
                rows.add(choice("world_anim", D.worldAnim, () -> c.worldAnim, v -> c.worldAnim = v));
                rows.add(choice("world_unit", D.worldUnit, () -> c.worldUnit, v -> c.worldUnit = v));
                rows.add(choice("world_exit", D.worldExit, () -> c.worldExit, v -> c.worldExit = v));
                rows.add(slider("world_linger", 1, 20, 1, D.worldLinger, () -> c.worldLinger, v -> c.worldLinger = (int) v, HudConfigScreen::seconds));
                rows.add(slider("world_letter_ms", 5, 150, 5, D.worldLetterMs, () -> c.worldLetterMs, v -> c.worldLetterMs = (int) v, HudConfigScreen::ms));
                rows.add(slider("world_speed", 25, 300, 5, D.worldAnimSpeed, () -> c.worldAnimSpeed, v -> c.worldAnimSpeed = (int) v, HudConfigScreen::percent));
                rows.add(slider("world_bounce", 0, 300, 10, D.worldBounce, () -> c.worldBounce, v -> c.worldBounce = (int) v, HudConfigScreen::percent));
                rows.add(header("colors"));
                rows.add(choice("world_finish", D.worldFinish, () -> c.worldFinish, v -> c.worldFinish = v));
                rows.add(choice("world_color", D.worldColor, () -> c.worldColor, v -> c.worldColor = v));
                rows.add(plainSwatches("world_accent", D.worldAccent, () -> c.worldAccent, v -> c.worldAccent = v));
                rows.add(plainSwatches("world_accent2", D.worldAccent2, () -> c.worldAccent2, v -> c.worldAccent2 = v));
                rows.add(choice("world_glow", D.worldGlow, () -> c.worldGlow, v -> c.worldGlow = v));
                rows.add(slider("world_glow_strength", 0, 100, 5, D.worldGlowStrength, () -> c.worldGlowStrength, v -> c.worldGlowStrength = (int) v, HudConfigScreen::percent));
                rows.add(slider("world_glow_size", 50, 250, 10, D.worldGlowSize, () -> c.worldGlowSize, v -> c.worldGlowSize = (int) v, HudConfigScreen::percent));
                rows.add(note(T.get("note.world")));
            }
            case VOLUME -> {
                rows.add(toggle("volume_enabled", D.volumeEnabled, () -> c.volumeEnabled, v -> c.volumeEnabled = v));
                rows.add(choice("volume_style", D.volumeStyle, () -> c.volumeStyle, v -> c.volumeStyle = v));
                rows.add(slider("seconds", 1, 10, 1, D.volumeSeconds, () -> c.volumeSeconds, v -> c.volumeSeconds = (int) v, HudConfigScreen::seconds));
                rows.add(toggle("percent", D.volumePercent, () -> c.volumePercent, v -> c.volumePercent = v));
                rows.add(header("look"));
                rows.add(slider("scale", 0.5, 2.0, 0.05, D.volumeScale, () -> c.volumeScale, v -> c.volumeScale = (float) v, HudConfigScreen::pct));
                rows.add(slider("background", 0, 100, 5, D.volumeBackground, () -> c.volumeBackground, v -> c.volumeBackground = (int) v, HudConfigScreen::percent));
                rows.add(header("position"));
                rows.add(anchors("position", D.volumeAnchor, () -> c.volumeAnchor, v -> c.volumeAnchor = v));
                rows.add(slider("offset_x", -100, 400, 1, D.volumeOffsetX, () -> c.volumeOffsetX, v -> c.volumeOffsetX = (int) v, HudConfigScreen::px));
                rows.add(slider("offset_y", -100, 400, 1, D.volumeOffsetY, () -> c.volumeOffsetY, v -> c.volumeOffsetY = (int) v, HudConfigScreen::px));
                rows.add(note(T.get("note.volume")));
            }
            case VISUALIZER -> {
                rows.add(toggle("viz_enabled", D.vizEnabled, () -> c.vizEnabled, v -> c.vizEnabled = v));
                rows.add(choice("viz_source", D.vizSource, () -> c.vizSource, v -> c.vizSource = v));
                rows.add(choice("viz_style", D.vizStyle, () -> c.vizStyle, v -> c.vizStyle = v));
                rows.add(toggle("viz_stereo", D.vizStereo, () -> c.vizStereo, v -> c.vizStereo = v));
                rows.add(choice("viz_direction", D.vizDirection, () -> c.vizDirection, v -> c.vizDirection = v));
                rows.add(choice("viz_color", D.vizColor, () -> c.vizColor, v -> c.vizColor = v));
                rows.add(plainSwatches("viz_accent", D.vizAccent, () -> c.vizAccent, v -> c.vizAccent = v));
                rows.add(plainSwatches("viz_accent2", D.vizAccent2, () -> c.vizAccent2, v -> c.vizAccent2 = v));
                rows.add(toggle("viz_peaks", D.vizPeaks, () -> c.vizPeaks, v -> c.vizPeaks = v));
                rows.add(toggle("viz_hide_idle", D.vizHideIdle, () -> c.vizHideIdle, v -> c.vizHideIdle = v));
                rows.add(toggle("viz_autosens", D.vizAutoSens, () -> c.vizAutoSens, v -> c.vizAutoSens = v));
                rows.add(slider("viz_sensitivity", 10, 400, 10, D.vizSensitivity, () -> c.vizSensitivity, v -> c.vizSensitivity = (int) v, HudConfigScreen::percent));
                rows.add(slider("viz_smoothing", 0, 95, 5, D.vizSmoothing, () -> c.vizSmoothing, v -> c.vizSmoothing = (int) v, HudConfigScreen::percent));
                rows.add(header("look"));
                rows.add(slider("viz_bars", 4, 96, 1, D.vizBars, () -> c.vizBars, v -> c.vizBars = (int) v, HudConfigScreen::num));
                rows.add(slider("viz_bar_width", 1, 10, 1, D.vizBarWidth, () -> c.vizBarWidth, v -> c.vizBarWidth = (int) v, HudConfigScreen::px));
                rows.add(slider("viz_gap", 0, 6, 1, D.vizGap, () -> c.vizGap, v -> c.vizGap = (int) v, HudConfigScreen::px));
                rows.add(slider("viz_height", 8, 160, 2, D.vizHeight, () -> c.vizHeight, v -> c.vizHeight = (int) v, HudConfigScreen::px));
                rows.add(slider("scale", 0.5, 2.0, 0.05, D.vizScale, () -> c.vizScale, v -> c.vizScale = (float) v, HudConfigScreen::pct));
                rows.add(slider("background", 0, 100, 5, D.vizBackground, () -> c.vizBackground, v -> c.vizBackground = (int) v, HudConfigScreen::percent));
                rows.add(slider("viz_opacity", 5, 100, 5, D.vizOpacity, () -> c.vizOpacity, v -> c.vizOpacity = (int) v, HudConfigScreen::percent));
                rows.add(header("position"));
                rows.add(anchors("position", D.vizAnchor, () -> c.vizAnchor, v -> c.vizAnchor = v));
                rows.add(slider("offset_x", -100, 400, 1, D.vizOffsetX, () -> c.vizOffsetX, v -> c.vizOffsetX = (int) v, HudConfigScreen::px));
                rows.add(slider("offset_y", -100, 400, 1, D.vizOffsetY, () -> c.vizOffsetY, v -> c.vizOffsetY = (int) v, HudConfigScreen::px));
                rows.add(note(T.get("note.visualizer")));
            }
            case CINEMA -> {
                rows.add(note(T.get("note.cinema", Hotkeys.keyName(Hotkeys.Action.CINEMATIC))));
                rows.add(choice("cine_shots", D.cineShots, () -> c.cineShots, v -> c.cineShots = v));
                rows.add(slider("cine_speed", 25, 300, 5, D.cineSpeed, () -> c.cineSpeed, v -> c.cineSpeed = (int) v, HudConfigScreen::percent));
                rows.add(slider("cine_distance", 2, 14, 0.5, D.cineDistance, () -> c.cineDistance, v -> c.cineDistance = (float) v, HudConfigScreen::blocks));
                rows.add(slider("cine_height", -1, 5, 0.1, D.cineHeight, () -> c.cineHeight, v -> c.cineHeight = (float) v, HudConfigScreen::blocksSigned));
                rows.add(slider("cine_shot_sec", 2, 20, 1, D.cineShotSec, () -> c.cineShotSec, v -> c.cineShotSec = (int) v, HudConfigScreen::seconds));
                rows.add(slider("cine_fov", -30, 30, 1, D.cineFov, () -> c.cineFov, v -> c.cineFov = (int) v, v -> (v > 0 ? "+" : "") + Math.round(v) + "°"));
                rows.add(header("viz_sound"));
                rows.add(toggle("cine_music", D.cineMusic, () -> c.cineMusic, v -> c.cineMusic = v));
                rows.add(slider("cine_music_strength", 0, 200, 10, D.cineMusicStrength, () -> c.cineMusicStrength, v -> c.cineMusicStrength = (int) v, HudConfigScreen::percent));
                rows.add(choice("cine_cuts", D.cineCuts, () -> c.cineCuts, v -> c.cineCuts = v));
                rows.add(header("look"));
                rows.add(toggle("cine_bars", D.cineBars, () -> c.cineBars, v -> c.cineBars = v));
                rows.add(toggle("cine_keep_music_hud", D.cineKeepMusicHud, () -> c.cineKeepMusicHud, v -> c.cineKeepMusicHud = v));
                rows.add(toggle("cine_exit_on_move", D.cineExitOnMove, () -> c.cineExitOnMove, v -> c.cineExitOnMove = v));
            }
            case PLAYER -> {
                rows.add(new PreviewRow());
                rows.add(toggle("sync_accent", PD.syncAccent, () -> p.syncAccent, v -> p.syncAccent = v));
                rows.add(swatches("accent", PD.accent, PD.customAccent, () -> p.syncAccent ? c.accent : p.accent, v -> { p.syncAccent = false; p.accent = v; p.customAccent = -1; },
                        () -> p.syncAccent ? c.customAccent : p.customAccent, v -> { p.syncAccent = false; p.customAccent = v; }));
                rows.add(choice("style", PD.style, () -> p.style, v -> {
                    p.style = v;
                    // стиль красит и виджеты: акцент окон и виджетов становится цветом стиля (своей картинки — цветом из неё)
                    if (v.accent >= 0) { p.syncAccent = true; c.customAccent = v.accent; }
                    else if (v == PlayerConfig.Style.CUSTOM && CustomBg.ready()) { p.syncAccent = true; c.customAccent = CustomBg.accent(); }
                }));
                rows.add(new ButtonRow("custom_bg", () -> T.get(CustomBg.has() ? "btn.custom_bg_remove" : "btn.custom_bg_how"),
                        () -> { if (CustomBg.has()) CustomBg.clear(); }, false));
                rows.add(toggle("style_hud", PD.styleHud, () -> p.styleHud, v -> p.styleHud = v));
                rows.add(new ScaleRow());
                rows.add(slider("window_size", 70, 150, 5, PD.windowScale, () -> p.windowScale, v -> p.windowScale = (int) v, HudConfigScreen::percent));
                rows.add(slider("corner", 0, 16, 1, PD.cornerRadius, () -> p.cornerRadius, v -> p.cornerRadius = (int) v, HudConfigScreen::num));
                rows.add(choice("window_anim", PD.windowAnim, () -> p.windowAnim, v -> p.windowAnim = v));
                rows.add(choice("snow_mode", PD.snowMode, () -> p.snowMode, v -> p.snowMode = v));
                rows.add(toggle("snow_play", PD.snowPlay, () -> p.snowPlay, v -> p.snowPlay = v));
                rows.add(slider("tint", 0, 3, 1, PD.tint, () -> p.tint, v -> p.tint = (int) v, v -> Math.round(v * 5) + "%"));
                rows.add(slider("opacity", 20, 100, 5, PD.windowOpacity, () -> p.windowOpacity, v -> p.windowOpacity = (int) v, HudConfigScreen::percent));
                rows.add(slider("dim", 0, 100, 5, PD.dim, () -> p.dim, v -> p.dim = (int) v, HudConfigScreen::percent));
                rows.add(toggle("cover", PD.showCover, () -> p.showCover, v -> p.showCover = v));
                rows.add(slider("cover_size", 40, 140, 4, PD.coverPx, () -> p.coverPx, v -> p.coverPx = (int) v, HudConfigScreen::px));
                rows.add(toggle("lyrics_in_player", PD.showLyrics, () -> p.showLyrics, v -> p.showLyrics = v));
                rows.add(toggle("wave_custom", PD.waveCustom, () -> p.waveCustom, v -> p.waveCustom = v));
                rows.add(plainSwatches("wave_color", PD.waveAccent, () -> p.waveAccent, v -> { p.waveAccent = v; p.waveCustom = true; }));
                rows.add(toggle("accent_title", PD.accentText, () -> p.accentText, v -> p.accentText = v));
            }
            case KEYS -> {
                for (Hotkeys.Action a : Hotkeys.Action.values()) rows.add(new KeyRow(a));
                rows.add(note(T.get("note.keys")));
            }
            case GENERAL -> {
                rows.add(button("stats",()->Game.open(new StatsScreen(this)),false));
                rows.add(toggle("master", D.master, () -> c.master, v -> c.master = v));
                rows.add(toggle("hide_with_gui", D.hideWithGui, () -> c.hideWithGui, v -> c.hideWithGui = v));
                rows.add(toggle("hide_on_tab", D.hideOnTab, () -> c.hideOnTab, v -> c.hideOnTab = v));
                rows.add(header("sound"));
                rows.add(toggle("game_volume", PD.useGameVolume, () -> p.useGameVolume, v -> p.useGameVolume = v));
                rows.add(choice("audio_backend", PD.audioBackend, () -> p.audioBackend, v -> { p.audioBackend = v; p.save(); PlayerController.I.reopenAudio(); }));
                rows.add(new DeviceRow());
                rows.add(toggle("duck", PD.duckWhenInactive, () -> p.duckWhenInactive, v -> p.duckWhenInactive = v));
                rows.add(header("ym"));
                rows.add(toggle("ymremote", PD.ymRemote, () -> p.ymRemote, v -> {
                    p.ymRemote = v;
                    refreshConditionalRows();
                }));
                if (p.ymRemote) {
                    var device = PlayerController.I.yandex.remote;
                    rows.add(new ButtonRow("ym_reconnect", () -> T.get(device.statusKey()), device::reconnect, false));
                }
                rows.add(choice("ymquality", PD.ymQuality, () -> p.ymQuality, v -> p.ymQuality = v));
                rows.add(header("platforms"));
                rows.add(toggle("full_tracks", PD.fullTracksViaYoutube, () -> p.fullTracksViaYoutube, v -> p.fullTracksViaYoutube = v));
                rows.add(choice("ytdlp", PD.ytDlp, () -> p.ytDlp, v -> { p.ytDlp = v; p.save(); dev.musicplayer.provider.YtDlp.updateAsync(); }));
                rows.add(new ButtonRow("ytdlp_update", HudConfigScreen::ytDlpLabel, dev.musicplayer.provider.YtDlp::updateAsync, false));
                rows.add(slider("smart_every", 1, 5, 1, PD.smartShuffleEvery, () -> p.smartShuffleEvery, v -> p.smartShuffleEvery = (int) v, HudConfigScreen::num));
                if (LINUX) rows.add(choice("spotify_control", PD.spotifyControl, () -> p.spotifyControl, v -> p.spotifyControl = v));
                rows.add(header("loading"));
                rows.add(toggle("prefetch", PD.prefetch, () -> p.prefetch, v -> { p.prefetch = v; PlayerController.I.refreshPrefetch(); }));
                rows.add(slider("prefetch_count", 1, 8, 1, PD.prefetchCount, () -> p.prefetchCount,
                        v -> { p.prefetchCount = (int) v; PlayerController.I.refreshPrefetch(); }, HudConfigScreen::num));
                rows.add(toggle("disk_cache", PD.diskCache, () -> p.diskCache, v -> p.diskCache = v));
                rows.add(new ButtonRow("clear_cache", () -> T.get("btn.clear_cache", PlayerController.I.yandex.cacheMegabytes()),
                        () -> PlayerController.I.yandex.clearCache(), false));
                rows.add(button("open_folder", () -> PlayerController.I.openLocalFolder(), false));
                rows.add(toggle("discord", PD.discordPresence, () -> p.discordPresence, v -> p.discordPresence = v));
                rows.add(toggle("share_visible", PD.shareVisible, () -> p.shareVisible, v -> p.shareVisible = v));
                rows.add(toggle("share_hint", PD.shareHint, () -> p.shareHint, v -> p.shareHint = v));
                rows.add(toggle("check_updates", PD.checkUpdates, () -> p.checkUpdates, v -> p.checkUpdates = v));
                rows.add(header("lyrics_sources"));
                rows.add(toggle("online_lyrics", PD.onlineLyrics, () -> p.onlineLyrics, v -> p.onlineLyrics = v));
                rows.add(toggle("amll_lyrics", PD.amllLyrics, () -> p.amllLyrics, v -> p.amllLyrics = v));
                rows.add(toggle("kugou_lyrics", PD.kugouLyrics, () -> p.kugouLyrics, v -> { p.kugouLyrics = v; PlayerController.I.lyricsSourcesChanged(); }));
                rows.add(toggle("netease_lyrics", PD.neteaseLyrics, () -> p.neteaseLyrics, v -> { p.neteaseLyrics = v; PlayerController.I.lyricsSourcesChanged(); }));
                rows.add(toggle("qq_lyrics", PD.qqLyrics, () -> p.qqLyrics, v -> { p.qqLyrics = v; PlayerController.I.lyricsSourcesChanged(); }));
                rows.add(header("other"));
                rows.add(button("guide", () -> Game.open(new HelpScreen(this)), false));
                rows.add(button("reset_hud", () -> { HudConfig.resetToDefaults(); rebuild(); }, true));
                rows.add(button("reset_player", () -> { PlayerConfig.resetToDefaults(); rebuild(); }, true));
                rows.add(header("diagnostics"));
                long[] copiedAt = {0};
                rows.add(new ButtonRow("copy_logs",
                        () -> System.currentTimeMillis() - copiedAt[0] < 2500 ? T.get("btn.logs_copied") : T.get("btn.copy_logs", dev.musicplayer.util.Log.size()),
                        () -> { dev.musicplayer.controller.Diagnostics.copy(); copiedAt[0] = System.currentTimeMillis(); }, false));
                rows.add(note(T.get("note.logs")));
            }
            case TIPS -> {
                rows.add(note(T.get("note.tips")));
                rows.add(button("tips_open", () -> Game.open(new TipsScreen(this, null)), false));
                rows.add(header("tips_sections"));
                for (String cat : TipsScreen.CATS)
                    rows.add(new ButtonRow("tips_" + cat, () -> T.get("tips.cat." + cat), () -> Game.open(new TipsScreen(this, cat)), false));
            }
            case INFO -> {
                rows.add(note(T.get("about", MusicPlayerMod.NAME, MusicPlayerMod.AUTHORS)));
                rows.add(note(T.get("note.version", dev.musicplayer.controller.Diagnostics.modVersion())));
                rows.add(header("links"));
                rows.add(link("link_support", "https://t.me/chifir4ik"));
                rows.add(link("link_github", "https://github.com/chifir4ik/Overtone"));
                rows.add(link("link_telegram", "https://t.me/overtonemc"));
                rows.add(link("link_discord", "https://discord.gg/rw39bYdH72"));
                rows.add(link("link_helper", "https://t.me/qweowixsrealm"));
                rows.add(note(T.get("note.links")));
            }
        }
    }

    private static String pct(double v) { return Math.round(v * 100) + "%"; }
    private static String percent(double v) { return Math.round(v) + "%"; }
    private static String px(double v) { return Math.round(v) + " px"; }
    private static String num(double v) { return String.valueOf(Math.round(v)); }
    private static String seconds(double v) { return Math.round(v) + " " + T.get("unit.s"); }
    private static String ms(double v) { return (v > 0 ? "+" : "") + Math.round(v) + " " + T.get("unit.ms"); }
    private static String blocks(double v) { return String.format(Locale.ROOT, "%.1f", v); }
    private static String blocksSigned(double v) { return String.format(Locale.ROOT, "%+.1f", v); }
    private static String degrees(double v) { return Math.round(v) + "°"; }

    private String ellipsize(String text, int maxW) {
        if (maxW <= 0) return "";
        if (font.width(text) <= maxW) return text;
        String dots = "…";
        return font.plainSubstrByWidth(text, Math.max(0, maxW - font.width(dots))).stripTrailing() + dots;
    }

    private abstract class Row {
        final String id;
        final int h;
        int x, y, w;
        /** Как вернуть значение по умолчанию (кнопка «Сбросить»); null — строка ничего не хранит. */
        Runnable reset;
        /** Из какой вкладки строка (только в результатах поиска). */
        Tab tab;
        /** Название раздела, если строка — его заголовок. */
        String section;

        Row(String id, int h) { this.id = id; this.h = h; }

        abstract void draw(boolean hover);

        /** true — строка хочет получать перетаскивание. */
        boolean press(int button) { return false; }

        void drag() { }

        boolean clickable() { return true; }

        /** По каким словам строку находит поиск; пусто — не искать. */
        String words() {
            if (id == null) return "";
            String s = Language.getInstance().has("overtone.set." + id) ? T.get("set." + id) : "";
            String hint = hint();
            return hint == null ? s : s + " " + hint;
        }

        String hint() {
            return id != null && Language.getInstance().has("overtone.hint." + id) ? T.get("hint." + id) : null;
        }

        /** Название слева, по центру строки; длинное обрезается многоточием до левого края контрола. */
        void label(String text, int maxW) {
            rowSymbol(g(),id,x+1,y+(h-9)/2,th.accentInk);
            g().text(font, ellipsize(text, Math.max(0,maxW-15)), x+15, y + (h - 8) / 2, PlayerTheme.TEXT_MAIN);
        }

        boolean inside(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }
    }

    private Canvas graphics;

    private Canvas g() { return graphics; }

    private void touched() {
        if (activeTab() == Tab.WORLD) exampleStart = System.nanoTime();
    }

    private Row toggle(String id, boolean def, BooleanSupplier get, Consumer<Boolean> set) {
        Row r = new Row(id, ROW_H) {
            @Override void draw(boolean hover) {
                label(T.get("set." + id), w - 30);
                boolean on = get.getAsBoolean();
                int sx = x + w - 20, sy = y + (h - 10) / 2;
                PlayerTheme.rrect(g(), sx, sy, 20, 10, 5, on ? (hover ? th.accentHover : th.accent) : (hover ? th.hover : th.trackBg));
                PlayerTheme.rrect(g(), on ? sx + 12 : sx + 2, sy + 2, 6, 6, 2, on ? PlayerTheme.ON_ACCENT : PlayerTheme.TEXT_MAIN);
            }
            @Override boolean press(int button) { set.accept(!get.getAsBoolean()); touched(); return false; }
        };
        r.reset = () -> set.accept(def);
        return r;
    }

    private Row slider(String id, double min, double max, double step, double def,
                       DoubleSupplier get, DoubleConsumer set, DoubleFunction<String> fmt) {
        Row r = new Row(id, ROW_H) {
            private int valueW() { return Math.max(30, font.width(fmt.apply(max)) + 2); }
            private int trackW() { return Math.max(40, Math.min(110, w / 4)); }
            private int trackX() { return x + w - valueW() - 6 - trackW(); }

            @Override void draw(boolean hover) {
                double v = get.getAsDouble();
                int tw = trackW(), tx = trackX(), ty = y + h / 2;
                label(T.get("set." + id), tx - x - 8);
                boolean hot = hover || dragRow == this;
                PlayerTheme.rrect(g(), tx, ty - 1, tw, 3, 1, th.trackBg);
                double t = Math.max(0, Math.min(1, (v - min) / (max - min)));
                int fill = (int) Math.round(tw * t);
                if (fill > 0) PlayerTheme.rrect(g(), tx, ty - 1, Math.max(2, fill), 3, 1, th.accent);
                int dx = tx + (int) Math.round(tw * (def - min) / (max - min));
                g().fill(dx, ty - 3, dx + 1, ty - 1, PlayerTheme.argb(PlayerTheme.TEXT_MAIN, 90));
                int kx = Math.max(tx + 2, Math.min(tx + tw - 2, tx + fill));
                PlayerTheme.rrect(g(), kx - 2, ty - 4, 4, 9, 1, hot ? th.accentHover : PlayerTheme.TEXT_MID);
                String value = fmt.apply(v);
                g().text(font, value, x + w - font.width(value), y + (h - 8) / 2, hot ? th.accentInk : PlayerTheme.TEXT_MID);
            }
            @Override boolean press(int button) {
                if (button == 1) { set.accept(def); touched(); return false; }   // двойной клик — значение по умолчанию
                if (mouseX < trackX() - 6) return false;
                drag();
                return true;
            }
            @Override void drag() {
                double t = Math.max(0, Math.min(1, (mouseX - trackX()) / (double) trackW()));
                double v = min + Math.round((t * (max - min)) / step) * step;
                set.accept(Math.max(min, Math.min(max, v)));
                touched();
            }
        };
        r.reset = () -> set.accept(def);
        return r;
    }

    /** Одна ширина для всех кнопок справа в строках (выбор, масштаб, устройство, клавиша): столбик ровный. */
    private int choiceW(int rowW) { return Math.max(96, Math.min(140, rowW * 2 / 5)); }

    private <E extends Enum<E>> Row choice(String id, E def, Supplier<E> get, Consumer<E> set) {
        return new ChoiceRow<>(id, def, get, set);
    }

    private class ChoiceRow<E extends Enum<E>> extends Row {
        private final E def;
        private final Supplier<E> get;
        private final Consumer<E> set;

        ChoiceRow(String id, E def, Supplier<E> get, Consumer<E> set) {
            this(id,def,get,set,ROW_H);
        }
        ChoiceRow(String id, E def, Supplier<E> get, Consumer<E> set, int height) {
            super(id, height);
            this.def = def;
            this.get = get;
            this.set = set;
            reset = () -> set.accept(def);
        }
        void changed() { touched(); }
        @Override void draw(boolean hover) {
            int bw = choiceW(w);
            label(T.get("set." + id), w - bw - 8);
            int bx = x + w - bw, by = y + (h - ROW_H) / 2 + 1;
            PlayerTheme.rrect(g(), bx, by, bw, ROW_H - 2, 3, hover ? th.hover : th.trackBg);
            String v = ellipsize(HudConfig.label(get.get()), bw - (hover ? 20 : 8));
            g().text(font, v, bx + (bw - font.width(v)) / 2, y + (h - 8) / 2, PlayerTheme.TEXT_MAIN);
            if (hover) {
                int ay = by + (ROW_H - 2) / 2;
                PlayerTheme.tri(g(), bx + 4, ay, 3, 5, false, th.accent);
                PlayerTheme.tri(g(), bx + bw - 7, ay, 3, 5, true, th.accent);
            }
        }
        @Override String words() {
            StringBuilder sb = new StringBuilder(super.words());
            for (E e : def.getDeclaringClass().getEnumConstants()) sb.append(' ').append(HudConfig.label(e));
            return sb.toString();
        }
        @Override boolean press(int button) {
            // Номер кнопки мыши в этой версии игры ненадёжен: левая половина кнопки — назад, остальное — вперёд.
            int bw = choiceW(w), bx = x + w - bw;
            if (mouseX >= bx && mouseX < bx + bw / 2) set.accept(HudConfig.prev(get.get()));
            else set.accept(HudConfig.next(get.get()));
            changed();
            return false;
        }
    }

    private long exampleStart;

    private void refreshConditionalRows() {
        int scroll = first;
        rebuild();
        first = Math.min(scroll, maxFirst);
    }

    /** One normal choice control. The space between the name and the value is a live type sample. */
    private final class WorldStyleRow extends ChoiceRow<HudConfig.WorldScene> {
        private SceneText sample;
        private WorldLyricsRenderer.StandardPreview standard;
        private int fontStamp = -1;
        private long lastDraw;

        WorldStyleRow(HudConfig c) {
            super("world_style", D.worldScene, () -> c.worldScene, v -> c.worldScene = v, 29);
        }
        @Override void changed() {
            exampleStart = System.nanoTime();
            WorldLyricsRenderer.stopDemo();
            refreshConditionalRows();
        }
        @Override void draw(boolean hover) {
            super.draw(hover);
            HudConfig c = cfg();
            int left = x + 25 + font.width(T.get("set.world_style"));
            int right = x + w - choiceW(w) - 10;
            if (right - left < 40) return;
            long now = System.nanoTime();
            if (lastDraw == 0 || now - lastDraw > 500_000_000L) exampleStart = now;
            lastDraw = now;
            if (fontStamp != LyricFonts.stamp()) {
                sample = null;
                standard = null;
                fontStamp = LyricFonts.stamp();
                exampleStart = now;
            }
            long elapsed = Math.max(0, (now - exampleStart) / 1_000_000L);
            if (c.worldScene == HudConfig.WorldScene.MANUAL) {
                if (standard == null) standard = new WorldLyricsRenderer.StandardPreview(font, T.get("world.sample"));
                standard.draw(g(), c, (left + right) * .5f, y + h * .5f, right-left, h, elapsed);
                return;
            }
            if (sample == null || sample.style != c.worldScene) {
                sample = new SceneText(font, c.worldScene, new LyricLine(0, T.get("world.sample")), 2400, true);
            }
            float age = elapsed % 3450;
            float scale = Math.min(1.05f, Math.min((right - left) / sample.width, (h - 6) / sample.height));
            Canvas canvas = g();
            canvas.pushMatrix();
            canvas.translate((left + right) * .5f, y + h * .5f);
            canvas.scale(scale, scale);
            sample.paint((text, dx, dy, color, front, depth) -> {
                canvas.pushMatrix();
                if (depth > 0) {
                    float perspective = 1 / (1 + depth);
                    canvas.scale(perspective, perspective);
                }
                canvas.translate(dx, dy);
                canvas.textSeq(font, text, 0, 0, color, false);
                canvas.popMatrix();
            }, age, c.sceneTempo * .01f, Math.min(1, (3450-age)/260f), c.sceneLight * .01f, Math.min(1, c.sceneRadius * .01f),
                    c.worldShadow, false);
            canvas.popMatrix();
        }
    }

    /** Готовые цвета и в конце серый квадрат: по нему открывается палитра для своего цвета (custom = -1, пока он не выбран). */
    private Row swatches(String id, HudConfig.Accent def, int defCustom, Supplier<HudConfig.Accent> get, Consumer<HudConfig.Accent> set,
                         IntSupplier custom, IntConsumer setCustom) {
        Row r = new Row(id, ROW_H) {
            private static final int S = 9, GAP = 4;
            private final int count = HudConfig.Accent.values().length + 1;
            private int left() { return x + w - count * (S + GAP) + GAP; }
            @Override void draw(boolean hover) {
                label(T.get("set." + id), left() - x - 8);
                HudConfig.Accent cur = get.get();
                int own = custom.getAsInt();
                int sx = left(), sy = y + (h - S) / 2;
                for (HudConfig.Accent a : HudConfig.Accent.values()) {
                    if (own < 0 && a == cur) PlayerTheme.rrect(g(), sx - 2, sy - 2, S + 4, S + 4, 3, PlayerTheme.TEXT_MAIN);
                    PlayerTheme.rrect(g(), sx, sy, S, S, 2, 0xFF000000 | a.rgb);
                    sx += S + GAP;
                }
                if (own >= 0) PlayerTheme.rrect(g(), sx - 2, sy - 2, S + 4, S + 4, 3, PlayerTheme.TEXT_MAIN);
                PlayerTheme.rrect(g(), sx, sy, S, S, 2, own >= 0 ? 0xFF000000 | own : 0xFF8A8A92);
            }
            @Override boolean press(int button) {
                int i = (mouseX - left()) / (S + GAP);
                HudConfig.Accent[] all = HudConfig.Accent.values();
                if (mouseX < left() || i < 0) return false;
                if (i < all.length) { set.accept(all[i]); return false; }
                int start = custom.getAsInt() >= 0 ? custom.getAsInt() : get.get().rgb;
                Game.open(new ColorPickerScreen(HudConfigScreen.this, start, setCustom));
                return false;
            }
        };
        r.reset = () -> { set.accept(def); setCustom.accept(defCustom); };
        return r;
    }

    /** Только готовые цвета, без квадрата для своего цвета. */
    private Row plainSwatches(String id, HudConfig.Accent def, Supplier<HudConfig.Accent> get, Consumer<HudConfig.Accent> set) {
        Row r = new Row(id, ROW_H) {
            private static final int S = 9, GAP = 4;
            private final int count = HudConfig.Accent.values().length;
            private int left() { return x + w - count * (S + GAP) + GAP; }
            @Override void draw(boolean hover) {
                label(T.get("set." + id), left() - x - 8);
                HudConfig.Accent cur = get.get();
                int sx = left(), sy = y + (h - S) / 2;
                for (HudConfig.Accent a : HudConfig.Accent.values()) {
                    if (a == cur) PlayerTheme.rrect(g(), sx - 2, sy - 2, S + 4, S + 4, 3, PlayerTheme.TEXT_MAIN);
                    PlayerTheme.rrect(g(), sx, sy, S, S, 2, 0xFF000000 | a.rgb);
                    sx += S + GAP;
                }
            }
            @Override boolean press(int button) {
                int i = (mouseX - left()) / (S + GAP);
                HudConfig.Accent[] all = HudConfig.Accent.values();
                if (mouseX < left() || i < 0 || i >= all.length) return false;
                set.accept(all[i]);
                return false;
            }
        };
        r.reset = () -> set.accept(def);
        return r;
    }

    private Row anchors(String id, HudConfig.Anchor def, Supplier<HudConfig.Anchor> get, Consumer<HudConfig.Anchor> set) {
        Row r = new Row(id, 38) {
            private static final int CELL = 10, GAP = 2;
            private int left() { return x + w - (CELL * 3 + GAP * 2); }
            @Override void draw(boolean hover) {
                label(T.get("set." + id) + ": " + HudConfig.label(get.get()),left()-x-8);
                HudConfig.Anchor cur = get.get();
                for (HudConfig.Anchor a : HudConfig.Anchor.values()) {
                    int ax = left() + (a.h + 1) * (CELL + GAP), ay = y + 2 + (a.v + 1) * (CELL + GAP);
                    boolean over = mouseX >= ax && mouseX < ax + CELL && mouseY >= ay && mouseY < ay + CELL;
                    PlayerTheme.rrect(g(), ax, ay, CELL, CELL, 2, a == cur ? th.accent : over ? th.hover : th.trackBg);
                }
            }
            @Override boolean press(int button) {
                for (HudConfig.Anchor a : HudConfig.Anchor.values()) {
                    int ax = left() + (a.h + 1) * (CELL + GAP), ay = y + 2 + (a.v + 1) * (CELL + GAP);
                    if (mouseX >= ax && mouseX < ax + CELL && mouseY >= ay && mouseY < ay + CELL) { set.accept(a); break; }
                }
                return false;
            }
        };
        r.reset = () -> set.accept(def);
        return r;
    }

    private static String ytDlpLabel() {
        dev.musicplayer.provider.YtDlp.Status st = dev.musicplayer.provider.YtDlp.status();
        return switch (st) {
            case OFF -> T.get("btn.ytdlp_off");
            case UNSUPPORTED -> T.get("btn.ytdlp_unsupported");
            case CHECKING -> T.get("btn.ytdlp_checking");
            case DOWNLOADING -> T.get("btn.ytdlp_downloading");
            case READY -> T.get("btn.ytdlp_ready", dev.musicplayer.provider.YtDlp.version());
            case FAILED -> T.get("btn.ytdlp_failed", dev.musicplayer.provider.YtDlp.error());
        };
    }

    private Row header(String key) { return headerRow(T.get("section." + key), null); }

    /** Заголовок группы в результатах поиска: клик открывает вкладку. */
    private Row tabHeader(Tab t) { return headerRow(tabName(t) + " ›", () -> selectTab(t)); }

    private Row headerRow(String name, Runnable click) {
        Row r = new Row(null, 23) {
            @Override void draw(boolean hover) {
                String text = ellipsize(name.toUpperCase(Locale.ROOT), w - 28);
                g().fill(x,y+8,x+2,y+17,th.accent);
                g().text(font, text, x+7, y + 9, click != null && hover ? PlayerTheme.TEXT_MAIN : th.accentInk);
                int lx = x + font.width(text) + 14;
                g().fill(lx, y + 13, x + w, y + 14, th.line);
            }
            @Override boolean clickable() { return click != null; }
            @Override boolean press(int button) { if (click != null) click.run(); return false; }
        };
        r.section = name;
        return r;
    }

    private Row note(String text) {
        List<FormattedCharSequence> lines = font.split(Component.literal(text), cw);
        return new Row(null, lines.size() * (font.lineHeight + 1) + 8) {
            @Override void draw(boolean hover) {
                for (int i = 0; i < lines.size(); i++)
                    g().text(font, lines.get(i), x, y + 4 + i * (font.lineHeight + 1), PlayerTheme.TEXT_DIM);
            }
            @Override boolean clickable() { return false; }
        };
    }

    /** Кнопка-ссылка: открывает адрес в браузере; адрес виден в подсказке под кнопками. */
    private Row link(String id, String url) {
        return new ButtonRow(id, () -> T.get("btn." + id), () -> dev.musicplayer.util.Browser.open(url), false) {
            @Override String hint() { return url; }
        };
    }

    private Row button(String id, Runnable action, boolean confirm) {
        return new ButtonRow(id, () -> T.get("btn." + id), action, confirm);
    }

    private class ButtonRow extends Row {
        private final Supplier<String> text;
        private final Runnable action;
        private final boolean confirm;
        private boolean armed;
        private long armedAt;

        ButtonRow(String id, Supplier<String> text, Runnable action, boolean confirm) {
            super(id, ROW_H + 2);
            this.text = text; this.action = action; this.confirm = confirm;
        }

        @Override String words() { return text.get() + " " + super.words(); }

        @Override void draw(boolean hover) {
            if (armed && System.currentTimeMillis() - armedAt > 3000) armed = false;
            int bg = armed ? th.accent : hover ? th.hover : th.trackBg;
            PlayerTheme.rrect(g(), x, y + 2, w, h - 4, 3, bg);
            String t = ellipsize(armed ? T.get("btn.confirm") : text.get(), w - 12);
            g().text(font, t, x + (w - font.width(t)) / 2, y + (h - 8) / 2, armed ? PlayerTheme.ON_ACCENT : PlayerTheme.TEXT_MAIN);
        }

        @Override boolean press(int button) {
            if (confirm && !armed) { armed = true; armedAt = System.currentTimeMillis(); return false; }
            armed = false;
            action.run();
            return false;
        }
    }

    /** Масштаб окон мода: по клику перебирает «как в игре», ×1, ×2… до самого крупного, что влезает в монитор. */
    private final class ScaleRow extends Row {
        ScaleRow() { super("ui_scale", ROW_H); reset = () -> pcfg().uiScale = 0; }

        @Override void draw(boolean hover) {
            int bw = choiceW(w);
            label(T.get("set.ui_scale"), w - bw - 8);
            int bx = x + w - bw, by = y + 1;
            PlayerTheme.rrect(g(), bx, by, bw, h - 2, 3, hover ? th.hover : th.trackBg);
            int v = pcfg().uiScale;
            String t = ellipsize(v == 0 ? T.get("ui_scale.auto") : "×" + v, bw - 8);
            g().text(font, t, bx + (bw - font.width(t)) / 2, y + (h - 8) / 2, PlayerTheme.TEXT_MAIN);
        }

        @Override boolean press(int button) {
            int v = pcfg().uiScale + 1;
            apply(v > GuiFit.maxScale() ? 0 : v);
            return false;
        }

        private void apply(int v) {
            pcfg().uiScale = v;
            pcfg().save();
            GuiFit.fit(HudConfigScreen.this, 456, 316);
            rebuild();
        }
    }

    /** Устройство Java Sound. С OpenAL звук идёт туда же, куда и звуки игры: устройство выбирается в настройках звука Minecraft. */
    private final class DeviceRow extends Row {
        DeviceRow() { super("audio_device", ROW_H); }

        private boolean openal() { return pcfg().audioBackend == PlayerConfig.AudioBackend.OPENAL; }

        @Override String hint() { return T.get(openal() ? "hint.audio_device_openal" : "hint.audio_device"); }

        @Override void draw(boolean hover) {
            int bw = choiceW(w);
            label(T.get("set.audio_device"), w - bw - 8);
            int bx = x + w - bw, by = y + 1;
            boolean off = openal();
            PlayerTheme.rrect(g(), bx, by, bw, h - 2, 3, !off && hover ? th.hover : th.trackBg);
            String d = pcfg().audioDevice == null ? "" : pcfg().audioDevice;
            String v = ellipsize(off ? T.get("audio_device.game") : d.isEmpty() ? T.get("audio_device.auto") : d, bw - 8);
            g().text(font, v, bx + (bw - font.width(v)) / 2, y + (h - 8) / 2, off ? PlayerTheme.TEXT_DIM : PlayerTheme.TEXT_MAIN);
        }

        @Override boolean press(int button) {
            if (openal()) return false;
            PlayerConfig p = pcfg();
            List<String> all = new ArrayList<>();
            all.add("");
            all.addAll(Mp3Player.outputDevices());
            int i = all.indexOf(p.audioDevice == null ? "" : p.audioDevice);
            p.audioDevice = all.get((i + 1) % all.size());
            PlayerController.I.reopenAudio();
            return false;
        }

        { reset = () -> pcfg().audioDevice = ""; }
    }

    private final class KeyRow extends Row {
        private final Hotkeys.Action action;

        KeyRow(Hotkeys.Action action) { super("key", ROW_H); this.action = action; }

        @Override String hint() { return T.get("hint.key"); }

        @Override String words() { return action.label() + " " + Hotkeys.keyName(action); }

        @Override void draw(boolean hover) {
            int pillW = choiceW(w);
            label(action.label(), w - pillW - 8);
            int sx = x + w - pillW, sy = y + 1;
            boolean on = listening == action;
            if (on) PlayerTheme.rrect(g(), sx - 1, sy - 1, pillW + 2, h, 4, th.accent);
            PlayerTheme.rrect(g(), sx, sy, pillW, h - 2, 3, on ? th.fieldBg : hover ? th.hover : th.trackBg);
            String v = ellipsize(on ? T.get("keys.press") : Hotkeys.keyName(action), pillW - 8);
            int color = on ? th.accentInk : Hotkeys.isDefault(action) ? PlayerTheme.TEXT_MAIN : th.accentInk;
            g().text(font, v, sx + (pillW - font.width(v)) / 2, y + (h - 8) / 2, color);
        }

        @Override boolean press(int button) {
            if (button == 1) { Hotkeys.reset(action); listening = null; return false; }   // двойной клик — клавиша по умолчанию
            listening = action;
            return false;
        }
    }

    private final class PreviewRow extends Row {
        PreviewRow() { super("preview", 70); }

        @Override void draw(boolean hover) { PlayerTheme.miniPreview(g(), font, x, y + 4, w, 62); }

        @Override boolean clickable() { return false; }
    }

    private boolean in(int[] r, double mx, double my) { return r[2] > 0 && mx >= r[0] && mx < r[0] + r[2] && my >= r[1] && my < r[1] + r[3]; }

    @Override
    protected boolean onClick(double ex, double ey, int rawButton, boolean doubleClick) {
        mouseX = (int) ex;
        mouseY = (int) ey;
        if (Slots.hit(mouseX, mouseY)) { Slots.spin(); return true; }
        snow.press(true);
        // Номер кнопки из события не используем (в этой версии левая кнопка приходит как 1).
        // «Альтернативное» действие (сброс ползунка) — двойной клик.
        int button = doubleClick ? 1 : 0;
        if (listening != null) { listening = null; return true; }

        if (in(backBtn, mouseX, mouseY)) { onClose(); return true; }
        if (in(editorBtn, mouseX, mouseY)) { openEditor(); return true; }
        if (in(resetBtn, mouseX, mouseY)) { pressReset(); return true; }
        // буква, которую назначают клавишей, не должна попасть ещё и в поле поиска
        if (!(mouseX >= searchX && mouseX < searchX + searchW && mouseY >= py + 3 && mouseY < py + 19)) setFocused(null);
        Tab[] tabs = Tab.values();
        for (int i = 0; i < tabs.length; i++) {
            if (in(tabRects[i], mouseX, mouseY)) { selectTab(tabs[i]); return true; }
        }
        int bx = cx + cw + 2;
        if (maxFirst > 0 && mouseX >= bx - 1 && mouseX < bx + BAR_W + 3 && mouseY >= bodyTop && mouseY < bodyBottom) {
            dragBar = true;
            scrollToMouse();
            return true;
        }
        for (Row r : shown) {
            if (!r.inside(mouseX, mouseY)) continue;
            foundTab = r.tab;
            if (r.press(button)) dragRow = r;
            return true;
        }
        return super.onClick(ex, ey, rawButton, doubleClick);
    }

    @Override
    protected boolean onDrag(double ex, double ey, int button, double dragX, double dragY) {
        mouseX = (int) ex;
        mouseY = (int) ey;
        if (dragBar) { scrollToMouse(); return true; }
        if (dragRow != null) { dragRow.drag(); return true; }
        return super.onDrag(ex, ey, button, dragX, dragY);
    }

    @Override
    protected boolean onRelease(double ex, double ey, int button) {
        snow.press(false);
        mouseX = (int) ex;
        mouseY = (int) ey;
        boolean was = dragRow != null || dragBar;
        if (dragRow != null) touched();
        dragRow = null;
        dragBar = false;
        return was || super.onRelease(ex, ey, button);
    }

    private void scrollToMouse() {
        double t = (mouseY - bodyTop) / (double) (bodyBottom - bodyTop);
        first = Math.max(0, Math.min(maxFirst, (int) Math.round(t * maxFirst)));
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (mx >= px && mx < px + pw && my >= bodyTop && my < bodyBottom) {
            first = Math.max(0, Math.min(maxFirst, first + (sy < 0 ? 1 : -1)));
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override
    protected boolean onKey(KeyInput event) {
        int k = event.key();
        if (listening != null) {
            Hotkeys.Action a = listening;
            listening = null;
            if (k != Keys.ESCAPE) Hotkeys.setKey(a, (k == Keys.DELETE || k == Keys.BACKSPACE) ? -1 : k);   // Esc — отмена, Delete/Backspace — снять
            return true;
        }
        // Enter/Space не должны «нажимать» невидимую кнопку, оставшуюся в фокусе после клика.
        if (k == Keys.SPACE || k == Keys.ENTER || k == Keys.KP_ENTER) return false;
        if (k == Keys.ESCAPE && searching()) { search.setValue(""); return true; }   // первый Esc очищает поиск, второй закрывает окно
        return super.onKey(event);
    }

    @Override
    protected void draw(Canvas g, int mx, int my, float delta) {
        mouseX = mx; mouseY = my;
        graphics = g;
        th = PlayerTheme.current();
        drawPreview(g);
        drawPanel(g);
        syncHits();
        if (!transitioning()) drawWidgets(g, mx, my, delta);
    }

    private void drawPreview(Canvas g) {
        Tab tab = activeTab();
        if (tab == Tab.WORLD) return;   // текст летает в самом мире за этим экраном
        if (tab == Tab.VOLUME) { VolumeRenderer.render(g, true); return; }
        if (tab == Tab.VISUALIZER) { VisualizerRenderer.render(g, true); return; }
        if (tab == Tab.WIDGET || tab == Tab.LYRICS) {
            WidgetRenderer.render(g, true);
            LyricsRenderer.render(g, true);
        }
    }

    private final SnowFx snow = SnowFx.settings();
    private long snowNs;

    private void drawPanel(Canvas g) {
        th.window(g, px, py, pw, ph);
        th.content(g, cx - 5, bodyTop - 4, cw + BAR_W + 12, bodyBottom - bodyTop + 7);
        boolean snowing = PlayerConfig.get().snowOn() && !transitioning();
        if (snowing) {
            long now = System.nanoTime();
            float dt = snowNs == 0 ? 0.016f : Math.min(0.1f, (now - snowNs) / 1e9f);
            snowNs = now;
            snow.shelf(Slots.shelf());
            snow.update(dt, px, py, pw, ph, mouseX, mouseY, snow.pressed(), PlayerConfig.get().snowPlay);
            snow.drawFlakes(g::rect);
        } else {
            snowNs = 0;
        }
        g.text(font, ellipsize("⚙ " + T.get("settings"), searchX - px - PAD - 6), px + PAD, py + 7, th.title);
        PlayerTheme.rrect(g, searchX - 1, py + 3, searchW + 2, 16, 4, search != null && search.isFocused() ? th.accent : th.trackBg);
        PlayerTheme.rrect(g, searchX, py + 4, searchW, 14, 3, th.fieldBg);
        drawTabs(g);
        drawRows(g);
        drawFooter(g);
        if (snowing) snow.drawGround(new SnowPaint(g), th.accent);
    }

    private void drawTabs(Canvas g) {
        Tab[] tabs = Tab.values();
        for (int i = 0; i < tabs.length; i++) {
            int[] r = tabRects[i];
            boolean active = tabs[i] == tab && !searching();
            boolean hover = in(r, mouseX, mouseY);
            int bg = active ? (hover ? th.accentHover : th.accent) : hover ? th.hover : th.trackBg;
            PlayerTheme.rrect(g, r[0], r[1], r[2], r[3], 3, bg);
            String name = ellipsize(tabName(tabs[i]),r[2]-17);
            int fg=active?PlayerTheme.ON_ACCENT:hover?PlayerTheme.TEXT_MAIN:PlayerTheme.TEXT_MID;
            int start=r[0]+Math.max(2,(r[2]-12-font.width(name))/2);
            drawSymbol(g,tabs[i],start,r[1]+(r[3]-9)/2,active?fg:th.accentInk);
            g.text(font,name,start+12,r[1]+(r[3]-8)/2,fg);
        }
    }

    private static void rowSymbol(Canvas g,String id,int x,int y,int color) {
        String key=id==null?"":id;
        int[] bits=switch(key){
            case "widget_enabled" -> new int[]{511,257,381,257,325,341,325,257,511};
            case "layout","style","volume_style" -> new int[]{511,273,273,273,287,273,273,273,511};
            case "show_mode","show_cover","hide_with_gui" -> new int[]{0,0,124,130,273,130,124,0,0};
            case "show_on_start" -> new int[]{128,192,224,240,248,240,224,192,128};
            case "show_on_end" -> new int[]{0,254,254,254,254,254,254,254,0};
            case "accent","wave_color","world_color","custom_bg" -> new int[]{56,198,325,273,385,146,68,36,24};
            case "scale","ui_scale","window_scale","cover_size" -> new int[]{7,3,5,8,16,32,320,384,448};
            case "background","opacity","dim","tint" -> new int[]{511,341,427,341,427,341,427,341,511};
            case "cover","cover_art" -> new int[]{511,257,321,257,265,341,419,257,511};
            case "time","seconds","fade_seconds" -> new int[]{124,146,273,273,285,257,257,130,124};
            case "position","offset_x","offset_y","anchor" -> new int[]{16,56,16,146,511,146,16,56,16};
            case "crossfade" -> new int[]{0,385,66,36,24,36,66,385,0};
            case "translate_lyrics","translator" -> new int[]{124,146,297,511,297,511,297,146,124};
            case "local_stats" -> new int[]{0,1,1,17,17,81,81,0,511};
            case "music_notes","word_karaoke","smooth_lyrics" -> new int[]{63,33,33,33,33,231,231,198,0};
            default -> null;
        };
        if(bits!=null){paintBits(g,bits,x,y,color);return;}
        Tab symbol=key.contains("color") || key.contains("accent")?Tab.VISUALIZER:
                key.contains("volume") || key.contains("sound")?Tab.VOLUME:
                key.contains("equalizer") || key.startsWith("band") || key.startsWith("viz")?Tab.SOUND:
                key.contains("lyric") || key.contains("font")?Tab.LYRICS:
                key.startsWith("world")?Tab.WORLD:key.startsWith("cinema")?Tab.CINEMA:
                key.equals("key")?Tab.KEYS:key.startsWith("ym")?Tab.PLAYER:Tab.GENERAL;
        drawSymbol(g,symbol,x,y,color);
    }

    private static void drawSymbol(Canvas g,Tab tab,int x,int y,int color) {
        int[] bits=switch(tab) {
            case WIDGET -> new int[]{0,511,257,381,257,365,257,511,0};
            case LYRICS -> new int[]{30,18,18,18,114,246,236,96,0};
            case WORLD -> new int[]{56,198,325,325,511,325,325,198,56};
            case VOLUME -> new int[]{0,34,101,229,485,229,101,34,0};
            case SOUND -> new int[]{68,84,340,341,341,341,85,81,16};
            case VISUALIZER -> new int[]{0,16,20,84,341,341,84,16,0};
            case CINEMA -> new int[]{0,0,504,267,271,267,504,0,0};
            case PLAYER -> new int[]{128,192,224,240,248,240,224,192,128};
            case KEYS -> new int[]{0,511,257,341,257,381,257,511,0};
            case GENERAL -> new int[]{68,68,511,68,16,511,16,68,68};
            case TIPS -> new int[]{56,68,130,130,68,40,56,0,56};
            case INFO -> new int[]{16,16,0,48,16,16,16,16,56};
        };
        paintBits(g,bits,x,y,color);
    }
    private static void paintBits(Canvas g,int[] bits,int x,int y,int color){
        for(int row=0;row<9;row++)for(int col=0;col<9;col++)
            if((bits[row]&(256>>col))!=0)g.fill(x+col,y+row,x+col+1,y+row+1,color);
    }

    private void drawRows(Canvas g) {
        shown.clear();
        int y = bodyTop;
        for (int i = first; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (y + r.h > bodyBottom) break;
            r.x = cx; r.y = y; r.w = cw;
            shown.add(r);
            r.draw(r.clickable() && (r.inside(mouseX, mouseY) && dragRow == null || dragRow == r));
            y += r.h;
        }
        if (maxFirst <= 0) return;
        int bx = cx + cw + 2 + 2, top = bodyTop, trackH = bodyBottom - bodyTop;
        PlayerTheme.rrect(g, bx, top, BAR_W, trackH, 1, th.fieldBg);
        int thumbH = Math.max(14, trackH * shown.size() / Math.max(1, rows.size()));
        int thumbY = top + (trackH - thumbH) * first / maxFirst;
        PlayerTheme.rrect(g, bx, thumbY, BAR_W, thumbH, 1, dragBar ? th.accentHover : th.accent);
    }

    private int footerW;

    private void footerButton(Canvas g, int[] rect, int x, int y, String text, boolean accent) {
        int w = footerW;
        rect[0] = x; rect[1] = y; rect[2] = w; rect[3] = 15;
        boolean hover = in(rect, mouseX, mouseY);
        int bg = accent ? (hover ? th.accentHover : th.accent) : hover ? th.hover : th.trackBg;
        PlayerTheme.rrect(g, x, y, w, 15, 3, bg);
        String fit = ellipsize(text, w - 4);
        g.text(font, fit, x + (w - font.width(fit)) / 2, y + 4, accent ? PlayerTheme.ON_ACCENT : PlayerTheme.TEXT_MAIN);
    }

    private void drawFooter(Canvas g) {
        int fy = py + ph - FOOTER_H + 4;
        if (resetArmed && System.currentTimeMillis() - resetArmedAt > 3000) resetArmed = false;
        String back = "‹ " + T.get("btn.back");
        String editor = T.get("btn.hud_editor");
        String reset = T.get(resetArmed ? "btn.reset_sure" : "btn.reset_tab");
        // три кнопки одной ширины — по самой длинной подписи, но так, чтобы все три влезли в окно: раньше длинное
        // «Нажмите ещё раз для подтверждения» раздувало кнопки, «Редактор HUD» ложился на «Назад» и не нажимался
        footerW = Math.max(Math.max(font.width(back), font.width(editor)),
                Math.max(font.width(T.get("btn.reset_tab")), font.width(T.get("btn.reset_sure")))) + 16;
        footerW = Math.min(footerW, (pw - PAD * 2 - 10) / 3);
        footerButton(g, backBtn, px + PAD, fy, back, false);
        int right = px + pw - PAD - footerW;
        if (searching()) resetBtn[2] = 0;   // сбрасывается вкладка целиком, в результатах поиска это ни к чему
        else { footerButton(g, resetBtn, right, fy, reset, resetArmed); right -= 5 + footerW; }
        footerButton(g, editorBtn, right, fy, editor, false);

        // Keep the entire hint above or below the hovered control.
        String text = null;
        for (Row r : shown) if (r.inside(mouseX, mouseY) && r.hint() != null) { text = r.hint(); break; }
        if (text == null && in(resetBtn, mouseX, mouseY)) text = T.get("hint.reset_tab");
        if (text == null && in(editorBtn, mouseX, mouseY)) text = T.get("hint.hud_editor");
        if (text != null) {
            int limit = Math.min(pw - 24, width - 24);
            int wrap = Math.min(limit, Math.max(180, Math.min(330, font.width(text))));
            List<FormattedCharSequence> lines = font.split(Component.literal(text), wrap);
            int line = font.lineHeight + 2;
            if (lines.size()*line + 24 > Math.max(mouseY,height-mouseY))
                lines = font.split(Component.literal(text), limit);
            int boxW = 16;
            for (var row : lines) boxW = Math.max(boxW,font.width(row)+16);
            int boxH = 10 + line*lines.size();
            int x = Math.max(4,Math.min(width-boxW-4,mouseX+10));
            int y = mouseY+14+boxH <= height-4 ? mouseY+14 : Math.max(4,mouseY-boxH-12);
            Shapes.fill(g,x,y,boxW,boxH,4,0xFF000000 | th.panelTop);
            Shapes.ring(g,x,y,boxW,boxH,4,th.accent);
            for (int i=0;i<lines.size();i++) g.text(font,lines.get(i),x+8,y+6+i*line,PlayerTheme.TEXT_MAIN);
        }
    }

    private static String flat(FormattedCharSequence seq) {
        StringBuilder sb = new StringBuilder();
        seq.accept((index, style, cp) -> { sb.appendCodePoint(cp); return true; });
        return sb.toString();
    }

    @Override
    public void removed() {
        OPEN = false;   // при переходе в редактор его init() включит флаг снова
        cfg().settingsTab = tab;
        cfg().save();
        pcfg().save();
        SnowStore.save();
        super.removed();
    }

    @Override
    public void onClose() {
        closeAnimated(() -> Game.open(parent));
    }

    @Override
    protected boolean animated() { return true; }

    @Override
    public boolean isPauseScreen() { return parent != null && parent.isPauseScreen(); }
}
