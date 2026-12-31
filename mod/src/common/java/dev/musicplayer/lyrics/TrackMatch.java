package dev.musicplayer.lyrics;

import dev.musicplayer.model.LyricLine;
import dev.musicplayer.model.Track;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Сверка найденной в интернете песни с играющим треком: лучше пустой текст, чем чужой. */
final class TrackMatch {
    private TrackMatch() {}

    enum Level {
        NONE,
        FULL
    }

    record Query(String title, String artist) {}

    private static final Pattern ARTIST_DASH_TITLE = Pattern.compile("^(.+?)\\s+[-–—]\\s+(.+)$");
    private static final String SPLIT = ",| & | feat\\.| ft\\.| x ";

    /** Как есть, плюс разбор заголовка вида «Исполнитель - Название», который на SoundCloud пишут вместо тегов. */
    static List<Query> queries(Track t) {
        List<Query> out = new ArrayList<>();
        out.add(new Query(t.title(), t.artist()));
        Matcher m = ARTIST_DASH_TITLE.matcher(t.title() == null ? "" : t.title());
        if (m.matches() && ("soundcloud".equals(t.provider()) || "youtube".equals(t.provider()) || "local".equals(t.provider()))) out.add(new Query(m.group(2).trim(), m.group(1).trim()));
        return out;
    }

    static Level level(String foundTitle, String foundArtist, Track t) {
        for (Query q : queries(t)) {
            if (!titleOk(foundTitle, q.title())) continue;
            if (artistOk(foundArtist, q.artist())) return Level.FULL;
        }
        return Level.NONE;
    }

    static boolean durationFits(double diff, double max, Level level) {
        return level == Level.FULL && (Double.isNaN(diff) || diff <= max);
    }

    static double durationDiff(double foundSeconds, Track t) {
        if (t.durationMs() <= 0 || foundSeconds <= 0) return Double.NaN;
        return Math.abs(foundSeconds - t.durationMs() / 1000.0);
    }

    /** Название на кириллице — значит и текст должен быть в основном на кириллице, а не на английском. */
    static boolean scriptOk(String title, List<LyricLine> lines) {
        if (!hasCyrillic(title)) return true;
        int cyr = 0, letters = 0;
        for (LyricLine l : lines) {
            for (char c : l.text().toCharArray()) {
                if (Character.UnicodeScript.of(c) == Character.UnicodeScript.CYRILLIC) { cyr++; letters++; }
                else if (Character.isLetter(c)) letters++;
            }
        }
        return letters == 0 || cyr >= letters * 0.2;
    }

    static boolean titleOk(String found, String wanted) {
        String a = norm(found), b = norm(wanted);
        if (a.isEmpty() || b.isEmpty()) return false;
        if (a.equals(b)) return true;
        if (tempo(found) != tempo(wanted)) return false;
        return norm(baseTitle(found)).equals(norm(baseTitle(wanted))) && !norm(baseTitle(found)).isEmpty();
    }

    private static String baseTitle(String title) {
        return title.replaceAll("(?iu)\\s*[(\\[]?(?:feat\\.?|ft\\.?|featuring)\\s+.*$", "")
                .replaceAll("(?iu)\\s*[(\\[]?(?:official (?:music )?(?:video|audio)|lyrics?|remastered(?: \\d{4})?)[)\\]]?$", "").strip();
    }

    private static String artistKey(String name) {
        return norm(java.text.Normalizer.normalize(name==null?"":name,java.text.Normalizer.Form.NFKC)).replace(" ","");
    }

    static boolean artistOk(String found, String wanted) {
        String expected = artistKey(wanted);
        if (expected.isEmpty() || norm(found).isEmpty()) return false;
        if (expected.equals(artistKey(found))) return true;
        String primary = artistKey(firstArtist(wanted));
        for (String part : found.split("(?i)" + SPLIT))
            if (!primary.isEmpty() && primary.equals(artistKey(part))) return true;
        return false;
    }

    private static boolean hasCyrillic(String s) {
        if (s == null) return false;
        for (char c : s.toCharArray()) if (Character.UnicodeScript.of(c) == Character.UnicodeScript.CYRILLIC) return true;
        return false;
    }

    static String norm(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    static String firstArtist(String artist) {
        if (artist == null) return "";
        String a = artist.split("(?i)" + SPLIT,2)[0].trim();
        return a.isEmpty() ? artist : a;
    }

    private static final Pattern SLOWER = Pattern.compile("(?i)\\b(slowed|daycore)\\b");
    private static final Pattern FASTER = Pattern.compile("(?i)\\b(sped|speed)\\s*up\\b|\\bnightcore\\b");

    /** -1 — замедленная версия (slowed), 1 — ускоренная (sped up, nightcore), 0 — обычная. */
    static int tempo(String title) {
        if (title == null) return 0;
        if (SLOWER.matcher(title).find()) return -1;
        return FASTER.matcher(title).find() ? 1 : 0;
    }

    /** Убирает хвосты вроде «(Remix)», «[Live]», «- Radio Edit», «feat. …». */
    static String cleanTitle(String title) {
        if (title == null) return "";
        String c = title.replaceAll("\\s*[\\(\\[].*?[\\)\\]]", "")
                .replaceAll("(?i)\\s+(feat\\.|ft\\.|featuring)\\s.*$", "")
                .replaceAll("\\s+-\\s+.*$", "")
                .trim();
        return c.isEmpty() ? title : c;
    }
}
