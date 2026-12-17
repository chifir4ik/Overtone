package dev.musicplayer.local;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import dev.musicplayer.Env;
import dev.musicplayer.MusicPlayerMod;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/**
 * Плейлисты из своих файлов: config/musicplayer-local/playlists.json. Хранятся только id треков библиотеки, поэтому
 * трек с отключённого диска из плейлиста не выпадает: пока файла нет, он просто не показывается.
 */
public final class LocalPlaylists {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static final class Data { String id, name; LinkedHashSet<String> tracks = new LinkedHashSet<>(); }

    public record Info(String id, String name, List<String> tracks) {}

    private static List<Data> data;

    private LocalPlaylists() {}

    private static Path path() { return Env.configDir().resolve("musicplayer-local").resolve("playlists.json"); }

    private static List<Data> data() {
        if (data != null) return data;
        Path p = path();
        try {
            if (Files.exists(p)) data = GSON.fromJson(Files.readString(p, StandardCharsets.UTF_8), new TypeToken<ArrayList<Data>>() {}.getType());
        } catch (Exception e) {
            MusicPlayerMod.LOGGER.warn("Local playlists are unreadable, the file is kept as playlists.json.broken", e);
            try { Files.move(p, p.resolveSibling("playlists.json.broken"), StandardCopyOption.REPLACE_EXISTING); } catch (IOException ignored) {}
        }
        if (data == null) data = new ArrayList<>();
        data.removeIf(d -> d == null || d.id == null || d.name == null);
        for (Data d : data) if (d.tracks == null) d.tracks = new LinkedHashSet<>();
        return data;
    }

    private static Data find(String id) {
        for (Data d : data()) if (d.id.equals(id)) return d;
        return null;
    }

    private static Info info(Data d) { return new Info(d.id, d.name, List.copyOf(d.tracks)); }

    public static synchronized List<Info> list() { return data().stream().map(LocalPlaylists::info).toList(); }

    public static synchronized Info get(String id) {
        Data d = find(id);
        return d == null ? null : info(d);
    }

    /** Новый — сверху. */
    public static synchronized Info create(String name) {
        Data d = new Data();
        d.id = UUID.randomUUID().toString();
        d.name = name;
        data().add(0, d);
        save();
        return info(d);
    }

    public static synchronized void rename(String id, String name) {
        Data d = find(id);
        if (d == null || name.isBlank() || d.name.equals(name.strip())) return;
        d.name = name.strip();
        save();
    }

    public static synchronized void delete(String id) {
        if (data().removeIf(d -> d.id.equals(id))) save();
    }

    public static synchronized boolean containsAll(String id, Collection<String> tracks) {
        Data d = find(id);
        return d != null && d.tracks.containsAll(tracks);
    }

    /** Добавляет в конец (повторы пропускает) или убирает. */
    public static synchronized void set(String id, Collection<String> tracks, boolean in) {
        Data d = find(id);
        if (d != null && (in ? d.tracks.addAll(tracks) : d.tracks.removeAll(new LinkedHashSet<>(tracks)))) save();
    }

    public static synchronized void swap(String id, String a, String b) {
        Data d = find(id);
        if (d == null) return;
        List<String> order = new ArrayList<>(d.tracks);
        int i = order.indexOf(a), j = order.indexOf(b);
        if (i < 0 || j < 0) return;
        Collections.swap(order, i, j);
        d.tracks = new LinkedHashSet<>(order);
        save();
    }

    private static void save() {
        Path p = path(), tmp = p.resolveSibling("playlists.json.tmp");
        try {
            Files.createDirectories(p.getParent());
            Files.writeString(tmp, GSON.toJson(data), StandardCharsets.UTF_8);
            Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            MusicPlayerMod.LOGGER.warn("Could not save local playlists", e);
        }
    }
}
