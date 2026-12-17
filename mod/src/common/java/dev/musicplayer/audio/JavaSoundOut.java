package dev.musicplayer.audio;

import dev.musicplayer.MusicPlayerMod;
import dev.musicplayer.config.PlayerConfig;
import dev.musicplayer.util.T;
import net.minecraft.client.Minecraft;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.SourceDataLine;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Вывод через Java Sound (javax.sound.sampled): устройство выбирается в настройках мода. */
final class JavaSoundOut implements PcmOut {
    private final SourceDataLine line;
    private final String mixer;
    private volatile float volume = 1f;
    /** У линии нет регулятора громкости — масштабируем сэмплы сами. */
    private volatile boolean softGain;

    private JavaSoundOut(SourceDataLine line, String mixer) {
        this.line = line;
        this.mixer = mixer;
    }

    static JavaSoundOut open(AudioFormat f) throws LineUnavailableException {
        int buf = Math.max(8192, (int) (f.getFrameSize() * f.getSampleRate() / 4));
        DataLine.Info info = new DataLine.Info(SourceDataLine.class, f, buf);
        Throwable first = null;

        String wanted = PlayerConfig.get().audioDevice;
        boolean explicit = wanted != null && !wanted.isBlank();
        if (!explicit) wanted = gameDevice();
        if (wanted != null && !wanted.isBlank()) {
            for (Mixer.Info mi : AudioSystem.getMixerInfo()) {
                if (!(explicit ? mi.getName().equals(wanted) : sameDevice(mi.getName(), wanted))) continue;
                SourceDataLine l = tryOpen(mi, info, f, buf);
                if (l != null) return new JavaSoundOut(l, mi.getName());
            }
            if (explicit) MusicPlayerMod.LOGGER.warn("Audio: device '{}' is unavailable, using the system default", wanted);
        }
        try {
            SourceDataLine l = (SourceDataLine) AudioSystem.getLine(info);
            l.open(f, buf);
            return new JavaSoundOut(l, "default");
        } catch (Throwable e) { first = e; }

        StringBuilder names = new StringBuilder();
        for (Mixer.Info mi : AudioSystem.getMixerInfo()) {
            names.append(names.length() == 0 ? "" : "; ").append(mi.getName());
            SourceDataLine l = tryOpen(mi, info, f, buf);
            if (l != null) {
                MusicPlayerMod.LOGGER.info("Audio: used mixer '{}'", mi.getName());
                return new JavaSoundOut(l, mi.getName());
            }
        }
        throw new LineUnavailableException(T.get("err.no_audio_output", first, names.length() == 0 ? T.get("err.none_found") : names));
    }

    /** Устройство из настроек звука Minecraft (OpenAL): пусто, если выбрано «по умолчанию». */
    private static String gameDevice() {
        try {
            return Minecraft.getInstance().options.soundDevice().get();
        } catch (Throwable e) {
            return null;
        }
    }

    /** Имя в Java Sound обрезано до ~31 символа, а у OpenAL длиннее и с префиксом, поэтому сравниваем по началу. */
    private static boolean sameDevice(String mixer, String openal) {
        String m = mixer.toLowerCase(Locale.ROOT).trim();
        String o = openal.toLowerCase(Locale.ROOT).replaceFirst("^openal soft on ", "").trim();
        if (m.length() < 8 || o.length() < 8) return false;
        return m.equals(o) || o.startsWith(m) || m.startsWith(o);
    }

    private static SourceDataLine tryOpen(Mixer.Info mi, DataLine.Info info, AudioFormat f, int buf) {
        try {
            Mixer m = AudioSystem.getMixer(mi);
            if (!m.isLineSupported(info)) return null;
            SourceDataLine l = (SourceDataLine) m.getLine(info);
            l.open(f, buf);
            return l;
        } catch (Throwable e) {
            return null;
        }
    }

    /** Устройства, на которые можно вывести обычный стерео-PCM. */
    static List<String> outputDevices() {
        DataLine.Info info = new DataLine.Info(SourceDataLine.class, new AudioFormat(44100f, 16, 2, true, false));
        List<String> out = new ArrayList<>();
        for (Mixer.Info mi : AudioSystem.getMixerInfo()) {
            try {
                if (AudioSystem.getMixer(mi).isLineSupported(info) && !out.contains(mi.getName())) out.add(mi.getName());
            } catch (Throwable ignored) {}
        }
        return out;
    }

    @Override public AudioFormat format() { return line.getFormat(); }
    @Override public void start() { line.start(); }
    @Override public void stop() { line.stop(); }
    @Override public boolean isRunning() { return line.isRunning(); }
    @Override public void flush() { line.flush(); }
    @Override public void drain() { line.drain(); }
    @Override public long microsecondPosition() { return line.getMicrosecondPosition(); }
    @Override public int bufferedBytes() { return Math.max(0, line.getBufferSize() - line.available()); }

    @Override public void write(byte[] b, int off, int len) {
        if (softGain && volume < 1f) scale(b, off, len, volume);
        line.write(b, off, len);
    }

    @Override public void setVolume(float v) {
        volume = Math.max(0f, Math.min(1f, v));
        try {
            if (!line.isControlSupported(FloatControl.Type.MASTER_GAIN)) { softGain = true; return; }
            FloatControl c = (FloatControl) line.getControl(FloatControl.Type.MASTER_GAIN);
            float db = (float) (20.0 * Math.log10(Math.max(volume, 0.0001f)));
            c.setValue(Math.max(c.getMinimum(), Math.min(c.getMaximum(), db)));
            softGain = false;
        } catch (Exception e) {
            softGain = true;
        }
    }

    static void scale(byte[] b, int off, int n, float gain) {
        for (int i = off; i + 1 < off + n; i += 2) {
            short v = (short) ((b[i] & 0xFF) | (b[i + 1] << 8));
            v = (short) (v * gain);
            b[i] = (byte) v;
            b[i + 1] = (byte) (v >> 8);
        }
    }

    @Override public String describe() {
        return "Java Sound '" + mixer + "', buffer " + line.getBufferSize() + " bytes, gainControl=" + !softGain;
    }

    @Override public void close() {
        try { line.stop(); line.close(); } catch (Exception ignored) {}
    }
}
