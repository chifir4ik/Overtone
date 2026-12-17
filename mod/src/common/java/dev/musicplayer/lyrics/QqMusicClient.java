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

/**
 * Тексты QQ Music, по строкам: пословные (QRC) сервис отдаёт зашифрованными, их не трогаем. API неофициальный,
 * по умолчанию выключено.
 */
final class QqMusicClient {
    private static final SafeHttp HTTP = new SafeHttp(Set.of("c.y.qq.com"));
    private static final Map<String, String> HEADERS = Map.of("User-Agent", SafeHttp.BROWSER_UA, "Referer", "https://y.qq.com/");
    private static final int SONGS = 8, MAX_TRIES = 3;

    private QqMusicClient() {}

    static CompletableFuture<List<LyricLine>> fetch(Track t) { return LyricsIo.run(() -> lookup(t)); }

    private static List<LyricLine> lookup(Track t) throws Exception {
        JsonObject found = HTTP.getJson("https://c.y.qq.com/soso/fcgi-bin/client_search_cp?format=json&p=1&n=" + SONGS
                + "&w=" + CnLyrics.enc(CnLyrics.keyword(t)), HEADERS);
        int tried = 0;
        for (JsonElement e : Json.array(Json.obj(Json.obj(found, "data"), "song"), "list")) {
            JsonObject s = e.getAsJsonObject();
            List<String> singers = new ArrayList<>();
            for (JsonElement a : Json.array(s, "singer")) singers.add(Json.str(a.getAsJsonObject(), "name"));
            double sec = s.has("interval") ? s.get("interval").getAsDouble() : 0;
            if (!CnLyrics.sameSong(Json.str(s, "songname"), singers, sec, t)) continue;
            JsonObject o = HTTP.getJson("https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?format=json&nobase64=1&g_tk=5381&songmid="
                    + CnLyrics.enc(Json.str(s, "songmid")), HEADERS);
            List<LyricLine> lines = CnLyrics.lrc(Json.str(o, "lyric"), t);
            if (!lines.isEmpty()) return lines;
            if (++tried >= MAX_TRIES) break;
        }
        return List.of();
    }
}
