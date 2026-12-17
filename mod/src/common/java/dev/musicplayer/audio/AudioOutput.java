package dev.musicplayer.audio;

import dev.musicplayer.MusicPlayerMod;
import dev.musicplayer.config.PlayerConfig;

import javax.sound.sampled.AudioFormat;
import java.util.List;

/** Открывает вывод звука по настройке «Вывод звука»: Java Sound, OpenAL игры или авто (Java Sound, а при неудаче OpenAL). */
public final class AudioOutput {
    private AudioOutput() {}

    public static PcmOut open(AudioFormat f) throws Exception {
        try {
            PcmOut out = openRaw(f);
            MusicPlayerMod.LOGGER.debug("Audio: {} → {}", f, out.describe());
            return out;
        } catch (Exception e) {
            MusicPlayerMod.LOGGER.warn("Audio: cannot open output ({}) for {}: {}", PlayerConfig.get().audioBackend, f, e.toString());
            throw e;
        }
    }

    private static PcmOut openRaw(AudioFormat f) throws Exception {
        PlayerConfig.AudioBackend b = PlayerConfig.get().audioBackend;
        if (b == PlayerConfig.AudioBackend.OPENAL) return OpenAlOut.open(f);
        if (b == PlayerConfig.AudioBackend.JAVA_SOUND) return JavaSoundOut.open(f);
        try {
            return JavaSoundOut.open(f);
        } catch (Throwable javaSound) {
            // на Android-лаунчерах Java Sound нет совсем, а у OpenAL игры звук есть всегда, если он есть в самой игре
            try {
                PcmOut al = OpenAlOut.open(f);
                MusicPlayerMod.LOGGER.info("Audio: Java Sound unavailable ({}), using OpenAL", javaSound.getMessage());
                return al;
            } catch (Throwable ignored) {
                throw javaSound instanceof Exception e ? e : new Exception(javaSound);
            }
        }
    }

    /** Устройства Java Sound для настройки «Устройство вывода». */
    public static List<String> javaSoundDevices() { return JavaSoundOut.outputDevices(); }
}
