package dev.musicplayer.provider;

import dev.musicplayer.util.T;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.musicplayer.audio.Mp3Player;
import dev.musicplayer.audio.AudioEngine;
import dev.musicplayer.audio.FlacPlayer;
import dev.musicplayer.audio.FlacDecoder;
import dev.musicplayer.config.PlayerConfig;
import dev.musicplayer.config.PlayerConfig.YmQuality;
import dev.musicplayer.config.TokenStore;
import dev.musicplayer.lyrics.LrcParser;
import dev.musicplayer.model.LyricLine;
import dev.musicplayer.model.MusicEntity;
import dev.musicplayer.model.Page;
import dev.musicplayer.model.Platform;
import dev.musicplayer.model.Track;
import dev.musicplayer.util.Browser;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import dev.musicplayer.jlayer.Bitstream;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Яндекс Музыка через НЕОФИЦИАЛЬНЫЙ API (api.music.yandex.net) — официального публичного API у сервиса нет.
 * Вход: по коду на ya.ru/device или, по-старому, ссылкой с токеном из адресной строки после входа на oauth.yandex.ru.
 */
public final class YandexMusicProvider implements MusicProvider, ReserveSource {
    public static final String OAUTH_URL =
            "https://oauth.yandex.ru/authorize?response_type=token&client_id=" + YandexMusicProvider.CLIENT_ID;
    private static final int MAX_TRACK_BYTES = 120 * 1024 * 1024;
    private static final String API = "https://api.music.yandex.net";
    private static final String FILE_KEY = "kzqU4XhfCaY6B6JTHODeq5";
    private static final String LYRICS_SIGN_KEY = "p93jhgh689SBReK6ghtw62";

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NORMAL).build();
    private static final ExecutorService EXEC = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "musicplayer-net"); t.setDaemon(true); return t;
    });

    private volatile String token = TokenStore.get("yandexToken");
    private volatile String uid;
    private volatile String accountName = "";
    private final Set<String> likedIds = ConcurrentHashMap.newKeySet();
    private volatile boolean verified;
    private long authRequest, verificationDue;
    private int retrySeconds;
    private boolean verifying;

    boolean hasToken() { return token != null && !token.isBlank(); }

    synchronized void retryVerification(boolean force) {
        if (!hasToken() || verified || verifying) return;
        if (force || System.nanoTime() - verificationDue >= 0) verifyAsync();
    }
    private void retryLater() {
        retrySeconds = retrySeconds == 0 ? 2 : Math.min(60, retrySeconds * 2);
        verificationDue = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(retrySeconds);
    }
    private volatile CompletableFuture<Void> loginFuture;

    public final YnisonDevice remote = new YnisonDevice(this);
    String ynisonToken() { return isLoggedIn() ? token : null; }
    boolean buffering() { return playLoading; }
    CompletableFuture<List<Track>> remoteTracks(List<String> ids) { return async(() -> fetchTracks(ids)); }

    private final Mp3Player mp3 = new Mp3Player();
    private final FlacPlayer flac = new FlacPlayer();
    private volatile AudioEngine player = mp3;
    private static String option(Enum<?> value) {
        return value.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
    }
    private static String prefix(YmQuality q) { return q == YmQuality.HQ ? "fi1-" : option(q) + "-"; }
    private static String prefix() { return prefix(PlayerConfig.get().ymQuality); }
    private static boolean isFlac(byte[] b) {
        return b.length >= 4 && b[0]=='f' && b[1]=='L' && b[2]=='a' && b[3]=='C';
    }
    private final AtomicInteger generation = new AtomicInteger();
    private volatile Runnable finished;

    public YandexMusicProvider() {
        if (token != null) verifyAsync();
    }

    @Override public Platform platform() { return Platform.YANDEX; }
    @Override public boolean isLoggedIn() { return token != null && verified; }

    @Override public String accountName() { return accountName; }

    @Override public boolean supportsLikes() { return true; }

    @Override public java.util.Set<MusicEntity.Kind> searchKinds() {
        return java.util.Set.of(MusicEntity.Kind.ARTIST, MusicEntity.Kind.ALBUM, MusicEntity.Kind.PLAYLIST, MusicEntity.Kind.STATION);
    }

    @Override public boolean hasMyPlaylists() { return true; }

    @Override public boolean isLiked(String trackId) { return trackId != null && likedIds.contains(trackId); }

    private void readAccount(JsonObject result) {
        JsonObject acc = result.getAsJsonObject("account");
        String accountId = str(acc, "uid");
        if (accountId.isBlank()) throw new IllegalStateException("Missing Yandex account ID");
        String n = str(acc, "displayName");
        if (n.isEmpty()) n = str(acc, "fullName");
        if (n.isEmpty()) n = str(acc, "login");
        JsonObject plus = result.has("plus") && result.get("plus").isJsonObject() ? result.getAsJsonObject("plus") : null;
        if (plus != null && plus.has("hasPlus") && plus.get("hasPlus").isJsonPrimitive()) onPlus(plus.get("hasPlus").getAsBoolean());
        uid = accountId;
        accountName = n;
    }

    /** Треки, которые Яндекс отдал 30-секундным превью (нет Плюса): такие не кэшируем. */
    private final Set<String> previews = ConcurrentHashMap.newKeySet();

    /**
     * Без Плюса Яндекс отдаёт превью, и раньше они оседали в кэше: купил Плюс, а трек всё равно играет 30 секунд
     * из кэша. Помним, что кэш собирался без Плюса, и при появлении Плюса чистим его один раз.
     */
    private void onPlus(boolean has) {
        java.nio.file.Path dir = dev.musicplayer.Env.configDir();
        java.nio.file.Path noPlus = dir.resolve("overtone-yandex-noplus"), ok = dir.resolve("overtone-yandex-cache-ok");
        try {
            if (!has) {
                if (!java.nio.file.Files.exists(noPlus)) java.nio.file.Files.writeString(noPlus, "");
                return;
            }
            previews.clear();
            fallbackIds.clear();
            // старые версии мода кэшировали превью без отметки — после обновления чистим один раз
            if (java.nio.file.Files.exists(noPlus) || !java.nio.file.Files.exists(ok)) {
                dev.musicplayer.MusicPlayerMod.LOGGER.info("Yandex Plus is active: dropping audio cache that may hold 30-second previews");
                cache.clear();
                java.nio.file.Files.deleteIfExists(noPlus);
                java.nio.file.Files.writeString(ok, "");
            }
        } catch (Exception e) {
            dev.musicplayer.MusicPlayerMod.LOGGER.warn("Yandex Plus cache check failed", e);
        }
    }

    private void refreshLikes() {
        String owner = uid;
        async(() -> {
            JsonObject r = getResult(API + "/users/" + owner + "/likes/tracks");
            Set<String> ids = new java.util.HashSet<>();
            for (JsonElement e : r.getAsJsonObject("library").getAsJsonArray("tracks"))
                ids.add(e.getAsJsonObject().get("id").getAsString());
            synchronized (this) {
                if (!java.util.Objects.equals(uid, owner)) return null;
                likedIds.clear();
                likedIds.addAll(ids);
            }
            return null;
        }).exceptionally(e -> null);
    }

    @Override public CompletableFuture<Void> setLiked(Track t, boolean like) {
        return async(() -> {
            String path = like ? "/likes/tracks/add-multiple" : "/likes/tracks/remove";
            HttpRequest req = base(API + "/users/" + uid + path)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString("track-ids=" + enc(t.id())))
                    .build();
            send(req);
            if (like) likedIds.add(t.id()); else likedIds.remove(t.id());
            return null;
        });
    }

    public CompletableFuture<Void> login() {
        Browser.open(OAUTH_URL);
        loginFuture = new CompletableFuture<>();
        return loginFuture;
    }

    public synchronized CompletableFuture<Void> submitToken(String input) {
        String candidate = extractToken(input);
        if (candidate.isEmpty()) return CompletableFuture.failedFuture(new IOException(T.get("err.empty_token")));
        return verify(candidate, true);
    }

    private synchronized void verifyAsync() {
        if (hasToken() && !verifying) verify(token, false);
    }

    private CompletableFuture<Void> verify(String candidate, boolean explicit) {
        long request = ++authRequest;
        verifying = true;
        return async(() -> {
            try {
                // Check the candidate in isolation. Never expose an unverified token to the device socket.
                var req = base(API + "/account/status", candidate).GET().build();
                var account = send(req).getAsJsonObject("result");
                synchronized (this) {
                    if (request != authRequest) throw new java.util.concurrent.CancellationException();
                    readAccount(account);
                    if (!candidate.equals(token)) likedIds.clear();
                    token = candidate;
                    verified = true;
                    verifying = false;
                    retrySeconds = 0;
                    if (explicit) TokenStore.set("yandexToken", candidate);
                    TokenStore.putAccount(uid, accountName, candidate);
                    refreshLikes();
                }
            } catch (Exception e) {
                synchronized (this) {
                    if (request != authRequest) throw e;
                    verifying = false;
                    if (e instanceof RejectedToken) {
                        TokenStore.removeAccountByToken(candidate);
                        if (candidate.equals(token)) {
                            token = null;
                            verified = false;
                            uid = null;
                            accountName = "";
                            likedIds.clear();
                            TokenStore.set("yandexToken", null);
                        }
                    } else if (hasToken() && !verified) retryLater();
                }
                if (explicit) throw e;
                dev.musicplayer.MusicPlayerMod.LOGGER.warn("Yandex account check: {}", e.getClass().getSimpleName());
                return null;
            }
            CompletableFuture<Void> f = loginFuture;
            if (explicit && f != null) f.complete(null);
            return null;
        });
    }

    /** Код для страницы ya.ru/device и до какого момента он действует. */
    public record DeviceCode(String userCode, String url, long expiresAt) {}

    private static final String CLIENT_ID = "23cabbbdc6cd418abb4b39c32c41195d";
    /** Секрет официального Android-приложения Яндекс Музыки, им пользуются все сторонние клиенты. */
    private static final String CLIENT_SECRET = "53bc75238f0c4d08a118e51fe9203300";
    private final AtomicInteger codeLogin = new AtomicInteger();

    /**
     * Вход по коду (OAuth device flow): игра показывает короткий код, человек вводит его на ya.ru/device и
     * нажимает «Разрешить», а токен игра забирает сама. Ничего не надо выковыривать из адресной строки, поэтому
     * не мешает и переадресация на music.yandex.kz, из-за которой токен в ссылке терялся.
     */
    public CompletableFuture<Void> loginWithCode(java.util.function.Consumer<DeviceCode> onCode) {
        int my = codeLogin.incrementAndGet();
        return async(() -> {
            String deviceId = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 24);
            JsonObject c = oauth("/device/code", "client_id=" + CLIENT_ID + "&device_id=" + deviceId + "&device_name=" + enc("Minecraft (Overtone)"));
            String deviceCode = str(c, "device_code"), userCode = str(c, "user_code");
            if (deviceCode.isEmpty() || userCode.isEmpty()) throw new IOException(T.get("err.code_failed"));
            long expires = System.currentTimeMillis() + c.get("expires_in").getAsLong() * 1000;
            long interval = Math.max(2, c.has("interval") ? c.get("interval").getAsLong() : 5) * 1000;
            String url = str(c, "verification_url").isEmpty() ? "https://ya.ru/device" : str(c, "verification_url");
            onCode.accept(new DeviceCode(userCode, url, expires));

            String body = "grant_type=device_code&code=" + enc(deviceCode) + "&client_id=" + CLIENT_ID + "&client_secret=" + CLIENT_SECRET;
            while (System.currentTimeMillis() < expires) {
                Thread.sleep(interval);
                if (codeLogin.get() != my) throw new java.util.concurrent.CancellationException();
                JsonObject r = oauth("/token", body);
                String accessToken = str(r, "access_token");
                if (!accessToken.isEmpty()) {
                    submitToken(accessToken).join();
                    return null;
                }
                switch (str(r, "error")) {
                    case "authorization_pending" -> { }
                    case "slow_down" -> interval += 5000;
                    case "access_denied" -> throw new IOException(T.get("err.code_denied"));
                    case "expired_token" -> throw new IOException(T.get("err.code_expired"));
                    default -> throw new IOException(str(r, "error_description").isEmpty() ? str(r, "error") : str(r, "error_description"));
                }
            }
            throw new IOException(T.get("err.code_expired"));
        });
    }

    public void cancelCodeLogin() { codeLogin.incrementAndGet(); }

    /** Ответ OAuth-сервера; ошибки он отдаёт с кодом 400 и телом JSON, их разбирает вызывающий. */
    private static JsonObject oauth(String path, String form) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://oauth.yandex.ru" + path))
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        HttpResponse<String> r = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        try {
            return JsonParser.parseString(r.body()).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new IOException("oauth.yandex.ru: HTTP " + r.statusCode());
        }
    }

    private static String extractToken(String s) {
        if (s == null) return "";
        s = s.trim();
        int i = s.indexOf("access_token=");
        if (i >= 0) {
            s = s.substring(i + "access_token=".length());
            int amp = s.indexOf('&');
            if (amp >= 0) s = s.substring(0, amp);
        }
        return s.trim();
    }

    /** Токен остаётся в списке сохранённых аккаунтов — его можно выбрать на экране входа. */
    @Override public synchronized void logout() {
        ++authRequest;
        verifying = false;
        retrySeconds = 0;
        generation.incrementAndGet();
        desired = Set.of(); currentId = null; prefetchList = List.of(); playLoading = false;
        player.stop();
        token = null; uid = null; verified = false; accountName = "";
        likedIds.clear();
        TokenStore.set("yandexToken", null);
    }

    public List<TokenStore.Account> savedAccounts() { return TokenStore.accounts(); }

    public void forgetAccount(TokenStore.Account a) {
        if (a == null) return;
        if (a.uid() != null) TokenStore.removeAccountByUid(a.uid());
        TokenStore.removeAccountByToken(a.token());
    }

    @Override public CompletableFuture<List<Track>> search(String query) {
        return async(() -> {
            JsonObject r = getResult(API + "/search?text=" + enc(query) + "&nocorrect=false&type=track&page=0");
            List<Track> out = new ArrayList<>();
            JsonObject tracks = r.getAsJsonObject("tracks");
            if (tracks == null || !tracks.has("results")) return out;
            for (JsonElement e : tracks.getAsJsonArray("results")) out.add(parseTrack(e.getAsJsonObject()));
            return out;
        });
    }

    public record SearchAll(List<Track> tracks, List<MusicEntity> artists, List<MusicEntity> albums, List<MusicEntity> playlists) {}

    /** Один запрос на все вкладки поиска: треки, артисты, альбомы, плейлисты. */
    public CompletableFuture<SearchAll> searchAll(String query) {
        return async(() -> {
            JsonObject r = getResult(API + "/search?text=" + enc(query) + "&nocorrect=false&type=all&page=0");
            List<Track> tracks = new ArrayList<>();
            for (JsonObject o : results(r, "tracks")) tracks.add(parseTrack(o));
            List<MusicEntity> artists = new ArrayList<>(), albums = new ArrayList<>();
            List<MusicEntity> playlists = new ArrayList<>(List.of(MusicEntity.MINE));
            for (JsonObject o : results(r, "artists")) artists.add(artistOf(o));
            for (JsonObject o : results(r, "albums")) albums.add(albumOf(o));
            for (JsonObject o : results(r, "playlists")) {
                MusicEntity p = playlistOf(o);
                if (p != null) playlists.add(p);
            }
            return new SearchAll(tracks, artists, albums, playlists);
        });
    }

    private static List<JsonObject> results(JsonObject r, String key) {
        List<JsonObject> out = new ArrayList<>();
        if (!r.has(key) || !r.get(key).isJsonObject()) return out;
        JsonObject block = r.getAsJsonObject(key);
        if (!block.has("results") || !block.get("results").isJsonArray()) return out;
        for (JsonElement e : block.getAsJsonArray("results")) if (e.isJsonObject()) out.add(e.getAsJsonObject());
        return out;
    }

    private static String imageUrl(JsonObject o) {
        String uri = "";
        if (o.has("coverUri") && !o.get("coverUri").isJsonNull()) uri = o.get("coverUri").getAsString();
        else if (o.has("cover") && o.get("cover").isJsonObject()) uri = str(o.getAsJsonObject("cover"), "uri");
        else if (o.has("ogImage") && !o.get("ogImage").isJsonNull()) uri = o.get("ogImage").getAsString();
        return uri.isEmpty() ? null : "https://" + uri.replace("%%", "200x200");
    }

    private static String artistNames(JsonObject o) {
        List<String> names = new ArrayList<>();
        if (o.has("artists") && o.get("artists").isJsonArray())
            for (JsonElement a : o.getAsJsonArray("artists")) if (a.isJsonObject()) names.add(str(a.getAsJsonObject(), "name"));
        return String.join(", ", names);
    }

    private static MusicEntity artistOf(JsonObject o) {
        return new MusicEntity(MusicEntity.Kind.ARTIST, str(o, "id"), str(o, "name"), T.get("entity.artist"), imageUrl(o));
    }

    private static MusicEntity albumOf(JsonObject o) {
        String by = artistNames(o), year = str(o, "year");
        String sub = T.get("entity.album") + (by.isEmpty() ? "" : " · " + by) + (year.isEmpty() ? "" : " · " + year);
        String title = str(o, "title");
        String version = str(o, "version");
        return new MusicEntity(MusicEntity.Kind.ALBUM, str(o, "id"), version.isEmpty() ? title : title + " (" + version + ")", sub, imageUrl(o));
    }

    private static MusicEntity playlistOf(JsonObject o) {
        String uid = str(o, "uid"), kind = str(o, "kind");
        if (uid.isEmpty() && o.has("owner") && o.get("owner").isJsonObject()) uid = str(o.getAsJsonObject("owner"), "uid");
        if (uid.isEmpty() || kind.isEmpty()) return null;
        String owner = o.has("owner") && o.get("owner").isJsonObject() ? str(o.getAsJsonObject("owner"), "name") : "";
        if (owner.isEmpty() && o.has("owner") && o.get("owner").isJsonObject()) owner = str(o.getAsJsonObject("owner"), "login");
        String sub = T.get("entity.playlist") + (owner.isEmpty() ? "" : " · " + owner)
                + (o.has("trackCount") ? " · " + T.tracks(o.get("trackCount").getAsInt()) : "");
        return new MusicEntity(MusicEntity.Kind.PLAYLIST, uid + ":" + kind, str(o, "title"), sub, imageUrl(o));
    }

    /** Открывает артиста, альбом или плейлист: что внутри, зависит от вида. Неофициальный API, поэтому разбор терпимый к пропущенным полям. */
    public CompletableFuture<Page> open(MusicEntity e) {
        return async(() -> switch (e.kind()) {
            case ARTIST -> openArtist(e);
            case ALBUM -> openAlbum(e);
            case PLAYLIST -> e.isMine() ? openMyPlaylists(e) : openPlaylist(e);
            case STATION -> throw new IllegalArgumentException("a station is started as a wave, not opened");
        });
    }

    /** Яндекс отдаёт списки страницами; забираем все, но не больше max (защита от зацикливания и огромных каталогов). */
    private List<JsonElement> paged(String url, String key, int size, int max) throws Exception {
        List<JsonElement> out = new ArrayList<>();
        String sep = url.contains("?") ? "&" : "?";
        String prevFirst = null;
        for (int page = 0; out.size() < max; page++) {
            JsonObject r;
            try {
                r = getResult(url + sep + "page=" + page + "&page-size=" + size);
            } catch (IOException ex) {
                if (page == 0) throw ex;
                break; // первая страница уже есть, остальные не вышли: показываем что получилось
            }
            JsonArray arr = r.has(key) && r.get(key).isJsonArray() ? r.getAsJsonArray(key) : null;
            if (arr == null || arr.isEmpty()) break;
            String first = arr.get(0).isJsonObject() ? str(arr.get(0).getAsJsonObject(), "id") : "";
            if (!first.isEmpty() && first.equals(prevFirst)) break; // сервер проигнорировал page и отдал то же самое
            prevFirst = first;
            for (JsonElement el : arr) out.add(el);
            int total = -1;
            if (r.has("pager") && r.get("pager").isJsonObject()) {
                JsonObject pg = r.getAsJsonObject("pager");
                if (pg.has("total") && !pg.get("total").isJsonNull()) total = pg.get("total").getAsInt();
            }
            if (total >= 0 ? out.size() >= total : arr.size() < size) break;
        }
        return out;
    }

    private Page openArtist(MusicEntity e) throws Exception {
        List<Track> tracks = new ArrayList<>();
        List<MusicEntity> albums = new ArrayList<>();
        JsonObject brief = getResult(API + "/artists/" + e.id() + "/brief-info");
        // brief-info даёт только топ (около десятка): он идёт первым, остальные треки добираем постранично
        if (brief.has("popularTracks") && brief.get("popularTracks").isJsonArray()) tracks.addAll(parseTracks(brief.getAsJsonArray("popularTracks")));
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Track t : tracks) seen.add(t.id());
        try {
            JsonArray all = new JsonArray();
            for (JsonElement el : paged(API + "/artists/" + e.id() + "/tracks", "tracks", 100, 1000)) all.add(el);
            for (Track t : parseTracks(all)) if (seen.add(t.id())) tracks.add(t);
        } catch (IOException ignored) {
            // остаётся то, что дал brief-info
        }
        JsonArray raw = new JsonArray();
        try {
            for (JsonElement el : paged(API + "/artists/" + e.id() + "/direct-albums?sort-by=year", "albums", 50, 300)) raw.add(el);
        } catch (IOException ignored) {
            // запасной вариант ниже
        }
        if (raw.isEmpty() && brief.has("albums") && brief.get("albums").isJsonArray()) raw = brief.getAsJsonArray("albums");
        for (JsonElement a : raw) if (a.isJsonObject()) albums.add(albumOf(a.getAsJsonObject()));
        return new Page(e, tracks, albums);
    }

    private Page openAlbum(MusicEntity e) throws Exception {
        JsonObject r = getResult(API + "/albums/" + e.id() + "/with-tracks");
        List<Track> tracks = new ArrayList<>();
        if (r.has("volumes") && r.get("volumes").isJsonArray())
            for (JsonElement vol : r.getAsJsonArray("volumes")) if (vol.isJsonArray()) tracks.addAll(parseTracks(vol.getAsJsonArray()));
        return new Page(e, tracks, List.of());
    }

    private Page openPlaylist(MusicEntity e) throws Exception {
        int colon = e.id().indexOf(':');
        JsonObject r = getResult(API + "/users/" + e.id().substring(0, colon) + "/playlists/" + e.id().substring(colon + 1) + "?rich-tracks=true");
        List<String> order = new ArrayList<>();                                   // порядок плейлиста, с повторами
        java.util.Map<String, Track> have = new java.util.HashMap<>();            // треки, пришедшие сразу полными
        java.util.Map<String, String> want = new java.util.LinkedHashMap<>();     // остальные: id -> "id:albumId" для /tracks
        if (r.has("tracks") && r.get("tracks").isJsonArray()) {
            for (JsonElement el : r.getAsJsonArray("tracks")) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                if (o.has("track") && o.get("track").isJsonObject()) {
                    try {
                        Track t = parseTrack(o.getAsJsonObject("track"));
                        order.add(t.id());
                        have.putIfAbsent(t.id(), t);
                        continue;
                    } catch (RuntimeException ignored) {
                        // разберём по id ниже
                    }
                }
                if (o.has("id")) {
                    String id = str(o, "id"), album = str(o, "albumId");
                    order.add(id);
                    want.putIfAbsent(id, album.isEmpty() ? id : id + ":" + album);
                }
            }
        }
        // Яндекс отдаёт полные данные только для части треков (на длинных плейлистах около десятка): остальные дозагружаем по id
        List<String> need = new ArrayList<>();
        for (java.util.Map.Entry<String, String> en : want.entrySet()) if (!have.containsKey(en.getKey())) need.add(en.getValue());
        if (!need.isEmpty()) {
            try {
                for (Track t : fetchTracks(need)) have.putIfAbsent(t.id(), t);
            } catch (IOException ex) {
                if (have.isEmpty()) throw ex;
            }
        }
        List<Track> tracks = new ArrayList<>();
        for (String id : order) { Track t = have.get(id); if (t != null) tracks.add(t); }
        return new Page(e, tracks, List.of());
    }

    private Page openMyPlaylists(MusicEntity e) throws Exception {
        JsonArray arr = getResultArray(API + "/users/" + uid + "/playlists/list");
        List<MusicEntity> out = new ArrayList<>();
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) continue;
            MusicEntity p = playlistOf(el.getAsJsonObject());
            if (p != null) out.add(p);
        }
        return new Page(e, List.of(), out);
    }

    /** /tracks отдаёт треки вперемешку, порядок восстанавливаем по ids. */
    private List<Track> fetchTracks(List<String> ids) throws Exception {
        java.util.Map<String, Track> byId = new java.util.HashMap<>();
        for (int i = 0; i < ids.size(); i += 200) {
            List<String> chunk = ids.subList(i, Math.min(ids.size(), i + 200));
            HttpRequest req = base(API + "/tracks")
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString("track-ids=" + enc(String.join(",", chunk))))
                    .build();
            for (Track t : parseTracks(send(req).getAsJsonArray("result"))) byId.putIfAbsent(t.id(), t);
        }
        List<Track> out = new ArrayList<>();
        for (String id : ids) {
            int colon = id.indexOf(':');
            Track t = byId.get(colon < 0 ? id : id.substring(0, colon));
            if (t != null) out.add(t);
        }
        return out;
    }

    private static List<Track> parseTracks(JsonArray arr) {
        List<Track> out = new ArrayList<>();
        for (JsonElement el : arr) {
            if (!el.isJsonObject() || !el.getAsJsonObject().has("id")) continue;
            try { out.add(parseTrack(el.getAsJsonObject())); } catch (RuntimeException ignored) { }
        }
        return out;
    }

    @Override public CompletableFuture<List<Track>> likedTracks() {
        return async(() -> {
            JsonObject r = getResult(API + "/users/" + uid + "/likes/tracks");
            JsonArray arr = r.getAsJsonObject("library").getAsJsonArray("tracks");
            List<JsonObject> liked = new ArrayList<>();
            for (JsonElement e : arr) if (e.isJsonObject() && e.getAsJsonObject().has("id")) liked.add(e.getAsJsonObject());
            boolean stamped = !liked.isEmpty() && liked.stream().allMatch(o -> !str(o, "timestamp").isEmpty());
            if (stamped) liked.sort((a, b) -> str(b, "timestamp").compareTo(str(a, "timestamp")));
            List<String> ids = new ArrayList<>();
            for (JsonObject o : liked) {
                String id = str(o, "id"), album = str(o, "albumId");
                ids.add(album.isEmpty() ? id : id + ":" + album);
            }
            return fetchTracks(ids);
        });
    }

    /**
     * Текст трека от самой Яндекс Музыки: synced=true — LRC с таймкодами, false — обычный текст.
     * Пустой список, если текста нет или запрос не удался (тогда вызывающий пробует другой источник).
     */
    @Override public CompletableFuture<List<LyricLine>> lyrics(Track t, boolean synced) {
        return async(() -> {
            if (token == null || !verified) return List.<LyricLine>of();
            String ts = String.valueOf(System.currentTimeMillis() / 1000);
            JsonObject r = getResult(API + "/tracks/" + t.id() + "/lyrics?format=" + (synced ? "LRC" : "TEXT")
                    + "&timeStamp=" + ts + "&sign=" + enc(lyricsSign(t.id() + ts)));
            String link = str(r, "downloadUrl");
            if (link.isEmpty()) return List.<LyricLine>of();
            HttpResponse<String> body = HTTP.send(HttpRequest.newBuilder(URI.create(link))
                    .timeout(Duration.ofSeconds(15)).GET().build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (body.statusCode() != 200 || LrcParser.isPaywall(body.body())) return List.<LyricLine>of(); // без Плюса вместо текста приходит просьба о подписке
            return synced ? LrcParser.parse(body.body()) : LrcParser.plain(body.body());
        }).exceptionally(e -> {
            dev.musicplayer.MusicPlayerMod.LOGGER.debug("Yandex lyrics unavailable for {}: {}", t.id(), e.getMessage());
            return List.of();
        });
    }

    private static String lyricsSign(String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(LYRICS_SIGN_KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return Base64.getEncoder().encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
    }

    public record Room(String id, String label, String seed) {}
    private static JsonArray array(JsonObject o, String key) {
        return o != null && o.has(key) && o.get(key).isJsonArray() ? o.getAsJsonArray(key) : new JsonArray();
    }
    private static Room room(JsonObject o) throws IOException {
        String id = str(o,"id");
        if (!id.matches("[A-Za-z0-9_-]{1,128}")) throw new IOException("Invalid room id");
        JsonArray seeds = array(o.getAsJsonObject("wave"),"seeds");
        String label = str(o,"name");
        return new Room(id, label.isBlank() ? id : label, seeds.size() == 0 ? "" : seeds.toString());
    }
    public CompletableFuture<List<Room>> rooms() {
        return async(() -> {
            List<Room> rooms = new ArrayList<>();
            for (JsonElement el : getResultArray(API + "/wave/rooms")) rooms.add(room(el.getAsJsonObject()));
            return rooms;
        });
    }
    public CompletableFuture<Room> roomAction(String action, String id) {
        return async(() -> {
            String url = API + "/wave/rooms";
            if (!action.equals("create")) {
                if (!id.matches("[A-Za-z0-9_-]{1,128}")) throw new IOException("Invalid room id");
                url += "/" + id;
            }
            if (action.equals("refresh")) return room(getResult(url));
            if (action.equals("enter") || action.equals("exit")) url += "/" + action;
            HttpRequest req = base(url).method(action.equals("create") ? "POST" : "PUT",
                    HttpRequest.BodyPublishers.noBody()).build();
            if (action.equals("exit")) {
                int status = HTTP.send(req,HttpResponse.BodyHandlers.discarding()).statusCode();
                if (status / 100 != 2) throw new IOException("HTTP " + status);
                return null;
            }
            return room(send(req).getAsJsonObject("result"));
        });
    }

    public CompletableFuture<List<Track>> cloudHistory() {
        return async(() -> {
            JsonObject history = getResult(API + "/music-history?fullModelsCount=50");
            List<String> ids = new ArrayList<>();
            for (JsonElement tab : array(history,"historyTabs"))
                for (JsonElement group : array(tab.getAsJsonObject(),"items"))
                    for (JsonElement entry : array(group.getAsJsonObject(),"tracks")) {
                        JsonObject data = entry.getAsJsonObject().getAsJsonObject("data");
                        if (data == null) continue;
                        JsonObject item = data.getAsJsonObject("itemId");
                        String id = item == null ? "" : str(item,"trackId");
                        if (id.isEmpty() && data.has("fullModel") && data.get("fullModel").isJsonObject())
                            id = str(data.getAsJsonObject("fullModel"),"id");
                        if (id.matches("[0-9]+")) ids.add(id);
                        if (ids.size() == 200) return fetchTracks(ids);
                    }
            return ids.isEmpty() ? List.of() : fetchTracks(ids);
        });
    }

    public CompletableFuture<String> artistSeed(Track t) {
        return async(() -> {
            JsonArray tracks = getResultArray(API + "/tracks/" + enc(t.id()));
            if (tracks.size() > 0) for (JsonElement a : array(tracks.get(0).getAsJsonObject(),"artists")) {
                String id = str(a.getAsJsonObject(),"id");
                if (id.matches("[0-9]+")) return "artist:" + id;
            }
            throw new IOException(T.get("status.nothing_found"));
        });
    }

    public record WaveBatch(String sessionId, String batchId, List<Track> tracks) {}

    public static final String WAVE_SEED = "user:onyourwave";
    /** id трека → «id:albumId»: волне нужен именно такой формат в параметре queue. */
    private static final java.util.Map<String, String> FULL_ID = new ConcurrentHashMap<>();

    public CompletableFuture<WaveBatch> waveStart(String seed, String mood) {
        PlayerConfig cfg = PlayerConfig.get();
        boolean tune = cfg.ymTune && WAVE_SEED.equals(seed);
        JsonObject settings = new JsonObject();
        settings.addProperty("type", "rotor");
        settings.addProperty("moodEnergy", option(cfg.ymMood));
        settings.addProperty("diversity", option(cfg.ymMix));
        settings.addProperty("language", option(cfg.ymLanguage));
        return async(() -> {
            if (tune) {
                JsonObject reply = postJson(API + "/rotor/station/" + WAVE_SEED + "/settings3", settings);
                if (!"ok".equalsIgnoreCase(str(reply, "result"))) throw new IOException("Yandex: settings3");
            }
            if (WAVE_SEED.equals(seed) && !mood.isEmpty()) {
                JsonArray adaptive = new JsonArray();
                adaptive.add(seed);
                adaptive.add("settingMoodEnergy:" + mood);
                try {
                    WaveBatch batch = newWaveSession(adaptive.toString(),List.of());
                    if (!batch.tracks().isEmpty()) return batch;
                } catch (IOException ignored) {
                    dev.musicplayer.MusicPlayerMod.LOGGER.warn("Adaptive wave unavailable, using My Wave");
                }
            }
            return newWaveSession(seed, List.of());
        });
    }

    /** Станции волны: жанры, настроения, занятия, эпохи. Seed станции — «тип:тег». */
    public CompletableFuture<List<MusicEntity>> waveStations() {
        String lang = java.util.Locale.getDefault().getLanguage().equals("ru") ? "ru" : "en";
        return async(() -> {
            List<MusicEntity> out = new ArrayList<>();
            for (JsonElement el : getResultArray(API + "/rotor/stations/list?language=" + lang)) {
                JsonObject st = el.getAsJsonObject().has("station") ? el.getAsJsonObject().getAsJsonObject("station") : null;
                if (st == null || !st.has("id") || !st.get("id").isJsonObject()) continue;
                JsonObject id = st.getAsJsonObject("id");
                String type = str(id, "type"), tag = str(id, "tag"), name = str(st, "name");
                if (type.isEmpty() || tag.isEmpty() || name.isEmpty()) continue;
                out.add(new MusicEntity(MusicEntity.Kind.STATION, type + ":" + tag, name, stationType(type), null));
            }
            return out;
        });
    }

    private static String stationType(String type) {
        return switch (type) {
            case "genre" -> T.get("station.genre");
            case "mood" -> T.get("station.mood");
            case "activity" -> T.get("station.activity");
            case "epoch" -> T.get("station.epoch");
            case "user" -> T.get("station.user");
            default -> T.get("station.other");
        };
    }

    private WaveBatch newWaveSession(String seed, List<String> played) throws Exception {
        if (!played.isEmpty()) {
            try {
                return openSession(seed, queueOf(played));
            } catch (IOException e) {
                dev.musicplayer.MusicPlayerMod.LOGGER.warn("Wave session with history failed: {}", e.getMessage());
            }
        }
        return openSession(seed, null);
    }

    private WaveBatch openSession(String seed, JsonArray queue) throws Exception {
        JsonObject body = new JsonObject();
        JsonArray seeds = new JsonArray();
        if (seed.startsWith("[")) seeds = JsonParser.parseString(seed).getAsJsonArray();
        else seeds.add(seed);
        body.add("seeds", seeds);
        body.addProperty("includeTracksInResponse", true);
        if (queue != null) body.add("queue", queue);
        JsonObject r = postJson(API + "/rotor/session/new", body).getAsJsonObject("result");
        String sid = str(r, "radioSessionId");
        if (sid.isEmpty()) throw new IOException(T.get("err.wave_session"));
        return readBatch(sid, r);
    }

    /** played — id уже выданных сессии треков, старые первыми: по ним сервер понимает, что повторять нельзя. */
    public CompletableFuture<WaveBatch> waveMore(String sessionId, String seed, List<String> played) {
        return async(() -> {
            try {
                if ("new".equals(sessionId)) return newWaveSession(seed,played);
                JsonObject body = new JsonObject();
                body.add("queue", queueOf(played));
                JsonObject r = postJson(API + "/rotor/session/" + sessionId + "/tracks", body).getAsJsonObject("result");
                WaveBatch b = readBatch(sessionId, r);
                if (!b.tracks().isEmpty()) return b;
            } catch (IOException e) {
                dev.musicplayer.MusicPlayerMod.LOGGER.warn("Wave /tracks failed, starting a fresh session: {}", e.getMessage());
            }
            return newWaveSession(seed, played);
        });
    }

    private static JsonArray queueOf(List<String> ids) {
        JsonArray queue = new JsonArray();
        for (String id : ids) queue.add(FULL_ID.getOrDefault(id, id));
        return queue;
    }

    private static WaveBatch readBatch(String sid, JsonObject r) {
        List<Track> out = new ArrayList<>();
        if (r.has("sequence") && r.get("sequence").isJsonArray()) {
            for (JsonElement e : r.getAsJsonArray("sequence")) {
                JsonObject o = e.getAsJsonObject();
                if (o.has("track") && o.get("track").isJsonObject()) out.add(parseTrack(o.getAsJsonObject("track")));
            }
        }
        return new WaveBatch(sid, str(r, "batchId"), out);
    }

    /** Сообщает волне, что случилось с треком: radioStarted / trackStarted / trackFinished / skip. Ошибки молча игнорируются. */
    public void waveFeedback(String sessionId, String batchId, String type, String trackId, double playedSeconds) {
        if (sessionId == null || "new".equals(sessionId) || token == null) return;
        async(() -> {
            JsonObject ev = new JsonObject();
            ev.addProperty("type", type);
            ev.addProperty("timestamp", java.time.Instant.now().toString());
            if (trackId != null) ev.addProperty("trackId", FULL_ID.getOrDefault(trackId, trackId));
            ev.addProperty("totalPlayedSeconds", Math.max(0, playedSeconds));
            JsonObject body = new JsonObject();
            body.add("event", ev);
            if (batchId != null && !batchId.isEmpty()) body.addProperty("batchId", batchId);
            postJson(API + "/rotor/session/" + sessionId + "/feedback", body);
            return null;
        }).exceptionally(e -> null);
    }

    public CompletableFuture<Void> dislike(Track t) {
        return async(() -> {
            HttpRequest req = base(API + "/users/" + uid + "/dislikes/tracks/add-multiple")
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString("track-ids=" + enc(t.id())))
                    .build();
            send(req);
            likedIds.remove(t.id());
            return null;
        });
    }

    private JsonObject postJson(String url, JsonObject body) throws IOException, InterruptedException {
        return send(base(url).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8)).build());
    }

    private static Track parseTrack(JsonObject t) {
        String title = str(t, "title");
        String version = str(t, "version");
        if (!version.isEmpty()) title += " (" + version + ")";
        List<String> artists = new ArrayList<>();
        if (t.has("artists")) for (JsonElement a : t.getAsJsonArray("artists")) artists.add(str(a.getAsJsonObject(), "name"));
        String album = null;
        if (t.has("albums") && t.getAsJsonArray("albums").size() > 0 && t.has("id")
                && t.getAsJsonArray("albums").get(0).getAsJsonObject().has("id"))
            FULL_ID.put(t.get("id").getAsString(), t.get("id").getAsString() + ":"
                    + t.getAsJsonArray("albums").get(0).getAsJsonObject().get("id").getAsString());
        if (t.has("albums") && t.getAsJsonArray("albums").size() > 0)
            album = str(t.getAsJsonArray("albums").get(0).getAsJsonObject(), "title");
        long dur = t.has("durationMs") ? t.get("durationMs").getAsLong() : 0;
        String cover = t.has("coverUri") && !t.get("coverUri").isJsonNull()
                ? "https://" + t.get("coverUri").getAsString().replace("%%", "400x400") : null;
        return new Track(t.get("id").getAsString(), title, String.join(", ", artists), album, dur, cover, "yandex",
                album==null ? null : str(t.getAsJsonArray("albums").get(0).getAsJsonObject(),"genre"),
                String.join("\n",artists));
    }

    private final Set<String> fallbackIds = ConcurrentHashMap.newKeySet();
    private String cacheKey(String id) {
        YmQuality q = PlayerConfig.get().ymQuality;
        return (q == YmQuality.LOSSLESS && fallbackIds.contains(id) ? "fi1-" : prefix(q)) + id;
    }
    private final AudioCache cache = new AudioCache();
    private final ConcurrentHashMap<String, CompletableFuture<byte[]>> inflight = new ConcurrentHashMap<>();
    /** Недокачанные куски: если загрузку пришлось прервать (пропустили трек), её можно продолжить с того же места. */
    private final ConcurrentHashMap<String, byte[]> partial = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, long[]> progress = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Integer> failures = new ConcurrentHashMap<>();
    private volatile Set<String> desired = Set.of();
    private volatile String currentId;
    private volatile List<Track> prefetchList = List.of();
    private volatile boolean playLoading;                 // играющий трек ещё качается — предзагрузка ждёт
    private final Object prefetchLock = new Object();
    private Thread prefetchThread;

    private static final java.util.concurrent.ScheduledExecutorService WATCHDOG =
            Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "musicplayer-net-wd"); t.setDaemon(true); return t; });

    @Override public synchronized CompletableFuture<Void> play(Track t) {
        int my = generation.incrementAndGet();
        player.stop();
        currentId = t.id();
        Set<String> d = new java.util.HashSet<>(desired);
        d.add(t.id());
        desired = d;
        playLoading = true;
        return async(() -> {
            try {
                byte[] data = audio(t).join();
                dev.musicplayer.MusicPlayerMod.LOGGER.info("Track {}: {} bytes ready ({})", t.id(), data.length, isFlac(data) ? "FLAC" : "MP3");
                synchronized (this) {
                    if (generation.get() != my) return null;
                    player = isFlac(data) ? flac : mp3;
                    player.play(data, 0, () -> {
                        Runnable r = finished;
                        if (generation.get() == my && r != null) r.run();
                    });
                }
                return null;
            } finally {
                synchronized (this) {
                    if (generation.get() == my) { playLoading = false; wakePrefetch(); }
                }
            }
        });
    }

    private CompletableFuture<byte[]> audio(Track track) {
        String id = track.id();
        YmQuality quality = PlayerConfig.get().ymQuality;
        String key = prefix(quality) + id;
        byte[] hit = cache.get(cacheKey(id));
        if (hit != null) return CompletableFuture.completedFuture(hit);
        CompletableFuture<byte[]> f = new CompletableFuture<>();
        CompletableFuture<byte[]> existing = inflight.putIfAbsent(key, f);
        if (existing != null) return existing;
        EXEC.execute(() -> {
            try {
                byte[] data = downloadResumable(id, quality, () -> cancelled(id));
                checkLength(track, data);
                if (!previews.contains(id)) {
                    String target = quality == YmQuality.LOSSLESS && !isFlac(data) ? "fi1-" + id : key;
                    cache.put(target, data);
                    if (!target.equals(key)) fallbackIds.add(id);
                    else if (quality == YmQuality.LOSSLESS) fallbackIds.remove(id);
                }
                failures.remove(id);
                f.complete(data);
            } catch (Throwable e) {
                f.completeExceptionally(e);
            } finally {
                inflight.remove(key);
                progress.remove(id);
            }
        });
        return f;
    }

    /** Копия трека для другой площадки: играет не Яндекс, поэтому свои «играет» и «наперёд» не спрашиваем. */
    @Override public byte[] reserveAudio(Track t, java.util.function.BooleanSupplier cancelled) throws Exception {
        byte[] hit = cache.get("fi1-" + t.id());
        if (hit != null) return hit;
        try {
            byte[] data = downloadResumable(t.id(), YmQuality.HQ, cancelled);
            checkLength(t, data);
            if (previews.contains(t.id())) throw new IOException("30-second preview");   // без Плюса целиком не отдают
            return data;
        } finally {
            progress.remove(t.id());
            partial.remove("fi1-" + t.id());
        }
    }

    private boolean cancelled(String id) { return !id.equals(currentId) && !desired.contains(id); }

    /**
     * Скачивание, устойчивое к плохому интернету: потоково, с докачкой с места обрыва (Range), повтором при ошибках
     * и сторожем, который обрывает «зависшее» соединение, если 20 секунд не приходит ни байта.
     */
    private byte[] downloadResumable(String id, YmQuality quality, java.util.function.BooleanSupplier cancelled) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] prev = partial.remove(prefix(quality) + id);
        if (prev != null) out.write(prev);
        long[] prog = {out.size(), -1};
        progress.put(id, prog);
        int stalls = 0;
        while (true) {
            if (cancelled.getAsBoolean()) { partial.put(prefix(quality) + id, out.toByteArray()); throw new java.util.concurrent.CancellationException("cancelled"); }
            int before = out.size();
            try {
                Media media = resolveStreamUrl(id, quality);
                if (before > 0 && quality == YmQuality.LOSSLESS && (before < 4 || media.flac() != isFlac(out.toByteArray()))) {
                    out.reset();
                    before = 0;
                }
                String url = media.url();        // подпись короткоживущая — на каждую попытку берём новую
                HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).GET();
                if (before > 0) rb.header("Range", "bytes=" + before + "-");
                HttpResponse<java.io.InputStream> r = HTTP.send(rb.build(), HttpResponse.BodyHandlers.ofInputStream());
                int sc = r.statusCode();
                if (sc == 200 && before > 0) out.reset();                 // сервер не умеет докачку — начинаем сначала
                else if (sc != 200 && sc != 206) { r.body().close(); throw new IOException("HTTP " + sc); }
                long len = r.headers().firstValueAsLong("Content-Length").orElse(-1);
                long total = len < 0 ? -1 : (sc == 206 ? out.size() + len : len);
                prog[1] = total;
                java.io.InputStream in = r.body();
                long[] last = {System.nanoTime()};
                var wd = WATCHDOG.scheduleAtFixedRate(() -> {
                    if (System.nanoTime() - last[0] > 20_000_000_000L) { try { in.close(); } catch (IOException ignored) {} }
                }, 5, 5, java.util.concurrent.TimeUnit.SECONDS);
                try (in) {
                    byte[] buf = new byte[32 * 1024];
                    int n;
                    while ((n = in.read(buf)) >= 0) {
                        out.write(buf, 0, n);
                        prog[0] = out.size();
                        last[0] = System.nanoTime();
                        if (out.size() > MAX_TRACK_BYTES) throw new IOException(T.get("err.track_too_big"));
                        if (cancelled.getAsBoolean()) { partial.put(prefix(quality) + id, out.toByteArray()); throw new java.util.concurrent.CancellationException("cancelled"); }
                    }
                } finally { wd.cancel(false); }
                if (total < 0 || out.size() >= total) return out.toByteArray();
                throw new IOException(T.get("err.connection_cut", out.size(), total));
            } catch (java.util.concurrent.CancellationException e) {
                throw e;
            } catch (IOException e) {
                // с прогрессом — это не «застревание», считаем заново; без прогресса — не больше 6 попыток подряд
                stalls = out.size() > before ? 0 : stalls + 1;
                if (stalls > 6) { partial.put(prefix(quality) + id, out.toByteArray()); throw e; }
                dev.musicplayer.MusicPlayerMod.LOGGER.warn("Download {} interrupted ({}), retry {}", id, e.getMessage(), stalls);
                Thread.sleep(Math.min(5000, 600L * (stalls + 1)));
            }
        }
    }

    @Override public int loadPercent(String id) {
        long[] p = id == null ? null : progress.get(id);
        if (p == null || p[1] <= 0) return -1;
        return (int) Math.min(100, p[0] * 100 / p[1]);
    }

    @Override public boolean isCached(String id) { return id != null && cache.has(cacheKey(id)); }

    private volatile long cacheMb;
    private volatile long cacheMbAt;

    /** Вызывается из окна настроек каждый кадр, поэтому папку кэша читаем не чаще раза в 3 с и не в потоке отрисовки. */
    public long cacheMegabytes() {
        long now = System.currentTimeMillis();
        if (now - cacheMbAt > 3000) {
            cacheMbAt = now;
            EXEC.execute(() -> cacheMb = cache.diskMegabytes());
        }
        return cacheMb;
    }

    public void clearCache() {
        fallbackIds.clear();
        cache.clear();
        cacheMb = 0;
    }

    /**
     * Что скачивать заранее. current — играющий трек, upcoming — ближайшие по порядку воспроизведения, keep — что
     * держать в кэше (например, весь альбом при повторе альбома). Скачивание идёт по одному треку, и только когда
     * играющий уже загружен; лишнее (после перемотки очереди) обрывается, а скачанное сохраняется.
     */
    @Override public void setPrefetch(String current, List<Track> upcoming, Set<String> keep) {
        Set<String> d = new java.util.HashSet<>();
        if (current != null) d.add(current);
        for (Track t : upcoming) if (t.id() != null) d.add(t.id());
        desired = d;
        currentId = current;
        Set<String> k = new java.util.HashSet<>(keep);
        k.addAll(d);
        cache.setKeep(k.stream().map(this::cacheKey).collect(java.util.stream.Collectors.toSet()),
                current == null ? null : cacheKey(current));
        String activePrefix = prefix();
        partial.keySet().removeIf(key -> !key.startsWith(activePrefix) || !k.contains(key.substring(activePrefix.length())));
        prefetchList = List.copyOf(upcoming);
        wakePrefetch();
        synchronized (this) {
            if (prefetchThread == null) {
                prefetchThread = new Thread(this::prefetchLoop, "musicplayer-prefetch");
                prefetchThread.setDaemon(true);
                prefetchThread.start();
            }
        }
    }

    private void wakePrefetch() { synchronized (prefetchLock) { prefetchLock.notifyAll(); } }

    private void prefetchLoop() {
        while (true) {
            Track next = null;
            try {
                synchronized (prefetchLock) {
                    while (true) {
                        next = pickPrefetch();
                        if (next != null) break;
                        prefetchLock.wait(1500);
                    }
                }
                audio(next).join();
            } catch (InterruptedException e) {
                return;
            } catch (Throwable e) {
                Throwable c = e;
                while (c.getCause() != null) c = c.getCause();
                if (!(c instanceof java.util.concurrent.CancellationException) && next != null) {
                    failures.merge(next.id(), 1, Integer::sum);
                    try { Thread.sleep(3000); } catch (InterruptedException ie) { return; }
                }
            }
        }
    }

    private Track pickPrefetch() {
        if (!dev.musicplayer.config.PlayerConfig.get().prefetch || token == null || !verified || playLoading) return null;
        for (Track t : prefetchList) {
            if (t.id() == null || cache.has(cacheKey(t.id())) || inflight.containsKey(prefix() + t.id())) continue;
            if (failures.getOrDefault(t.id(), 0) >= 3) continue;
            return t;
        }
        return null;
    }

    // Stop scanning once we know this isn't a short placeholder.
    private static void checkLength(Track track, byte[] data) throws Exception {
        double minMs = Math.min(45000, track.durationMs() * 0.75);
        if (isFlac(data)) {
            long length = new FlacDecoder(data).durationMs();
            if (length > 0 && length < minMs) throw new IOException("Yandex: short FLAC");
            return;
        }
        if (minMs <= 0) return;
        Bitstream bs = new Bitstream(new java.io.ByteArrayInputStream(data));
        try {
            double ms = 0;
            while (ms < minMs) {
                var h = bs.readFrame();
                if (h == null) throw new IOException("Yandex: short audio (" + (long) ms + " ms of " + track.durationMs() + " ms)");
                ms += h.msPerFrame();
                bs.closeFrame();
            }
        } finally {
            bs.close();
        }
    }

    private record Media(String url, boolean flac) {}
    private Media resolveStreamUrl(String trackId, YmQuality quality) throws Exception {
        if (quality == YmQuality.LOSSLESS) {
            try { return fileUrl(trackId, "lossless", "flac"); }
            catch (IOException unavailable) { return fileUrl(trackId, "hq", "mp3"); }
        }
        return fileUrl(trackId, option(quality), "mp3");
    }

    private Media fileUrl(String trackId, String quality, String codec) throws Exception {
        long ts = System.currentTimeMillis() / 1000;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(FILE_KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String message = ts + trackId + quality + codec + "raw";
        String sign = Base64.getEncoder().withoutPadding().encodeToString(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
        String request = API + "/get-file-info?ts=" + ts + "&trackId=" + enc(trackId)
                + "&quality=" + quality + "&codecs=" + codec + "&transports=raw&sign=" + enc(sign);
        JsonObject response = send(base(request).setHeader("X-Yandex-Music-Client",
                "YandexMusicDesktopAppWindows/5.95.0").GET().build());
        JsonObject result = response.getAsJsonObject("result");
        JsonObject info = result == null ? null : result.getAsJsonObject("downloadInfo");
        if (info == null || !codec.equalsIgnoreCase(str(info, "codec")) || !"raw".equals(str(info, "transport")))
            throw new IOException("Yandex get-file-info: no raw " + codec);
        if (isPreview(info)) previews.add(trackId); else previews.remove(trackId);
        String url = str(info, "url");
        if (url.isBlank() && info.has("urls") && info.get("urls").isJsonArray()) {
            JsonArray urls = info.getAsJsonArray("urls");
            if (urls.size() > 0) url = urls.get(0).getAsString();
        }
        if (!url.startsWith("https://")) throw new IOException("Yandex get-file-info: no HTTPS URL");
        return new Media(url, codec.equals("flac"));
    }

    private static boolean isPreview(JsonObject o) {
        return o.has("preview") && o.get("preview").isJsonPrimitive() && o.get("preview").getAsBoolean();
    }

    @Override public synchronized AudioEngine.Tail detachForFade() {
        return player.detach();
    }

    @Override public synchronized void stop() {
        generation.incrementAndGet();
        playLoading = false;
        player.stop();
    }

    @Override public void pause()  { player.pause(); }
    @Override public void resume() { player.resume(); }
    @Override public void seek(long ms) { player.seek(ms); }
    @Override public long positionMs() { return player.positionMs(); }
    @Override public boolean isPlaying() { return player.isPlaying(); }
    @Override public void setVolume(float v) { mp3.setVolume(v); flac.setVolume(v); }
    @Override public void onFinished(Runnable r) { this.finished = r; }

    @Override public void onAudioError(java.util.function.Consumer<String> c) {
        for (AudioEngine engine : List.of(mp3, flac)) engine.onError(e -> {
            Throwable t = e;
            while (t.getCause() != null) t = t.getCause();
            String m = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            c.accept(m);
        });
    }

    private HttpRequest.Builder base(String url) { return base(url, token); }
    private HttpRequest.Builder base(String url, String credential) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15))
                .header("Authorization", "OAuth " + credential)
                .header("X-Yandex-Music-Client", "YandexMusicAndroid/24023231")
                .header("User-Agent", "Yandex-Music-API");
    }

    private static final class RejectedToken extends IOException {
        RejectedToken(int status) { super(T.get("err.token_invalid", status)); }
    }

    private JsonObject send(HttpRequest req) throws IOException, InterruptedException {
        HttpResponse<String> r = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (r.statusCode() == 401 || r.statusCode() == 403) throw new RejectedToken(r.statusCode());
        if (r.statusCode() / 100 != 2) {
            String b = r.body() == null ? "" : r.body().replaceAll("\\s+", " ");
            throw new IOException(T.get("err.yandex_http", r.statusCode()) + (b.isEmpty() ? "" : " " + b.substring(0, Math.min(160, b.length()))));
        }
        return JsonParser.parseString(r.body()).getAsJsonObject();
    }

    private JsonObject getResult(String url) throws Exception { return send(base(url).GET().build()).getAsJsonObject("result"); }
    private JsonArray getResultArray(String url) throws Exception { return send(base(url).GET().build()).getAsJsonArray("result"); }

    private static <T> CompletableFuture<T> async(Callable<T> c) {
        return CompletableFuture.supplyAsync(() -> {
            try { return c.call(); } catch (Exception e) { throw new CompletionException(e); }
        }, EXEC);
    }

    private static String str(JsonObject o, String k) { return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : ""; }
    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
}
