package dev.musicplayer.controller;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.musicplayer.MusicPlayerMod;
import dev.musicplayer.config.PlayerConfig;
import dev.musicplayer.net.SafeHttp;

import java.io.InputStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Проверка обновлений на CurseForge. Официальный API CurseForge требует ключ, поэтому список файлов берётся
 * у открытого зеркала cfwidget (он отдаёт те же файлы проекта). Один запрос за запуск игры, в фоне; если сеть
 * недоступна или проект ещё не найден — просто молчим.
 */
public final class UpdateChecker {
    private UpdateChecker() {}

    /**
     * Проект на CurseForge: числовой ID (надёжнее) или путь вида {@code minecraft/mc-mods/<slug>}.
     * Числовой ID есть на странице мода справа, в блоке «About Project» → «Project ID».
     */
    public static final String PROJECT = "minecraft/mc-mods/overtone";
    /** Куда ведёт клик по плашке «вышло обновление». */
    public static final String PAGE = "https://www.curseforge.com/minecraft/mc-mods/overtone/files";

    private static final SafeHttp HTTP = new SafeHttp(Set.of("api.cfwidget.com"), Duration.ofSeconds(8));
    private static final Pattern VER = Pattern.compile("(\\d+)\\.(\\d+)\\.(\\d+)");

    private static volatile boolean started;
    /** Новая версия (например «0.2.5») или null, пока её нет. */
    private static volatile String latest;
    /** Пользователь закрыл плашку крестиком: до следующего запуска не показываем. */
    private static volatile boolean dismissed;

    public static String available() { return dismissed ? null : latest; }

    public static void dismiss() { dismissed = true; }

    /** Вызывается при открытии плеера: первый вызов за запуск запускает проверку. */
    public static void checkOnce() {
        if (started || !PlayerConfig.get().checkUpdates) return;
        started = true;
        Thread t = new Thread(UpdateChecker::run, "Overtone update check");
        t.setDaemon(true);
        t.start();
    }

    private static void run() {
        try {
            String mine = Diagnostics.modVersion();
            if (parse(mine) == null) return;
            String url = "https://api.cfwidget.com/" + PROJECT;
            HttpResponse<InputStream> r = HTTP.open("GET", url, Map.of("Accept", "application/json", "User-Agent", "Overtone-mod"));
            String body;
            try (InputStream in = r.body()) { body = new String(in.readAllBytes(), StandardCharsets.UTF_8); }
            if (r.statusCode() != 200) return;
            String best = newest(JsonParser.parseString(body).getAsJsonObject(), Diagnostics.loaderName(), Diagnostics.gameVersion());
            if (best != null && compare(best, mine) > 0) {
                latest = best;
                MusicPlayerMod.LOGGER.info("Overtone update available: {} -> {}", mine, best);
            }
        } catch (Throwable e) {
            MusicPlayerMod.LOGGER.debug("Update check failed", e);
        }
    }

    /**
     * Самая свежая версия мода среди файлов проекта. Файлы под другой загрузчик или другую версию игры пропускаются,
     * если это видно по их меткам; бета/альфа-файлы не предлагаются.
     */
    static String newest(JsonObject root, String loader, String game) {
        JsonArray files = root.has("files") && root.get("files").isJsonArray() ? root.getAsJsonArray("files") : null;
        if (files == null) return null;
        String best = null;
        for (JsonElement e : files) {
            if (!e.isJsonObject()) continue;
            JsonObject f = e.getAsJsonObject();
            String type = str(f, "type");
            if (type != null && !type.equalsIgnoreCase("release")) continue;
            String name = str(f, "name");
            if (name == null) name = str(f, "display");
            if (name == null) continue;
            String low = name.toLowerCase(Locale.ROOT);
            if (low.contains("share") || low.contains("plugin")) continue;   // серверный плагин — не мод
            if (!fits(f, low, loader, game)) continue;
            Matcher m = VER.matcher(name);
            if (!m.find()) continue;
            String v = m.group();
            if (parse(v) == null) continue;
            if (best == null || compare(v, best) > 0) best = v;
        }
        return best;
    }

    private static boolean fits(JsonObject f, String low, String loader, String game) {
        JsonArray tags = f.has("versions") && f.get("versions").isJsonArray() ? f.getAsJsonArray("versions") : null;
        boolean anyLoader = false, myLoader = false, anyGame = false, myGame = false;
        if (tags != null) {
            for (JsonElement t : tags) {
                String s = t.isJsonPrimitive() ? t.getAsString().toLowerCase(Locale.ROOT) : "";
                if (s.equals("fabric") || s.equals("neoforge") || s.equals("forge") || s.equals("quilt")) {
                    anyLoader = true;
                    if (s.equals(loader)) myLoader = true;
                } else if (VER_GAME.matcher(s).matches()) {
                    anyGame = true;
                    if (s.equals(game)) myGame = true;
                }
            }
        }
        if (anyLoader && !myLoader) return false;
        if (!anyLoader && loader != null) {
            Matcher label = FILE_LOADER.matcher(low);
            if (label.find() && !label.group(1).equals(loader)) return false;
        }
        if (game == null) return true;
        if (anyGame) return myGame;
        Matcher version = FILE_GAME.matcher(low);
        return !version.find() || version.group(1).equals(game);
    }

    private static final Pattern FILE_LOADER = Pattern.compile("(?:^|[-_. ])(fabric|neoforge|forge|quilt)(?=[-_. ]|$)");
    private static final Pattern FILE_GAME = Pattern.compile("(?:^|[-_. ])mc(\\d+\\.\\d+(?:\\.\\d+)?)");
    private static final Pattern VER_GAME = Pattern.compile("\\d+\\.\\d+(\\.\\d+)?");

    private static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    private static int[] parse(String v) {
        if (v == null) return null;
        Matcher m = VER.matcher(v);
        if (!m.find()) return null;
        try { return new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))}; }
        catch (NumberFormatException malformed) { return null; }
    }

    static int compare(String a, String b) {
        int[] x = parse(a), y = parse(b);
        if (x == null || y == null) return 0;
        for (int i = 0; i < 3; i++) if (x[i] != y[i]) return Integer.compare(x[i], y[i]);
        return 0;
    }
}
