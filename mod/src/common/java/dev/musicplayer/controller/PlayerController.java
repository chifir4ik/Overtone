package dev.musicplayer.controller;

import dev.musicplayer.local.LocalPlaylists;
import dev.musicplayer.util.T;
import dev.musicplayer.audio.GameVolume;
import dev.musicplayer.config.SessionState;
import dev.musicplayer.lyrics.LyricsService;
import dev.musicplayer.model.LyricLine;
import dev.musicplayer.model.MusicEntity;
import dev.musicplayer.model.Page;
import dev.musicplayer.model.Platform;
import dev.musicplayer.model.Track;
import dev.musicplayer.config.PlayerConfig;
import dev.musicplayer.model.SearchAll;
import dev.musicplayer.provider.AppleMusicProvider;
import dev.musicplayer.provider.DeezerProvider;
import dev.musicplayer.provider.LocalMusicProvider;
import dev.musicplayer.provider.MusicProvider;
import dev.musicplayer.provider.SoundCloudProvider;
import dev.musicplayer.provider.SpotifyProvider;
import dev.musicplayer.provider.YandexMusicProvider;
import dev.musicplayer.provider.YouTubeMusicProvider;
import dev.musicplayer.share.ShareClient;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Состояние плеера. Живёт, пока запущена игра: музыка продолжает играть, когда экран закрыт. */
public final class PlayerController {
    public static final PlayerController I = new PlayerController();

    public enum Repeat { OFF, ALL, ONE }

    public final YandexMusicProvider yandex = new YandexMusicProvider();
    public final LocalMusicProvider local = new LocalMusicProvider();
    public final SoundCloudProvider soundcloud = new SoundCloudProvider();
    public final SpotifyProvider spotify = new SpotifyProvider();
    public final YouTubeMusicProvider youtube = new YouTubeMusicProvider();
    /** Полные треки Apple Music и Deezer ищутся на YouTube Music, поэтому им нужен его провайдер. */
    public final AppleMusicProvider apple = new AppleMusicProvider(youtube);
    public final DeezerProvider deezer = new DeezerProvider(youtube);
    private final Map<Platform, MusicProvider> providers = new EnumMap<>(Platform.class);

    /** Площадка, открытая в плеере. null — пользователь на экране выбора. Музыка при этом играет дальше. */
    public volatile Platform platform;

    public enum Tab { TRACKS, ARTISTS, ALBUMS, PLAYLISTS, STATIONS }

    /** Вкладка поиска (на открытой странице артиста: TRACKS — популярное, ALBUMS — альбомы). */
    public volatile Tab tab = Tab.TRACKS;
    public volatile List<MusicEntity> artists = List.of();
    public volatile List<MusicEntity> albums = List.of();
    public volatile List<MusicEntity> playlists = List.of(MusicEntity.MINE);
    private final List<Page> trail = new CopyOnWriteArrayList<>();

    public volatile List<Track> results = List.of();
    public volatile int resultsVersion = 0;
    public volatile String status = "";
    public volatile Track current;
    public volatile List<LyricLine> lyrics = List.of();
    public volatile boolean lyricsLoading;
    /** Громкость, которую выставил пользователь (0..1). Реальная = она × множитель игры, см. {@link GameVolume}. */
    public volatile float volume = 0.8f;
    /** true — трек выбран (восстановлен после перезапуска или очередь кончилась), но не играет. */
    public volatile boolean idle = true;
    public volatile Repeat repeat = Repeat.OFF;
    public volatile boolean shuffle;

    /** true — играет «Моя волна»: следующие треки подгружает Яндекс, а не список. */
    public volatile boolean waveActive;
    public volatile boolean waveLoading;
    public volatile boolean waveView;
    private volatile String waveSession, waveBatch;
    private final List<Track> waveQueue = new CopyOnWriteArrayList<>();
    private final ArrayDeque<Track> waveHistory = new ArrayDeque<>();
    private volatile boolean waveFetching, waveStalled;
    /** Станция запущенной волны: «user:onyourwave» — «Моя волна», остальные — жанры, настроения и т. д. */
    public volatile String waveSeed = YandexMusicProvider.WAVE_SEED;
    public volatile List<MusicEntity> stations = List.of();
    public volatile boolean stationsLoading;
    /** Недавно сыгранные треки волны: сервер иногда присылает уже слышанное, такие треки пропускаем. */
    private final ArrayDeque<String> waveSeen = new ArrayDeque<>();
    private static final int WAVE_SEEN_MAX = 80;

    private volatile List<Track> queue = List.of();
    private volatile int index = -1;
    private final List<Track> userQueue = new CopyOnWriteArrayList<>();
    private final ArrayDeque<Integer> history = new ArrayDeque<>();   // для «назад» в режиме шафла
    /** Уже сыгранные треки, новые сверху: к ним можно вернуться из любого режима, в том числе в волне. */
    private final ArrayDeque<Track> listened = new ArrayDeque<>();
    private static final int LISTENED_MAX = 200;
    private final Random rnd = new Random();
    /** Заранее выбранные следующие треки в режиме «случайно»: нужны, чтобы знать, что скачивать наперёд. */
    private final ArrayDeque<Integer> shufflePlan = new ArrayDeque<>();
    private int prefetchTick;
    /** Smart Shuffle (Spotify): между своими треками в случайном порядке играют похожие, подобранные по текущему. */
    public volatile boolean smartShuffle;
    private final Set<String> recommended = ConcurrentHashMap.newKeySet();
    private volatile CompletableFuture<Track> nextReco;
    private volatile String recoFor;
    private int sinceReco;
    /** Откуда очередь: «Любимые» или страница плейлиста. Нужно Spotify, чтобы после трека он сам продолжал то же самое. */
    private volatile MusicEntity queueSource;
    private volatile boolean queueIsLiked;
    /** results сейчас — «Любимые» активной площадки (а не результаты поиска). */
    private volatile boolean resultsAreLiked;
    /** Результаты — это вся локальная библиотека: она обновляется сама, пока идёт индексация. */
    private volatile boolean showingLibrary;
    private int libraryVersion = -1;
    private float lastApplied = -1f;

