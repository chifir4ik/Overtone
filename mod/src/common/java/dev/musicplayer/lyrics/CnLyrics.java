package dev.musicplayer.lyrics;

import dev.musicplayer.lyrics.TrackMatch.Level;
import dev.musicplayer.model.LyricLine;
import dev.musicplayer.model.Track;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Общее для KuGou, NetEase и QQ Music: сверка песни, тексты по словам (KRC и YRC) и чистка от титров. */
final class CnLyrics {
    private static final double MAX_DIFF = 5;

    /** Строка «[начало,длина]…», одинаково у KRC и YRC. */
    private static final Pattern LINE = Pattern.compile("^\\[(\\d+),\\d+](.*)$");
    /** KRC: &lt;сдвиг от начала строки,длина,0&gt;слог. */
    private static final Pattern KRC = Pattern.compile("<(\\d+),\\d+,\\d+>([^<]*)");
    /** YRC: (время от начала песни,длина,0)слог; в самом слоге могут быть обычные скобки. */
    private static final Pattern YRC = Pattern.compile("\\((\\d+),\\d+,\\d+\\)(.*?)(?=\\(\\d+,\\d+,\\d+\\)|$)");

    /** Титры: «作词 : …», «Lyrics by：…». Китайских должностей десятки, поэтому берём любую короткую подпись из иероглифов. */
    private static final Pattern CREDIT = Pattern.compile("^(?:[\\p{IsHan}/&、 ]{2,14}|(?:lyrics|lyricist|composed|composer|written|produced|producer|arranged|arranger|mixed|mastered|"
            + "recorded|vocals?|lyrics and music|music|op|sp|词|曲)(?: by)?)\\s*[:：].*", Pattern.CASE_INSENSITIVE);
    /** «Это инструментальная композиция» вместо текста. */
    private static final Pattern INSTRUMENTAL = Pattern.compile("纯音乐|没有填词");

    private CnLyrics() {}

    static String enc(String s) { return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8); }

    static String keyword(Track t) {
        TrackMatch.Query q = TrackMatch.queries(t).get(0);
        return TrackMatch.cleanTitle(q.title()) + " " + TrackMatch.firstArtist(q.artist());
    }

    static boolean sameSong(String title, List<String> singers, double seconds, Track t) {
        double diff = TrackMatch.durationDiff(seconds, t);
        for (String singer : singers) {
            Level level = TrackMatch.level(title, singer, t);
            if (level != Level.NONE && TrackMatch.durationFits(diff, MAX_DIFF, level)) return true;
        }
        return false;
    }

    /** Обычный LRC, без таймкодов не берём. */
    static List<LyricLine> lrc(String raw, Track t) {
        List<LyricLine> lines = LrcParser.parse(raw == null ? "" : raw.replace("﻿", ""));
        return clean(lines, t);
    }

    static List<LyricLine> krc(String raw, Track t) { return words(raw, KRC, true, t); }

    static List<LyricLine> yrc(String raw, Track t) { return words(raw, YRC, false, t); }

    private static List<LyricLine> words(String raw, Pattern syllable, boolean relative, Track t) {
        List<LyricLine> out = new ArrayList<>();
        for (String line : (raw == null ? "" : raw).split("\\R")) {
            Matcher lm = LINE.matcher(line);
            if (!lm.matches()) continue;
            long start = Long.parseLong(lm.group(1));
            List<TtmlParser.Piece> pieces = new ArrayList<>();
            boolean space = false;
            Matcher m = syllable.matcher(lm.group(2));
            while (m.find()) {
                String s = m.group(2);
                if (s.isBlank()) { space = true; continue; }
                long at = Long.parseLong(m.group(1)) + (relative ? start : 0);
                space |= Character.isWhitespace(s.charAt(0));
                for (String part : s.strip().split("\\s+")) {
                    pieces.add(new TtmlParser.Piece(at, part, space));
                    space = true;
                }
                space = Character.isWhitespace(s.charAt(s.length() - 1));
            }
            if (!pieces.isEmpty()) out.add(TtmlParser.build(pieces, start, false));
        }
        return clean(out, t);
    }

    /** Убирает титры, строку «Название - Исполнитель» в начале и пустые строки; пусто, если это не текст или не та песня. */
    private static List<LyricLine> clean(List<LyricLine> lines, Track t) {
        List<LyricLine> out = new ArrayList<>();
        String title = TrackMatch.norm(TrackMatch.cleanTitle(t.title()));
        for (LyricLine l : lines) {
            String s = l.text().strip();
            if (INSTRUMENTAL.matcher(s).find()) return List.of();
            if (s.isEmpty() || CREDIT.matcher(s).matches()) continue;
            if (out.isEmpty() && s.contains(" - ") && !title.isEmpty() && TrackMatch.norm(s).contains(title)) continue;
            out.add(l);
        }
        return TrackMatch.scriptOk(t.title(), out) ? out : List.of();
    }
}
