package dev.musicplayer.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import dev.musicplayer.Env;
import dev.musicplayer.model.Track;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * «Избранное» для площадок, где лайк поставить некуда (Apple Music без аккаунта, Deezer, YouTube Music):
 * сердечко работает, а список хранится у тебя в config/musicplayer-favorites.json.
 */
public final class LocalFavorites {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static Map<String, List<SessionState.TrackData>> data;

    private LocalFavorites() {}

    private static Path path() { return Env.configDir().resolve("musicplayer-favorites.json"); }

    private static synchronized Map<String, List<SessionState.TrackData>> data() {
        if (data == null) {
            try {
                Path p = path();
                if (Files.exists(p)) data = GSON.fromJson(Files.readString(p, StandardCharsets.UTF_8),
                        new TypeToken<LinkedHashMap<String, List<SessionState.TrackData>>>() {}.getType());
            } catch (Exception ignored) {}
            if (data == null) data = new LinkedHashMap<>();
            data.values().removeIf(java.util.Objects::isNull);
        }
        return data;
    }

    public static synchronized List<Track> list(String platform) {
        List<Track> out = new ArrayList<>();
        for (SessionState.TrackData d : data().getOrDefault(platform, List.of())) if (d != null && d.id != null) out.add(d.toTrack());
        return out;
    }

    public static synchronized boolean contains(String platform, String id) {
        if (id == null) return false;
        for (SessionState.TrackData d : data().getOrDefault(platform, List.of())) if (d != null && id.equals(d.id)) return true;
        return false;
    }

    /** Новые сверху, как в любимых на самих площадках. */
    public static synchronized void set(String platform, Track t, boolean like) {
        if (t == null || t.id() == null) return;
        List<SessionState.TrackData> list = new ArrayList<>(data().getOrDefault(platform, List.of()));
        list.removeIf(d -> d == null || t.id().equals(d.id));
        if (like) list.add(0, SessionState.TrackData.of(t));
        data().put(platform, list);
        save();
    }

    private static void save() {
        try {
            Path p = path();
            ConfigFile.write(p, GSON.toJson(data));
        } catch (Exception e) {
            dev.musicplayer.MusicPlayerMod.LOGGER.warn("Could not save LocalFavorites", e);
        }
    }
}
