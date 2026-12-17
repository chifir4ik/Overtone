package dev.musicplayer.model;

import java.util.List;

/** Результат поиска сразу по трекам, артистам, альбомам и плейлистам: для вкладок под полем поиска. */
public record SearchAll(List<Track> tracks, List<MusicEntity> artists, List<MusicEntity> albums, List<MusicEntity> playlists) {
    public static SearchAll ofTracks(List<Track> tracks) { return new SearchAll(tracks, List.of(), List.of(), List.of()); }

    public boolean isEmpty() { return tracks.isEmpty() && artists.isEmpty() && albums.isEmpty() && playlists.isEmpty(); }
}
