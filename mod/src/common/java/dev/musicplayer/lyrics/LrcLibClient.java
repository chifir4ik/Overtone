package dev.musicplayer.lyrics;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonParseException;
import dev.musicplayer.MusicPlayerMod;
import dev.musicplayer.lyrics.TrackMatch.Level;
import dev.musicplayer.lyrics.TrackMatch.Query;
import dev.musicplayer.model.LyricLine;
import dev.musicplayer.model.Track;
import dev.musicplayer.net.SafeHttp;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Клиент LRCLIB (https://lrclib.net). Каждый найденный вариант сверяется с треком (см. {@link TrackMatch}),
 * иначе неточный поиск подсовывает чужие тексты. Пауза включается только после нескольких сбоев подряд:
 * раньше один обрыв через VPN выключал источник на 5 минут.
 */
public final class LrcLibClient {
    private static final SafeHttp HTTP = new SafeHttp(Set.of("lrclib.net"), Duration.ofSeconds(6));
    private static final Map<String, String> HEADERS = Map.of(
            "User-Agent", "Overtone (Minecraft mod)",
            "Accept", "application/json");

    /** Допустимая разница длительностей, с: у синхронизированного текста строже, т.к. от версии зависят тайминги. */
    private static final double MAX_DIFF_SYNCED = 5, MAX_DIFF_PLAIN = 15;

    private static final int FAILS_BEFORE_PAUSE = 3;
    private static final long PAUSE_MS = 45_000;
    private static volatile int failsInRow;
    private static volatile long pausedUntil;

    private LrcLibClient() {}

    private static boolean paused() { return System.currentTimeMillis() < pausedUntil; }

    /** Пустой список — LRCLIB ответил, что подходящего нет. Ошибка — не ответил или трек уже пролистали. */
    public static CompletableFuture<List<LyricLine>> fetch(Track t) {
        return LyricsIo.attempt(() -> lookup(t));
    }

    /**
     * LRCLIB режет частые запросы (503), поэтому их немного: поиск по названию с исполнителем и по одному названию.
     * Раньше их было до двадцати на трек, и при быстром листании он отключал нас совсем. Точный /api/get не зовём:
     * не найдя песню у себя, он идёт искать её по внешним сервисам и висит по 10-20 секунд.
     */
    private static List<LyricLine> lookup(Track t) throws IOException, InterruptedException {
        List<Query> queries = TrackMatch.queries(t);
        String clean = TrackMatch.cleanTitle(queries.get(0).title());
        IOException failed = null;

        Set<String> searches = new LinkedHashSet<>();
        if (!clean.equals(t.title())) searches.add("track_name="+enc(t.title())+"&artist_name="+enc(TrackMatch.firstArtist(t.artist())));
        for (Query q : queries) searches.add("q=" + enc(TrackMatch.cleanTitle(q.title()) + " " + TrackMatch.firstArtist(q.artist())));
        // исполнитель в базе мог быть записан иначе: ищем по одному названию, а совпадение решает сверка
        searches.add("track_name="+enc(clean)+"&artist_name="+enc(TrackMatch.firstArtist(t.artist())));
        searches.add("track_name=" + enc(clean));

        List<LyricLine> plainFallback = List.of();
        long deadline = System.currentTimeMillis() + BUDGET_MS;
        for (String q : searches) {
            // LRCLIB висит: остальные запросы тоже повиснут, а плеер всё это время показывает «ищу текст»
            if (failed != null && System.currentTimeMillis() > deadline) break;
            List<LyricLine> l;
            try {
                l = search(t, q);
            } catch (Unreachable e) {
                // один запрос упал — следующий может пройти; сдаёмся только если пролистали или LRCLIB на паузе
                if (e.fatal) throw e;
                failed = e;
                continue;
            }
            if (l.isEmpty()) continue;
            if (l.get(0).timeMs() != LyricLine.UNSYNCED) return l;
            if (plainFallback.isEmpty()) plainFallback = l;
        }
        if (plainFallback.isEmpty() && failed != null) throw failed;
        return plainFallback;
    }

    private static final class Unreachable extends IOException {
        final boolean fatal;

        Unreachable(String message, boolean fatal) {
            super(message);
            this.fatal = fatal;
        }
    }

    /** LRCLIB под нагрузкой отвечает 503 через раз, и второй-третий запрос обычно проходит. */
    private static final long[] RETRY_MS = {600, 1200};
    /** Повторяем только быстрый отказ: если сервер молчит до таймаута, повтор лишь удвоит ожидание. */
    private static final long QUICK_FAIL_MS = 2500;
    private static final long BUDGET_MS = 12_000;

    /** null — такого нет (404). Сбой сети, пауза или пролистанный трек — исключение. */
    private static String get(String url, Track t) throws IOException, InterruptedException {
        for (int attempt = 0; ; attempt++) {
            if (t != null && !LyricsService.wanted(t)) throw new Unreachable("track skipped", true);
            if (paused()) throw new Unreachable("LRCLIB paused", true);
            long sent = System.currentTimeMillis();
            try {
                SafeHttp.Reply r = HTTP.send("GET", url, HEADERS);
                if (r.status() == 429 || r.status() >= 500) throw new IOException("HTTP " + r.status());
                failsInRow = 0;
                return r.status() == 200 ? r.body() : null;
            } catch (IOException e) {
                if (attempt < RETRY_MS.length && System.currentTimeMillis() - sent < QUICK_FAIL_MS) {
                    Thread.sleep(RETRY_MS[attempt]);
                    continue;
                }
                if (++failsInRow >= FAILS_BEFORE_PAUSE) {
                    failsInRow = 0;
                    pausedUntil = System.currentTimeMillis() + PAUSE_MS;
                    MusicPlayerMod.LOGGER.warn("LRCLIB unavailable ({}), lookups paused for {} s", e.getMessage(), PAUSE_MS / 1000);
                }
                throw new Unreachable(e.getMessage(), false);
            }
        }
    }

    /** Из результатов поиска берём лучший из прошедших проверку: синхронизированный важнее, затем ближе по длительности. */
    private static List<LyricLine> search(Track t, String query) throws IOException, InterruptedException {
        String body = get("https://lrclib.net/api/search?" + query, t);
        if (body == null) return List.of();
        try {
            JsonArray arr = JsonParser.parseString(body).getAsJsonArray();
            Candidate best = null;
            for (JsonElement e : arr) {
                if (!e.isJsonObject()) continue;
                Candidate c = candidate(e.getAsJsonObject(), t);
                if (c != null && (best == null || c.betterThan(best))) best = c;
            }
            return best == null ? List.of() : best.lines;
        } catch (JsonParseException | IllegalStateException e) {
            return List.of();
        }
    }

    private record Candidate(List<LyricLine> lines, boolean synced, double diff) {
        boolean betterThan(Candidate o) {
            if (synced != o.synced) return synced;
            return Double.compare(Double.isNaN(diff) ? Double.MAX_VALUE : diff, Double.isNaN(o.diff) ? Double.MAX_VALUE : o.diff) < 0;
        }
    }

    /** null — вариант не подходит этому треку. */
    private static Candidate candidate(JsonObject o, Track t) {
        Level level = TrackMatch.level(str(o, "trackName"), str(o, "artistName"), t);
        if (level == Level.NONE) return null;

        double seconds = duration(o);
        double diff = TrackMatch.durationDiff(seconds, t);

        List<LyricLine> synced = hasText(o, "syncedLyrics") ? LrcParser.parse(o.get("syncedLyrics").getAsString()) : List.of();
        // Do not stretch timings from the original for sped-up/slowed/remix tracks.  Duration alone
        // cannot prove that the tempo is uniform, so the result regularly drifts after the first verse.
        if (!synced.isEmpty() && TrackMatch.durationFits(diff, MAX_DIFF_SYNCED, level) && TrackMatch.scriptOk(t.title(), synced))
            return new Candidate(synced, true, diff);

        // тайминги другой версии не подходят, но обычный текст у той же песни всё равно лучше, чем ничего
        List<LyricLine> plain = hasText(o, "plainLyrics") ? LrcParser.plain(o.get("plainLyrics").getAsString()) : List.of();
        if (!plain.isEmpty() && TrackMatch.durationFits(diff, MAX_DIFF_PLAIN, level) && TrackMatch.scriptOk(t.title(), plain))
            return new Candidate(plain, false, diff);
        return null;
    }

    public record Version(String id,String title,String artist,String album,long seconds,boolean synced,
                          boolean match,List<LyricLine> lines) {}

    public static CompletableFuture<List<Version>> versions(Track t,String query) {
        return CompletableFuture.supplyAsync(() -> {
            Set<String> searches=new LinkedHashSet<>();
            if (!query.isBlank()) searches.add("q="+enc(query.strip()));
            else {
                for (Query q:TrackMatch.queries(t)) {
                    String artist=TrackMatch.firstArtist(q.artist());
                    searches.add("track_name="+enc(q.title())+"&artist_name="+enc(artist));
                    searches.add("q="+enc(TrackMatch.cleanTitle(q.title())+" "+artist));
                }
                searches.add("track_name="+enc(TrackMatch.cleanTitle(t.title())));
            }
            Map<String,Version> all=new java.util.LinkedHashMap<>();
            Exception failure=null;
            for (String search:searches) {
                try {
                    String raw=get("https://lrclib.net/api/search?"+search,null);
                    if(raw!=null) collect(JsonParser.parseString(raw).getAsJsonArray(),t,all);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new java.util.concurrent.CompletionException(e);
                } catch (IOException | RuntimeException e) { failure=e; }
            }
            if(all.isEmpty() && failure!=null) throw new java.util.concurrent.CompletionException(failure);
            return all.values().stream().sorted(java.util.Comparator
                    .comparing((Version v) -> !v.match()).thenComparing(v -> !v.synced())
                    .thenComparingDouble(v -> TrackMatch.durationDiff(v.seconds(),t))).toList();
        });
    }

    private static void collect(JsonArray arr,Track t,Map<String,Version> all) {
        for(JsonElement el:arr) {
            if(!el.isJsonObject()) continue;
            JsonObject o=el.getAsJsonObject();
            String id=str(o,"id"),title=str(o,"trackName"),artist=str(o,"artistName");
            if(id.isBlank()) continue;
            long seconds = Math.round(duration(o));
            boolean match=TrackMatch.level(title,artist,t)==Level.FULL;
            for(boolean synced:new boolean[]{true,false}) {
                String raw=str(o,synced?"syncedLyrics":"plainLyrics");
                if(raw.isBlank() || LrcParser.isPaywall(raw)) continue;
                List<LyricLine> lines=synced?LrcParser.parse(raw):LrcParser.plain(raw);
                if(!lines.isEmpty()) all.putIfAbsent(id+":"+synced,new Version(id,title,artist,str(o,"albumName"),
                        seconds,synced,match,lines));
            }
        }
    }

    public static void choose(Track t,Version version) throws IOException {
        LyricsCache.select(t,version==null?List.of():version.lines());
    }

    private static double duration(JsonObject o) {
        try {
            double seconds = Double.parseDouble(str(o, "duration"));
            return Double.isFinite(seconds) && seconds > 0 ? seconds : 0;
        } catch (NumberFormatException ignored) { return 0; }
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }

    private static boolean hasText(JsonObject o, String k) { return !str(o, k).isBlank(); }

    private static String enc(String s) { return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8); }
}
