package dev.musicplayer;

import dev.musicplayer.config.HudConfig;
import dev.musicplayer.hud.CoverArt;
import dev.musicplayer.input.Hotkeys;
import dev.musicplayer.controller.PlayerController;

import java.nio.file.Path;

/** Общая часть запуска; загрузчики вызывают init и подключают события игры. */
public final class MusicPlayerMod {
    private MusicPlayerMod() {}

    /** ID остаётся прежним, чтобы не потерять конфиги, кэш и настройки клавиш пользователей. */
    public static final String MOD_ID = "musicplayer";
    public static final String NAME = "Overtone";
    public static final String AUTHORS = "chifir4ik, PabJlo, qweowix";
    public static final dev.musicplayer.util.Log LOGGER = new dev.musicplayer.util.Log(org.slf4j.LoggerFactory.getLogger(NAME));

    public static void init(Path configDir, Path gameDir) {
        Env.init(configDir, gameDir);
        LOGGER.info("{} by {}", NAME, AUTHORS);
        dev.musicplayer.config.TokenStore.dropOldKeys();
        HudConfig.get();
        Hotkeys.create();
        dev.musicplayer.provider.YtDlp.updateAsync();
        dev.musicplayer.discord.DiscordPresence.start();
    }

    /** options.txt к этому моменту уже прочитан. */
    public static void onClientStarted() {
        Hotkeys.onClientStarted();
        dev.musicplayer.discord.DiscordPresence.clientStarted();
    }

    public static void onClientTick() {
        CoverArt.tick();
        Hotkeys.tick();
        dev.musicplayer.cinema.Cinematic.tick();
        PlayerController.I.tickPersist();
        dev.musicplayer.share.ShareClient.I.tick();
        dev.musicplayer.viz.Visualizer.tick();
    }
}
