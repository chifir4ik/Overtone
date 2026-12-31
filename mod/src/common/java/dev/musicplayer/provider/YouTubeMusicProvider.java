package dev.musicplayer.provider;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.musicplayer.MusicPlayerMod;
import dev.musicplayer.config.SavedPlaylists;
import dev.musicplayer.config.TokenStore;
import dev.musicplayer.model.MusicEntity;
import dev.musicplayer.model.Page;
import dev.musicplayer.model.Platform;
import dev.musicplayer.model.SearchAll;
import dev.musicplayer.model.Track;
import dev.musicplayer.net.SafeHttp;
import dev.musicplayer.util.Json;
import dev.musicplayer.util.T;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * YouTube Music через внутренний API сайта (youtubei, тот же, которым пользуется music.youtube.com). Официального API
 * для воспроизведения нет. Аккаунт не нужен: поиск, альбомы, артисты и открытые плейлисты работают как у гостя, свои
 * плейлисты добавляются ссылкой, «Избранное» хранится в моде. Звук — дорожка AAC (m4a), её играет встроенный декодер.
 * Звук сначала берётся через yt-dlp (мод скачивает и обновляет его сам, см. {@link YtDlp}), затем встроенными клиентами,
 * а если YouTube не отдал ничего — та же песня с другой площадки (см. {@link Reserve}).
 */
public final class YouTubeMusicProvider extends StreamingProvider {
    private static final String MUSIC = "https://music.youtube.com";
    private static final String WEB_REMIX_VERSION = "1.20251110.01.00";
    private static final String PARAMS_SONGS = "EgWKAQIIAWoMEA4QChADEAQQCRAF";
    private static final String PARAMS_ALBUMS = "EgWKAQIYAWoMEA4QChADEAQQCRAF";
    private static final String PARAMS_ARTISTS = "EgWKAQIgAWoMEA4QChADEAQQCRAF";
    private static final String PARAMS_PLAYLISTS = "EgeKAQQoAEABagwQDhAKEAMQBBAJEAU=";
    private static final Pattern TIME = Pattern.compile("^\\d{1,3}(:[0-5]\\d){1,2}$");
    private static final Pattern THUMB_SIZE = Pattern.compile("=w\\d+-h\\d+");
    private static final int CHUNK = 1 << 20;

    private static final SafeHttp API = new SafeHttp(Set.of("youtube.com", "youtubei.googleapis.com"));
    private static final SafeHttp CDN = new SafeHttp(Set.of("googlevideo.com", "youtube.com"), Duration.ofSeconds(40));

    /**
     * Клиенты, у которых сервер отдаёт прямые ссылки без шифра подписи (как у yt-dlp без JS: android_vr и ios_downgraded).
     * С августа 2026 YouTube без PO-токена режет им отдельные аудиодорожки (403 на скачивании), но отдаёт
     * формат 18 — mp4 360p со звуком AAC. Поэтому у каждого клиента сначала пробуем дорожку, потом формат 18.
     */
    private record Client(String name, String version, int id, String userAgent, Map<String, Object> extra) {
        String label() { return name + " " + version; }
    }

    private static final List<Client> CLIENTS = List.of(
            new Client("ANDROID_VR", "1.65.10", 28,
                    "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
                    Map.of("androidSdkVersion", 32, "deviceMake", "Oculus", "deviceModel", "Quest 3", "osName", "Android", "osVersion", "12L")),
            new Client("IOS", "19.49.7", 5,
                    "com.google.ios.youtube/19.49.7 (iPhone16,2; U; CPU iOS 17_5_1 like Mac OS X;)",
                    Map.of("deviceMake", "Apple", "deviceModel", "iPhone16,2", "osName", "iPhone", "osVersion", "17.5.1.21F90")),
            new Client("ANDROID_VR", "1.71.26", 28,
                    "com.google.android.apps.youtube.vr.oculus/1.71.26 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
                    Map.of("androidSdkVersion", 32, "deviceMake", "Oculus", "deviceModel", "Quest 3", "osName", "Android", "osVersion", "12L")));

    /** После 403 на отдельной дорожке клиенту какое-то время сразу даём формат 18, чтобы не тратить запрос на каждом треке. */
    private static final long ADAPTIVE_BLOCK_MS = 30 * 60_000;
    private final long[] adaptiveBlockedUntil = new long[CLIENTS.size()];

    private volatile String visitorData;
    // A search failure must not disable working playlists, artists or single links.
    private final Map<String, Long> catalogPauseUntil = new ConcurrentHashMap<>();

    private static final class CatalogUnavailable extends IOException {
        CatalogUnavailable() { super("YouTube Music: HTTP 403"); }
    }

    private volatile int preferredClient;
    /** Найденные на YouTube копии треков Apple Music и Deezer: «исполнитель|название» → videoId. */
    private final Map<String, String> mirrors = new ConcurrentHashMap<>();

    @Override public Platform platform() { return Platform.YOUTUBE; }
    @Override public boolean isLoggedIn() { return true; }
    @Override public String accountName() { return ""; }
    @Override public void logout() { }

    /** Откуда брать звук, если YouTube его не отдал; площадки задаёт PlayerController. */
    final Reserve reserve = new Reserve();

    public YouTubeMusicProvider() {
        // вход по cookie убран: сохранённые старыми версиями куки — это доступ к аккаунту Google, держать их незачем
        if (TokenStore.get("youtubeCookie") != null) {
            TokenStore.set("youtubeCookie", null);
            TokenStore.set("youtubeName", null);
        }
    }

    public void setReserve(List<ReserveSource> sources) { reserve.sources = List.copyOf(sources); }

