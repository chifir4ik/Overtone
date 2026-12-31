package dev.musicplayer.model;

/** Трек. durationMs нужен, чтобы сверять версию при поиске текста. */
public record Track(String id, String title, String artist, String album,
                    long durationMs, String coverUrl, String provider, String genre, String credits) {
    /** Provider IDs are only unique within one catalogue. Old sessions default to Yandex. */
    public boolean sameRecording(Track other) {
        return other != null && id != null && id.equals(other.id)
                && (provider == null ? "yandex" : provider).equals(other.provider == null ? "yandex" : other.provider);
    }

    public Track(String id,String title,String artist,String album,long durationMs,String coverUrl,String provider) {
        this(id,title,artist,album,durationMs,coverUrl,provider,null,null);
    }
}
