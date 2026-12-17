package dev.musicplayer.lyrics;

import dev.musicplayer.config.HudConfig;
import dev.musicplayer.model.LyricLine;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Парсер синхронизированных текстов формата LRC: [mm:ss.xx] строка */
public final class LrcParser {
    private static final Pattern TAG = Pattern.compile("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?]");

    /** Тег времени слова в расширенном LRC: <mm:ss.xx> */
    private static final Pattern WORD_TAG = Pattern.compile("<(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?>");

    /** Свой цвет слова из редактора текста: <00:12.30>{#FF3366}слово. Другие плееры такой тег просто покажут. */
    private static final Pattern WORD_OR_COLOR = Pattern.compile("<(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?>|\\{#([0-9A-Fa-f]{6})}");

    private static final Pattern OFFSET = Pattern.compile("^\\s*\\[offset:\\s*([+-]?\\d{1,6})\\s*]", Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);

    private LrcParser() {}

    /** Яндекс не-Плюсу отдаёт вместо текста файл с просьбой подключить подписку: это не текст песни. */
    public static boolean isPaywall(String raw) {
        if (raw == null) return false;
        String t = raw.strip().toLowerCase(java.util.Locale.ROOT);
        if (t.isEmpty() || t.length() > 400) return false;
        return (t.contains("плюс") || t.contains("plus")) && (t.contains("подписк") || t.contains("подключ") || t.contains("subscri"));
    }

    public static boolean isPaywall(List<LyricLine> lines) {
        if (lines == null || lines.isEmpty() || lines.size() > 4) return false;
        StringBuilder sb = new StringBuilder();
        for (LyricLine l : lines) sb.append(l.text()).append('\n');
        return isPaywall(sb.toString());
    }

    public static List<LyricLine> plain(String text) {
        List<LyricLine> out = new ArrayList<>();
        if (text == null || text.isBlank()) return out;
        for (String line : text.split("\\R")) out.add(new LyricLine(LyricLine.UNSYNCED, line));
        return out;
    }

    /**
     * Кто поёт строку (расширенный LRC): «v1:», «v2:»… как у Lyricify и AMLL (v1000 и дальше — все вместе) и
     * «M:», «F:», «D:» из расширения Walaoke (мужской, женский голос, дуэт; действует до следующей метки).
     */
    private static final Pattern SPEAKER = Pattern.compile("^\\s*(?:([vV]\\d{1,4})|([MFD]))\\s*:\\s*");
    /** Бэк-вокал к предыдущей строке: [bg: <00:12.30>ooh <00:12.80>yeah] или [bg: (ooh yeah)]. */
    private static final Pattern BG = Pattern.compile("^\\s*\\[bg:(.*)]\\s*$", Pattern.CASE_INSENSITIVE);

    public static List<LyricLine> parse(String lrc) {
        List<LyricLine> out = new ArrayList<>();
        if (lrc == null) return out;
        // [offset:+300] — по спецификации LRC положительное значение сдвигает текст раньше
        long offset = 0;
        Matcher om = OFFSET.matcher(lrc);
        if (om.find()) offset = Long.parseLong(om.group(1));
        List<Integer> lastMain = new ArrayList<>();
        boolean walaoke = false;
        int walaokeSinger = LyricLine.MAIN;
        for (String raw : lrc.split("\\R")) {
            Matcher bm = BG.matcher(raw);
            if (bm.matches()) {
                attachBg(out, lastMain, bm.group(1), offset);
                continue;
            }
            Matcher m = TAG.matcher(raw);
            List<Long> times = new ArrayList<>();
            int end = 0;
            while (m.find() && m.start() == end) {          // теги только в начале строки
                times.add(tagMs(m));
                end = m.end();
            }
            if (times.isEmpty()) continue;
            String body = raw.substring(end);
            bm = BG.matcher(body);
            if (bm.matches()) {                              // [00:12.30][bg: ...] — тоже бэк-вокал
                attachBg(out, lastMain, bm.group(1), offset);
                continue;
            }
            int singer = walaoke ? walaokeSinger : LyricLine.MAIN;
            Matcher sp = SPEAKER.matcher(body);
            if (sp.find()) {
                if (sp.group(2) != null) {
                    walaoke = true;
                    walaokeSinger = switch (sp.group(2)) { case "F" -> LyricLine.SECOND; case "D" -> LyricLine.BOTH; default -> LyricLine.MAIN; };
                    singer = walaokeSinger;
                } else {
                    walaoke = false;
                    singer = voice(Integer.parseInt(sp.group(1).substring(1)));
                }
                body = body.substring(sp.end());
            }
            lastMain.clear();
            boolean words = WORD_TAG.matcher(body).find();
            for (long t : times) {
                long at = Math.max(0, t - offset);
                LyricLine l = words ? parseWords(at, body, offset) : new LyricLine(at, body.trim());
                lastMain.add(out.size());
                out.add(singer == LyricLine.MAIN ? l : l.withSinger(singer));
            }
        }
        out.sort(Comparator.comparingLong(LyricLine::timeMs));
        return out;
    }