    @Override public Set<MusicEntity.Kind> searchKinds() {
        return Set.of(MusicEntity.Kind.ARTIST, MusicEntity.Kind.ALBUM, MusicEntity.Kind.PLAYLIST);
    }

    @Override public boolean hasMyPlaylists() { return true; }

    // --- ссылки ---

    private static final Pattern HOST = Pattern.compile("(?i)(?:^|//|\\.)(?:youtube\\.com|youtu\\.be)/");
    private static final Pattern LIST = Pattern.compile("[?&]list=([\\w-]+)");
    private static final Pattern VIDEO = Pattern.compile("(?:[?&]v=|youtu\\.be/|/(?:shorts|live|embed)/)([\\w-]{11})(?![\\w-])");
    private static final Pattern BROWSE = Pattern.compile("/(?:browse|channel)/((?:VL|MPRE|UC)[\\w-]+)");
    private static final Pattern BARE_LIST = Pattern.compile("(?:PL|OLAK5uy_|RDCLAK5uy_)[\\w-]{16,}");

    /** Текст похож на ссылку YouTube (или на голый id плейлиста), а не на поисковый запрос. */
    public static boolean isLink(String text) {
        String s = text == null ? "" : text.trim();
        return HOST.matcher(s).find() || BARE_LIST.matcher(s).matches();
    }

    /**
     * Что открылось по ссылке. У страницы плейлиста, альбома или артиста есть source; у ссылки на один ролик source
     * нет, а в tracks он сам. videoId — с какого трека начать, если он был в ссылке (watch?v=…&list=…).
     */
    public record Opened(Page page, String videoId) {}

    public CompletableFuture<Opened> openLink(String text) {
        String s = text == null ? "" : text.trim();
        if (s.isEmpty()) return CompletableFuture.failedFuture(new IOException(T.get("err.empty_field")));
        return Background.run(() -> {
            if (!isLink(s)) throw new IOException(T.get("err.yt_not_link"));
            String video = group(VIDEO, s), list = BARE_LIST.matcher(s).matches() ? s : group(LIST, s);
            if (list != null) {
                if (list.equals("LM") || list.equals("LL") || list.equals("WL")) throw new IOException(T.get("err.yt_private"));
                boolean mix = list.startsWith("RD") && !list.startsWith("RDCLAK");
                return new Opened(page(new MusicEntity(MusicEntity.Kind.PLAYLIST, mix ? list : "VL" + list, "", "", null), video), video);
            }
            if (video != null) {
                List<Track> one;
                try { one = panel(video, null); }
                catch (CatalogUnavailable denied) { one = List.of(); }
                // A partial queue can start with a recommendation rather than the requested video.
                Track requested = one.stream().filter(t -> video.equals(t.id())).findFirst().orElse(null);
                if (requested == null) requested = YouTubeCatalog.video(video);
                return new Opened(new Page(null, List.of(requested), List.of()), video);
            }
            String browse = group(BROWSE, s);
            if (browse == null) throw new IOException(T.get("err.yt_not_link"));
            MusicEntity.Kind kind = browse.startsWith("VL") ? MusicEntity.Kind.PLAYLIST
                    : browse.startsWith("UC") ? MusicEntity.Kind.ARTIST : MusicEntity.Kind.ALBUM;
            return new Opened(page(new MusicEntity(kind, browse, "", "", null), null), null);
        });
    }

    private static String group(Pattern p, String s) {
        java.util.regex.Matcher m = p.matcher(s);
        return m.find() ? m.group(1) : null;
    }

    /** Очередь «дальше»: для ролика — он сам и похожие, для микса (список RD…) — его треки. */
    private List<Track> panel(String videoId, String listId) throws Exception {
        JsonObject body = new JsonObject();
        if (videoId != null) body.addProperty("videoId", videoId);
        if (listId != null) body.addProperty("playlistId", listId);
        body.addProperty("isAudioOnly", true);
        List<Track> out = new ArrayList<>();
        for (JsonObject r : all(call("next", body), "playlistPanelVideoRenderer")) {
            String id = Json.str(r, "videoId"), title = text(Json.obj(r, "title"));
            if (id.isEmpty() || title.isBlank()) continue;
            String artist = text(Json.obj(r, "shortBylineText"));
            out.add(new Track(id, title, artist, null, parseTime(text(Json.obj(r, "lengthText"))), thumb(r), Platform.YOUTUBE.id));
        }
        return dedupe(out);
    }

    // --- запросы ---

    private Map<String, String> headers() {
        Map<String, String> h = new HashMap<>();
        h.put("Content-Type", "application/json");
        h.put("User-Agent", SafeHttp.BROWSER_UA);
        h.put("Origin", MUSIC);
        h.put("Referer", MUSIC + "/");
        String vd = visitorData;
        if (vd != null) h.put("X-Goog-Visitor-Id", vd);
        return h;
    }

    private JsonObject call(String endpoint, JsonObject body) throws Exception {
        Long until = catalogPauseUntil.get(endpoint);
        if (until != null && System.nanoTime() - until < 0) throw new CatalogUnavailable();
        JsonObject client = new JsonObject();
        client.addProperty("clientName", "WEB_REMIX");
        client.addProperty("clientVersion", WEB_REMIX_VERSION);
        client.addProperty("hl", language());
        String vd = visitorData;
        if (vd != null) client.addProperty("visitorData", vd);
        JsonObject ctx = new JsonObject();
        ctx.add("client", client);
        body.add("context", ctx);
        SafeHttp.Reply r = API.send("POST", MUSIC + "/youtubei/v1/" + endpoint + "?prettyPrint=false", headers(), body.toString());
        if (r.status() == 403) {
            catalogPauseUntil.put(endpoint, System.nanoTime() + Duration.ofMinutes(10).toNanos());
            MusicPlayerMod.LOGGER.info("YouTube Music: HTTP 403, pausing {} requests for 10 minutes", endpoint);
            throw new CatalogUnavailable();
        }
        if (r.status() / 100 != 2) throw new IOException("YouTube Music: HTTP " + r.status());
        JsonObject o = parse(r.body());
        String v = Json.str(Json.obj(o, "responseContext"), "visitorData");
        if (!v.isEmpty()) visitorData = v;
        return o;
    }

