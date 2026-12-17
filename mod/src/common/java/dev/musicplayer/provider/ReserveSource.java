package dev.musicplayer.provider;

import dev.musicplayer.model.Platform;
import dev.musicplayer.model.Track;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

/** Площадка, которая может отдать трек целиком байтами, когда YouTube его не отдал. Spotify сюда не годится: он играет в своём приложении. */
public interface ReserveSource {
    Platform platform();

    boolean isLoggedIn();

    CompletableFuture<List<Track>> search(String query);

    /** Звук трека этой площадки целиком. 30-секундный отрывок — это ошибка, а не звук. */
    byte[] reserveAudio(Track t, BooleanSupplier cancelled) throws Exception;
}