    private PlayerController() {
        providers.put(Platform.YANDEX, yandex);
        providers.put(Platform.LOCAL, local);
        providers.put(Platform.SOUNDCLOUD, soundcloud);
        providers.put(Platform.SPOTIFY, spotify);
        providers.put(Platform.YOUTUBE, youtube);
        providers.put(Platform.APPLE, apple);
        providers.put(Platform.DEEZER, deezer);
        youtube.setReserve(List.of(local, yandex, soundcloud));   // по порядку: файл на диске, Яндекс, SoundCloud
        for (MusicProvider p : providers.values()) {
            p.onFinished(() -> {
                long revision = playbackRevision;
                onTrackEnd(p, revision);
            });
            p.onAudioError(m -> {
                dev.musicplayer.MusicPlayerMod.LOGGER.warn("Audio error ({}): {}", p.platform().id, m);
                long revision = playbackRevision;
                synchronized (this) {
                    if (p != engine() || revision != playbackRevision) return;
                    status = T.get("status.audio_error", m);
                    idle = true;
                }
            });   // idle — чтобы кнопка play пробовала снова
        }
        restoreSession();
        applyVolume(true);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { syncSession(); SessionState.saveNow(); }, "musicplayer-save"));
    }

    /** В сессии могут остаться треки площадок, которых в моде больше нет: играть их нечем. */
    private static List<Track> known(List<Track> tracks) {
        return tracks.stream().filter(PlayerController::isKnown).toList();
    }

    private static boolean isKnown(Track t) {
        return t.provider() == null || Platform.byIdOrNull(t.provider()) != null;
    }

    private void restoreSession() {
        SessionState st = SessionState.get();
        volume = st.volume;
        shuffle = st.shuffle;
        smartShuffle = st.shuffle && st.smartShuffle;
        Platform lastPlatform = Platform.byIdOrNull(st.platform);
        platform = lastPlatform != null && providers.containsKey(lastPlatform) ? lastPlatform : null;
        try { repeat = Repeat.valueOf(st.repeat); } catch (Exception e) { repeat = Repeat.OFF; }
        userQueue.addAll(known(st.queueTracks()));
        List<Track> saved = known(st.resultTracks());
        Track last = st.currentTrack();
        if (last != null && !isKnown(last)) last = null;
        results = saved;
        if (last != null) {
            current = last;
            idle = true;
            int i = 0;
            while (i < saved.size() && !last.sameRecording(saved.get(i))) i++;
            if (i < saved.size()) { queue = saved; index = i; } else { queue = List.of(last); index = 0; }
        }
    }

    private static int indexOf(List<Track> list, String id) {
        for (int i = 0; i < list.size(); i++) if (list.get(i).id() != null && list.get(i).id().equals(id)) return i;
        return -1;
    }

    private synchronized void syncSession() {
        SessionState st = SessionState.get();
        st.volume = volume;
        st.shuffle = shuffle;
        st.smartShuffle = smartShuffle;
        st.repeat = repeat.name();
        st.platform = platform == null ? null : platform.id;
        st.setTrack(current);
        st.setResults(results);
        st.setQueue(new ArrayList<>(userQueue));
    }

    private void persist() { syncSession(); SessionState.markDirty(); }

    public void tickPersist() {
        sampleWorld();
        yandex.remote.tick(this, ShareClient.I.listening());
        tickFade();
        applyVolume(false);
        ListeningStats.tick(current,!idle && current!=null && engine().isPlaying(),PlayerConfig.get().localStats);
        dev.musicplayer.lyrics.Translation.tick(lyrics);
        if (showingLibrary && platform == Platform.LOCAL && local.libraryVersion() != libraryVersion) {
            libraryVersion = local.libraryVersion();
            long revision = browseRevision;
            int version = libraryVersion;
            local.likedTracks().thenAccept(items -> Minecraft.getInstance().execute(() -> {
                if (revision == browseRevision && showingLibrary && platform == Platform.LOCAL
                        && version == local.libraryVersion()) setResults(items);
            }));
        }
        if (pagesVersion != local.libraryVersion()) refreshLocalPages();
        SessionState.flushIfDirty(2000);
        if (++prefetchTick >= 100) { prefetchTick = 0; refreshPrefetch(); }   // раз в ~5 с: повтор после сбоев, смена настроек
    }

    public boolean has(Platform p) { return providers.containsKey(p); }

    public MusicProvider provider(Platform p) { return providers.get(p); }

    public MusicProvider active() { return platform == null ? null : providers.get(platform); }

    /** Провайдер, которому принадлежит трек. Треки без метки — из Яндекс Музыки (старые сохранения). */
    public MusicProvider provider(Track t) {
        MusicProvider p = t == null ? null : providers.get(Platform.byId(t.provider()));
        return p != null ? p : yandex;
    }

    /** Тот, кто сейчас играет (или сыграл бы): позиция, пауза и громкость читаются у него. */
    public MusicProvider engine() {
        Track t = current;
        MusicProvider p = t != null ? provider(t) : active();
        return p != null ? p : yandex;
    }

    /** Выбранная площадка готова: для Яндекса это значит «вошли в аккаунт». */
    public boolean ready() {
        MusicProvider p = active();
        return p != null && p.isLoggedIn();
    }

    // Searches, library loads and page navigation share the same view. Apply only the
    // latest intent on the game thread, including a switch away and back to the same service.
    private long browseRevision;

    private <R> void browse(CompletableFuture<R> request, BiConsumer<R, Throwable> apply) {
        long revision = ++browseRevision;
        request.whenComplete((result, error) -> Minecraft.getInstance().execute(() -> {
            if (revision == browseRevision) apply.accept(result, error);
        }));
    }

    public synchronized void selectPlatform(Platform p) {
        if (p == null || !providers.containsKey(p)) return;
        boolean changed = platform != p;
        platform = p;
        if (changed) {
            if (waveLoading && !waveActive) stopWave();
            browseRevision++;
            showingLibrary = false;
            status = "";
            waveView = false;
            trail.clear();
            tab = Tab.TRACKS;
            results = List.of();
            resultsAreLiked = false;
            // раньше здесь оставались артисты и плейлисты прошлой площадки: на вкладке «Плейлисты» Spotify
            // висели плейлисты Яндекса, и клик по ним открывал чужой id
            artists = List.of();
            albums = List.of();
            MusicProvider np = providers.get(p);
            playlists = np != null && np.hasMyPlaylists() ? List.of(MusicEntity.MINE) : List.of();
            resultsVersion++;
        }
        persist();
        if (p == Platform.LOCAL) {
            local.refresh();
            if (results.isEmpty()) loadLiked();
        }
    }

    public synchronized void leavePlatform() {
        if (waveLoading && !waveActive) stopWave();
        browseRevision++;
        showingLibrary = false;
        platform = null;
        persist();
    }

    /** Файлы, перетащенные в окно плеера, всегда попадают в «Мои файлы». */
    public boolean addLocalPaths(List<Path> paths) {
        if (local.addPaths(paths) == 0) { status = T.get("status.no_audio_files"); return false; }
        selectPlatform(Platform.LOCAL);
        loadLiked();
        return true;
    }

    private volatile int pagesVersion;

    /** Открытые страницы своих плейлистов после правки или новой индексации: меняются только те, где другой список. */
    private void refreshLocalPages() {
        pagesVersion = local.libraryVersion();
        if (platform != Platform.LOCAL) return;
        for (int i = trail.size() - 1; i >= 0; i--) {
            Page old = trail.get(i), now = local.page(old.source());
            if (now == null) trail.remove(i);
            else if (!now.tracks().equals(old.tracks()) || !now.entities().equals(old.entities())) trail.set(i, now);
        }
    }

    public void createLocalPlaylist() {
        java.util.Set<String> names = new java.util.HashSet<>();
        for (LocalPlaylists.Info i : LocalPlaylists.list()) names.add(i.name());
        int n = 1;
        while (names.contains(T.get("pl.default", n))) n++;
        openLocalPlaylist(LocalPlaylists.create(T.get("pl.default", n)).id());
    }

    public void openLocalPlaylist(String id) {
        trail.clear();
        open(MusicEntity.MINE);
        if (LocalPlaylists.get(id) != null) open(new MusicEntity(MusicEntity.Kind.PLAYLIST, id, "", "", null));
    }

    public void deleteLocalPlaylist(String id) {
        LocalPlaylists.Info i = LocalPlaylists.get(id);
        if (i == null) return;
        LocalPlaylists.delete(id);
        refreshLocalPages();
        status = T.get("pl.deleted", i.name());
    }

    public void setInPlaylist(String id, List<Track> tracks, boolean in) {
        LocalPlaylists.set(id, tracks.stream().map(Track::id).toList(), in);
        refreshLocalPages();
    }

    /** Поднимает трек открытого плейлиста на строку выше. */
    public void playlistMoveUp(int i) {
        Page pg = page();
        if (pg == null || i <= 0 || i >= pg.tracks().size()) return;
        LocalPlaylists.swap(pg.source().id(), pg.tracks().get(i).id(), pg.tracks().get(i - 1).id());
        refreshLocalPages();
    }

    public void addFilesToPlaylist(List<Path> paths, String id) {
        local.addToPlaylist(paths, id).whenComplete((n, e) -> {
            status = e != null ? T.get("status.error", msg(e)) : n == 0 ? T.get("status.no_audio_files") : T.get("pl.added", n);
            pagesVersion = -1;   // страница обновится в ближайшем тике
        });
    }

    public void submitToken(String text) {
        status = T.get("status.checking_token");
        yandex.submitToken(text).whenComplete((v, e) -> status = e == null ? "" : T.get("status.login_failed", msg(e)));
    }

    /** Код для входа в Яндекс, пока его ждут; null — вход по коду не идёт. */
    public volatile YandexMusicProvider.DeviceCode yandexCode;

    public void loginYandexByCode() {
        status = T.get("status.code_getting");
        yandex.loginWithCode(code -> {
            yandexCode = code;
            status = "";
            copyToClipboard(code.userCode());
            dev.musicplayer.util.Browser.open(code.url());
        }).whenComplete((v, e) -> {
            yandexCode = null;
            if (e == null) { status = ""; return; }
            if (e instanceof java.util.concurrent.CancellationException || e.getCause() instanceof java.util.concurrent.CancellationException) return;
            status = T.get("status.login_failed", msg(e));
        });
    }

    public void cancelYandexCode() {
        yandex.cancelCodeLogin();
        yandexCode = null;
        status = "";
    }

    /** Буфер обмена трогаем только из потока игры, иначе GLFW падает. */
    public static void copyToClipboard(String text) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        mc.execute(() -> mc.keyboardHandler.setClipboard(text));
    }

    public void linkSoundCloud(String text) {
        status = T.get("status.checking_token");
        soundcloud.link(text).whenComplete((v, e) -> status = e == null ? "" : T.get("status.login_failed", msg(e)));
    }

    public void loginSpotify(String clientId) {
        status = T.get("status.sp_browser");
        spotify.login(clientId).whenComplete((v, e) -> status = e == null ? "" : T.get("status.login_failed", msg(e)));
    }

    /** Растёт, когда ссылка YouTube открылась: окно плеера по нему закрывает форму «По ссылке». */
    public volatile int youtubeOpened;

    /**
     * Ссылка YouTube: ролик сразу играет, плейлист, альбом или артист открывается страницей (а если в ссылке был и
     * трек — играет с него). save — ещё и сохранить в «Мои плейлисты».
     */
    public void openYouTubeLink(String text, boolean save) {
        status = T.get("status.opening");
        long playback = playbackRevision;
        browse(youtube.openLink(text), (o, ex) -> {
            if (playback != playbackRevision && !save) return;
            if (ex != null) { status = T.get("status.error", msg(ex)); return; }
            if (platform != Platform.YOUTUBE) selectPlatform(Platform.YOUTUBE);
            waveView = false;
            showingLibrary = false;
            tab = Tab.TRACKS;
            status = "";
            Page pg = o.page();
            MusicEntity src = pg.source();
            if (src == null) {
                trail.clear();
                resultsAreLiked = false;
                setResults(pg.tracks());
                playFrom(pg.tracks(), 0);
            } else {
                trail.add(pg);
                if (save && src.kind() != MusicEntity.Kind.ARTIST) savePlaylist(src, true);
                int from = save || o.videoId() == null ? -1 : indexOf(pg.tracks(), o.videoId());
                if (from >= 0) playFrom(pg.tracks(), from);
            }
            youtubeOpened++;
        });
    }

    public void savePlaylist(MusicEntity e, boolean save) {
        dev.musicplayer.config.SavedPlaylists.set(e, save);
        status = T.get(save ? "status.playlist_saved" : "status.playlist_removed", e.title());
    }

    public void linkDeezer(String text) {
        status = T.get("status.checking_token");
        deezer.link(text).whenComplete((v, e) -> status = e == null ? "" : T.get("status.login_failed", msg(e)));
    }

    public void openLocalFolder() {
        if (!local.openFolder()) status = T.get("status.folder_failed", dev.musicplayer.local.LocalLibrary.defaultFolder().toAbsolutePath().normalize());
    }

    public void loginSaved(dev.musicplayer.config.TokenStore.Account a) {
        if (a == null) return;
        browseRevision++;
        status = T.get("status.logging_in", a.displayName());
        yandex.submitToken(a.token()).whenComplete((v, e) -> status = e == null ? "" : T.get("status.login_failed", msg(e)));
    }

    public synchronized void logout() {
        browseRevision++;
        MusicProvider p = active();
        if (p != null && !p.platform().needsLogin) {
            // SoundCloud и Deezer играют и без аккаунта: отвязываем его, музыку не трогаем
            p.logout();
            status = "";
            persist();
            return;
        }
        if (p == null || !p.platform().needsLogin) return;
        boolean playingHere = current != null && provider(current) == p;
        p.logout();
        trail.clear();
        results = List.of();
        resultsVersion++;
        userQueue.removeIf(t -> provider(t) == p);
        if (playingHere) {
            playbackRevision++;
            lyricsRevision++;
            endFade();
            current = null;
            lyrics = List.of();
            lyricsLoading = false;
            queue = List.of();
            index = -1;
            history.clear();
            idle = true;
        }
        if (p == yandex) stopWave();
        status = "";
        persist();
    }

    public void search(String q) {
        if (q == null || q.isBlank()) return;
        waveView = false;
        MusicProvider p = active();
        if (p == null) return;
        if (YouTubeMusicProvider.isLink(q)) { openYouTubeLink(q, false); return; }
        showingLibrary = false;
        resultsAreLiked = false;
        status = T.get("status.searching");
        trail.clear();
        if (p == yandex) {
            browse(yandex.searchAll(q.trim()), (all, e) -> {
                if (e != null) { status = T.get("status.search_error", msg(e)); return; }
                artists = all.artists();
                albums = all.albums();
                playlists = all.playlists();
                setResults(all.tracks());
                tab = !all.tracks().isEmpty() ? Tab.TRACKS : !all.artists().isEmpty() ? Tab.ARTISTS
                        : !all.albums().isEmpty() ? Tab.ALBUMS : Tab.TRACKS;
                status = all.tracks().isEmpty() && all.artists().isEmpty() && all.albums().isEmpty() ? T.get("status.nothing_found") : "";
            });
            return;
        }
        if (p == spotify) {
            browse(spotify.searchAll(q.trim()), (all, e) -> {
                if (e != null) { status = T.get("status.search_error", msg(e)); return; }
                artists = List.of();
                albums = List.of();
                List<MusicEntity> pls = new java.util.ArrayList<>();
                pls.add(MusicEntity.MINE);
                pls.addAll(all.playlists());
                playlists = pls;
                setResults(all.tracks());
                tab = !all.tracks().isEmpty() || all.playlists().isEmpty() ? Tab.TRACKS : Tab.PLAYLISTS;
                status = all.tracks().isEmpty() && all.playlists().isEmpty() ? T.get("status.nothing_found") : "";
            });
            return;
        }
        if (!p.searchKinds().isEmpty()) {
            browse(p.browseSearch(q.trim()), (all, e) -> {
                if (e != null) { status = T.get("status.search_error", msg(e)); return; }
                applySearch(all);
            });
            return;
        }
        browse(p.search(q.trim()), (r, e) -> {
            if (e != null) { status = T.get("status.search_error", msg(e)); return; }
            setResults(r);
            status = r.isEmpty() ? T.get("status.nothing_found") : "";
        });
    }

    private void applySearch(SearchAll all) {
        artists = all.artists();
        albums = all.albums();
        playlists = all.playlists();
        setResults(all.tracks());
        tab = !all.tracks().isEmpty() ? Tab.TRACKS : !all.artists().isEmpty() ? Tab.ARTISTS
                : !all.albums().isEmpty() ? Tab.ALBUMS : !all.playlists().isEmpty() && !(all.playlists().size() == 1 && all.playlists().get(0).isMine()) ? Tab.PLAYLISTS : Tab.TRACKS;
        boolean onlyMine = all.playlists().stream().allMatch(MusicEntity::isMine);
        status = all.tracks().isEmpty() && all.artists().isEmpty() && all.albums().isEmpty() && onlyMine ? T.get("status.nothing_found") : "";
    }

    public void loadLiked() {
        waveView = false;
        trail.clear();
        tab = Tab.TRACKS;
        MusicProvider p = active();
        if (p == null) return;
        showingLibrary = p == local;
        libraryVersion = local.libraryVersion();
        status = T.get("status.loading");
        int version = libraryVersion;
        browse(p.likedTracks(), (r, e) -> {
            if (p == local && version != local.libraryVersion()) {
                loadLiked();
                return;
            }
            if (e != null) { status = T.get("status.error", msg(e)); return; }
            setResults(r);
            resultsAreLiked = true;
            status = r.isEmpty() ? T.get("status.empty_list", p.likedLabel()) : "";
        });
    }


    /** Открытая сейчас страница артиста, альбома или плейлиста, либо null. */
    public Page page() { return trail.isEmpty() ? null : trail.get(trail.size() - 1); }

    public void open(MusicEntity e) {
        if (e == null) return;
        MusicProvider p = active();
        if (p == null) return;
        status = T.get("status.opening");
        browse(p.open(e), (pg, ex) -> {
            if (ex != null) { status = T.get("status.error", msg(ex)); return; }
            waveView = false;
            trail.add(pg);
            tab = Tab.TRACKS;
            status = p == local || !pg.tracks().isEmpty() || !pg.entities().isEmpty() ? ""
                    : T.get(e.isMine() && p == youtube ? "status.yt_no_playlists" : "status.nothing_found");
        });
    }

    public void back() {
        browseRevision++;
        if (!trail.isEmpty()) trail.remove(trail.size() - 1);
        refreshLocalPages();   // плейлист могли переименовать
        tab = Tab.TRACKS;
    }

    public void playAll(Page pg) {
        if (pg != null && !pg.tracks().isEmpty()) playFrom(pg.tracks(), 0);
    }

    /** Клик по имени артиста в плеере: у трека хранится только имя, поэтому находим страницу поиском. */
    public void openArtistOf(Track t) {
        if (t == null || t.artist() == null || t.artist().isBlank() || !isYandex(t)) return;
        if (platform != Platform.YANDEX) selectPlatform(Platform.YANDEX);
        String name = t.artist().split(",", 2)[0].trim();
        status = T.get("status.opening");
        browse(yandex.searchAll(name), (all, ex) -> {
            if (ex != null) { status = T.get("status.error", msg(ex)); return; }
            MusicEntity best = all.artists().stream().filter(a -> a.title().equalsIgnoreCase(name)).findFirst()
                    .orElse(all.artists().isEmpty() ? null : all.artists().get(0));
            if (best == null) { status = T.get("status.nothing_found"); return; }
            open(best);
        });
    }

    public void openAlbumOf(Track t) {
        if (t == null || t.album() == null || t.album().isBlank() || !isYandex(t)) return;
        if (platform != Platform.YANDEX) selectPlatform(Platform.YANDEX);
        String album = t.album();
        status = T.get("status.opening");
        browse(yandex.searchAll(((t.artist() == null ? "" : t.artist().split(",", 2)[0]) + " " + album).trim()), (all, ex) -> {
            if (ex != null) { status = T.get("status.error", msg(ex)); return; }
            MusicEntity best = all.albums().stream().filter(a -> a.title().equalsIgnoreCase(album)).findFirst()
                    .orElse(all.albums().isEmpty() ? null : all.albums().get(0));
            if (best == null) { status = T.get("status.nothing_found"); return; }
            open(best);
        });
    }

    private static boolean isYandex(Track t) { return t.provider() == null || "yandex".equals(t.provider()); }

    private void setResults(List<Track> r) { results = r; resultsVersion++; persist(); }

    public synchronized void playFrom(List<Track> list, int i) {
        if (i < 0 || i >= list.size() || lockedByShare()) return;
        stopWave();
        Page pg = page();
        queueSource = pg != null && pg.tracks() == list ? pg.source() : null;
        queueIsLiked = queueSource == null && list == results && resultsAreLiked;
        queue = List.copyOf(list); index = i;
        history.clear();
        shufflePlan.clear();
        sinceReco = 1;   // первый трек — свой: после smartShuffleEvery своих играет подобранный
        playTrack(list.get(i));
    }

    private void remember(Track prev, Track next) {
        if (prev == null || prev.id() == null || prev.sameRecording(next)) return;
        synchronized (listened) {
            listened.removeIf(prev::sameRecording);
            listened.addFirst(prev);
            while (listened.size() > LISTENED_MAX) listened.removeLast();
        }
    }

    public List<Track> historySnapshot() {
        synchronized (listened) { return new ArrayList<>(listened); }
    }

    public void clearHistory() {
        synchronized (listened) { listened.clear(); }
    }

    /** Бэнгеры для джекпота в казино: ищутся на открытой площадке по названию. */
    private static final String[] JACKPOT = {
            "Frank Sinatra Luck Be a Lady", "ABBA Money Money Money", "Pink Floyd Money", "Daft Punk Get Lucky",
            "Daft Punk One More Time", "Queen Don't Stop Me Now", "a-ha Take On Me", "The Weeknd Blinding Lights",
            "Gorillaz Feel Good Inc", "Arctic Monkeys Do I Wanna Know", "Survivor Eye of the Tiger",
            "Michael Jackson Billie Jean", "AC/DC Highway to Hell", "Eminem Lose Yourself", "Kanye West Stronger",
            "Rick Astley Never Gonna Give You Up", "Кино Группа крови", "Король и Шут Лесник", "Сплин Выхода нет",
            "Земфира Хочешь", "C418 Sweden", "Lady Gaga Poker Face"};

    /** Три одинаковых в слотах казино: случайный бэнгер ищется на открытой площадке и сразу играет. */
    public void playJackpot() {
        MusicProvider p = active();
        if (p == null || lockedByShare()) return;
        String q = JACKPOT[java.util.concurrent.ThreadLocalRandom.current().nextInt(JACKPOT.length)];
        status = T.get("status.jackpot", q);
        long playback = playbackRevision;
        browse(p.search(q), (list, e) -> {
            if (playback != playbackRevision) return;
            if (e != null) { status = T.get("status.search_error", msg(e)); return; }
            if (list == null || list.isEmpty()) { status = T.get("status.nothing_found"); return; }
            playFrom(new ArrayList<>(list.subList(0, 1)), 0);
            status = "";
        });
    }

    /** Клик по треку в истории. В волне текущий трек встаёт первым в очередь, так что «дальше» вернёт к нему. */
    public synchronized void playHistory(int i) {
        List<Track> h = historySnapshot();
        if (i < 0 || i >= h.size() || lockedByShare()) return;
        Track t = h.get(i);
        Track cur = current;
        if (waveActive && !isYandex(t)) stopWave();
        if (waveActive && cur != null && isYandex(cur) && !cur.sameRecording(t)) waveQueue.add(0, cur);
        playTrack(t);
    }

    private volatile long playbackRevision;

    private synchronized void playTrack(Track t) {
        long request = ++playbackRevision;
        lyricsRevision++;
        if (t != fadeTarget) endFade();
        remember(current, t);
        current = t;
        ListeningStats.start(t);
        if (isYandex(t)) yandex.remote.localStart(t);
        idle = false;
        persist();
        lyrics = List.of();
        lyricsLoading = true;
        status = T.get("status.loading_track");
        MusicProvider p = provider(t);
        dev.musicplayer.MusicPlayerMod.LOGGER.info("Play {}:{} \"{} — {}\"", p.platform().id, t.id(), t.artist(), t.title());
        for (MusicProvider other : providers.values()) if (other != p) other.stop();
        if (p == spotify) spotify.setContext(spotifyContext(t));
        p.play(t).whenComplete((v, e) -> {
            synchronized (this) {
                if (current != t || request != playbackRevision) return;
                if (e != null) {
                    idle = true; // Play must start a new request after a failed download.
                    status = T.get("status.play_failed", msg(e));
                }
                else if (SoundCloudProvider.isPreviewOnly(t.id()) && p == soundcloud) status = T.get("status.sc_preview");
                else status = p.playNote(t);
            }
        });
        refreshPrefetch();
        fetchLyrics(t, p, 0);
        prepareReco();
    }

    /**
     * Откуда Spotify запускать трек. Раньше трек всегда запускался внутри своего альбома, и если Overtone не успевал
     * переключить трек в конце, Spotify продолжал этот альбом вместо «Любимых». Теперь: трек из «Любимых» — внутри
     * «Любимых», из плейлиста — внутри плейлиста, иначе — список треков в том порядке, в каком их сыграет Overtone.
     */
    private SpotifyProvider.PlayContext spotifyContext(Track t) {
        List<Track> q = queue;
        int i = index;
        boolean fromQueue = i >= 0 && i < q.size() && q.get(i) == t;
        List<String> ahead = new ArrayList<>();
        ahead.add(t.id());
        for (Track u : userQueue) { if (provider(u) != spotify || ahead.size() > 40) break; ahead.add(u.id()); }
        if (fromQueue && userQueue.isEmpty() && shuffle && q.size() > 1) {
            fillShufflePlan(q.size());
            for (int idx : shufflePlan) if (idx < q.size() && provider(q.get(idx)) == spotify) ahead.add(q.get(idx).id());
        } else if (fromQueue && userQueue.isEmpty()) {
            for (int k = 1; k < q.size() && ahead.size() <= 40; k++) {
                int ni = i + k;
                if (ni >= q.size()) { if (repeat == Repeat.ALL) ni %= q.size(); else break; }
                if (provider(q.get(ni)) != spotify) break;
                ahead.add(q.get(ni).id());
            }
        }
        if (fromQueue && !shuffle) {
            MusicEntity src = queueSource;
            if (src != null && src.kind() == MusicEntity.Kind.PLAYLIST && !src.isMine())
                return new SpotifyProvider.PlayContext("spotify:playlist:" + src.id(), ahead);
            if (queueIsLiked) return new SpotifyProvider.PlayContext(SpotifyProvider.LIKED, ahead);
        }
        return new SpotifyProvider.PlayContext(null, ahead);
    }

    /** Файл .lrc / .ttml / .txt становится текстом играющей песни. */
    public void importLyrics(Path file) {
        Track t = current;
        if (t == null) { status = T.get("status.lyrics_need_track"); return; }
        try {
            var lines = dev.musicplayer.lyrics.TrackLyrics.importFile(t, file);
            synchronized (this) {
                if (!t.sameRecording(current)) return;
                lyricsRevision++;
                lyrics = lines;
                lyricsLoading = false;
            }
            status = T.get("status.lyrics_saved");
        } catch (java.io.IOException e) {
            status = T.get("status.lyrics_bad_file", msg(e));
        }
    }

    /** Сохраняет текст из редактора как свой текст песни t (если она ещё играет — сразу показывает его). */
    public boolean saveEditedLyrics(Track t, String lrc) {
        if (t == null) return false;
        try {
            List<LyricLine> got = dev.musicplayer.lyrics.TrackLyrics.saveEdited(t, lrc);
            synchronized (this) {
                if (t.sameRecording(current)) { lyricsRevision++; lyrics = got; lyricsLoading = false; }
            }
            status = T.get("status.lyrics_saved");
            return true;
        } catch (java.io.IOException e) {
            status = T.get("status.lyrics_bad_file", msg(e));
            dev.musicplayer.MusicPlayerMod.LOGGER.warn("Could not save edited lyrics: {}", e.getMessage());
            return false;
        }
    }

    public synchronized void removeCustomLyrics() {
        Track t = current;
        if (t == null) return;
        lyricsRevision++;
        dev.musicplayer.lyrics.TrackLyrics.removeCustom(t);
        lyrics = List.of();
        lyricsLoading = true;
        status = T.get("status.lyrics_removed");
        fetchLyrics(t, provider(t), 0);
    }

    /** Текст часто не находится из-за сбоя сети или VPN, поэтому ищем ещё несколько раз. */
    private static final long[] LYRICS_RETRY_MS = {6_000, 20_000, 60_000};
    private static final java.util.concurrent.ScheduledExecutorService LYRICS_RETRY =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
                Thread th = new Thread(r, "musicplayer-lyrics-retry");
                th.setDaemon(true);
                return th;
            });

    private volatile long lyricsRevision;
    public void chooseLyrics(Track t,dev.musicplayer.lyrics.LrcLibClient.Version version) throws java.io.IOException {
        dev.musicplayer.lyrics.LrcLibClient.choose(t,version);
        synchronized (this) {
            if (!t.sameRecording(current)) return;
            lyricsRevision++;
            if (version == null) {
                lyrics = List.of();
                lyricsLoading = true;
                fetchLyrics(current, provider(current), 0);
            } else {
                lyrics = version.lines();
                lyricsLoading = false;
            }
        }
    }

    private void fetchLyrics(Track t, MusicProvider p, int attempt) {
        long revision=lyricsRevision;
        LyricsService.fetch(t, p).whenComplete((l, e) -> {
            synchronized (this) {
                if (current != t || revision!=lyricsRevision) return;
                List<LyricLine> got = e == null && l != null ? l : List.of();
                if (!got.isEmpty()) { lyricsRevision++; lyrics = got; lyricsLoading = false; return; }
                if (attempt >= LYRICS_RETRY_MS.length) { lyricsLoading = false; return; }
                LYRICS_RETRY.schedule(() -> {
                    synchronized (this) {
                        if (current == t && revision == lyricsRevision) fetchLyrics(t, p, attempt + 1);
                    }
                },
                        LYRICS_RETRY_MS[attempt], java.util.concurrent.TimeUnit.MILLISECONDS);
            }
        });
    }

    /** Включили ещё один источник: если у играющей песни текста нет, ищем заново. */
    public synchronized void lyricsSourcesChanged() {
        LyricsService.sourcesChanged();
        Track t = current;
        if (t != null && lyrics.isEmpty()) {
            lyricsRevision++;
            lyricsLoading = true;
            fetchLyrics(t, provider(t), 0);
        }
    }

    private synchronized void onTrackEnd(MusicProvider source, long revision) {
        if (revision != playbackRevision) return;
        if (source != engine() || idle || ShareClient.I.listening()) return;   // следующий трек выберет раздающий
        Track t = current;
        if (repeat == Repeat.ONE && t != null && (source != local || local.hasTrack(t.id()))) {
            playTrack(t);
            return;
        }
        advance(false);
    }

    public void next() { if (!lockedByShare()) advance(true); }

    /** manual=false — трек закончился сам: при выключенном повторе очередь на последнем треке останавливается. */
    private synchronized void advance(boolean manual) {
        if (!userQueue.isEmpty()) {
            Track t = userQueue.remove(0);
            playTrack(t);
            return;
        }
        if (waveActive) { waveAdvance(manual); return; }
        Track cur = current;
        boolean smart = smartShuffle && shuffle && cur != null && provider(cur) == spotify;
        if (smart && sinceReco >= PlayerConfig.get().smartShuffleEvery) {
            CompletableFuture<Track> f = nextReco;
            Track reco = f != null && f.isDone() && !f.isCompletedExceptionally() ? f.getNow(null) : null;
            if (reco != null) {
                sinceReco = 0;
                nextReco = null;
                recoFor = null;
                recommended.add(reco.id());
                history.push(index);
                playTrack(reco);
                return;
            }
        }
        List<Track> q = queue;
        int n = q.size();
        if (n == 0) { idle = true; return; }
        if (smart) sinceReco++;
        int ni;
        if (shuffle && n > 1) {
            if (index >= 0) history.push(index);
            while (history.size() > 50) history.removeLast();
            fillShufflePlan(n);
            ni = shufflePlan.pollFirst();
        } else {
            ni = index + 1;
            if (ni >= n) {
                if (repeat == Repeat.ALL || manual) ni = 0;
                else { idle = true; status = ""; return; }
            }
        }
        index = ni;
        playTrack(q.get(ni));
    }

    public synchronized void prev() {
        if (lockedByShare()) return;
        List<Track> q = queue;
        if (!idle && engine().positionMs() > 3000) { seekTo(0); return; }
        if (waveActive) { wavePrev(); return; }
        if (q.isEmpty()) return;
        shufflePlan.clear();
        if (shuffle && !history.isEmpty()) index = history.pop();
        else index = (Math.max(0, index) - 1 + q.size()) % q.size();
        playTrack(q.get(index));
    }

    /** После смены устройства вывода: трек продолжается с того же места на новом устройстве. */
    public void reopenAudio() {
        if (current == null || idle) return;
        MusicProvider p = engine();
        if (p == spotify) return;   // Spotify играет в своём приложении: вывод мода его не касается
        p.seek(p.positionMs());
    }

    public synchronized void togglePause() {
        if (ShareClient.I.listening()) { ShareClient.I.toggleLocalPause(); return; }
        if (current == null) return;
        if (idle) { playTrack(current); return; }   // восстановленный трек или конец очереди
        MusicProvider p = engine();
        if (p.isPlaying()) p.pause(); else p.resume();
    }

    public void seekBy(long deltaMs) {
        if (current == null || idle) return;
        seekTo(engine().positionMs() + deltaMs);
    }

    public synchronized void seekTo(long ms) {
        Track t = current;
        if (t == null || idle || lockedByShare()) return;
        long dur = t.durationMs() > 0 ? t.durationMs() : Long.MAX_VALUE;
        endFade();
        engine().seek(Math.max(0, Math.min(dur - 500, ms)));
        if (engine() == yandex) yandex.remote.localSeek();
    }

    /** Выкл → случайно → Smart Shuffle (если играет Spotify) → выкл. */
    public synchronized void toggleShuffle() {
        if (!shuffle) { shuffle = true; smartShuffle = false; }
        else if (!smartShuffle && smartAvailable()) { smartShuffle = true; sinceReco = 1; status = T.get("status.smart_on"); }
        else { shuffle = false; smartShuffle = false; }
        history.clear();
        shufflePlan.clear();
        persist();
        refreshPrefetch();
        prepareReco();
    }

    /** Кнопка Smart Shuffle на панели Spotify: включает и обычный «случайно», без него Smart Shuffle не работает. */
    public synchronized void setSmartShuffle(boolean on) {
        smartShuffle = on;
        if (on) { shuffle = true; sinceReco = 1; status = T.get("status.smart_on"); }
        history.clear();
        shufflePlan.clear();
        persist();
        refreshPrefetch();
        prepareReco();
    }

    /** Smart Shuffle есть только у Spotify: рекомендации подбираются к играющему треку. */
    public boolean smartAvailable() {
        Track c = current;
        MusicProvider p = c != null ? provider(c) : active();
        return p == spotify && spotify.isLoggedIn();
    }

    public boolean smartActive() { return smartShuffle && shuffle && smartAvailable(); }

    /** Трек подобран Smart Shuffle, а не взят из твоего списка. */
    public boolean isRecommended(Track t) { return t != null && t.id() != null && recommended.contains(t.id()); }

    /**
     * Подбираем похожий трек заранее, пока играет текущий: к нужному моменту он уже готов. Считаем только когда он
     * понадобится следующим, а не на каждом треке: это несколько запросов к Deezer и Spotify.
     */
    private void prepareReco() {
        Track c = current;
        if (!smartShuffle || !shuffle || c == null || c.id() == null || provider(c) != spotify || waveActive) return;
        if (sinceReco < PlayerConfig.get().smartShuffleEvery || !userQueue.isEmpty()) return;
        CompletableFuture<Track> f = nextReco;
        if (c.id().equals(recoFor) && f != null && !f.isCompletedExceptionally()) return;
        recoFor = c.id();
        Set<String> exclude = new java.util.HashSet<>(recommended);
        for (Track t : queue) if (t.id() != null) exclude.add(t.id());
        for (Track t : userQueue) if (t.id() != null) exclude.add(t.id());
        for (Track t : historySnapshot()) if (t.id() != null) exclude.add(t.id());
        nextReco = spotify.recommend(c, exclude);
        nextReco.whenComplete((t, e) -> {
            if (e != null) dev.musicplayer.MusicPlayerMod.LOGGER.info("Smart Shuffle: nothing similar to {} ({})", c.title(), e.getMessage());
        });
    }

    public void cycleRepeat() { repeat = Repeat.values()[(repeat.ordinal() + 1) % Repeat.values().length]; persist(); refreshPrefetch(); }

    public synchronized List<Track> ynisonQueue() {
        List<Track> out = new ArrayList<>();
        if (current == null || !isYandex(current)) return out;
        out.add(current);
        for (Track t : userQueue) if (isYandex(t) && out.size()<100) out.add(t);
        if (waveActive) {
            for (Track t : waveQueue) if (out.size()<100 && isYandex(t)) out.add(t);
        } else if (shuffle) {
            for (int i : shufflePlan) if (i>=0 && i<queue.size() && out.size()<100 && isYandex(queue.get(i))) out.add(queue.get(i));
        } else {
            for (int i=Math.max(0,index+1); i<queue.size() && out.size()<100; i++)
                if (isYandex(queue.get(i))) out.add(queue.get(i));
        }
        return out;
    }

    public String ynisonSession() { return waveActive ? waveSession : null; }

    public synchronized void acceptRemoteWave(List<Track> tracks, int selected, String sid, String seed, String batch, boolean start) {
        if (tracks == null || selected < 0 || selected >= tracks.size() || sid == null || sid.isBlank() || lockedByShare()) return;
        if (start) {
            stopWave();
            history.clear();
            shufflePlan.clear();
            userQueue.clear();
            queue = List.of(tracks.get(selected));
            index = 0;
            waveSession = sid;
            waveSeed = seed;
            waveBatch = batch;
            waveActive = waveView = true;
            appliedMood = worldMood;
            for (int i=0;i<selected;i++) {
                waveHistory.push(tracks.get(i));
                waveSeen.add(tracks.get(i).id());
            }
        }
        if (!waveActive || !sid.equals(waveSession)) return;
        if (start) waveQueue.clear();
        for (int i=selected+1; i<tracks.size();i++) {
            Track t=tracks.get(i);
            if (waveQueue.stream().noneMatch(u -> u.id().equals(t.id()))) waveQueue.add(t);
        }
        if (start) playWaveTrack(tracks.get(selected));
        else { topUpWave(current); refreshPrefetch(); }
    }

    public synchronized void acceptRemoteQueue(List<Track> tracks, int selected, boolean start) {
        if (tracks == null || selected < 0 || selected >= tracks.size() || lockedByShare()) return;
        userQueue.clear();
        if (start) playFrom(tracks,selected);
        else {
            queue = List.copyOf(tracks);
            index = selected;
            history.clear();
            shufflePlan.clear();
            persist();
            refreshPrefetch();
        }
    }

    public List<Track> queueSnapshot() { return new ArrayList<>(userQueue); }

    public synchronized void addToQueue(Track t) { if (t != null) { userQueue.add(t); persist(); refreshPrefetch(); } }

    public synchronized void playNext(Track t) { if (t != null) { userQueue.add(0, t); persist(); refreshPrefetch(); } }

    public synchronized void queueRemove(int i) { if (i >= 0 && i < userQueue.size()) { userQueue.remove(i); persist(); refreshPrefetch(); } }

    public synchronized void queueMoveUp(int i) {
        if (i <= 0 || i >= userQueue.size()) return;
        Track t = userQueue.remove(i);
        userQueue.add(i - 1, t);
        persist();
        refreshPrefetch();
    }

    public synchronized void playQueued(int i) {
        if (i < 0 || i >= userQueue.size() || lockedByShare()) return;
        Track t = userQueue.remove(i);
        playTrack(t);
    }

    /** Убирает локальный трек из библиотеки; файл на диске не удаляется. */
    public synchronized void removeLocal(Track t) {
        if (t == null || !local.remove(t.id())) return;
        status = T.get("status.local_removed", t.title());
        // из открытого списка и очереди трек пропадает сразу, а не после следующего поиска
        java.util.function.Predicate<Track> same = x -> x != null && t.id().equals(x.id()) && java.util.Objects.equals(t.provider(), x.provider());
        results = results.stream().filter(same.negate()).toList();
        resultsVersion++;
        userQueue.removeIf(same);
        if (queue.stream().anyMatch(same)) {
            // Keep the cursor just before the next surviving track, even when removing the current one.
            int kept = 0;
            for (int i = 0; i <= index && i < queue.size(); i++) if (!same.test(queue.get(i))) kept++;
            queue = queue.stream().filter(same.negate()).toList();
            index = kept - 1;
            history.clear();
            shufflePlan.clear();
        }
        persist();
        refreshPrefetch();
    }

    public synchronized void clearQueue() { userQueue.clear(); persist(); refreshPrefetch(); }

    private volatile String worldMood = "", appliedMood = "";
    private long combatUntil, sampleAt;
    private volatile int waveRequest;

    // Sample on the client thread. A change only takes effect between tracks.
    private void sampleWorld() {
        long now = System.currentTimeMillis();
        if (now < sampleAt) return;
        sampleAt = now + 500;
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (!PlayerConfig.get().ymAdaptive || mc.level == null || mc.player == null) {
            combatUntil = 0;
            worldMood = "";
            return;
        }
        var p = mc.player;
        if (p.hurtTime > 0) combatUntil = now + 45000;

        if (now < combatUntil || p.getDeltaMovement().lengthSqr() > 0.9) worldMood = "active";
        else if (p.getY() < 32 || mc.level.isRaining() || mc.level.getSkyDarken() >= 7) worldMood = "calm";
        else worldMood = "fun";
    }

    public String adaptiveMood() { return worldMood; }

    public void showCloudHistory() {
        status = T.get("status.loading");
        browse(yandex.cloudHistory(), (tracks,error) -> {
            if (platform != Platform.YANDEX) return;
            if (error != null) { status = T.get("status.error",msg(error)); return; }
            waveView = showingLibrary = resultsAreLiked = false;
            trail.clear();
            tab = Tab.TRACKS;
            setResults(tracks);
            status = tracks.isEmpty() ? T.get("player.history_empty") : T.get("wave.cloud");
        });
    }

    public synchronized void seededWave(String seed) {
        if (platform != Platform.YANDEX || lockedByShare() || seed.isBlank()) return;
        stopWave();
        startWave(seed);
    }

    public synchronized void artistWave(Track t) {
        int request = waveRequest;
        status = T.get("status.loading");
        yandex.artistSeed(t).whenComplete((seed,error) -> net.minecraft.client.Minecraft.getInstance().execute(() -> {
            if (request != waveRequest || current != t || platform != Platform.YANDEX) return;
            if (error != null) status = T.get("status.error",msg(error));
            else seededWave(seed);
        }));
    }

    public synchronized void startWave() { startWave(YandexMusicProvider.WAVE_SEED); }

    /** Клик по станции: если играла другая волна, она заменяется. */
    public synchronized void startStation(MusicEntity station) {
        if (lockedByShare()) return;
        if (station.id().equals(waveSeed) && (waveActive || waveLoading)) { waveView = true; return; }
        stopWave();
        startWave(station.id());
    }

    private synchronized void startWave(String seed) {
        if (lockedByShare()) return;
        waveView = true;
        if (waveActive || waveLoading) return;
        waveLoading = true;
        waveSeed = seed;
        status = T.get("status.wave_starting");
        int request = ++waveRequest;
        appliedMood = YandexMusicProvider.WAVE_SEED.equals(seed) && PlayerConfig.get().ymAdaptive ? worldMood : "";
        yandex.waveStart(seed, appliedMood).whenComplete((b, e) -> {
            synchronized (this) {
                if (request != waveRequest) return;
                waveLoading = false;
                if (!seed.equals(waveSeed)) return;
                if (e != null) { status = T.get("status.wave_failed", msg(e)); waveView = false; return; }
                if (b.tracks().isEmpty()) { status = T.get("status.wave_empty"); waveView = false; return; }
                userQueue.clear();
                waveSession = b.sessionId();
                waveBatch = b.batchId();
                waveQueue.clear();
                waveHistory.clear();
                waveSeen.clear();
                waveQueue.addAll(b.tracks());
                waveActive = true;
                status = "";
                yandex.waveFeedback(waveSession, waveBatch, "radioStarted", null, 0);
                playWaveTrack(waveQueue.remove(0));
            }
        });
    }

    /** Останавливает режим волны (музыка при этом играет дальше, как обычный трек). */
    public synchronized void stopWave() {
        waveRequest++;
        if (waveLoading || waveStalled) status = "";
        waveFetching = waveStalled = false;
        waveActive = false;
        waveLoading = false;
        waveView = false;
        waveSession = null; waveBatch = null;
        waveQueue.clear();
        waveHistory.clear();
        waveSeen.clear();
    }

    public synchronized void toggleWave() {
        if ((waveActive || waveLoading) && waveView) stopWave();
        else startWave();
    }

    public List<Track> waveSnapshot() {
        List<Track> out = new ArrayList<>();
        Track c = current;
        if (c != null) out.add(c);
        out.addAll(waveQueue);
        return out;
    }

    public void loadStations() {
        if (stationsLoading || !stations.isEmpty()) return;
        stationsLoading = true;
        yandex.waveStations().whenComplete((list, e) -> {
            stationsLoading = false;
            if (e != null) { status = T.get("status.error", msg(e)); return; }
            stations = list;
        });
    }

    /** Выбрасывает треки, которые волна уже играла или которые уже стоят в очереди; если не осталось ничего, берёт всё как есть. */
    private List<Track> fresh(List<Track> in) {
        List<Track> out = new ArrayList<>();
        for (Track t : in) {
            if (t.id() == null || waveSeen.contains(t.id())) continue;
            if (waveQueue.stream().anyMatch(q -> t.id().equals(q.id()))) continue;
            out.add(t);
        }
        return out.isEmpty() ? in : out;
    }

    private List<String> waveHistoryIds() {
        List<String> ids = new ArrayList<>(waveSeen);
        ids = ids.subList(Math.max(0, ids.size() - 10), ids.size());
        ids = new ArrayList<>(ids);
        for (Track t : waveQueue) if (t.id() != null && !ids.contains(t.id())) ids.add(t.id());
        return ids;
    }

    private void playWaveTrack(Track t) {
        if (t.id() != null) {
            waveSeen.add(t.id());
            while (waveSeen.size() > WAVE_SEEN_MAX) waveSeen.removeFirst();
        }
        playTrack(t);
        yandex.waveFeedback(waveSession, waveBatch, "trackStarted", t.id(), 0);
        topUpWave(t);
    }

    private void topUpWave(Track justStarted) {
        if (!waveActive || waveFetching || waveQueue.size() >= 4) return;
        waveFetching = true;
        String sid = waveSession;
        Track last = waveQueue.isEmpty() ? justStarted : waveQueue.get(waveQueue.size() - 1);
        int epoch = waveRequest;
        yandex.waveMore(sid, waveSeed, waveHistoryIds()).whenComplete((b, e) -> {
            synchronized (this) {
                if (epoch != waveRequest || !waveActive || !sid.equals(waveSession)) return;
                waveFetching = false;
                if (e != null) { status = T.get("status.wave_no_answer", msg(e)); if (waveStalled) idle = true; waveStalled = false; return; }
                waveSession = b.sessionId();           // при сбое сервер мог открыть новую сессию
                waveBatch = b.batchId();
                for (Track t : fresh(b.tracks())) if (t.id() != null && !t.id().equals(last.id())) waveQueue.add(t);
                refreshPrefetch();
                if (waveStalled && !waveQueue.isEmpty()) {          // трек кончился раньше, чем пришла пачка
                    waveStalled = false;
                    status = ""; playWaveTrack(waveQueue.remove(0));
                } else if (waveStalled) {
                    waveStalled=false;
                    idle=true;
                    status=T.get("status.wave_empty");
                }
            }
        });
    }

    private synchronized void waveAdvance(boolean skipped) {
        Track prev = current;
        if (prev != null && isYandex(prev) && !waveStalled) {
            yandex.waveFeedback(waveSession, waveBatch, skipped ? "skip" : "trackFinished", prev.id(),
                    yandex.positionMs() / 1000.0);
            waveHistory.push(prev);
            while (waveHistory.size() > 20) waveHistory.removeLast();
        }
        String desiredMood = PlayerConfig.get().ymAdaptive ? worldMood : "";
        if (YandexMusicProvider.WAVE_SEED.equals(waveSeed) && !desiredMood.equals(appliedMood)) {
            boolean viewing = waveView;
            stopWave();
            startWave();
            waveView = viewing;
            return;
        }
        if (!waveQueue.isEmpty()) { playWaveTrack(waveQueue.remove(0)); return; }
        if (waveFetching) { waveStalled = true; status = T.get("status.wave_next"); return; }
        waveFetching = true;
        waveLoading = true;
        String sid = waveSession;
        int epoch = waveRequest;
        yandex.waveMore(sid, waveSeed, waveHistoryIds()).whenComplete((b, e) -> {
            synchronized (this) {
                if (epoch != waveRequest || !waveActive || !sid.equals(waveSession)) return;
                waveFetching = false;
                waveLoading = false;
                waveStalled = false;
                if (e != null) { status = T.get("status.wave_no_answer", msg(e)); idle = true; return; }
                if (b.tracks().isEmpty()) { status = T.get("status.wave_empty"); idle = true; return; }
                waveSession = b.sessionId();
                waveBatch = b.batchId();
                waveQueue.addAll(fresh(b.tracks()));
                status = "";
                playWaveTrack(waveQueue.remove(0));
            }
        });
    }

    private void wavePrev() {
        Track back = waveHistory.poll();
        if (back == null) { yandex.seek(0); return; }
        Track cur = current;
        if (cur != null && isYandex(cur)) waveQueue.add(0, cur);
        playTrack(back);
    }

    /** Клик по треку в списке волны: i = 0 — текущий, дальше — ближайшие. Пропущенные считаются пропущенными. */
    public synchronized void playWaveIndex(int i) {
        if (!waveActive || i <= 0 || i > waveQueue.size() || lockedByShare()) return;
        Track cur = current;
        if (cur != null && isYandex(cur)) yandex.waveFeedback(waveSession, waveBatch, "skip", cur.id(), yandex.positionMs() / 1000.0);
        for (int k = 0; k < i - 1; k++) waveQueue.remove(0);
        playWaveTrack(waveQueue.remove(0));
    }

    public void waveDislike() {
        Track t = current;
        if (t == null || !isYandex(t) || !waveActive || lockedByShare()) return;
        yandex.dislike(t).whenComplete((v, e) -> { if (e != null) status = T.get("status.dislike_failed", msg(e)); });
        next();
    }

    private void fillShufflePlan(int n) {
        int last = shufflePlan.isEmpty() ? index : shufflePlan.peekLast();
        while (shufflePlan.size() < 3) {
            int c;
            do { c = rnd.nextInt(n); } while (c == last && n > 1);
            shufflePlan.addLast(c);
            last = c;
        }
    }

    public int loadingPercent() {
        Track t = current;
        return t == null ? -1 : provider(t).loadPercent(t.id());
    }

    /**
     * Пересчитывает, что скачивать наперёд: очередь пользователя, затем то, что играет следом (по порядку, при
     * «случайно» — по заранее выбранному плану, у волны — её очередь). При повторе трека играющий трек просто остаётся
     * в кэше, при повторе списка в кэше держится весь список — повтор не требует новой загрузки.
     */
    public synchronized void refreshPrefetch() {
        Track cur = current;
        if (cur == null || idle) { for (MusicProvider p : providers.values()) p.setPrefetch(null, List.of(), java.util.Set.of()); return; }
        int count = dev.musicplayer.config.PlayerConfig.get().prefetchCount;
        List<Track> ahead = new ArrayList<>();
        java.util.Set<String> keep = new java.util.HashSet<>();
        keep.add(cur.id());

        for (Track t : userQueue) { if (ahead.size() >= count) break; ahead.add(t); }

        if (waveActive) {
            for (Track t : waveQueue) { if (ahead.size() >= count) break; ahead.add(t); }
        } else if (repeat != Repeat.ONE) {
            List<Track> q = queue;
            int n = q.size();
            if (n > 0) {
                if (shuffle && n > 1) {
                    fillShufflePlan(n);
                    for (int idx : shufflePlan) { if (ahead.size() >= count) break; if (idx < n) ahead.add(q.get(idx)); }
                } else {
                    for (int k = 1; k < n && ahead.size() < count; k++) {
                        int ni = index + k;
                        if (ni >= n) { if (repeat == Repeat.ALL) ni %= n; else break; }
                        ahead.add(q.get(ni));
                    }
                }
                if (repeat == Repeat.ALL) for (int k = 0; k < Math.min(n, 40); k++) keep.add(q.get(k).id());
            }
        }
        if (!ahead.isEmpty()) dev.musicplayer.lyrics.LyricsService.prefetch(ahead.get(0), provider(ahead.get(0)));
        MusicProvider owner = provider(cur);
        ahead.removeIf(t -> provider(t) != owner);   // очередь может быть смешанной, а качать наперёд умеет не каждая площадка
        owner.setPrefetch(cur.id(), ahead, keep);
    }

    // --- «наушник»: слушаем трек другого игрока ---

    private boolean lockedByShare() {
        if (!ShareClient.I.listening()) return false;
        status = T.get("share.locked", ShareClient.I.hostName());
        return true;
    }

    /** Своя музыка замолкает сразу, даже если у раздающего пока ничего не играет. */
    public synchronized void enterShared() {
        playbackRevision++;
        lyricsRevision++;
        endFade();
        stopWave();
        for (MusicProvider p : providers.values()) p.stop();
        current = null;
        idle = true;
        lyrics = List.of();
        lyricsLoading = false;
        status = "";
    }

    /** playable == null — у слушателя нечем сыграть этот трек: показываем его и текст, но без звука. */
    public synchronized void playShared(Track shown, Track playable) {
        if (playable == null) {
            for (MusicProvider p : providers.values()) p.stop();
            current = shown;
            idle = true;
            lyrics = List.of();
            lyricsLoading = true;
            status = T.get("share.not_found");
            fetchLyrics(shown, provider(shown), 0);
            return;
        }
        queue = List.of(playable);
        index = 0;
        history.clear();
        shufflePlan.clear();
        playTrack(playable);
    }

    public synchronized void leaveShared() {
        playbackRevision++;
        for (MusicProvider p : providers.values()) p.stop();
        idle = true;
        status = "";
        persist();
    }

    public boolean canLike(Track t) { return t != null && provider(t).supportsLikes(); }

    public boolean isLiked(Track t) { return canLike(t) && provider(t).isLiked(t.id()); }

    public void toggleLike() {
        Track t = current;
        if (!canLike(t)) return;
        MusicProvider p = provider(t);
        boolean like = !p.isLiked(t.id());
        p.setLiked(t, like).whenComplete((v, e) -> {
            if (e != null) status = T.get("status.like_failed", msg(e));
        });
    }

    /** Ползунок квадратичный и с запасом сверху: 100% не должно быть громче звуков игры. */
    static float curve(float v) { return 0.5f * v * v; }

    public void changeVolume(float delta) { setVolume(volume + delta); }

    public void setVolume(float v) {
        volume = Math.max(0f, Math.min(1f, v));
        SessionState.get().volume = volume;
        SessionState.markDirty();
        applyVolume(true);
    }

    public void toggleMute() {
        SessionState st = SessionState.get();
        if (volume > 0f) { st.preMuteVolume = volume; setVolume(0f); }
        else setVolume(st.preMuteVolume);
    }

    private dev.musicplayer.audio.AudioEngine.Tail tail;
    private Track fadeTarget;
    private long fadeLength, fadeDeadline;
    private boolean tailPaused, fadeStarted;
    private float incoming=1;

    private Track fadeNext() {
        if (!userQueue.isEmpty()) return userQueue.get(0);
        if (waveActive) {
            if (PlayerConfig.get().ymAdaptive && !appliedMood.equals(worldMood)) return null;
            return waveQueue.isEmpty()?null:waveQueue.get(0);
        }
        int n=queue.size();
        if (n<2 || index<0) return null;
        if (shuffle) { fillShufflePlan(n); return queue.get(shufflePlan.peekFirst()); }
        return index+1<n?queue.get(index+1):repeat==Repeat.ALL?queue.get(0):null;
    }

    private void endFade() {
        if (tail==null) return;
        tail.finish();
        tail=null;
        fadeTarget=null;
        incoming=1;
        applyVolume(true);
    }

    private synchronized void tickFade() {
        PlayerConfig cfg=PlayerConfig.get();
        if (!cfg.crossfade || idle || current==null || ShareClient.I.listening() || engine()==spotify) {
            endFade();
            return;
        }
        MusicProvider source=engine();
        if (tail!=null) {
            if (current!=fadeTarget || (!fadeStarted && System.nanoTime()>fadeDeadline)) {endFade();return;}
            if (source.isPlaying()) fadeStarted=true;
            boolean paused=fadeStarted && !source.isPlaying();
            if (paused!=tailPaused) {tailPaused=paused;tail.pause(paused);}
            double x=Math.min(1,Math.max(0,source.positionMs()/(double)fadeLength));
            if (x>=1) {endFade();return;}
            incoming=(float)Math.sin(x*Math.PI/2);
            tail.gain(curve(volume)*GameVolume.factor()*(float)Math.cos(x*Math.PI/2));
            return;
        }
        if (!source.isPlaying() || repeat==Repeat.ONE || current.durationMs()<=0) return;
        long remaining=current.durationMs()-source.positionMs();
        if (remaining<250 || remaining>Math.min(cfg.fadeSeconds*1000L,current.durationMs()/2)) return;
        Track next=fadeNext();
        if (next==null || provider(next)!=source || next.durationMs()<=0 || next.durationMs()/2<remaining) return;
        if (source!=local && !source.isCached(next.id())) return;
        tail=source.detachForFade();
        if (tail==null) return;
        tailPaused=fadeStarted=false;
        fadeLength=remaining;
        fadeTarget=next;
        fadeDeadline=System.nanoTime()+remaining*1000000L;
        incoming=0;
        applyVolume(true);
        advance(false);
        if (current!=next) endFade();
    }

    private void applyVolume(boolean force) {
        float eff = curve(volume) * GameVolume.factor() * incoming;
        if (!force && Math.abs(eff - lastApplied) < 0.002f) return;
        lastApplied = eff;
        // Громкость Spotify — это громкость его приложения: не глушим её, когда игра теряет фокус
        for (MusicProvider p : providers.values()) p.setVolume(p == spotify ? volume : eff);
    }

    private static String msg(Throwable e) {
        dev.musicplayer.MusicPlayerMod.LOGGER.warn("Overtone error", e);
        Throwable c = e;
        while (c.getCause() != null && (c instanceof java.util.concurrent.CompletionException || c instanceof java.util.concurrent.ExecutionException)) c = c.getCause();
        return c.getMessage() != null ? c.getMessage() : c.getClass().getSimpleName();
    }
}