    private static String language() {
        String l = Locale.getDefault().getLanguage();
        return l == null || l.isEmpty() ? "en" : l;
    }

    // --- поиск и страницы ---

    @Override public CompletableFuture<List<Track>> search(String q) {
        return Background.run(() -> searchSongs(q));
    }

    List<Track> searchSongs(String q) throws Exception {
        List<Track> songs;
        try { songs = musicSongs(q); }
        catch (CatalogUnavailable denied) { return YouTubeCatalog.search(q).tracks(); }
        if (!songs.isEmpty() || q.isBlank()) return songs;
        return YouTubeCatalog.search(q).tracks();
    }

    private List<Track> musicSongs(String q) throws Exception {
        JsonObject body = new JsonObject();
        body.addProperty("query", q);
        body.addProperty("params", PARAMS_SONGS);
        return tracks(call("search", body), null, null, null);
    }

    private List<MusicEntity> searchEntities(String q, String params, MusicEntity.Kind kind) throws Exception {
        JsonObject body = new JsonObject();
        body.addProperty("query", q);
        body.addProperty("params", params);
        List<MusicEntity> out = new ArrayList<>();
        for (JsonObject r : all(call("search", body), "musicResponsiveListItemRenderer")) {
            String id = browseId(Json.obj(r, "navigationEndpoint"));
            if (id.isEmpty()) continue;
            String title = column(r, 0);
            String sub = column(r, 1);
            // «Album • Daft Punk • 2001» → «Daft Punk • 2001»: тип и так виден по вкладке
            int dot = sub.indexOf(" • ");
            if (dot > 0 && kind != MusicEntity.Kind.PLAYLIST) sub = sub.substring(dot + 3);
            out.add(new MusicEntity(kind, id, title, sub, thumb(r)));
        }
        return out;
    }

    @Override public CompletableFuture<SearchAll> browseSearch(String q) {
        // A refused catalog request previously caused four simultaneous errors per search.
        // Ask for the optional tabs only after the main search has succeeded.
        return Background.run(() -> musicSongs(q)).thenCompose(songs -> {
            var artists = entities(q, PARAMS_ARTISTS, MusicEntity.Kind.ARTIST);
            var albums = entities(q, PARAMS_ALBUMS, MusicEntity.Kind.ALBUM);
            var playlists = entities(q, PARAMS_PLAYLISTS, MusicEntity.Kind.PLAYLIST);
            return CompletableFuture.allOf(artists, albums, playlists).thenApply(v -> {
                List<MusicEntity> pls = new ArrayList<>();
                pls.add(MusicEntity.MINE);
                pls.addAll(playlists.join());
                return new SearchAll(songs, artists.join(), albums.join(), pls);
            });
        }).thenCompose(result -> {
            // YouTube Music sometimes sends HTTP 200 with no items. Preserve real music categories.
            if (!result.tracks().isEmpty() || q.isBlank()) return CompletableFuture.completedFuture(result);
            return Background.run(() -> YouTubeCatalog.search(q)).thenApply(web ->
                    new SearchAll(web.tracks(), result.artists(), result.albums(),
                            result.playlists().size() > 1 ? result.playlists() : web.playlists()))
                    .exceptionally(error -> result);
        }).exceptionallyCompose(error -> error.getCause() instanceof CatalogUnavailable
                ? Background.run(() -> YouTubeCatalog.search(q))
                : CompletableFuture.failedFuture(error));
    }

    private CompletableFuture<List<MusicEntity>> entities(String q, String params, MusicEntity.Kind kind) {
        return Background.run(() -> searchEntities(q, params, kind)).exceptionally(e -> List.of());
    }

    @Override public CompletableFuture<Page> open(MusicEntity e) {
        // «Мои плейлисты» — сохранённые по ссылке, аккаунта нет
        if (e.isMine()) return CompletableFuture.completedFuture(new Page(e, List.of(), SavedPlaylists.list()));
        return Background.run(() -> page(e, null));
    }

