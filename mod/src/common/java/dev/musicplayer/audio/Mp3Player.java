package dev.musicplayer.audio;

import dev.musicplayer.util.T;
import dev.musicplayer.jlayer.Bitstream;
import dev.musicplayer.jlayer.BitstreamException;
import dev.musicplayer.jlayer.DecoderException;
import dev.musicplayer.jlayer.Decoder;
import dev.musicplayer.jlayer.Header;
import dev.musicplayer.jlayer.SampleBuffer;

import javax.sound.sampled.AudioFormat;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.function.Consumer;

/** Проигрыватель MP3 из памяти: jlayer (декодер) + вывод из {@link AudioOutput} (Java Sound или OpenAL). Пауза, перемотка, громкость. */
public final class Mp3Player implements AudioEngine {
    private byte[] data;
    private Runnable onEnd;
    private volatile Session session;
    private volatile boolean paused;
    private volatile float volume = 0.8f;
    private volatile long lastPositionMs;
    private volatile Consumer<Throwable> onError;

    /** Сюда приходит причина, если звук не удалось открыть или поток оборвался (иначе плеер выглядел бы «на паузе»). */
    public void onError(Consumer<Throwable> c) { this.onError = c; }

    /** Устройства Java Sound, на которые можно вывести обычный стерео-PCM. */
    public static List<String> outputDevices() { return AudioOutput.javaSoundDevices(); }

    public synchronized void play(byte[] mp3, long startMs, Runnable onEnd) {
        stop();
        this.data = mp3;
        this.onEnd = onEnd;
        this.paused = false;
        start(startMs);
    }

    public synchronized void seek(long ms) {
        if (data == null) return;
        stopSession();
        start(Math.max(0, ms));
    }

    public synchronized void stop() {
        stopSession();
        data = null;
        lastPositionMs = 0;
    }

    public void pause()  { paused = true; }
    public void resume() { paused = false; }

    public void setVolume(float v) {
        volume = Math.max(0f, Math.min(1f, v));
        Session s = session;
        if (s != null) s.applyVolume();
    }

    public boolean isPlaying() {
        Session s = session;
        return s != null && s.alive && !paused;
    }

    public long positionMs() {
        Session s = session;
        return s == null ? lastPositionMs : s.position();
    }

    private void start(long startMs) {
        Session s = new Session(data, startMs, onEnd);
        session = s;
        Thread t = new Thread(s, "musicplayer-audio");
        t.setDaemon(true);
        t.start();
    }

    private void stopSession() {
        Session s = session;
        if (s == null) return;
        lastPositionMs = s.position();
        s.stop = true;
        try { PcmOut l = s.out; if (l != null) { l.stop(); l.flush(); } } catch (Exception ignored) {}
        session = null;
    }

    @Override public synchronized Tail detach() {
        Session s=session;
        if (s==null || !s.alive || s.out==null || paused) return null;
        s.detached=true;
        session=null;
        data=null;
        return s;
    }

    private final class Session implements Runnable, Tail {
        final AudioEffects effects=new AudioEffects();
        volatile boolean detached, tailPaused;
        public void gain(float value) {
            PcmOut output=out;
            if(output!=null && alive && !stop) output.setVolume(value);
        }
        public void pause(boolean value) {
            tailPaused=value;
            PcmOut output=out;
            if(output!=null && alive && !stop) {
                if(value) output.stop(); else output.start();
            }
        }
        public void finish() {
            stop=true;
            PcmOut output=out;
            if(output!=null && alive) try {output.stop(); output.flush();} catch(Exception ignored) {}
        }
        final byte[] mp3;
        final long baseTarget;
        final Runnable end;
        volatile boolean stop;
        volatile boolean alive = true;
        volatile PcmOut out;
        volatile long baseMs;

        Session(byte[] mp3, long baseTarget, Runnable end) {
            this.mp3 = mp3; this.baseTarget = baseTarget; this.end = end; this.baseMs = baseTarget;
        }

