package dev.musicplayer.config;

import dev.musicplayer.Env;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Настройки окна плеера и горячих клавиш: config/musicplayer-player.json. */
public final class PlayerConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static PlayerConfig instance;

    public boolean syncAccent = true;
    /** Свой цвет кнопки «Моя волна»; выключено — переливающаяся палитра по умолчанию. */
    public enum YmQuality { HQ, LOSSLESS, NQ }
    public enum YmMood { ALL, FUN, ACTIVE, CALM, SAD }
    public enum YmMix { DEFAULT, FAVORITE, POPULAR, DISCOVER }
    public enum YmLanguage { ANY, RUSSIAN, NOT_RUSSIAN, WITHOUT_WORDS }
    public volatile YmQuality ymQuality = YmQuality.HQ;
    public YmMood ymMood = YmMood.ALL;
    public YmMix ymMix = YmMix.DEFAULT;
    public YmLanguage ymLanguage = YmLanguage.ANY;
    public boolean ymTune, ymRemote, ymAdaptive;
    public String ymDevice = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    public boolean waveCustom = false;
    public HudConfig.Accent waveAccent = HudConfig.Accent.RASPBERRY;
    public HudConfig.Accent accent = HudConfig.Accent.RASPBERRY;
    /** Свой цвет акцента окна плеера (RGB). -1 — используется {@link #accent}. */
    public int customAccent = -1;
    /** 0..3 — сколько акцента подмешано в цвет фона (0 / 5 / 10 / 15 %). */
    public int tint = 1;
    /** Непрозрачность фона окон плеера, настроек и обучения, %. */
    public int windowOpacity = 100;
    /** Затемнение игры за окном плеера, %. */
    public int dim = 45;
    public int cornerRadius = 4;
    public enum WindowAnim { ZOOM, SLIDE, POP, UNFOLD, OFF }
    public WindowAnim windowAnim = WindowAnim.ZOOM;
    /** Снег в окнах: по сезону (1 декабря, 15 января), всегда или выключен. */
    public enum SnowMode { SEASON, ALWAYS, OFF }
    public SnowMode snowMode = SnowMode.SEASON;
    /** Можно ли возиться со снегом мышью: смахивать, скатывать в комья, лепить снеговиков. */
    public boolean snowPlay = true;
    /** Масштаб окон мода (плеер, настройки, редакторы): 0 — как в игре (но не больше, чем помещается), 1..6 — свой. */
    public int uiScale = 0;
    /**
     * Оформление мода: окна (плеер, настройки, редакторы, подсказки) и виджеты на экране. У каждого стиля свой
     * цвет акцента, он ставится при выборе стиля, но его можно поменять.
     */
    public enum Style {
        CLASSIC(-1), GLASS(0x0A84FF), CYBER(0xFCEE0A), SOVIET(0xC8231B), AERO(0x3A8CFF), RAIN(0x7FB8C6), CHERRY(0xF28CC8),
        VK(0x4A76A8), CASINO(0xF4C430), PROGRAM(0x36AC69), CRT(0x67C592), GLOOM(0x9AA8D8), SUNSET(0xFF63EF), WEB(0x6A7BFF),
        GRAVE(0xA8B2C0), PUMPCAT(0xFF8A00), MONSTER(0x2AFF00), WINTER(0xFFAC07), FOREST(0x4FC2B4), GTA(0xFF2C9C), CUSTOM(-1);
        /** Акцент, который ставится при выборе стиля; -1 — не менять. */
        public final int accent;
        Style(int accent) { this.accent = accent; }
    }
    public Style style = Style.CLASSIC;
    /** Стиль рисует и фон виджетов на экране (карточка трека, громкость, визуализатор). */
    public boolean styleHud = true;
    /** Своя картинка фона: имя файла в config/musicplayer-bg (стиль CUSTOM). */
    public String customBg = "";
    /** Раз за запуск спрашивать CurseForge, не вышла ли новая версия. */
    public boolean checkUpdates = true;
    /** Размер окна, % от базового (560 x 330); на маленьких экранах окно всё равно не выходит за край. */
    public int windowScale = 100;
    /** Сторона обложки в окне, px. */
    public int coverPx = 80;
    public boolean showCover = true;
    public boolean showLyrics = true;
    public boolean accentText = true;

    /** Искать тексты в LRCLIB (название, исполнитель и длительность трека уходят на lrclib.net). */
    public boolean onlineLyrics = true;

    /** Пословные тексты из AMLL TTML DB (раз в несколько дней скачивается индекс с GitHub). */
    public boolean amllLyrics = true;

    /** KuGou, NetEase, QQ Music: неофициальные API китайских сервисов, по умолчанию включены (отключаются в «Общих»). */
    public boolean kugouLyrics = true;
    public boolean neteaseLyrics = true;
    public boolean qqLyrics = true;

    public boolean discordPresence = true;
    /** Значок в табе у других игроков с Overtone и возможность позвать тебя в «наушник». */
    public boolean shareVisible = true;
    /** Подсказка у прицела «зажми ... — поделиться наушником». */
    public boolean shareHint = true;

    /** Шрифт текста песен: пусто — обычный шрифт игры (его меняют ресурспаками), иначе id из каталога шрифтов. */
    public String lyricFont = "";
    public float lyricFontSize = 10f;
    public float lyricFontOversample = 4f;
    public float lyricFontShiftX = 0f;
    public float lyricFontShiftY = 0f;

    public boolean prefetch = true;
    public int prefetchCount = 4;
    public volatile boolean crossfade, equalizer, normalize, translateLyrics;
    public enum Translator { MYMEMORY, GOOGLE, LOCAL }
    public volatile Translator translator=Translator.MYMEMORY;
    public boolean musicNotes = true, smoothLyrics = true, localStats = true;
    public int fadeSeconds = 5;
    public volatile int[] eqDb = new int[10];

    public void setBand(int i,int db) {
        int[] values=eqDb.clone();
        values[i]=Math.max(-12,Math.min(12,db));
        eqDb=values;
    }
    public boolean diskCache = true;

    /**
     * Громкость музыки = ползунок мода × «Основная» × «Музыка» из настроек звука Minecraft.
     * По умолчанию выключено: иначе ползунки ванильной музыки приглушают плеер, а он должен играть сам по себе.
     */
    public boolean useGameVolume = false;

    /**
     * Куда выводить звук: AUTO — Java Sound, а если его нет (Android-лаунчеры), OpenAL игры; JAVA_SOUND — только Java Sound
     * (можно выбрать устройство); OPENAL — через OpenAL самой игры, на то же устройство, что и звуки Minecraft.
     */
    public enum AudioBackend { AUTO, JAVA_SOUND, OPENAL }
    public AudioBackend audioBackend = AudioBackend.AUTO;

    /** Apple Music и Deezer: полные треки ищутся на YouTube Music, иначе играют 30-секундные отрывки площадки. */
    public boolean fullTracksViaYoutube = true;
    /**
     * yt-dlp для звука YouTube: мод сам скачивает его с GitHub и обновляет при каждом запуске (ночные сборки выходят
     * каждый день и быстрее чинят YouTube). OFF — только встроенные клиенты.
     */
    public enum YtDlpMode { OFF, STABLE, NIGHTLY }
    public YtDlpMode ytDlp = YtDlpMode.NIGHTLY;

    /**
     * Как управлять Spotify на Linux: APP — через само приложение по D-Bus (MPRIS), как раньше; WEB_API — через Web API,
     * как на Windows и macOS: тогда трек запускается внутри «Любимых» или плейлиста, а приложение не открывает альбом.
     */
    public enum SpotifyControl { APP, WEB_API }
    public SpotifyControl spotifyControl = SpotifyControl.APP;

    /** Smart Shuffle в Spotify: после скольких своих треков вставлять один похожий (рекомендованный). */
    public int smartShuffleEvery = 2;

    /** Имя устройства вывода Java Sound. Пусто — системное по умолчанию (оно не всегда совпадает с тем, что выбрано в Minecraft). */
    public String audioDevice = "";
    public boolean duckWhenInactive = false;

    /**
     * УСТАРЕЛО: клавиши раньше хранились здесь. Теперь источник правды — KeyMapping (options.txt);
     * поле читается один раз для переноса (Hotkeys.migrateLegacy) и очищается.
     */
    public int keysVersion;

    /** Версия схемы настроек: 0 — файл от старых версий (там «Учитывать громкость игры» было включено по умолчанию). */
    public int settingsVersion;
    public Map<String, Integer> keys = new LinkedHashMap<>();

    public int accentRgb() {
        if (syncAccent) return HudConfig.get().accentRgb();
        return customAccent >= 0 ? customAccent : accent.rgb;
    }

    public static PlayerConfig get() {
        if (instance == null) instance = load();
        return instance;
    }

    public static void resetToDefaults() {
        instance = new PlayerConfig();
        instance.save();
    }

    public static final PlayerConfig DEFAULTS = new PlayerConfig();

    private static Path path() { return Env.configDir().resolve("musicplayer-player.json"); }

    private static PlayerConfig load() {
        PlayerConfig c = null;
        try {
            Path p = path();
            if (Files.exists(p)) {
                var raw=com.google.gson.JsonParser.parseString(Files.readString(p,StandardCharsets.UTF_8)).getAsJsonObject();
                c=GSON.fromJson(raw,PlayerConfig.class);
                if (!raw.has("translator")) {
                    if (raw.has("localTranslation") && raw.get("localTranslation").getAsBoolean()) c.translator=Translator.LOCAL;
                    else if (c.translateLyrics) c.translator=Translator.GOOGLE;
                }
            }
        } catch (Exception ignored) {}
        if (c == null) c = new PlayerConfig();
        c.sanitize();
        return c;
    }

    private void sanitize() {
        PlayerConfig d = new PlayerConfig();
        if (translator==null) {translator=Translator.MYMEMORY;translateLyrics=false;}
        if (accent == null) accent = d.accent;
        if (ymQuality == null) ymQuality = d.ymQuality;
        if (ymMood == null) ymMood = d.ymMood;
        if (ymMix == null) ymMix = d.ymMix;
        if (ymLanguage == null) ymLanguage = d.ymLanguage;
        if (ymDevice == null || ymDevice.isBlank()) ymDevice = d.ymDevice;
        if (waveAccent == null) waveAccent = d.waveAccent;
        if (customAccent < 0 || customAccent > 0xFFFFFF) customAccent = -1;
        if (audioDevice == null) audioDevice = "";
        if (audioBackend == null) audioBackend = AudioBackend.AUTO;
        if (spotifyControl == null) spotifyControl = SpotifyControl.APP;
        if (ytDlp == null) ytDlp = YtDlpMode.NIGHTLY;
        smartShuffleEvery = Math.max(1, Math.min(5, smartShuffleEvery));
        if (windowAnim == null) windowAnim = d.windowAnim;
        if (snowMode == null) snowMode = SnowMode.SEASON;
        if (style == null) style = Style.CLASSIC;
        if (customBg == null || customBg.contains("/") || customBg.contains("\\")) customBg = "";
        uiScale = Math.max(0, Math.min(6, uiScale));
        if (settingsVersion < 1) {            // одноразовый перенос: старое значение по умолчанию (true) больше не навязываем
            useGameVolume = false;
            settingsVersion = 1;
        }
        if (keys == null) keys = new LinkedHashMap<>();
        windowScale = Math.max(70, Math.min(150, windowScale));
        coverPx = Math.max(40, Math.min(140, coverPx));
        tint = Math.max(0, Math.min(3, tint));
        dim = Math.max(0, Math.min(100, dim));
        windowOpacity = Math.max(20, Math.min(100, windowOpacity));
        fadeSeconds=Math.max(1,Math.min(12,fadeSeconds));
        if(eqDb==null || eqDb.length!=10) eqDb=new int[10];
        for(int i=0;i<10;i++) setBand(i,eqDb[i]);
        prefetchCount = Math.max(1, Math.min(8, prefetchCount));
        cornerRadius = Math.max(0, Math.min(16, cornerRadius));
        if (lyricFont == null) lyricFont = "";
        lyricFontSize = Math.max(4f, Math.min(32f, lyricFontSize));
        lyricFontOversample = Math.max(1f, Math.min(8f, lyricFontOversample));
        lyricFontShiftX = Math.max(-8f, Math.min(8f, lyricFontShiftX));
        lyricFontShiftY = Math.max(-8f, Math.min(8f, lyricFontShiftY));
    }

    public synchronized void save() {
        try {
            Path p = path();
            ConfigFile.write(p, GSON.toJson(this));
        } catch (Exception e) {
            dev.musicplayer.MusicPlayerMod.LOGGER.warn("Could not save PlayerConfig", e);
        }
    }

    /** Идёт ли сейчас снег: режим «по сезону» включает его с 1 декабря по 15 января. */
    public boolean snowOn() {
        if (snowMode == SnowMode.OFF) return false;
        if (snowMode == SnowMode.ALWAYS) return true;
        java.time.LocalDate d = java.time.LocalDate.now();
        return d.getMonthValue() == 12 || (d.getMonthValue() == 1 && d.getDayOfMonth() <= 15);
    }
}
