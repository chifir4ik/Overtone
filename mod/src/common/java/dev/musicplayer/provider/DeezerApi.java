package dev.musicplayer.provider;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.musicplayer.model.MusicEntity;
import dev.musicplayer.model.Platform;
import dev.musicplayer.model.Track;
import dev.musicplayer.net.SafeHttp;
import dev.musicplayer.util.Json;
import dev.musicplayer.util.T;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Открытый API Deezer (api.deezer.com): поиск, альбомы, артисты, плейлисты и публичные профили. Ключ не нужен. */
final class DeezerApi {
    static final String API = "https://api.deezer.com";
    static final SafeHttp HTTP = new SafeHttp(Set.of("deezer.com", "dzcdn.net"));

    private DeezerApi() {}

    static JsonObject get(String pathAndQuery) throws Exception {
        SafeHttp.Reply r = HTTP.send("GET", API + pathAndQuery, Map.of("Accept", "application/json", "User-Agent", SafeHttp.BROWSER_UA));
        if (r.status() / 100 != 2) throw new IOException("Deezer: HTTP " + r.status());
        JsonObject o;
        try {
            JsonElement e = JsonParser.parseString(r.body());
            o = e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
        } catch (Exception e) {
            o = new JsonObject();
        }
        if (o.has("error") && o.get("error").isJsonObject()) {
            JsonObject err = o.getAsJsonObject("error");
            String code = Json.str(err, "code");
            // 4 — лимит запросов, 200 — профиль закрыт, 800 — ничего не найдено
            if ("200".equals(code) || "OAuthException".equals(Json.str(err, "type"))) throw new IOException(T.get("err.dz_private"));
            if ("800".equals(code)) return new JsonObject();
            throw new IOException("Deezer: " + Json.str(err, "message"));
        }
        return o;
    }

    static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

    /** Все страницы списка (параметр index), но не больше max элементов. */
    static List<JsonObject> paged(String path, int max) throws Exception {
        List<JsonObject> out = new ArrayList<>();
        String sep = path.contains("?") ? "&" : "?";
        for (int index = 0; index < max; index += 100) {
            JsonArray data = Json.array(get(path + sep + "limit=100&index=" + index), "data");
            for (JsonElement e : data) if (e.isJsonObject()) out.add(e.getAsJsonObject());
            if (data.size() < 100) break;
        }
        return out;
    }

    static Track track(JsonObject o, String defAlbum, String defCover) {
        String id = Json.str(o, "id");
        // readable=false — Deezer не отдаёт этот трек в твоей стране (из РФ — почти все). Играем-то мы его через
        // YouTube Music, поэтому выкидываем такие треки, только если полные треки выключены: иначе плейлисты пустели
        if (id.isEmpty() || "false".equals(Json.str(o, "readable")) && !dev.musicplayer.config.PlayerConfig.get().fullTracksViaYoutube) return null;
        JsonObject album = Json.obj(o, "album");
        String albumTitle = Json.str(album, "title");
        String cover = Json.str(album, "cover_big");
        if (cover.isEmpty()) cover = Json.str(album, "cover_medium");
        long dur = 0;
        try { dur = Long.parseLong(Json.str(o, "duration")) * 1000; } catch (NumberFormatException ignored) {}
        String title = Json.str(o, "title");
        if (title.isEmpty()) return null;
        return new Track(id, title, Json.str(Json.obj(o, "artist"), "name"),
                albumTitle.isEmpty() ? defAlbum : albumTitle, dur,
                cover.isEmpty() ? defCover : cover, Platform.DEEZER.id);
    }

    static List<Track> tracks(List<JsonObject> list, String defAlbum, String defCover) {
        List<Track> out = new ArrayList<>();
        for (JsonObject o : list) {
            Track t = track(o, defAlbum, defCover);
            if (t != null) out.add(t);
        }
        return out;
    }

    static List<Track> tracks(JsonArray data, String defAlbum, String defCover) {
        List<JsonObject> list = new ArrayList<>();
        for (JsonElement e : data) if (e.isJsonObject()) list.add(e.getAsJsonObject());
        return tracks(list, defAlbum, defCover);
    }

    static MusicEntity entity(MusicEntity.Kind kind, JsonObject o) {
        String id = Json.str(o, "id");
        if (id.isEmpty()) return null;
        return switch (kind) {
            case ARTIST -> new MusicEntity(kind, id, Json.str(o, "name"), fans(o), img(o, "picture"));
            case ALBUM -> new MusicEntity(kind, id, Json.str(o, "title"), Json.str(Json.obj(o, "artist"), "name"), img(o, "cover"));
            default -> {
                String owner = Json.str(Json.obj(o, "user"), "name");
                if (owner.isEmpty()) owner = Json.str(Json.obj(o, "creator"), "name");
                String n = Json.str(o, "nb_tracks");
                String sub = owner + (n.isEmpty() ? "" : (owner.isEmpty() ? "" : " · ") + T.tracks(Integer.parseInt(n)));
                yield new MusicEntity(kind, id, Json.str(o, "title"), sub, img(o, "picture"));
            }
        };
    }

    private static String fans(JsonObject o) {
        String f = Json.str(o, "nb_fan");
        return f.isEmpty() ? "" : T.get("dz.fans", f);
    }

    private static String img(JsonObject o, String base) {
        String u = Json.str(o, base + "_big");
        if (u.isEmpty()) u = Json.str(o, base + "_medium");
        return u.isEmpty() ? null : u;
    }

    static List<MusicEntity> entities(MusicEntity.Kind kind, JsonArray data) {
        List<MusicEntity> out = new ArrayList<>();
        for (JsonElement e : data) {
            if (!e.isJsonObject()) continue;
            MusicEntity m = entity(kind, e.getAsJsonObject());
            if (m != null) out.add(m);
        }
        return out;
    }

    /** Трек на Deezer, похожий на данный (по исполнителю и названию): нужен, чтобы найти связанных артистов. */
    static JsonObject find(String artist, String title) throws Exception {
        JsonArray data = Json.array(get("/search?limit=5&q=" + enc((artist + " " + title).trim())), "data");
        String a = YouTubeMusicProvider.norm(artist);
        for (JsonElement e : data) {
            if (!e.isJsonObject()) continue;
            JsonObject o = e.getAsJsonObject();
            String oa = YouTubeMusicProvider.norm(Json.str(Json.obj(o, "artist"), "name"));
            if (a.isEmpty() || oa.contains(a) || a.contains(oa)) return o;
        }
        return data.isEmpty() || !data.get(0).isJsonObject() ? null : data.get(0).getAsJsonObject();
    }
}
