package dev.musicplayer.model;

import dev.musicplayer.util.T;

/** Порядок констант — порядок карточек на экране выбора площадки. Сохраняется только id, поэтому порядок можно менять. */
public enum Platform {
    YANDEX("yandex", 0xFFCC00, true),
    SPOTIFY("spotify", 0x1DB954, true),
    YOUTUBE("youtube", 0xFF0033, false),
    APPLE("apple", 0xFA2D48, false),
    DEEZER("deezer", 0xA238FF, false),
    SOUNDCLOUD("soundcloud", 0xFF5500, false),
    LOCAL("local", 0x34D399, false);

    public final String id;
    public final int rgb;
    public final boolean needsLogin;

    Platform(String id, int rgb, boolean needsLogin) {
        this.id = id; this.rgb = rgb; this.needsLogin = needsLogin;
    }

    public String title() { return T.get("platform." + id); }

    /** Треки из старых сохранений приходят без площадки и считаются яндексовскими. */
    public static Platform byId(String id) {
        Platform p = byIdOrNull(id);
        return p != null ? p : YANDEX;
    }

    public static Platform byIdOrNull(String id) {
        for (Platform p : values()) if (p.id.equals(id)) return p;
        return null;
    }
}