    /** videoId — ролик из ссылки: микс строится вокруг него. */
    private Page page(MusicEntity e, String videoId) throws Exception {
        if (e.id().startsWith("RD")) {          // микс: страницы у него нет, есть только очередь
            List<Track> mix = panel(videoId, e.id());
            if (mix.isEmpty()) throw new IOException(T.get("err.yt_private"));
            return new Page(e.title().isEmpty() ? new MusicEntity(e.kind(), e.id(), T.get("yt.mix"), "", mix.get(0).coverUrl()) : e, mix, List.of());
        }
        JsonObject body = new JsonObject();
        body.addProperty("browseId", e.id());
        JsonObject r;
        try { r = call("browse", body); }
        catch (CatalogUnavailable denied) {
            if (e.kind() == MusicEntity.Kind.PLAYLIST && e.id().startsWith("VL"))
                return YouTubeCatalog.playlist(e);
            throw denied;
        }
        MusicEntity src = titled(e, r);
        return switch (e.kind()) {
            case ARTIST -> {
                List<MusicEntity> albums = new ArrayList<>();
                for (JsonObject two : all(r, "musicTwoRowItemRenderer")) {
                    String id = browseId(Json.obj(two, "navigationEndpoint"));
                    if (!id.startsWith("MPRE")) continue;
                    albums.add(new MusicEntity(MusicEntity.Kind.ALBUM, id, text(Json.obj(two, "title")), text(Json.obj(two, "subtitle")), thumb(two)));
                }
                yield new Page(src, tracks(r, src.title(), null, null), albums);
            }
            case ALBUM -> {
                JsonObject header = first(r, "musicResponsiveHeaderRenderer");
                String artist = header == null ? "" : text(Json.obj(header, "straplineTextOne"));
                String cover = header == null ? src.coverUrl() : thumb(header);
                yield new Page(src, tracks(r, artist.isEmpty() ? src.subtitle() : artist, src.title(), cover != null ? cover : src.coverUrl()), List.of());
            }
            default -> {
                List<Track> list = withContinuations(r, 30);
                // закрытый или удалённый плейлист: YouTube отвечает 200, но пустой страницей
                if (list.isEmpty() && e.id().startsWith("VL")) yield YouTubeCatalog.playlist(e);
                if (list.isEmpty()) throw new IOException(T.get("err.yt_private"));
                // ссылка «Поделиться» на альбом (OLAK5uy_…) приходит без шапки: название и обложка есть у его треков
                Track one = list.get(0);
                if (src.title().equals(NO_TITLE) && one.album() != null)
                    src = new MusicEntity(src.kind(), src.id(), one.album(), one.artist(), one.coverUrl());
                yield new Page(src, list, List.of());
            }
        };
    }

    private static final String NO_TITLE = "YouTube";

    /** По ссылке известен только id: название, подпись и обложку берём из шапки страницы. */
    private static MusicEntity titled(MusicEntity e, JsonObject r) {
        if (!e.title().isEmpty()) return e;
        JsonObject h = first(r, "musicResponsiveHeaderRenderer");
        if (h == null) h = first(r, "musicImmersiveHeaderRenderer");
        if (h == null) h = first(r, "musicVisualHeaderRenderer");
        if (h == null) return new MusicEntity(e.kind(), e.id(), NO_TITLE, "", null);
        String title = text(Json.obj(h, "title")), sub = text(Json.obj(h, "secondSubtitle"));
        if (sub.isEmpty()) sub = text(Json.obj(h, "subtitle"));
        return new MusicEntity(e.kind(), e.id(), title.isBlank() ? NO_TITLE : title, sub, thumb(h));
    }

    /** Длинные плейлисты отдаются кусками по 100 треков. */
    private List<Track> withContinuations(JsonObject first, int maxPages) throws Exception {
        List<Track> out = new ArrayList<>(tracks(first, null, null, null));
        JsonObject r = first;
        for (int i = 0; i < maxPages; i++) {
            String token = continuation(r);
            if (token == null) break;
            JsonObject body = new JsonObject();
            body.addProperty("continuation", token);
            r = call("browse", body);
            List<Track> more = tracks(r, null, null, null);
            if (more.isEmpty()) break;
            out.addAll(more);
        }
        return dedupe(out);
    }

    // --- разбор ответа ---

    private static List<Track> tracks(JsonObject root, String defArtist, String defAlbum, String defCover) {
        List<Track> out = new ArrayList<>();
        for (JsonObject r : all(root, "musicResponsiveListItemRenderer")) {
            Track t = parseTrack(r, defArtist, defAlbum, defCover);
            if (t != null) out.add(t);
        }
        return dedupe(out);
    }

    private static List<Track> dedupe(List<Track> in) {
        Set<String> seen = new LinkedHashSet<>();
        List<Track> out = new ArrayList<>();
        for (Track t : in) if (seen.add(t.id())) out.add(t);
        return out;
    }

    private static Track parseTrack(JsonObject r, String defArtist, String defAlbum, String defCover) {
        String videoId = Json.str(Json.obj(r, "playlistItemData"), "videoId");
        if (videoId.isEmpty()) {
            JsonObject run0 = firstRun(r, 0);
            videoId = Json.str(Json.obj(Json.obj(run0, "navigationEndpoint"), "watchEndpoint"), "videoId");
        }
        if (videoId.isEmpty()) return null;
        String title = column(r, 0);
        if (title.isBlank()) return null;

        List<String> artists = new ArrayList<>();
        String album = null, duration = null, firstPlain = null;
        JsonArray cols = Json.array(r, "flexColumns");
        for (int c = 1; c < cols.size(); c++) {
            JsonObject text = Json.obj(Json.obj(cols.get(c).getAsJsonObject(), "musicResponsiveListItemFlexColumnRenderer"), "text");
            for (JsonElement e : Json.array(text, "runs")) {
                JsonObject run = e.getAsJsonObject();
                String s = Json.str(run, "text").trim();
                if (s.isEmpty() || s.equals("•") || s.equals("&") || s.equals(",")) continue;
                String page = pageType(Json.obj(run, "navigationEndpoint"));
                if (page.endsWith("ARTIST") || page.endsWith("USER_CHANNEL")) artists.add(s);
                else if (page.endsWith("ALBUM")) { if (album == null) album = s; }
                else if (TIME.matcher(s).matches()) duration = s;
                else if (c == 1 && firstPlain == null) firstPlain = s;
            }
        }
        for (JsonElement e : Json.array(r, "fixedColumns")) {
            String s = text(Json.obj(Json.obj(e.getAsJsonObject(), "musicResponsiveListItemFixedColumnRenderer"), "text")).trim();
            if (TIME.matcher(s).matches()) duration = s;
        }
        String artist = !artists.isEmpty() ? String.join(", ", artists)
                : firstPlain != null && !firstPlain.matches("(?i).*\\b(plays|views|просмотр|прослушиван).*") ? firstPlain
                : defArtist == null ? "" : defArtist;
        String cover = thumb(r);
        return new Track(videoId, title, artist, album != null ? album : defAlbum, parseTime(duration),
                cover != null ? cover : defCover, Platform.YOUTUBE.id);
    }

