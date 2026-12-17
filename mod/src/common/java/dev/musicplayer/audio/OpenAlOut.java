package dev.musicplayer.audio;

import dev.musicplayer.MusicPlayerMod;
import dev.musicplayer.util.T;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;
import org.lwjgl.openal.ALC10;

import javax.sound.sampled.AudioFormat;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;

/**
 * Вывод через OpenAL самой игры (LWJGL): звук идёт на то же устройство, что и звуки Minecraft, и работает там, где
 * Java Sound нет (Android-лаунчеры). Свой контекст не создаём — используем текущий контекст игры и один свой источник
 * с очередью буферов. Если игра пересоздала звук (сменили устройство, F3+T), источник открывается заново в новом контексте.
 */
final class OpenAlOut implements PcmOut {
    private static final int BUFFERS = 6;
    private static final int CHUNK_MS = 60;
    /** Сколько ждём, пока игра пересоздаёт звук, прежде чем сдаться. */
    private static final long NO_CONTEXT_GIVE_UP_MS = 4000;

    private final AudioFormat format;
    private final int alFormat, rate, frameSize, chunkBytes;
    private final ByteBuffer staging;
    private final ArrayDeque<Integer> free = new ArrayDeque<>();
    /** Буферы в очереди источника по порядку: {имя буфера, кадров}. */
    private final ArrayDeque<int[]> queued = new ArrayDeque<>();
    private long context;
    private int source;
    private int[] buffers = new int[0];
    private long playedFrames;
    private int stagingBytes;
    private volatile boolean running, closed;
    private volatile float volume = 1f;
    private float appliedGain = -1f;

    private OpenAlOut(AudioFormat f) {
        format = f;
        rate = Math.round(f.getSampleRate());
        frameSize = f.getFrameSize();
        alFormat = f.getChannels() == 1 ? AL10.AL_FORMAT_MONO16 : AL10.AL_FORMAT_STEREO16;
        int frames = Math.max(1024, rate * CHUNK_MS / 1000);
        chunkBytes = frames * frameSize;
        staging = ByteBuffer.allocateDirect(chunkBytes).order(ByteOrder.nativeOrder());
    }

    static OpenAlOut open(AudioFormat f) throws IOException {
        if (f.getSampleSizeInBits() != 16 || f.isBigEndian() || f.getChannels() < 1 || f.getChannels() > 2
                || f.getEncoding() != AudioFormat.Encoding.PCM_SIGNED)
            throw new IOException(T.get("err.openal_format", f.getChannels()));
        long ctx;
        try {
            ctx = ALC10.alcGetCurrentContext();
        } catch (Throwable e) {
            throw new IOException(T.get("err.openal_unavailable"), e);
        }
        if (ctx == 0) throw new IOException(T.get("err.openal_unavailable"));
        OpenAlOut o = new OpenAlOut(f);
        synchronized (o) { o.create(ctx); }
        return o;
    }