    /** v1 — основной голос, v2 — второй, v3, v4… по очереди, v1000 и больше (так AMLL пишет группу) — все вместе. */
    static int voice(int n) {
        if (n >= 1000) return LyricLine.BOTH;
        if (n <= 1) return LyricLine.MAIN;
        return n % 2 == 0 ? LyricLine.SECOND : LyricLine.MAIN;
    }

    private static void attachBg(List<LyricLine> out, List<Integer> lastMain, String content, long offset) {
        if (lastMain.isEmpty() || content == null || content.isBlank()) return;
        for (int idx : lastMain) {
            LyricLine main = out.get(idx);
            LyricLine bg;
            Matcher wm = WORD_TAG.matcher(content);
            if (wm.find()) bg = parseWords(Math.max(0, tagMs(wm) - offset), content, offset);
            else bg = new LyricLine(main.timeMs(), content.trim());
            out.set(idx, main.withBg(bg));
        }
    }

    private static long tagMs(Matcher m) {
        long ms = 0;
        String frac = m.group(3);
        if (frac != null) {
            ms = Long.parseLong(frac);
            if (frac.length() == 1) ms *= 100;
            else if (frac.length() == 2) ms *= 10;
        }
        return Long.parseLong(m.group(1)) * 60_000 + Long.parseLong(m.group(2)) * 1000 + ms;
    }

    /**
     * Строка с тегами слов: «<00:12.30>Hel<00:12.60>lo <00:13.00>world». Слоги без пробела склеиваются в слово,
     * слово начинается в момент тега, под которым стоит его первая буква.
     */
    private static LyricLine parseWords(long lineMs, String body, long offset) {
        StringBuilder plain = new StringBuilder();
        List<long[]> marks = new ArrayList<>();            // {индекс символа в plain, время мс}
        List<int[]> colors = new ArrayList<>();            // {индекс символа в plain, RGB}
        Matcher m = WORD_OR_COLOR.matcher(body);
        int last = 0;
        while (m.find()) {
            plain.append(body, last, m.start());
            if (m.group(4) != null) colors.add(new int[]{plain.length(), Integer.parseInt(m.group(4), 16)});
            else marks.add(new long[]{plain.length(), Math.max(0, tagMs(m) - offset)});
            last = m.end();
        }
        plain.append(body.substring(last));

        String text = plain.toString();
        List<LyricLine.Word> words = new ArrayList<>();
        int i = 0, n = text.length();
        while (i < n) {
            while (i < n && Character.isWhitespace(text.charAt(i))) i++;
            int start = i;
            while (i < n && !Character.isWhitespace(text.charAt(i))) i++;
            if (i > start) {
                long t = lineMs;
                for (long[] mk : marks) if (mk[0] <= start) t = mk[1]; else break;
                int color = -1;
                for (int[] c : colors) if (c[0] >= start && c[0] < i || c[0] == start) { color = c[1]; break; }
                words.add(new LyricLine.Word(Math.max(lineMs, t), text.substring(start, i), color));
            }
        }
        return new LyricLine(lineMs, text.trim(), words.isEmpty() ? null : words);
    }

    public static int currentIndex(List<LyricLine> lines, long positionMs) {
        positionMs -= TrackLyrics.totalShift();
        int lo = 0, hi = lines.size() - 1, ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (lines.get(mid).timeMs() <= positionMs) { ans = mid; lo = mid + 1; }
            else hi = mid - 1;
        }
        return ans;
    }
}