    static long parseTime(String s) {
        if (s == null || !TIME.matcher(s).matches()) return 0;
        long total = 0;
        for (String p : s.split(":")) total = total * 60 + Long.parseLong(p);
        return total * 1000;
    }

    private static String column(JsonObject r, int i) {
        JsonArray cols = Json.array(r, "flexColumns");
        if (i >= cols.size() || !cols.get(i).isJsonObject()) return "";
        return text(Json.obj(Json.obj(cols.get(i).getAsJsonObject(), "musicResponsiveListItemFlexColumnRenderer"), "text"));
    }

    private static JsonObject firstRun(JsonObject r, int col) {
        JsonArray cols = Json.array(r, "flexColumns");
        if (col >= cols.size()) return new JsonObject();
        JsonArray runs = Json.array(Json.obj(Json.obj(cols.get(col).getAsJsonObject(), "musicResponsiveListItemFlexColumnRenderer"), "text"), "runs");
        return runs.isEmpty() || !runs.get(0).isJsonObject() ? new JsonObject() : runs.get(0).getAsJsonObject();
    }

    static String text(JsonObject t) {
        StringBuilder sb = new StringBuilder();
        for (JsonElement e : Json.array(t, "runs")) if (e.isJsonObject()) sb.append(Json.str(e.getAsJsonObject(), "text"));
        if (sb.length() == 0) return Json.str(t, "simpleText");
        return sb.toString();
    }

    private static String browseId(JsonObject nav) { return Json.str(Json.obj(nav, "browseEndpoint"), "browseId"); }

    private static String pageType(JsonObject nav) {
        return Json.str(Json.obj(Json.obj(Json.obj(nav, "browseEndpoint"), "browseEndpointContextSupportedConfigs"),
                "browseEndpointContextMusicConfig"), "pageType");
    }

    /** Самая крупная картинка, увеличенная до 400×400 (у музыкальных обложек размер задаётся в адресе). */
    private static String thumb(JsonObject r) {
        List<JsonElement> found = new ArrayList<>();
        findArrays(r, "thumbnails", found, 6);
        if (found.isEmpty()) return null;
        JsonArray list = found.get(0).getAsJsonArray();
        JsonElement last = list.get(list.size() - 1);
        if (!last.isJsonObject()) return null;
        String url = Json.str(last.getAsJsonObject(), "url");
        if (url.isEmpty()) return null;
        if (url.startsWith("//")) url = "https:" + url;
        // обложки читает ImageIO, а он не умеет WebP: просим у Google JPEG («-rj»)
        url = url.replace("/vi_webp/", "/vi/").replace(".webp", ".jpg");
        java.util.regex.Matcher m = THUMB_SIZE.matcher(url);
        if (m.find()) url = url.substring(0, m.start()) + "=w400-h400-l90-rj";
        return url;
    }

    private static void findArrays(JsonElement o, String key, List<JsonElement> out, int depth) {
        if (depth < 0 || !out.isEmpty()) return;
        if (o.isJsonObject()) {
            for (Map.Entry<String, JsonElement> en : o.getAsJsonObject().entrySet()) {
                if (en.getKey().equals(key) && en.getValue().isJsonArray() && !en.getValue().getAsJsonArray().isEmpty()) { out.add(en.getValue()); return; }
                findArrays(en.getValue(), key, out, depth - 1);
                if (!out.isEmpty()) return;
            }
        } else if (o.isJsonArray()) {
            for (JsonElement e : o.getAsJsonArray()) { findArrays(e, key, out, depth - 1); if (!out.isEmpty()) return; }
        }
    }

    /** Все объекты с данным ключом в порядке документа: устройство страниц у YouTube меняется, а сами элементы — нет. */
    private static List<JsonObject> all(JsonElement root, String key) {
        List<JsonObject> out = new ArrayList<>();
        collect(root, key, out);
        return out;
    }

    private static void collect(JsonElement o, String key, List<JsonObject> out) {
        if (o == null) return;
        if (o.isJsonObject()) {
            for (Map.Entry<String, JsonElement> en : o.getAsJsonObject().entrySet()) {
                if (en.getKey().equals(key) && en.getValue().isJsonObject()) out.add(en.getValue().getAsJsonObject());
                else collect(en.getValue(), key, out);
            }
        } else if (o.isJsonArray()) {
            for (JsonElement e : o.getAsJsonArray()) collect(e, key, out);
        }
    }

    static JsonObject first(JsonElement root, String key) {
        List<JsonObject> l = all(root, key);
        return l.isEmpty() ? null : l.get(0);
    }

    private static String continuation(JsonObject r) {
        JsonObject cmd = first(r, "continuationCommand");
        if (cmd != null && !Json.str(cmd, "token").isEmpty()) return Json.str(cmd, "token");
        JsonObject next = first(r, "nextContinuationData");
        return next != null && !Json.str(next, "continuation").isEmpty() ? Json.str(next, "continuation") : null;
    }

    private static JsonObject parse(String body) {
        try {
            JsonElement e = body == null || body.isBlank() ? null : JsonParser.parseString(body);
            return e != null && e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
        } catch (Exception e) {
            return new JsonObject();
        }
    }

    // --- звук ---

    @Override protected byte[] fetch(Track t, Download d) throws Exception { return fullTrack(t, d); }

    @Override public String playNote(Track t) { return reserve.note(t); }

    /** YouTube недоступен (упал два раза подряд): это время сначала спрашиваем запасные площадки, а не ждём его таймаутов. */
    private static final long DOWN_MS = 10 * 60_000;
    private volatile long downUntil;
    private volatile int failsInRow;

