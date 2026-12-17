package dev.musicplayer.provider;

import com.google.gson.JsonObject;
import dev.musicplayer.MusicPlayerMod;
import dev.musicplayer.config.LocalFavorites;
import dev.musicplayer.config.PlayerConfig;
import dev.musicplayer.config.TokenStore;
import dev.musicplayer.model.MusicEntity;
import dev.musicplayer.model.Page;
import dev.musicplayer.model.Platform;
import dev.musicplayer.model.SearchAll;
import dev.musicplayer.model.Track;
import dev.musicplayer.util.Json;
import dev.musicplayer.util.T;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deezer через открытый API: поиск, альбомы, артисты и плейлисты без входа. Аккаунт привязывается ссылкой на
 * публичный профиль (как в SoundCloud) — тогда видны «Любимые треки» и плейлисты. Полный трек ищется на
 * YouTube Music, если не нашёлся — играет 30-секундный отрывок от самого Deezer.
 */
public final class DeezerProvider extends StreamingProvider {
    private static final Pattern PROFILE = Pattern.compile("(?i)profile/(\\d+)");
    private static final Pattern DIGITS = Pattern.compile("^\\d{2,15}$");

    private final YouTubeMusicProvider youtube;
    private volatile String userId = TokenStore.get("deezerUserId");
    private volatile String userName = orEmpty(TokenStore.get("deezerName"));
    private final Set<String> favIds = ConcurrentHashMap.newKeySet();
    private final Set<String> previews = ConcurrentHashMap.newKeySet();

    public DeezerProvider(YouTubeMusicProvider youtube) { this.youtube = youtube; }

    @Override public Platform platform() { return Platform.DEEZER; }
    @Override public boolean isLoggedIn() { return true; }
    @Override public String accountName() { return isLinked() ? userName : ""; }

    public boolean isLinked() { return userId != null; }

    @Override public Set<MusicEntity.Kind> searchKinds() {
        return Set.of(MusicEntity.Kind.ARTIST, MusicEntity.Kind.ALBUM, MusicEntity.Kind.PLAYLIST);
    }

    @Override public boolean hasMyPlaylists() { return isLinked(); }

    /** Ссылка на профиль (deezer.com/profile/123), короткая ссылка из «Поделиться» или просто номер. */
    public CompletableFuture<Void> link(String input) {
        String text = input == null ? "" : input.trim();
        if (text.isEmpty()) return CompletableFuture.failedFuture(new IOException(T.get("err.empty_field")));
        return Background.run(() -> {
            String id = profileId(text);
            if (id == null) throw new IOException(T.get("err.dz_not_profile"));
            JsonObject user = DeezerApi.get("/user/" + id);
            String name = Json.str(user, "name");
            if (Json.str(user, "id").isEmpty()) throw new IOException(T.get("err.no_profile"));
            userId = id;
            userName = name;
            TokenStore.set("deezerUserId", id);
            TokenStore.set("deezerName", name);
            try { likedTracks().join(); } catch (Exception ignored) {}
            return null;
        });
    }

    private static String profileId(String text) throws Exception {
        String s = text.replaceAll("^[<\"'(\\[]+|[>\"')\\]]+$", "");
        if (DIGITS.matcher(s).matches()) return s;
        Matcher m = PROFILE.matcher(s);
        if (m.find()) return m.group(1);
        // короткая ссылка link.deezer.com/s/... ведёт на профиль редиректом
        if (s.matches("(?i)^(https?://)?link\\.deezer\\.com/.*")) {
            String url = s.matches("(?i)^https?://.*") ? s : "https://" + s;
            HttpResponse<InputStream> r = DeezerApi.HTTP.open("GET", url, Map.of("User-Agent", dev.musicplayer.net.SafeHttp.BROWSER_UA));
            String full = r.uri().toString();
            r.body().close();
            Matcher m2 = PROFILE.matcher(full);
            if (m2.find()) return m2.group(1);
        }
        return null;
    }

    @Override public void logout() {
        userId = null;
        userName = "";
        favIds.clear();
        TokenStore.set("deezerUserId", null);
        TokenStore.set("deezerName", null);
    }

    @Override public CompletableFuture<List<Track>> search(String q) {
        return Background.run(() -> DeezerApi.tracks(data(DeezerApi.get("/search?limit=50&q=" + DeezerApi.enc(q))), null, null));
    }

    @Override public CompletableFuture<SearchAll> browseSearch(String q) {
        String e = DeezerApi.enc(q);
        CompletableFuture<List<Track>> tracks = search(q);
        CompletableFuture<List<MusicEntity>> artists = Background.run(() -> DeezerApi.entities(MusicEntity.Kind.ARTIST, data(DeezerApi.get("/search/artist?limit=15&q=" + e))));
        CompletableFuture<List<MusicEntity>> albums = Background.run(() -> DeezerApi.entities(MusicEntity.Kind.ALBUM, data(DeezerApi.get("/search/album?limit=25&q=" + e))));
        CompletableFuture<List<MusicEntity>> playlists = Background.run(() -> DeezerApi.entities(MusicEntity.Kind.PLAYLIST, data(DeezerApi.get("/search/playlist?limit=25&q=" + e))));
        return tracks.thenApply(t -> {
            List<MusicEntity> pls = new ArrayList<>();
            if (isLinked()) pls.add(MusicEntity.MINE);
            pls.addAll(playlists.exceptionally(x -> List.of()).join());
            return new SearchAll(t, artists.exceptionally(x -> List.of()).join(), albums.exceptionally(x -> List.of()).join(), pls);
        });
    }

