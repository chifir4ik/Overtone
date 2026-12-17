package dev.musicplayer.lyrics;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.musicplayer.model.LyricLine;
import dev.musicplayer.model.Track;
import dev.musicplayer.net.SafeHttp;
import dev.musicplayer.util.Json;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.zip.InflaterInputStream;

/**
 * Тексты KuGou, часто с таймингами слов (KRC). Официального API нет, запросы повторяют приложение сервиса, поэтому
 * источник по умолчанию выключен.
 */
final class KuGouClient {
    private static final SafeHttp HTTP = new SafeHttp(Set.of("mobileservice.kugou.com", "lyrics.kugou.com"));
    private static final Map<String, String> HEADERS = Map.of("User-Agent", "Overtone (Minecraft mod)");
    private static final int SONGS = 8;
    /** KRC: 4 байта заголовка, дальше zlib, закрытый этим ключом через XOR (он одинаков у всех файлов). */
    private static final int[] KRC_KEY = {64, 71, 97, 119, 94, 50, 116, 71, 81, 54, 49, 45, 206, 210, 110, 105};

    private KuGouClient() {}

    static CompletableFuture<List<LyricLine>> fetch(Track t) { return LyricsIo.run(() -> lookup(t)); }

    private static List<LyricLine> lookup(Track t) throws Exception {
        // сразу по базе текстов: поиск песен скрывает то, на что у KuGou нет прав, а текст к ним есть
        TrackMatch.Query q = TrackMatch.queries(t).get(0);
        String keyword = TrackMatch.firstArtist(q.artist()) + " - " + TrackMatch.cleanTitle(q.title());
        for (JsonElement e : candidates(keyword, "", t)) {
            JsonObject c = e.getAsJsonObject();
            if (!CnLyrics.sameSong(Json.str(c, "song"), singers(c, "singer"), seconds(c) / 1000, t)) continue;
            List<LyricLine> lines = load(c, t);
            if (!lines.isEmpty()) return lines;
            break;
        }
        JsonObject found = HTTP.getJson("https://mobileservice.kugou.com/api/v3/search/song?format=json&page=1&pagesize="
                + SONGS + "&showtype=1&keyword=" + CnLyrics.enc(CnLyrics.keyword(t)), HEADERS);
        for (JsonElement e : Json.array(Json.obj(found, "data"), "info")) {
            JsonObject s = e.getAsJsonObject();
            String hash = Json.str(s, "hash");
            if (hash.isEmpty() || !CnLyrics.sameSong(Json.str(s, "songname"), singers(s, "singername"), seconds(s), t)) continue;
            JsonArray lyrics = candidates(keyword, hash, t);
            List<LyricLine> lines = lyrics.isEmpty() ? List.of() : load(lyrics.get(0).getAsJsonObject(), t);
            if (!lines.isEmpty()) return lines;
        }
        return List.of();
    }

    private static List<String> singers(JsonObject o, String key) { return List.of(Json.str(o, key).split("、")); }

    private static double seconds(JsonObject o) {
        return o.has("duration") && o.get("duration").isJsonPrimitive() ? o.get("duration").getAsDouble() : 0;
    }

    private static JsonArray candidates(String keyword, String hash, Track t) throws Exception {
        return Json.array(HTTP.getJson("https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword=" + CnLyrics.enc(keyword)
                + "&duration=" + Math.max(0, t.durationMs()) + "&hash=" + CnLyrics.enc(hash), HEADERS), "candidates");
    }

    private static List<LyricLine> load(JsonObject best, Track t) throws Exception {
        try {
            List<LyricLine> words = CnLyrics.krc(unpack(download(best, "krc")), t);
            if (!words.isEmpty()) return words;
        } catch (IOException | RuntimeException e) {
            // пословного варианта нет или он битый: берём обычный
        }
        return CnLyrics.lrc(new String(download(best, "lrc"), StandardCharsets.UTF_8), t);
    }

    private static byte[] download(JsonObject lyric, String format) throws Exception {
        JsonObject dl = HTTP.getJson("https://lyrics.kugou.com/download?ver=1&client=pc&charset=utf8&fmt=" + format + "&id="
                + CnLyrics.enc(Json.str(lyric, "id")) + "&accesskey=" + CnLyrics.enc(Json.str(lyric, "accesskey")), HEADERS);
        return Base64.getMimeDecoder().decode(Json.str(dl, "content"));
    }

    private static String unpack(byte[] krc) throws IOException {
        if (krc.length <= 4) return "";
        byte[] z = new byte[krc.length - 4];
        for (int i = 0; i < z.length; i++) z[i] = (byte) (krc[i + 4] ^ KRC_KEY[i % KRC_KEY.length]);
        try (InflaterInputStream in = new InflaterInputStream(new ByteArrayInputStream(z))) {
            return new String(in.readNBytes(1 << 20), StandardCharsets.UTF_8);
        }
    }
}