    /**
     * Трек целиком — свой или найденная копия трека Apple Music и Deezer. YouTube не отдал — та же песня с другой площадки.
     */
    byte[] fullTrack(Track t, Download d) throws Exception {
        boolean down = System.currentTimeMillis() < downUntil;
        if (down) {
            byte[] copy = fromReserve(t, d);
            if (copy != null) return copy;
        }
        try {
            String id = Platform.YOUTUBE.id.equals(t.provider()) ? t.id() : findMirror(t);
            byte[] data = download(id, d);
            failsInRow = 0;
            downUntil = 0;
            reserve.forget(t);
            return data;
        } catch (CancellationException e) {
            throw e;
        } catch (Exception e) {
            if (!(e instanceof NoMirror) && ++failsInRow >= 2) downUntil = System.currentTimeMillis() + DOWN_MS;
            byte[] copy = down ? null : fromReserve(t, d);
            if (copy != null) return copy;
            throw e;
        }
    }

    private byte[] fromReserve(Track t, Download d) {
        Track known = t;
        // у «Популярного» на странице артиста YouTube не пишет длительность, а без неё песню не сверить
        if (t.durationMs() <= 0 && Platform.YOUTUBE.id.equals(t.provider())) {
            try {
                for (Track p : panel(t.id(), null)) if (p.id().equals(t.id()))
                    known = new Track(t.id(), t.title(), t.artist(), t.album(), p.durationMs(), t.coverUrl(), t.provider());
            } catch (Exception e) {
                MusicPlayerMod.LOGGER.debug("YouTube: no duration for {} ({})", t.id(), e.toString());
            }
        }
        return reserve.find(known, d::cancelled);
    }

    /** На YouTube Music нет такой песни: сам YouTube при этом жив. */
    private static final class NoMirror extends IOException { NoMirror(String m) { super(m); } }

    /** Звук ролика целиком: дорожка AAC или, если её не дают, mp4 со звуком. Сработавший клиент запоминается. */
    byte[] download(String videoId, Download d) throws Exception {
        if (visitorData == null) {
            // visitorData нужен, чтобы сервер не просил «подтвердить, что вы не бот»
            try { musicSongs("music"); } catch (Exception e) { MusicPlayerMod.LOGGER.debug("YouTube: no visitorData ({})", e.toString()); }
        }
        IOException last = null;
        if (YtDlp.ready()) {
            try {
                return viaYtDlp(videoId, d);
            } catch (CancellationException e) {
                throw e;
            } catch (IOException e) {
                last = e;
                MusicPlayerMod.LOGGER.warn("YouTube: yt-dlp {} failed for {}: {} — trying built-in clients", YtDlp.version(), videoId, e.getMessage());
            }
        }
        int start = preferredClient;
        for (int k = 0; k < CLIENTS.size(); k++) {
            int i = (start + k) % CLIENTS.size();
            Client c = CLIENTS.get(i);
            d.check();
            JsonObject player;
            try {
                player = player(videoId, c);
            } catch (CancellationException e) {
                throw e;
            } catch (IOException e) {
                last = e;
                MusicPlayerMod.LOGGER.warn("YouTube: {} player failed for {}: {}", c.label(), videoId, e.getMessage());
                continue;
            }
            boolean skipAdaptive = System.currentTimeMillis() < adaptiveBlockedUntil[i];
            List<JsonObject> formats = candidates(player, skipAdaptive);
            MusicPlayerMod.LOGGER.debug("YouTube: {} for {}: {}{}", c.label(), videoId, describe(player),
                    skipAdaptive ? " (audio-only skipped: 403 recently)" : "");
            if (formats.isEmpty()) {
                last = new IOException(T.get("err.yt_no_aac"));
                MusicPlayerMod.LOGGER.warn("YouTube: {} gave no playable AAC format for {}: {}", c.label(), videoId, describe(player));
                continue;
            }
            for (JsonObject f : formats) {
                d.check();
                String itag = Json.str(f, "itag");
                boolean muxed = !Json.str(f, "mimeType").startsWith("audio/");
                try {
                    byte[] data = fetchChunks(Json.str(f, "url"), parseLong(Json.str(f, "contentLength")), c.userAgent(), d);
                    preferredClient = i;
                    MusicPlayerMod.LOGGER.info("YouTube: {} via {} itag {} ({} KB{})", videoId, c.label(), itag, data.length / 1024,
                            muxed ? ", video+audio" : "");
                    return data;
                } catch (CancellationException e) {
                    throw e;
                } catch (IOException e) {
                    last = e;
                    MusicPlayerMod.LOGGER.warn("YouTube: {} itag {} download failed for {}: {}", c.label(), itag, videoId, e.getMessage());
                    if (!muxed && String.valueOf(e.getMessage()).startsWith("HTTP 403")) adaptiveBlockedUntil[i] = System.currentTimeMillis() + ADAPTIVE_BLOCK_MS;
                }
            }
        }
        throw new IOException(T.get("err.yt_stream", last == null ? "?" : last.getMessage()));
    }

    private static final long YTDLP_TIMEOUT_MS = 5 * 60_000;
    /** За это время должен прийти хотя бы первый байт: иначе YouTube заблокирован, и ждать пять минут незачем. */
    private static final long YTDLP_FIRST_BYTE_MS = 45_000;

