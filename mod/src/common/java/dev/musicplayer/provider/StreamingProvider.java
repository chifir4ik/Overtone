package dev.musicplayer.provider;

import dev.musicplayer.MusicPlayerMod;
import dev.musicplayer.audio.AacPlayer;
import dev.musicplayer.audio.AudioEngine;
import dev.musicplayer.audio.FlacPlayer;
import dev.musicplayer.audio.Mp3Player;
import dev.musicplayer.audio.Mp4Audio;
import dev.musicplayer.audio.OggPlayer;
import dev.musicplayer.config.LocalFavorites;
import dev.musicplayer.config.PlayerConfig;
import dev.musicplayer.model.Track;
import dev.musicplayer.util.T;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Общая часть площадок, которые отдают трек файлом (mp3 или AAC в MP4): трек целиком качается в память, кладётся в кэш
 * и играет встроенным декодером. Следующие треки очереди качаются заранее, пока играет текущий.
 */
abstract class StreamingProvider implements MusicProvider {
    static final long MAX_TRACK_BYTES = 150L << 20;

    private final Mp3Player mp3 = new Mp3Player();
    private final AacPlayer aac = new AacPlayer();
    /** FLAC и Ogg площадки не отдают: они бывают у копии трека из «Моих файлов» (см. {@link Reserve}). */
    private final FlacPlayer flac = new FlacPlayer();
    private final OggPlayer ogg = new OggPlayer();
    private final List<AudioEngine> engines = List.of(mp3, aac, flac, ogg);
    final AudioCache cache = AudioCache.shared();
    private final AtomicInteger generation = new AtomicInteger();
    private final Map<String, long[]> progress = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<byte[]>> inflight = new ConcurrentHashMap<>();
    private final Map<String, Integer> failures = new ConcurrentHashMap<>();
    private volatile AudioEngine engine = mp3;
    private volatile Runnable finished;
    private volatile String currentId;
    private volatile List<Track> upcoming = List.of();
    private volatile Set<String> desired = Set.of();
    private volatile boolean playLoading;
    private final Object prefetchLock = new Object();
    private Thread prefetchThread;

    /** Загрузка одного трека: проверка отмены и прогресс для «Загрузка 40%». */
    final class Download {
        private final String id;
        private final long[] prog;

        Download(String id) {
            this.id = id;
            this.prog = progress.computeIfAbsent(id, k -> new long[]{0, -1});
        }

        boolean cancelled() { return !id.equals(currentId) && !desired.contains(id); }

        void check() {
            if (cancelled()) throw new CancellationException("cancelled");
        }

        void total(long bytes) { prog[1] = bytes; }

        void done(long bytes) { prog[0] = bytes; }

        long received() { return prog[0]; }

        /** Читает ответ целиком с проверкой отмены и потолка размера. */
        byte[] readAll(InputStream in, long expected) throws IOException {
            if (expected > 0) total(expected);
            ByteArrayOutputStream out = new ByteArrayOutputStream(expected > 0 ? (int) Math.min(expected, MAX_TRACK_BYTES) : 1 << 20);
            byte[] buf = new byte[32 * 1024];
            try (in) {
                int n;
                while ((n = in.read(buf)) >= 0) {
                    check();
                    out.write(buf, 0, n);
                    done(out.size());
                    if (out.size() > MAX_TRACK_BYTES) throw new IOException(T.get("err.track_too_big"));
                }
            }
            return out.toByteArray();
        }
    }

    /** Скачивает трек целиком (mp3 или MP4 с AAC). */
    protected abstract byte[] fetch(Track t, Download d) throws Exception;

    String cacheKey(Track t) { return platform().id + "_" + t.id(); }

    /** false — скачанное не сохранять (например, 30-секундный отрывок вместо полного трека). */
    boolean keepInCache(Track t) { return true; }

    /** Тексты лайков по умолчанию — свои, в config/musicplayer-favorites.json. */
    @Override public boolean supportsLikes() { return true; }
    @Override public boolean isLiked(String trackId) { return LocalFavorites.contains(platform().id, trackId); }

    @Override public CompletableFuture<Void> setLiked(Track t, boolean like) {
        LocalFavorites.set(platform().id, t, like);
        return CompletableFuture.completedFuture(null);
    }

    @Override public CompletableFuture<List<Track>> likedTracks() {
        return CompletableFuture.completedFuture(LocalFavorites.list(platform().id));
    }

    @Override public String likedLabel() { return T.get("liked.favorites"); }

