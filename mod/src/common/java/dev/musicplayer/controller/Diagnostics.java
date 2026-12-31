package dev.musicplayer.controller;

import dev.musicplayer.MusicPlayerMod;
import dev.musicplayer.config.PlayerConfig;
import dev.musicplayer.model.Platform;
import dev.musicplayer.model.Track;
import dev.musicplayer.provider.MusicProvider;
import dev.musicplayer.util.Log;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Отчёт для «Скопировать логи»: окружение, настройки звука, какие площадки подключены и последние строки лога.
 * Имён аккаунтов, токенов и cookie в отчёте нет.
 */
public final class Diagnostics {
    private static final String VERSION = readVersion();

    private Diagnostics() {}

    public static String report() {
        StringBuilder sb = new StringBuilder();
        sb.append("===== Overtone diagnostics =====\n");
        sb.append("time: ").append(ZonedDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)).append('\n');
        sb.append("overtone: ").append(modVersion()).append(" · loader: ").append(loader())
                .append(" · minecraft: ").append(minecraft()).append('\n');
        sb.append("java: ").append(System.getProperty("java.version")).append(" (").append(System.getProperty("java.vendor")).append(")\n");
        sb.append("os: ").append(System.getProperty("os.name")).append(' ').append(System.getProperty("os.version"))
                .append(' ').append(System.getProperty("os.arch")).append(" · locale: ").append(Locale.getDefault()).append('\n');

        PlayerConfig c = PlayerConfig.get();
        sb.append("audio: backend=").append(c.audioBackend)
                .append(" device=").append(c.audioDevice == null || c.audioDevice.isEmpty() ? "default" : c.audioDevice)
                .append(" gameVolume=").append(c.useGameVolume)
                .append(" prefetch=").append(c.prefetch).append(" diskCache=").append(c.diskCache).append('\n');
        sb.append("platforms: fullTracksViaYoutube=").append(c.fullTracksViaYoutube)
                .append(" spotifyControl=").append(c.spotifyControl)
                .append(" smartShuffleEvery=").append(c.smartShuffleEvery)
                .append(" kugou=").append(c.kugouLyrics).append(" netease=").append(c.neteaseLyrics).append(" qq=").append(c.qqLyrics).append('\n');
        sb.append("ui: style=").append(c.style).append(" uiScale=").append(c.uiScale == 0 ? "auto" : String.valueOf(c.uiScale))
                .append(" guiScale=").append(net.minecraft.client.Minecraft.getInstance().getWindow().getGuiScale())
                .append(" hudLayout=").append(dev.musicplayer.config.HudConfig.get().layout).append('\n');
        sb.append("yt-dlp: mode=").append(c.ytDlp).append(" status=").append(dev.musicplayer.provider.YtDlp.status())
                .append(" version=").append(dev.musicplayer.provider.YtDlp.version());
        String ye = dev.musicplayer.provider.YtDlp.error();
        if (ye != null && !ye.isEmpty()) sb.append(" error=").append(ye);
        sb.append('\n');

        PlayerController pc = PlayerController.I;
        if (c.ymRemote) sb.append("Ynison: ").append(pc.yandex.remote.statusKey()).append('\n');
        sb.append("accounts:");
        for (Platform p : Platform.values()) {
            MusicProvider mp = pc.provider(p);
            if (mp == null) continue;
            boolean linked = mp.isLoggedIn();
            sb.append(' ').append(p.id).append('=').append(linked ? "yes" : "no");
        }
        sb.append('\n');
        Platform open = pc.platform;
        Track t = pc.current;
        sb.append("open: ").append(open == null ? "-" : open.id)
                .append(" · playing: ").append(t == null ? "-" : t.provider() + ":" + t.id() + " \"" + t.artist() + " — " + t.title() + "\"")
                .append(" · engine playing=").append(pc.engine().isPlaying()).append('\n');
        String status = pc.status;
        if (status != null && !status.isEmpty()) sb.append("status: ").append(status).append('\n');
        return Log.dump(sb.toString());
    }

    /** Копирует отчёт в буфер обмена. */
    public static void copy() {
        String r = report();
        PlayerController.copyToClipboard(r);
        MusicPlayerMod.LOGGER.info("Diagnostics copied ({} chars)", r.length());
    }

    public static String modVersion() { return VERSION; }

    private static String readVersion() {
        try (InputStream in = MusicPlayerMod.class.getResourceAsStream("/dev/musicplayer/version.txt")) {
            if (in != null) {
                String version = new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
                if (!version.isEmpty() && !version.contains("$")) return version;
            }
        } catch (java.io.IOException ignored) {}
        return "?";
    }

    private static String loader() {
        if (exists("net.fabricmc.loader.api.FabricLoader")) return exists("org.quiltmc.loader.api.QuiltLoader") ? "quilt" : "fabric";
        if (exists("net.neoforged.fml.loading.FMLLoader")) return "neoforge";
        return "?";
    }

    private static boolean exists(String cls) {
        try {
            Class.forName(cls, false, MusicPlayerMod.class.getClassLoader());
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /** fabric / neoforge / quilt — для проверки обновлений. */
    public static String loaderName() {
        String l = loader();
        return l.equals("quilt") ? "fabric" : l;
    }

    /** Версия самой игры (1.21.1, 26.3…), не лаунчера. Метод у WorldVersion переименовывали, поэтому через рефлексию. */
    public static String gameVersion() {
        try {
            Object v = net.minecraft.SharedConstants.getCurrentVersion();
            for (String m : new String[]{"name", "getName"}) {
                try {
                    Object n = v.getClass().getMethod(m).invoke(v);
                    if (n instanceof String s && !s.isEmpty()) return s;
                } catch (NoSuchMethodException ignored) {}
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /** Версия, с которой запущена игра (у лаунчеров вида «fabric-loader-…-1.21.1»). */
    private static String minecraft() {
        try {
            return net.minecraft.client.Minecraft.getInstance().getLaunchedVersion();
        } catch (Throwable e) {
            return "?";
        }
    }
}
