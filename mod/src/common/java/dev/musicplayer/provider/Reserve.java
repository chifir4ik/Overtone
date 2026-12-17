package dev.musicplayer.provider;

import dev.musicplayer.MusicPlayerMod;
import dev.musicplayer.model.Platform;
import dev.musicplayer.model.Track;
import dev.musicplayer.util.T;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Запас на случай, когда YouTube не отдаёт звук: та же песня ищется на других площадках. Подходит только тот же
 * исполнитель, то же название (и версия: ремикс вместо оригинала не берём) и длительность не дальше 3 секунд.
 */
final class Reserve {
    private static final long MAX_DIFF_MS = 3000;
    private static final int SEARCH_SECONDS = 15;

    volatile List<ReserveSource> sources = List.of();
    /** Чем сыграли вместо YouTube: для пояснения в плеере. */
    private final Map<String, Platform> used = new ConcurrentHashMap<>();

    private static String key(Track t) { return t.provider() + ":" + t.id(); }

    String note(Track t) {
        Platform p = used.get(key(t));
        return p == null ? "" : T.get("status.reserve", p.title());
    }

    void forget(Track t) { used.remove(key(t)); }

    /** null — такой же песни нигде нет (или неизвестна длительность, и проверить её нечем). */
    byte[] find(Track t, BooleanSupplier cancelled) {
        if (t.durationMs() <= 0) return null;
        for (ReserveSource src : sources) {
            if (!src.isLoggedIn()) continue;
            try {
                for (Track f : candidates(t, src, cancelled)) {
                    if (cancelled.getAsBoolean()) throw new CancellationException("cancelled");
                    byte[] data;
                    try {
                        data = src.reserveAudio(f, cancelled);
                    } catch (CancellationException e) {
                        throw e;
                    } catch (Exception e) {
                        MusicPlayerMod.LOGGER.info("Reserve: {}:{} gave no audio ({})", src.platform().id, f.id(), e.getMessage());
                        continue;
                    }
                    if (data == null || data.length == 0) continue;
                    used.put(key(t), src.platform());
                    MusicPlayerMod.LOGGER.info("Reserve: \"{} — {}\" plays from {}:{} \"{} — {}\" ({} ms apart)", t.artist(), t.title(),
                            src.platform().id, f.id(), f.artist(), f.title(), Math.abs(f.durationMs() - t.durationMs()));
                    return data;
                }
            } catch (CancellationException e) {
                throw e;
            } catch (Exception e) {
                MusicPlayerMod.LOGGER.info("Reserve: {} search failed ({})", src.platform().id, e.toString());
            }
        }
        MusicPlayerMod.LOGGER.info("Reserve: no copy of \"{} — {}\" on other platforms", t.artist(), t.title());
        return null;
    }

    /** Не больше двух самых близких по длительности. */
    private static List<Track> candidates(Track t, ReserveSource src, BooleanSupplier cancelled) throws Exception {
        Set<String> queries = new LinkedHashSet<>();
        for (SongMatch.Name n : SongMatch.names(t)) queries.add(n.query());
        List<Track> out = new ArrayList<>();
        for (String q : queries) {
            if (cancelled.getAsBoolean()) throw new CancellationException("cancelled");
            for (Track f : src.search(q).get(SEARCH_SECONDS, TimeUnit.SECONDS))
                if (f.durationMs() > 0 && Math.abs(f.durationMs() - t.durationMs()) <= MAX_DIFF_MS && SongMatch.same(t, f)) out.add(f);
            if (!out.isEmpty()) break;
        }
        out.sort(Comparator.comparingLong(f -> Math.abs(f.durationMs() - t.durationMs())));
        return out.size() > 2 ? out.subList(0, 2) : out;
    }
}