    @Override public synchronized CompletableFuture<Void> play(Track t) {
        int my = generation.incrementAndGet();
        engine.stop();
        currentId = t.id();
        playLoading = true;
        return Background.run(() -> {
            try {
                byte[] data = audio(t).join();
                synchronized (this) {
                    if (generation.get() != my) return null;
                    AudioEngine e = engineFor(data);
                    engine = e;
                    e.play(data, 0, () -> {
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

    private AudioEngine engineFor(byte[] d) {
        if (Mp4Audio.looksLikeMp4(d)) return aac;
        String magic = d.length < 4 ? "" : new String(d, 0, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
        return magic.equals("fLaC") ? flac : magic.equals("OggS") ? ogg : mp3;
    }

    private CompletableFuture<byte[]> audio(Track t) {
        String key = cacheKey(t);
        byte[] hit = cache.get(key);
        if (hit != null) return CompletableFuture.completedFuture(hit);
        CompletableFuture<byte[]> f = new CompletableFuture<>();
        CompletableFuture<byte[]> existing = inflight.putIfAbsent(t.id(), f);
        if (existing != null) return existing;
        Background.run(() -> {
            try {
                byte[] data = fetch(t, new Download(t.id()));
                if (data == null || data.length == 0) throw new IOException(T.get("err.empty_stream"));
                if (keepInCache(t)) cache.put(key, data);
                failures.remove(t.id());
                f.complete(data);
            } catch (Throwable e) {
                f.completeExceptionally(e);
            } finally {
                inflight.remove(t.id(), f);
                progress.remove(t.id());
            }
            return null;
        });
        return f;
    }

    @Override public int loadPercent(String id) {
        long[] p = id == null ? null : progress.get(id);
        return p == null || p[1] <= 0 ? -1 : (int) Math.min(100, p[0] * 100 / p[1]);
    }

    @Override public boolean isCached(String id) {
        return id != null && cache.has(platform().id + "_" + id);
    }

    @Override public void setPrefetch(String current, List<Track> next, Set<String> keep) {
        Set<String> d = new HashSet<>();
        if (current != null) d.add(current);
        for (Track t : next) if (t.id() != null) d.add(t.id());
        desired = d;
        if (current != null) currentId = current;
        Set<String> k = new HashSet<>();
        for (String id : keep) k.add(platform().id + "_" + id);
        for (String id : d) k.add(platform().id + "_" + id);
        cache.setKeep(k, current == null ? null : platform().id + "_" + current);
        upcoming = List.copyOf(next);
        wakePrefetch();
        synchronized (this) {
            if (prefetchThread == null) {
                prefetchThread = new Thread(this::prefetchLoop, "musicplayer-prefetch-" + platform().id);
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
                    while ((next = pickPrefetch()) == null) prefetchLock.wait(2000);
                }
                audio(next).join();
            } catch (InterruptedException e) {
                return;
            } catch (Throwable e) {
                Throwable c = e;
                while (c.getCause() != null) c = c.getCause();
                if (!(c instanceof CancellationException) && next != null) {
                    failures.merge(next.id(), 1, Integer::sum);
                    MusicPlayerMod.LOGGER.debug("Prefetch {} failed: {}", next.id(), c.getMessage());
                    try { Thread.sleep(3000); } catch (InterruptedException ie) { return; }
                }
            }
        }
    }

    /** Наперёд качаем не больше двух треков: у таких площадок каждый трек — несколько запросов. */
    private Track pickPrefetch() {
        if (!PlayerConfig.get().prefetch || playLoading) return null;
        int seen = 0;
        for (Track t : upcoming) {
            if (++seen > 2) break;
            if (t.id() == null || cache.has(cacheKey(t)) || inflight.containsKey(t.id())) continue;
            if (failures.getOrDefault(t.id(), 0) >= 2) continue;
            return t;
        }
        return null;
    }

    @Override public synchronized AudioEngine.Tail detachForFade() {
        return engine.detach();
    }

    @Override public synchronized void stop() {
        generation.incrementAndGet();
        playLoading = false;
        for (AudioEngine e : engines) e.stop();
    }

    @Override public void pause()  { engine.pause(); }
    @Override public void resume() { engine.resume(); }
    @Override public void seek(long ms) { engine.seek(ms); }
    @Override public long positionMs() { return engine.positionMs(); }
    @Override public boolean isPlaying() { return engine.isPlaying(); }

    @Override public void setVolume(float v) {
        for (AudioEngine e : engines) e.setVolume(v);
    }

    @Override public void onFinished(Runnable r) { finished = r; }

    @Override public void onAudioError(Consumer<String> sink) {
        Consumer<Throwable> report = Background.errorsTo(sink);
        for (AudioEngine e : engines) e.onError(report);
    }
}