    @Override public CompletableFuture<Page> open(MusicEntity e) {
        return Background.run(() -> {
            if (e.isMine()) {
                if (!isLinked()) throw new IOException(T.get("err.likes_need_login"));
                List<MusicEntity> pls = new ArrayList<>();
                for (JsonObject o : DeezerApi.paged("/user/" + userId + "/playlists", 300)) {
                    MusicEntity m = DeezerApi.entity(MusicEntity.Kind.PLAYLIST, o);
                    if (m != null) pls.add(m);
                }
                return new Page(e, List.of(), pls);
            }
            return switch (e.kind()) {
                case ALBUM -> {
                    JsonObject a = DeezerApi.get("/album/" + e.id());
                    String cover = Json.str(a, "cover_big");
                    yield new Page(e, DeezerApi.tracks(Json.array(Json.obj(a, "tracks"), "data"), Json.str(a, "title"),
                            cover.isEmpty() ? e.coverUrl() : cover), List.of());
                }
                case ARTIST -> {
                    List<Track> top = DeezerApi.tracks(data(DeezerApi.get("/artist/" + e.id() + "/top?limit=50")), null, null);
                    List<MusicEntity> albums = DeezerApi.entities(MusicEntity.Kind.ALBUM, data(DeezerApi.get("/artist/" + e.id() + "/albums?limit=50")));
                    // у альбомов артиста в ответе нет поля artist: подставляем имя
                    List<MusicEntity> named = new ArrayList<>();
                    for (MusicEntity m : albums) named.add(m.subtitle().isEmpty() ? new MusicEntity(m.kind(), m.id(), m.title(), e.title(), m.coverUrl()) : m);
                    yield new Page(e, top, named);
                }
                default -> new Page(e, DeezerApi.tracks(DeezerApi.paged("/playlist/" + e.id() + "/tracks", 1000), null, null), List.of());
            };
        });
    }

    @Override public CompletableFuture<List<Track>> likedTracks() {
        if (!isLinked()) return super.likedTracks();
        return Background.run(() -> {
            List<Track> favs = DeezerApi.tracks(DeezerApi.paged("/user/" + userId + "/tracks", 2000), null, null);
            favIds.clear();
            for (Track t : favs) favIds.add(t.id());
            // свои отметки из мода сверху, затем любимые из самого Deezer
            Map<String, Track> all = new LinkedHashMap<>();
            for (Track t : LocalFavorites.list(platform().id)) all.put(t.id(), t);
            for (Track t : favs) all.putIfAbsent(t.id(), t);
            return new ArrayList<>(all.values());
        });
    }

    @Override public boolean isLiked(String id) { return favIds.contains(id) || super.isLiked(id); }

    @Override public CompletableFuture<Void> setLiked(Track t, boolean like) {
        if (!like && favIds.contains(t.id()) && !LocalFavorites.contains(platform().id, t.id()))
            return CompletableFuture.failedFuture(new IOException(T.get("err.dz_unlike")));
        return super.setLiked(t, like);
    }

    @Override protected byte[] fetch(Track t, Download d) throws Exception {
        previews.remove(t.id());
        if (PlayerConfig.get().fullTracksViaYoutube) {
            try {
                return youtube.fullTrack(t, d);
            } catch (CancellationException e) {
                throw e;
            } catch (Exception e) {
                MusicPlayerMod.LOGGER.info("Deezer: full track for {} unavailable ({}), playing preview", t.id(), e.getMessage());
            }
        }
        // ссылка на отрывок подписана и протухает, поэтому берём свежую
        String url = Json.str(DeezerApi.get("/track/" + t.id()), "preview");
        if (url.isEmpty()) throw new IOException(T.get("err.no_preview"));
        HttpResponse<InputStream> r = DeezerApi.HTTP.open("GET", url, Map.of("User-Agent", dev.musicplayer.net.SafeHttp.BROWSER_UA));
        if (r.statusCode() / 100 != 2) { r.body().close(); throw new IOException("HTTP " + r.statusCode()); }
        byte[] data = d.readAll(r.body(), r.headers().firstValueAsLong("Content-Length").orElse(-1));
        previews.add(t.id());
        return data;
    }

    /** Отрывок в кэш не кладём: иначе он так и играл бы вместо полного трека, когда YouTube снова доступен. */
    @Override boolean keepInCache(Track t) { return !previews.contains(t.id()); }

    @Override public String playNote(Track t) { return previews.contains(t.id()) ? T.get("status.preview_30s") : ""; }

    private static String orEmpty(String s) { return s == null ? "" : s; }

    private static com.google.gson.JsonArray data(JsonObject o) { return Json.array(o, "data"); }
}
