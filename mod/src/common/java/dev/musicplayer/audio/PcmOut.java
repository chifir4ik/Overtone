package dev.musicplayer.audio;

import javax.sound.sampled.AudioFormat;

/**
 * Куда уходит готовый PCM (16 бит, little-endian): в Java Sound или в OpenAL самой игры.
 * Плееры пишут сюда блоками, вызов write блокируется, пока в очереди вывода нет места.
 */
public interface PcmOut extends AutoCloseable {
    AudioFormat format();

    /** Начать или продолжить вывод. */
    void start();

    /** Пауза: то, что уже в очереди, не теряется. */
    void stop();

    boolean isRunning();

    /** Выбросить всё, что ещё не прозвучало. */
    void flush();

    /** Дождаться, пока доиграет всё записанное. */
    void drain();

    void write(byte[] b, int off, int len) throws Exception;

    /** Сколько уже прозвучало с момента открытия. */
    long microsecondPosition();

    /** Сколько байт записано, но ещё не прозвучало: визуализатору нужна эта задержка. */
    int bufferedBytes();

    /** Линейная громкость 0..1. */
    void setVolume(float v);

    /** Для лога: что за вывод и на каком устройстве. */
    String describe();

    @Override void close();
}
