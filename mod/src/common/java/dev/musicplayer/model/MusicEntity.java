package dev.musicplayer.model;

/**
 * Артист, альбом или плейлист: то, что можно открыть и увидеть внутри треки. Станция («Фонк», «Шансон») не
 * открывается, а запускает волну; её id — это seed вида «genre:funk».
 * Для плейлиста id имеет вид «владелец:номер».
 */
public record MusicEntity(Kind kind, String id, String title, String subtitle, String coverUrl) {
    public enum Kind { ARTIST, ALBUM, PLAYLIST, STATION }

    /** Служебная строка «Мои плейлисты» в списке плейлистов: название подставляется из языковых файлов. */
    public static final MusicEntity MINE = new MusicEntity(Kind.PLAYLIST, "mine", "", "", null);

    /** Строка «Новый плейлист» над своими плейлистами из файлов. */
    public static final MusicEntity NEW = new MusicEntity(Kind.PLAYLIST, "new", "", "", null);

    public boolean isNew() { return this == NEW; }

    public boolean isMine() { return this == MINE; }
}