        /** Через 2.5 с проверяем, что звук реально идёт: у открытого, но «мёртвого» выхода позиция стоит на нуле. */
        private void startWatchdog(PcmOut l) {
            Thread wd = new Thread(() -> {
                try { Thread.sleep(2500); } catch (InterruptedException e) { return; }
                if (stop || detached || !alive || paused) return;
                long pos = l.microsecondPosition();
                dev.musicplayer.MusicPlayerMod.LOGGER.info("Audio: after 2.5 s position={} us, running={}", pos, l.isRunning());
                if (pos <= 0) {
                    dev.musicplayer.MusicPlayerMod.LOGGER.warn("Audio: output is open but not playing");
                    Consumer<Throwable> cb = onError;
                    if (cb != null) cb.accept(new IllegalStateException(T.get("err.silent_output")));
                }
            }, "musicplayer-audio-watchdog");
            wd.setDaemon(true);
            wd.start();
        }

        long position() {
            PcmOut l = out;
            return baseMs + (l == null ? 0 : l.microsecondPosition() / 1000);
        }

        void applyVolume() {
            PcmOut l = out;
            if (l != null) l.setVolume(volume);
        }

        @Override public void run() {
            Bitstream bs = new Bitstream(new ByteArrayInputStream(mp3));
            Decoder dec = new Decoder();
            try {
                double skipped = 0;
                Header h;
                while (skipped < baseTarget) {
                    try {
                        h = bs.readFrame();
                        if (h == null) break;
                        skipped += h.msPerFrame();
                        bs.closeFrame();
                    } catch (BitstreamException e) { break; }
                }
                baseMs = (long) skipped;

                // Битый или обрезанный кадр (в треках из «Моей волны» бывает мусор в начале/конце файла) пропускаем
                int badRun = 0;
                while (!stop) {
                    try { h = bs.readFrame(); }
                    catch (BitstreamException e) {
                        if (++badRun > 40) break;
                        try { bs.closeFrame(); } catch (Throwable ignored) {}
                        continue;
                    }
                    if (h == null) break;
                    SampleBuffer sb;
                    try {
                        sb = (SampleBuffer) dec.decodeFrame(h, bs);
                        badRun = 0;
                    } catch (DecoderException | IndexOutOfBoundsException | java.nio.BufferUnderflowException e) {
                        if (++badRun > 40) break;
                        try { bs.closeFrame(); } catch (Throwable ignored) {}
                        continue;
                    }
                    if (out == null) {
                        AudioFormat f = new AudioFormat(dec.getOutputFrequency(), 16, dec.getOutputChannels(), true, false);
                        PcmOut l = AudioOutput.open(f);
                        out = l;
                        if (stop) break;
                        applyVolume();
                        l.start();
                        dev.musicplayer.MusicPlayerMod.LOGGER.info("Audio: output opened {} Hz, {} ch, {}",
                                f.getSampleRate(), f.getChannels(), l.describe());
                        startWatchdog(l);
                    }
                    while ((detached ? tailPaused : paused) && !stop) {
                        if (out.isRunning()) out.stop();
                        Thread.sleep(30);
                    }
                    if (stop) break;
                    if (!out.isRunning()) out.start();

                    short[] s = sb.getBuffer();
                    int n = sb.getBufferLength();
                    AudioFormat lf = out.format();
                    dev.musicplayer.viz.Spectrum.feedPcm16(s, n, lf.getChannels(), lf.getSampleRate(), out.bufferedBytes() + n * 2);
                    byte[] b = new byte[n * 2];
                    for (int i = 0; i < n; i++) {
                        b[2 * i] = (byte) s[i];
                        b[2 * i + 1] = (byte) (s[i] >> 8);
                    }
                    effects.process(b,b.length,lf.getChannels(),lf.getSampleRate());
                    out.write(b, 0, b.length);
                    bs.closeFrame();
                }
                if (!stop && out != null) out.drain();
                if (!stop && !detached && end != null) { lastPositionMs = position(); end.run(); }
            } catch (Throwable e) {
                if (!stop && !detached) {
                    dev.musicplayer.MusicPlayerMod.LOGGER.warn("Audio session failed", e);
                    Consumer<Throwable> cb = onError;
                    if (cb != null) cb.accept(e);
                }
            } finally {
                alive = false;
                try { PcmOut l = out; if (l != null) l.close(); } catch (Exception ignored) {}
                try { bs.close(); } catch (Exception ignored) {}
            }
        }
    }
}
