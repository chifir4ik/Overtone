package dev.musicplayer.provider;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import dev.musicplayer.model.MusicEntity;
import dev.musicplayer.model.Page;
import dev.musicplayer.model.Platform;
import dev.musicplayer.model.SearchAll;
import dev.musicplayer.model.Track;
import dev.musicplayer.net.SafeHttp;
import dev.musicplayer.util.Json;
import dev.musicplayer.util.T;

import java.io.IOException;
import java.io.StringReader;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Public page metadata only. No account, cookies, player API or media downloads. */
final class YouTubeCatalog {
    private static final SafeHttp WEB = new SafeHttp(Set.of("www.youtube.com"), Duration.ofSeconds(12));
    private static final Pattern DATA = Pattern.compile("(?:\\bytInitialData\\b|window\\[\"ytInitialData\"\\])\\s*=\\s*(?=\\{)");
    private static final Pattern VIDEO = Pattern.compile("[\\w-]{11}");
    private static final Pattern LIST = Pattern.compile("[\\w-]{2,150}");
    private final List<Track> tracks = new ArrayList<>();
    private final List<MusicEntity> playlists = new ArrayList<>();
    private final Set<String> seen = new HashSet<>();
    private final boolean playlist;

    private YouTubeCatalog(boolean playlist) { this.playlist = playlist; }

    private static String html(String path) throws IOException, InterruptedException {
        SafeHttp.Reply reply = WEB.send("GET", "https://www.youtube.com/" + path, Map.of(
                "User-Agent", SafeHttp.BROWSER_UA, "Accept-Language", java.util.Locale.getDefault().toLanguageTag()));
        if (reply.status() != 200) throw new IOException("YouTube: HTTP " + reply.status());
        return reply.body();
    }

    static JsonObject initialData(String html) throws IOException {
        var match = DATA.matcher(html);
        if (match.find()) {
            // Read one JSON value only. Never evaluate a page's scripts.
            try (var reader = new JsonReader(new StringReader(html.substring(match.end())))) {
                var value = JsonParser.parseReader(reader);
                if (value.isJsonObject()) return value.getAsJsonObject();
            } catch (RuntimeException badPage) {
                throw new IOException("YouTube: invalid page data");
            }
        }
        throw new IOException("YouTube: no page data");
    }

    static SearchAll search(String query) throws IOException, InterruptedException {
        var root = initialData(html("results?search_query=" + URLEncoder.encode(query, StandardCharsets.UTF_8)));
        return results(root);
    }

    static SearchAll results(JsonObject root) {
        var catalog = new YouTubeCatalog(false);
        catalog.playlists.add(MusicEntity.MINE);
        var contents = Json.obj(root, "contents");
        var primary = Json.obj(Json.obj(contents, "twoColumnSearchResultsRenderer"), "primaryContents");
        catalog.collect(primary.size() == 0 ? contents : primary, 0);
        return new SearchAll(catalog.tracks, List.of(), List.of(), catalog.playlists);
    }

    static Track video(String id) throws IOException, InterruptedException {
        if (!VIDEO.matcher(id).matches()) throw new IOException(T.get("err.yt_not_link"));
        String url = URLEncoder.encode("https://www.youtube.com/watch?v=" + id, StandardCharsets.UTF_8);
        JsonObject data = JsonParser.parseString(html("oembed?format=json&url=" + url)).getAsJsonObject();
        String title = Json.str(data, "title");
        if (title.isBlank()) throw new IOException(T.get("err.yt_no_video"));
        return new Track(id, title, Json.str(data, "author_name"), null, 0,
                "https://i.ytimg.com/vi/" + id + "/hqdefault.jpg", Platform.YOUTUBE.id);
    }

