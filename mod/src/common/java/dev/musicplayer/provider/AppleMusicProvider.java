package dev.musicplayer.provider;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.musicplayer.MusicPlayerMod;
import dev.musicplayer.config.PlayerConfig;
import dev.musicplayer.model.MusicEntity;
import dev.musicplayer.model.Page;
import dev.musicplayer.model.Platform;
import dev.musicplayer.model.SearchAll;
import dev.musicplayer.model.Track;
import dev.musicplayer.net.SafeHttp;
import dev.musicplayer.util.Json;
import dev.musicplayer.util.T;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Apple Music: каталог через открытый iTunes Search API (поиск треков, альбомов и артистов, страницы альбомов
 * и артистов, ссылки music.apple.com). Медиатека Apple Music закрыта для сторонних программ без ключа
 * разработчика Apple, поэтому «Избранное» хранится в моде. Полный трек ищется на YouTube Music, иначе играет
 * 30-секундный отрывок от Apple.
 */
public final class AppleMusicProvider extends StreamingProvider {
    private static final String ITUNES = "https://itunes.apple.com";
    private static final SafeHttp HTTP = new SafeHttp(Set.of("apple.com", "mzstatic.com"));
    private static final Pattern LINK = Pattern.compile("(?i)music\\.apple\\.com/(?:[a-z]{2}/)?(album|song|artist)/[^/?#]*/?(\\d+)(?:\\?i=(\\d+))?");

    private final YouTubeMusicProvider youtube;
    private final Map<String, String> previewUrls = new ConcurrentHashMap<>();
    private final Set<String> previews = ConcurrentHashMap.newKeySet();

    public AppleMusicProvider(YouTubeMusicProvider youtube) { this.youtube = youtube; }

    @Override public Platform platform() { return Platform.APPLE; }
    @Override public boolean isLoggedIn() { return true; }
    @Override public String accountName() { return ""; }
    @Override public void logout() { }

    @Override public Set<MusicEntity.Kind> searchKinds() { return Set.of(MusicEntity.Kind.ARTIST, MusicEntity.Kind.ALBUM); }

    /** Магазин той страны, что в системе: каталог и названия у Apple зависят от региона. */
    private static String country() {
        String c = Locale.getDefault().getCountry();
        return c != null && c.matches("[A-Za-z]{2}") ? c.toUpperCase(Locale.ROOT) : "US";
    }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

    private JsonObject get(String pathAndQuery) throws Exception {
        String sep = pathAndQuery.contains("?") ? "&" : "?";
        SafeHttp.Reply r = HTTP.send("GET", ITUNES + pathAndQuery + sep + "country=" + country(),
                Map.of("Accept", "application/json", "User-Agent", SafeHttp.BROWSER_UA));
        if (r.status() / 100 != 2) throw new IOException("Apple Music: HTTP " + r.status());
        try {
            JsonElement e = JsonParser.parseString(r.body());
            return e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
        } catch (Exception e) {
            return new JsonObject();
        }
    }

    private List<JsonObject> results(JsonObject r) {
        List<JsonObject> out = new ArrayList<>();
        for (JsonElement e : Json.array(r, "results")) if (e.isJsonObject()) out.add(e.getAsJsonObject());
        return out;
    }

    private Track track(JsonObject o) {
        if (!"track".equals(Json.str(o, "wrapperType")) || !"song".equals(Json.str(o, "kind"))) return null;
        String id = Json.str(o, "trackId");
        if (id.isEmpty()) return null;
        String preview = Json.str(o, "previewUrl");
        if (!preview.isEmpty()) previewUrls.put(id, preview);
        long dur = 0;
        try { dur = Long.parseLong(Json.str(o, "trackTimeMillis")); } catch (NumberFormatException ignored) {}
        String album = Json.str(o, "collectionName");
        return new Track(id, Json.str(o, "trackName"), Json.str(o, "artistName"), album.isEmpty() ? null : album, dur,
                cover(o), Platform.APPLE.id, Json.str(o,"primaryGenreName"),null);
    }

    private static String cover(JsonObject o) {
        String u = Json.str(o, "artworkUrl100");
        return u.isEmpty() ? null : u.replace("100x100bb", "400x400bb");
    }

    private List<Track> tracks(JsonObject r) {
        List<Track> out = new ArrayList<>();
        for (JsonObject o : results(r)) {
            Track t = track(o);
            if (t != null) out.add(t);
        }
        return out;
    }

    private static MusicEntity album(JsonObject o) {
        String id = Json.str(o, "collectionId");
        if (id.isEmpty()) return null;
        String year = Json.str(o, "releaseDate");
        String sub = Json.str(o, "artistName") + (year.length() >= 4 ? " · " + year.substring(0, 4) : "");
        return new MusicEntity(MusicEntity.Kind.ALBUM, id, Json.str(o, "collectionName"), sub, cover(o));
    }

