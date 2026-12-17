package dev.musicplayer.lyrics;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.musicplayer.model.LyricLine;
import dev.musicplayer.model.Track;
import dev.musicplayer.net.SafeHttp;
import dev.musicplayer.util.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/** Тексты NetEase Cloud Music, у популярных песен с таймингами слов (YRC). API неофициальный, по умолчанию выключено. */
final class NetEaseClient {
    private static final SafeHttp HTTP = new SafeHttp(Set.of("music.163.com"));
    private static final Map<String, String> HEADERS = Map.of("User-Agent", SafeHttp.BROWSER_UA, "Referer", "https://music.163.com/");
    private static final int SONGS = 8, MAX_TRIES = 3;

    private NetEaseClient() {}

    static CompletableFuture<List<LyricLine>> fetch(Track t) { return LyricsIo.run(() -> lookup(t)); }

    private static List<LyricLine> lookup(Track t) throws Exception {
        JsonObject found = HTTP.getJson("https://music.163.com/api/cloudsearch/pc?type=1&limit=" + SONGS
                + "&s=" + CnLyrics.enc(CnLyrics.keyword(t)), HEADERS);
        int tried = 0;
        for (JsonElement e : Json.array(Json.obj(found, "result"), "songs")) {
            JsonObject s = e.getAsJsonObject();
            List<String> singers = new ArrayList<>();
            for (JsonElement a : Json.array(s, "ar")) singers.add(Json.str(a.getAsJsonObject(), "name"));
            double sec = s.has("dt") ? s.get("dt").getAsLong() / 1000.0 : 0;
            if (!CnLyrics.sameSong(Json.str(s, "name"), singers, sec, t)) continue;
            List<LyricLine> lines = lyricsFor(Json.str(s, "id"), t);
            if (!lines.isEmpty()) return lines;
            if (++tried >= MAX_TRIES) break;
        }
        return List.of();
    }

    private static List<LyricLine> lyricsFor(String id, Track t) throws Exception {
        JsonObject o = HTTP.getJson("https://interface3.music.163.com/api/song/lyric/v1?cp=false&tv=0&lv=0&rv=0&kv=0&yv=0&ytv=0&yrv=0&id="
                + CnLyrics.enc(id), HEADERS);
        List<LyricLine> words = CnLyrics.yrc(Json.str(Json.obj(o, "yrc"), "lyric"), t);
        return !words.isEmpty() ? words : CnLyrics.lrc(Json.str(Json.obj(o, "lrc"), "lyric"), t);
    }
}