    static Page playlist(MusicEntity source) throws IOException, InterruptedException {
        String id = source.id().substring(2);
        if (!LIST.matcher(id).matches()) throw new IOException(T.get("err.yt_not_link"));
        var root = initialData(html("playlist?list=" + id));
        var catalog = new YouTubeCatalog(true);
        JsonObject meta = Json.obj(Json.obj(root, "metadata"), "playlistMetadataRenderer");
        String name = Json.str(meta, "title");
        if (name.isBlank()) throw new IOException(T.get("err.yt_private"));
        catalog.collect(Json.obj(root, "contents"), 0);
        if (catalog.tracks.isEmpty()) throw new IOException(T.get("err.yt_unavailable"));
        var src = new MusicEntity(source.kind(), source.id(), name, source.subtitle(), catalog.tracks.getFirst().coverUrl());
        return new Page(src, catalog.tracks, List.of());
    }

    private void collect(JsonElement node, int depth) {
        if (depth > 50 || node == null) return;
        if (node.isJsonArray()) {
            for (var element : node.getAsJsonArray()) collect(element, depth + 1);
        } else if (node.isJsonObject()) {
            for (var entry : node.getAsJsonObject().entrySet()) {
                String key = entry.getKey();
                JsonElement child = entry.getValue();
                if (child.isJsonObject() && key.equals("lockupViewModel")) {
                    lockup(child.getAsJsonObject());
                } else if (child.isJsonObject() && key.equals(playlist ? "playlistVideoRenderer" : "videoRenderer")) {
                    JsonObject item = child.getAsJsonObject();
                    if ("false".equals(Json.str(item, "isPlayable"))) continue;
                    String artist = YouTubeMusicProvider.text(Json.obj(item, "shortBylineText"));
                    if (artist.isBlank()) artist = YouTubeMusicProvider.text(Json.obj(item, "ownerText"));
                    add(Json.str(item, "videoId"), YouTubeMusicProvider.text(Json.obj(item, "title")), artist,
                            YouTubeMusicProvider.text(Json.obj(item, "lengthText")));
                } else if (!key.equals("adSlotRenderer") && !key.equals("shelfRenderer")
                        && !key.equals("richShelfRenderer") && !key.equals("continuationItemRenderer")) {
                    collect(child, depth + 1);
                }
            }
        }
    }

    private void lockup(JsonObject item) {
        String id = Json.str(item, "contentId");
        String type = Json.str(item, "contentType");
        var meta = Json.obj(Json.obj(item, "metadata"), "lockupMetadataViewModel");
        String title = Json.str(Json.obj(meta, "title"), "content");
        if (title.isBlank()) return;
        String artist = "";
        var rows = Json.array(Json.obj(Json.obj(meta, "metadata"), "contentMetadataViewModel"), "metadataRows");
        if (!rows.isEmpty() && rows.get(0).isJsonObject()) {
            var parts = Json.array(rows.get(0).getAsJsonObject(), "metadataParts");
            if (!parts.isEmpty() && parts.get(0).isJsonObject())
                artist = Json.str(Json.obj(parts.get(0).getAsJsonObject(), "text"), "content");
        }
        if ("LOCKUP_CONTENT_TYPE_VIDEO".equals(type)) {
            var badge = YouTubeMusicProvider.first(Json.obj(item, "contentImage"), "thumbnailBadgeViewModel");
            add(id, title, artist, badge == null ? "" : Json.str(badge, "text"));
        } else if (!playlist && "LOCKUP_CONTENT_TYPE_PLAYLIST".equals(type) && id.startsWith("PL")
                && LIST.matcher(id).matches() && seen.add("VL" + id)) {
            playlists.add(new MusicEntity(MusicEntity.Kind.PLAYLIST, "VL" + id, title, artist, null));
        }
    }

    private void add(String id, String title, String artist, String length) {
        long duration = YouTubeMusicProvider.parseTime(length);
        if (!VIDEO.matcher(id).matches() || title.isBlank() || duration == 0) return;
        if (!playlist && !seen.add(id)) return;
        tracks.add(new Track(id, title, artist, null, duration,
                "https://i.ytimg.com/vi/" + id + "/hqdefault.jpg", Platform.YOUTUBE.id));
    }
}