    @Override public CompletableFuture<List<Track>> search(String q) {
        return Background.run(() -> {
            List<Track> fromLink = byLink(q);
            if (fromLink != null) return fromLink;
            return tracks(get("/search?media=music&entity=song&limit=50&term=" + enc(q)));
        });
    }

    /** Ссылка music.apple.com на альбом или песню вместо запроса: показываем сам альбом. */
    private List<Track> byLink(String q) throws Exception {
        Matcher m = LINK.matcher(q);
        if (!m.find()) return null;
        String kind = m.group(1).toLowerCase(Locale.ROOT), id = m.group(2), song = m.group(3);
        if (kind.equals("artist")) return tracks(get("/lookup?entity=song&limit=50&id=" + id));
        if (song != null || kind.equals("song")) {
            List<Track> one = tracks(get("/lookup?id=" + (song != null ? song : id)));
            if (song == null) return one;
            List<Track> album = tracks(get("/lookup?entity=song&id=" + id));
            return album.isEmpty() ? one : album;
        }
        return tracks(get("/lookup?entity=song&id=" + id));
    }

    @Override public CompletableFuture<SearchAll> browseSearch(String q) {
        CompletableFuture<List<Track>> songs = search(q);
        if (LINK.matcher(q).find()) return songs.thenApply(SearchAll::ofTracks);
        String e = enc(q);
        CompletableFuture<List<MusicEntity>> albums = Background.run(() -> {
            List<MusicEntity> out = new ArrayList<>();
            for (JsonObject o : results(get("/search?media=music&entity=album&limit=25&term=" + e))) {
                MusicEntity m = album(o);
                if (m != null) out.add(m);
            }
            return out;
        });
        CompletableFuture<List<MusicEntity>> artists = Background.run(() -> {
            List<MusicEntity> out = new ArrayList<>();
            for (JsonObject o : results(get("/search?media=music&entity=musicArtist&limit=15&term=" + e))) {
                String id = Json.str(o, "artistId");
                if (!id.isEmpty()) out.add(new MusicEntity(MusicEntity.Kind.ARTIST, id, Json.str(o, "artistName"), Json.str(o, "primaryGenreName"), null));
            }
            return out;
        });
        return songs.thenApply(s -> new SearchAll(s, artists.exceptionally(x -> List.of()).join(),
                albums.exceptionally(x -> List.of()).join(), List.of()));
    }

    @Override public CompletableFuture<Page> open(MusicEntity e) {
        return Background.run(() -> {
            if (e.kind() == MusicEntity.Kind.ARTIST) {
                List<Track> top = tracks(get("/lookup?entity=song&limit=50&id=" + e.id()));
                List<MusicEntity> albums = new ArrayList<>();
                for (JsonObject o : results(get("/lookup?entity=album&limit=100&id=" + e.id()))) {
                    if (!"collection".equals(Json.str(o, "wrapperType"))) continue;
                    MusicEntity m = album(o);
                    if (m != null) albums.add(m);
                }
                return new Page(e, top, albums);
            }
            if (e.kind() == MusicEntity.Kind.ALBUM) return new Page(e, tracks(get("/lookup?entity=song&id=" + e.id())), List.of());
            throw new IOException(T.get("err.cannot_open"));
        });
    }

    @Override protected byte[] fetch(Track t, Download d) throws Exception {
        previews.remove(t.id());
        if (PlayerConfig.get().fullTracksViaYoutube) {
            try {
                return youtube.fullTrack(t, d);
            } catch (CancellationException e) {
                throw e;
            } catch (Exception e) {
                MusicPlayerMod.LOGGER.info("Apple Music: full track for {} unavailable ({}), playing preview", t.id(), e.getMessage());
            }
        }
        String url = previewUrls.get(t.id());
        if (url == null) {
            tracks(get("/lookup?id=" + t.id()));          // после перезапуска игры ссылки на отрывки в памяти нет
            url = previewUrls.get(t.id());
        }
        if (url == null) throw new IOException(T.get("err.no_preview"));
        HttpResponse<InputStream> r = HTTP.open("GET", url, Map.of("User-Agent", SafeHttp.BROWSER_UA));
        if (r.statusCode() / 100 != 2) { r.body().close(); throw new IOException("HTTP " + r.statusCode()); }
        byte[] data = d.readAll(r.body(), r.headers().firstValueAsLong("Content-Length").orElse(-1));
        previews.add(t.id());
        return data;
    }

    @Override boolean keepInCache(Track t) { return !previews.contains(t.id()); }

    @Override public String playNote(Track t) { return previews.contains(t.id()) ? T.get("status.preview_30s") : ""; }
}