    /** Звук через yt-dlp: он пишет файл в stdout, мы читаем его целиком. Трек переключили или завис — процесс убиваем. */
    private byte[] viaYtDlp(String videoId, Download d) throws Exception {
        long started = System.currentTimeMillis();
        Process p = new ProcessBuilder(YtDlp.audioCommand(videoId)).start();
        java.util.Deque<String> errors = new java.util.ArrayDeque<>();
        Thread err = new Thread(() -> {
            try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(p.getErrorStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.isBlank()) continue;
                    synchronized (errors) {
                        errors.addLast(line.trim());
                        while (errors.size() > 12) errors.removeFirst();
                    }
                }
            } catch (IOException ignored) {
            }
        }, "musicplayer-ytdlp-err");
        err.setDaemon(true);
        err.start();
        Thread watchdog = new Thread(() -> {
            while (p.isAlive()) {
                long ms = System.currentTimeMillis() - started;
                if (d.cancelled() || ms > YTDLP_TIMEOUT_MS || d.received() == 0 && ms > YTDLP_FIRST_BYTE_MS) { p.destroyForcibly(); return; }
                try { Thread.sleep(300); } catch (InterruptedException e) { return; }
            }
        }, "musicplayer-ytdlp-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
        try {
            byte[] data = d.readAll(p.getInputStream(), -1);
            if (!p.waitFor(15, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly();
            err.join(2000);
            d.check();
            int code = p.isAlive() ? -1 : p.exitValue();
            List<String> lines;
            synchronized (errors) { lines = List.copyOf(errors); }
            for (String l : lines) MusicPlayerMod.LOGGER.debug("yt-dlp: {}", l);
            if (code != 0 || data.length == 0) {
                String reason = lines.stream().filter(l -> l.startsWith("ERROR")).reduce((a, b) -> b).orElse(lines.isEmpty() ? "no output" : lines.get(lines.size() - 1));
                if (data.length == 0 && System.currentTimeMillis() - started > YTDLP_FIRST_BYTE_MS) reason = "timeout";
                throw new IOException("exit " + code + ": " + reason);
            }
            MusicPlayerMod.LOGGER.info("YouTube: {} via yt-dlp {} ({} KB, {} ms)", videoId, YtDlp.version(), data.length / 1024, System.currentTimeMillis() - started);
            return data;
        } finally {
            if (p.isAlive()) p.destroyForcibly();
            watchdog.interrupt();
        }
    }

    private JsonObject player(String videoId, Client c) throws Exception {
        JsonObject client = new JsonObject();
        client.addProperty("clientName", c.name());
        client.addProperty("clientVersion", c.version());
        client.addProperty("hl", "en");
        String vd = visitorData;
        if (vd != null) client.addProperty("visitorData", vd);
        for (Map.Entry<String, Object> e : c.extra().entrySet()) {
            if (e.getValue() instanceof Number n) client.addProperty(e.getKey(), n);
            else client.addProperty(e.getKey(), String.valueOf(e.getValue()));
        }
        JsonObject ctx = new JsonObject();
        ctx.add("client", client);
        JsonObject body = new JsonObject();
        body.add("context", ctx);
        body.addProperty("videoId", videoId);
        body.addProperty("contentCheckOk", true);
        body.addProperty("racyCheckOk", true);

        Map<String, String> h = new HashMap<>();
        h.put("Content-Type", "application/json");
        h.put("User-Agent", c.userAgent());
        h.put("X-YouTube-Client-Name", String.valueOf(c.id()));
        h.put("X-YouTube-Client-Version", c.version());
        h.put("Origin", "https://www.youtube.com");
        if (vd != null) h.put("X-Goog-Visitor-Id", vd);
        SafeHttp.Reply r = API.send("POST", "https://www.youtube.com/youtubei/v1/player?prettyPrint=false", h, body.toString());
        if (r.status() / 100 != 2) throw new IOException("HTTP " + r.status());
        JsonObject o = parse(r.body());
        JsonObject ps = Json.obj(o, "playabilityStatus");
        String status = Json.str(ps, "status");
        if (!"OK".equals(status)) {
            String reason = Json.str(ps, "reason");
            throw new IOException((status.isEmpty() ? "no status" : status) + (reason.isEmpty() ? "" : ": " + reason));
        }
        return o;
    }

    /**
     * Что можно сыграть, лучшее первым: дорожки AAC (m4a, itag 140 впереди), затем mp4 со звуком (itag 18).
     * Opus/WebM встроенный декодер не умеет, ссылки с шифром подписи без JS не открыть — их не берём.
     */
    private static List<JsonObject> candidates(JsonObject player, boolean skipAdaptive) {
        JsonObject sd = Json.obj(player, "streamingData");
        List<JsonObject> audio = new ArrayList<>();
        if (!skipAdaptive) {
            for (JsonElement e : Json.array(sd, "adaptiveFormats")) {
                if (!e.isJsonObject()) continue;
                JsonObject f = e.getAsJsonObject();
                if (Json.str(f, "mimeType").startsWith("audio/mp4") && !Json.str(f, "url").isEmpty()) audio.add(f);
            }
            audio.sort((x, y) -> Long.compare(score(y), score(x)));
        }
        List<JsonObject> out = new ArrayList<>(audio.isEmpty() ? audio : audio.subList(0, 1));
        for (JsonElement e : Json.array(sd, "formats")) {
            if (!e.isJsonObject()) continue;
            JsonObject f = e.getAsJsonObject();
            String mime = Json.str(f, "mimeType");
            if (mime.startsWith("video/mp4") && mime.contains("mp4a") && !Json.str(f, "url").isEmpty()) { out.add(f); break; }
        }
        return out;
    }

    private static long score(JsonObject f) {
        return "140".equals(Json.str(f, "itag")) ? Long.MAX_VALUE : parseLong(Json.str(f, "bitrate"));
    }

    /** Короткая сводка ответа плеера для лога: какие форматы пришли и с ссылкой ли они. */
    private static String describe(JsonObject player) {
        JsonObject sd = Json.obj(player, "streamingData");
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (String key : new String[]{"formats", "adaptiveFormats"}) {
            for (JsonElement e : Json.array(sd, key)) {
                if (!e.isJsonObject()) continue;
                JsonObject f = e.getAsJsonObject();
                String mime = Json.str(f, "mimeType");
                if (key.equals("adaptiveFormats") && !mime.startsWith("audio/")) continue;
                int semi = mime.indexOf(';');
                sb.append(n++ == 0 ? "" : ", ").append(Json.str(f, "itag")).append(' ').append(semi < 0 ? mime : mime.substring(0, semi))
                        .append(Json.str(f, "url").isEmpty() ? (Json.str(f, "signatureCipher").isEmpty() ? " no-url" : " ciphered") : "");
            }
        }
        if (!Json.str(sd, "hlsManifestUrl").isEmpty()) sb.append(n++ == 0 ? "" : ", ").append("hls");
        if (!Json.str(sd, "serverAbrStreamingUrl").isEmpty()) sb.append(n++ == 0 ? "" : ", ").append("sabr");
        return n == 0 ? "no streamingData" : sb.toString();
    }

    /** googlevideo режет скорость длинным запросам, поэтому качаем кусками по мегабайту. */
    private static byte[] fetchChunks(String url, long length, String userAgent, Download d) throws Exception {
        Map<String, String> h = Map.of("User-Agent", userAgent, "Accept", "*/*");
        if (length <= 0) {
            HttpResponse<InputStream> r = CDN.open("GET", url, h);
            if (r.statusCode() / 100 != 2) { r.body().close(); throw new IOException("HTTP " + r.statusCode()); }
            return d.readAll(r.body(), r.headers().firstValueAsLong("Content-Length").orElse(-1));
        }
        if (length > MAX_TRACK_BYTES) throw new IOException(T.get("err.track_too_big"));
        d.total(length);
        ByteArrayOutputStream out = new ByteArrayOutputStream((int) length);
        int failures = 0;
        while (out.size() < length) {
            d.check();
            long from = out.size(), to = Math.min(length, from + CHUNK) - 1;
            try {
                HttpResponse<InputStream> r = CDN.open("GET", url + "&range=" + from + "-" + to, h);
                if (r.statusCode() / 100 != 2) { r.body().close(); throw new IOException("HTTP " + r.statusCode()); }
                int before = out.size();
                try (InputStream in = r.body()) {
                    byte[] buf = new byte[32 * 1024];
                    int n;
                    while ((n = in.read(buf)) >= 0) {
                        d.check();
                        out.write(buf, 0, (int) Math.min(n, length - out.size()));
                        d.done(out.size());
                        if (out.size() >= length) break;
                    }
                }
                if (out.size() == before) throw new IOException(T.get("err.empty_stream"));
                failures = 0;
            } catch (CancellationException e) {
                throw e;
            } catch (IOException e) {
                if (++failures > 3 || e.getMessage() != null && e.getMessage().startsWith("HTTP 403")) throw e;
                Thread.sleep(500L * failures);
            }
        }
        return out.toByteArray();
    }

    // --- копии треков для Apple Music и Deezer ---

    /** Ищет тот же трек на YouTube Music: совпадение названия, исполнителя и длительности. */
    String findMirror(Track t) throws Exception {
        String key = norm(firstArtist(t.artist())) + "|" + norm(t.title());
        String hit = mirrors.get(key);
        if (hit != null) return hit;
        List<Track> found = searchSongs((firstArtist(t.artist()) + " " + t.title()).trim());
        Track best = null;
        int bestScore = 2;
        String title = norm(t.title()), artist = norm(firstArtist(t.artist()));
        for (Track f : found) {
            String ft = norm(f.title()), fa = norm(f.artist());
            int score = 0;
            if (ft.equals(title)) score += 4;
            else if (!title.isEmpty() && (ft.contains(title) || title.contains(ft))) score += 1;
            else continue;
            if (!artist.isEmpty() && (fa.contains(artist) || artist.contains(fa) && !fa.isEmpty())) score += 3;
            if (t.durationMs() > 0 && f.durationMs() > 0) {
                long diff = Math.abs(t.durationMs() - f.durationMs());
                if (diff <= 3000) score += 3;
                else if (diff <= 10_000) score += 1;
                else if (diff > 30_000) score -= 4;
            }
            if (score > bestScore) { best = f; bestScore = score; }
        }
        if (best == null) {
            MusicPlayerMod.LOGGER.info("YouTube: no copy of \"{} — {}\" among {} results", t.artist(), t.title(), found.size());
            throw new NoMirror(T.get("err.mirror_not_found"));
        }
        MusicPlayerMod.LOGGER.debug("YouTube: copy of \"{} — {}\" is {} \"{} — {}\" (score {})", t.artist(), t.title(), best.id(), best.artist(), best.title(), bestScore);
        mirrors.put(key, best.id());
        return best.id();
    }

    static String firstArtist(String artist) {
        if (artist == null) return "";
        int cut = artist.indexOf(',');
        return (cut < 0 ? artist : artist.substring(0, cut)).trim();
    }

    /** Без скобок, «feat.» и знаков: «Song (Remastered 2011)» и «song» — одно и то же. */
    static String norm(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT)
                .replaceAll("[(\\[].*?[)\\]]", " ")
                .replaceAll("\\b(feat|ft)\\..*", " ")
                .replace('ё', 'е')
                .replaceAll("[^\\p{L}\\p{N}]+", " ")
                .trim();
    }

    private static long parseLong(String s) {
        try { return s == null || s.isEmpty() ? 0 : Long.parseLong(s); } catch (NumberFormatException e) { return 0; }
    }
}
