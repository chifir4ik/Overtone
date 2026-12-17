package dev.musicplayer.provider;

import dev.musicplayer.model.Track;
import dev.musicplayer.util.TrackNames;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Одна ли это песня: тот же исполнитель, то же название и та же версия. Длительность сверяет вызывающий. */
final class SongMatch {
    private SongMatch() {}

    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS;
    private static final Pattern BRACKETS = Pattern.compile("[(\\[].*?[)\\]]");
    private static final Pattern FEAT = Pattern.compile("\\b(feat|ft|featuring)\\b.*$", FLAGS);
    /** «Song - Remastered 2011», «Song - Radio Edit»: та же песня, просто другое издание. */
    private static final Pattern EDITION = Pattern.compile("\\s-\\s[^-]*\\b(remaster(ed)?|version|edit|mono|stereo)\\b.*$", FLAGS);
    private static final Pattern ARTISTS = Pattern.compile("[,&;/+]|\\b(feat|ft|featuring|x|vs|and|и)\\b\\.?", FLAGS);
    /** Другая версия — другая песня, даже если длина совпала. */
    private static final Pattern VERSION = Pattern.compile(
            "\\b(remix|ремикс|live|концерт|slowed|sped|speed|nightcore|acoustic|акустика|instrumental|минус|karaoke|караоке|cover|кавер|demo|8d)\\b", FLAGS);

    record Name(String artist, String title) {
        String query() { return (first(artist) + " " + plain(title)).trim(); }
    }

    /** Как подписано, плюс разбор «Исполнитель - Название» из заголовка ролика. */
    static List<Name> names(Track t) {
        List<Name> out = new ArrayList<>();
        String artist = TrackNames.cleanUploader(t.artist());
        out.add(new Name(artist, t.title()));
        TrackNames.Parsed p = TrackNames.split(t.title(), artist);
        Name split = new Name(p.artist(), p.title());
        if (!out.contains(split)) out.add(split);
        return out;
    }

    static boolean same(Track a, Track b) {
        if (!versions(a.title()).equals(versions(b.title()))) return false;
        for (Name x : names(a)) for (Name y : names(b)) if (same(x, y)) return true;
        return false;
    }

    private static boolean same(Name a, Name b) {
        String ta = norm(plain(a.title())), tb = norm(plain(b.title()));
        if (ta.isEmpty() || !ta.equals(tb)) return false;
        List<String> x = artists(a.artist()), y = artists(b.artist());
        // главный исполнитель одной записи должен быть и в другой; остальные (feat.) площадки подписывают как хотят
        return !x.isEmpty() && !y.isEmpty() && (y.contains(x.get(0)) || x.contains(y.get(0)));
    }

    private static String plain(String title) {
        String s = title == null ? "" : title;
        String c = EDITION.matcher(FEAT.matcher(BRACKETS.matcher(s).replaceAll(" ")).replaceAll(" ")).replaceAll(" ").trim();
        return c.isEmpty() ? s.trim() : c.replaceAll("\\s+", " ");
    }

    private static String first(String artist) {
        for (String s : ARTISTS.split(artist == null ? "" : artist)) if (!s.isBlank()) return s.trim();
        return "";
    }

    private static List<String> artists(String s) {
        List<String> out = new ArrayList<>();
        for (String p : ARTISTS.split(s == null ? "" : s)) {
            String n = norm(p);
            if (!n.isEmpty()) out.add(n);
        }
        return out;
    }

    private static Set<String> versions(String title) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = VERSION.matcher(title == null ? "" : title);
        while (m.find()) out.add(switch (m.group(1).toLowerCase(Locale.ROOT)) {
            case "ремикс" -> "remix";
            case "концерт" -> "live";
            case "speed", "sped", "nightcore" -> "fast";
            case "акустика" -> "acoustic";
            case "минус", "karaoke", "караоке" -> "instrumental";
            case "кавер" -> "cover";
            default -> m.group(1).toLowerCase(Locale.ROOT);
        });
        return out;
    }

    /** Регистр, знаки и диакритика не важны: «Beyoncé» = «beyonce», «ё» = «е». */
    private static String norm(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFKD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }
}