    private void create(long ctx) throws IOException {
        context = ctx;
        AL10.alGetError();
        int src = AL10.alGenSources();
        if (AL10.alGetError() != AL10.AL_NO_ERROR || src == 0) throw new IOException(T.get("err.openal_no_source"));
        int[] bufs = new int[BUFFERS];
        AL10.alGenBuffers(bufs);
        if (AL10.alGetError() != AL10.AL_NO_ERROR) {
            AL10.alDeleteSources(src);
            throw new IOException(T.get("err.openal_no_source"));
        }
        source = src;
        buffers = bufs;
        // источник «приклеен» к слушателю: без затухания по расстоянию и без панорамы
        AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);
        AL10.alSource3f(source, AL10.AL_POSITION, 0f, 0f, 0f);
        AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 0f);
        AL10.alSourcei(source, AL10.AL_LOOPING, AL10.AL_FALSE);
        free.clear();
        queued.clear();
        for (int b : bufs) free.add(b);
        appliedGain = -1f;
        applyGain();
    }

    private boolean ownsContext() {
        try {
            return context != 0 && ALC10.alcGetCurrentContext() == context;
        } catch (Throwable e) {
            return false;
        }
    }

    /** false — контекста пока нет (игра пересоздаёт звук). */
    private boolean ensureContext() throws IOException {
        long now = ALC10.alcGetCurrentContext();
        if (now != 0 && now == context) return true;
        if (now == 0) return false;
        // старый источник умер вместе со старым контекстом: трогать его имена нельзя, они могут принадлежать игре
        MusicPlayerMod.LOGGER.info("Audio: game recreated OpenAL context, reopening output");
        for (int[] q : queued) playedFrames += q[1];
        create(now);
        return true;
    }

    private int state() { return AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE); }

    private void reclaim() {
        int processed = AL10.alGetSourcei(source, AL10.AL_BUFFERS_PROCESSED);
        while (processed-- > 0 && !queued.isEmpty()) {
            int buf = AL10.alSourceUnqueueBuffers(source);
            int[] q = queued.poll();
            playedFrames += q[1];
            free.add(buf);
        }
    }

    private int offsetFrames() {
        if (queued.isEmpty()) return 0;
        int st = state();
        return st == AL10.AL_PLAYING || st == AL10.AL_PAUSED ? AL10.alGetSourcei(source, AL11.AL_SAMPLE_OFFSET) : 0;
    }

    /** Громкость мода не должна зависеть от «Общей громкости» игры: OpenAL умножает на неё сам, поэтому делим обратно. */
    private void applyGain() {
        float listener = AL10.alGetListenerf(AL10.AL_GAIN);
        float gain = listener > 0.001f ? volume / listener : volume;
        gain = Math.max(0f, Math.min(8f, gain));
        if (Math.abs(gain - appliedGain) < 0.001f) return;
        appliedGain = gain;
        AL10.alSourcef(source, AL10.AL_MAX_GAIN, Math.max(1f, gain));
        AL10.alSourcef(source, AL10.AL_GAIN, gain);
        AL10.alGetError();
    }

    @Override public AudioFormat format() { return format; }

    @Override public void write(byte[] b, int off, int len) throws Exception {
        while (len > 0) {
            int n;
            synchronized (this) {
                if (closed) return;
                n = Math.min(len, chunkBytes - stagingBytes);
                staging.position(stagingBytes);
                staging.put(b, off, n);
                stagingBytes += n;
            }
            off += n;
            len -= n;
            if (stagingBytes >= chunkBytes) submit();
        }
    }

    /** Отдаёт накопленный кусок источнику; ждёт, пока освободится буфер. */
    private void submit() throws Exception {
        long noContextSince = 0;
        while (true) {
            synchronized (this) {
                if (closed || stagingBytes == 0) return;
                if (!ensureContext()) {
                    long now = System.currentTimeMillis();
                    if (noContextSince == 0) noContextSince = now;
                    else if (now - noContextSince > NO_CONTEXT_GIVE_UP_MS) throw new IOException(T.get("err.openal_unavailable"));
                } else {
                    noContextSince = 0;
                    reclaim();
                    if (!free.isEmpty()) {
                        int buf = free.poll();
                        int bytes = stagingBytes - stagingBytes % frameSize;
                        staging.position(0).limit(bytes);
                        AL10.alBufferData(buf, alFormat, staging, rate);
                        staging.clear();
                        AL10.alSourceQueueBuffers(source, buf);
                        queued.add(new int[]{buf, bytes / frameSize});
                        stagingBytes = 0;
                        applyGain();
                        // и первый запуск, и перезапуск после того, как очередь опустела (недогруз)
                        if (running && state() != AL10.AL_PLAYING) AL10.alSourcePlay(source);
                        return;
                    }
                }
            }
            Thread.sleep(running ? 5 : 15);
        }
    }

    @Override public void start() {
        running = true;
        synchronized (this) {
            if (closed || !ownsContext()) return;
            if (!queued.isEmpty() && state() != AL10.AL_PLAYING) AL10.alSourcePlay(source);
        }
    }

    @Override public void stop() {
        running = false;
        synchronized (this) {
            if (closed || !ownsContext()) return;
            if (state() == AL10.AL_PLAYING) AL10.alSourcePause(source);
        }
    }

    @Override public boolean isRunning() { return running; }

    @Override public synchronized void flush() {
        stagingBytes = 0;
        staging.clear();
        if (closed || !ownsContext()) { queued.clear(); return; }
        reclaim();
        int offset = offsetFrames();
        AL10.alSourceStop(source);
        int processed = AL10.alGetSourcei(source, AL10.AL_BUFFERS_PROCESSED);
        while (processed-- > 0 && !queued.isEmpty()) {
            free.add(AL10.alSourceUnqueueBuffers(source));
            queued.poll();
        }
        playedFrames += offset;
    }

    @Override public void drain() {
        try { submit(); } catch (Exception ignored) {}
        long deadline = System.currentTimeMillis() + 2000 + (long) BUFFERS * CHUNK_MS;
        while (true) {
            synchronized (this) {
                if (closed || !ownsContext()) return;
                reclaim();
                if (queued.isEmpty()) return;
                if (running && state() != AL10.AL_PLAYING) AL10.alSourcePlay(source);
            }
            if (!running) deadline += 20;          // на паузе ждём сколько угодно
            if (System.currentTimeMillis() > deadline) return;
            try { Thread.sleep(20); } catch (InterruptedException e) { return; }
        }
    }

    @Override public synchronized long microsecondPosition() {
        long frames = playedFrames;
        if (!closed && ownsContext()) {
            reclaim();
            frames = playedFrames + offsetFrames();
        }
        return frames * 1_000_000L / Math.max(1, rate);
    }

    @Override public synchronized int bufferedBytes() {
        long frames = 0;
        for (int[] q : queued) frames += q[1];
        int offset = !closed && ownsContext() ? offsetFrames() : 0;
        return (int) Math.max(0, (frames - offset) * frameSize) + stagingBytes;
    }

    @Override public void setVolume(float v) {
        volume = Math.max(0f, Math.min(1f, v));
        synchronized (this) {
            if (!closed && ownsContext()) applyGain();
        }
    }

    @Override public String describe() {
        String device = "?";
        try {
            long d = ALC10.alcGetContextsDevice(context);
            String s = d == 0 ? null : ALC10.alcGetString(d, ALC10.ALC_DEVICE_SPECIFIER);
            if (s != null) device = s;
        } catch (Throwable ignored) {}
        return "OpenAL '" + device + "', " + BUFFERS + "x" + CHUNK_MS + " ms";
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        running = false;
        if (!ownsContext()) return;
        try {
            AL10.alSourceStop(source);
            AL10.alSourcei(source, AL10.AL_BUFFER, 0);
            AL10.alDeleteSources(source);
            AL10.alDeleteBuffers(buffers);
            AL10.alGetError();
        } catch (Throwable ignored) {}
    }
}
