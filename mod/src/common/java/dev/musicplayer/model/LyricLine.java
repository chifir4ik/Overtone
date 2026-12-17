package dev.musicplayer.model;

import java.util.List;

/**
 * Одна строка текста с временной меткой начала (мс). UNSYNCED — строка без таймкода.
 * {@code words} — тайминги отдельных слов, если они есть в самом тексте (расширенный LRC с тегами
 * {@code <mm:ss.xx>}); иначе null, и слова размечаются по длине строки (см. WorldLyricsRenderer).
 * {@code singer} — кто поёт строку в дуэте ({@link #MAIN}, {@link #SECOND}, {@link #BOTH}); {@code bg} — бэк-вокал
 * этой строки (своя строка со своими словами) или null.
 */
public record LyricLine(long timeMs, String text, List<Word> words, int singer, LyricLine bg) {
    public static final long UNSYNCED = Long.MAX_VALUE;
    /** Основной голос (слева), второй голос дуэта (справа), оба вместе (по центру). */
    public static final int MAIN = 0, SECOND = 1, BOTH = 2;

    /** color — свой цвет слова (RGB) из редактора текста, -1 — обычный. */
    public record Word(long timeMs, String text, int color) {
        public Word(long timeMs, String text) { this(timeMs, text, -1); }
    }

    public LyricLine(long timeMs, String text) { this(timeMs, text, null, MAIN, null); }

    public LyricLine(long timeMs, String text, List<Word> words) { this(timeMs, text, words, MAIN, null); }

    public boolean hasWordTimings() { return words != null && !words.isEmpty(); }

    public boolean hasBg() { return bg != null && bg.text() != null && !bg.text().isBlank(); }

    public LyricLine withSinger(int s) { return new LyricLine(timeMs, text, words, s, bg); }

    public LyricLine withBg(LyricLine b) { return new LyricLine(timeMs, text, words, singer, b); }

    /** Есть ли у слов строки свой цвет (из редактора текста). */
    public boolean hasColors() {
        if (words == null) return false;
        for (Word w : words) if (w.color() >= 0) return true;
        return false;
    }

    /** Есть ли в тексте второй голос: тогда строки дуэта разводятся по сторонам. */
    public static boolean isDuet(List<LyricLine> lines) {
        if (lines == null) return false;
        for (LyricLine l : lines) if (l.singer() == SECOND) return true;
        return false;
    }
}
