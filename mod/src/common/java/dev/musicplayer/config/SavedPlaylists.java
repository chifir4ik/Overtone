package dev.musicplayer.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import dev.musicplayer.Env;
import dev.musicplayer.model.MusicEntity;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Плейлисты и альбомы YouTube Music, сохранённые по ссылке: config/musicplayer-playlists.json. */
public final class SavedPlaylists {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static final class Entry { String kind, id, title, subtitle, cover; }

    private static List<Entry> data;

    private SavedPlaylists() {}

    private static Path path() { return Env.configDir().resolve("musicplayer-playlists.json"); }

    private static List<Entry> data() {
        if (data == null) {
            try {
                if (Files.exists(path())) data = GSON.fromJson(Files.readString(path(), StandardCharsets.UTF_8),
                        new TypeToken<ArrayList<Entry>>() {}.getType());
            } catch (Exception ignored) {}
            if (data == null) data = new ArrayList<>();
            data.removeIf(e -> e == null || e.id == null || e.title == null);
        }
        return data;
    }

    public static synchronized List<MusicEntity> list() {
        List<MusicEntity> out = new ArrayList<>();
        for (Entry e : data()) out.add(new MusicEntity("ALBUM".equals(e.kind) ? MusicEntity.Kind.ALBUM : MusicEntity.Kind.PLAYLIST,
                e.id, e.title, e.subtitle == null ? "" : e.subtitle, e.cover));
        return out;
    }

    public static synchronized boolean contains(String id) {
        for (Entry e : data()) if (e.id.equals(id)) return true;
        return false;
    }

    /** Новые сверху. */
    public static synchronized void set(MusicEntity m, boolean saved) {
        data().removeIf(e -> e.id.equals(m.id()));
        if (saved) {
            Entry e = new Entry();
            e.kind = m.kind().name(); e.id = m.id(); e.title = m.title(); e.subtitle = m.subtitle(); e.cover = m.coverUrl();
            data.add(0, e);
        }
        try {
            ConfigFile.write(path(), GSON.toJson(data));
        } catch (Exception e) {
            dev.musicplayer.MusicPlayerMod.LOGGER.warn("Could not save SavedPlaylists", e);
        }
    }
}
