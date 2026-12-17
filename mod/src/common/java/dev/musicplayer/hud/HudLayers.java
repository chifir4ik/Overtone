package dev.musicplayer.hud;

import dev.musicplayer.cinema.Cinematic;
import dev.musicplayer.compat.Canvas;
import dev.musicplayer.compat.Game;
import dev.musicplayer.config.HudConfig;
import dev.musicplayer.ui.HudConfigScreen;

import java.util.function.Supplier;

/** Все слои HUD мода в одном месте: загрузчики зовут отсюда, чтобы не повторять порядок отрисовки. */
public final class HudLayers {
    private HudLayers() {}

    /**
     * false — загрузчик сам зовёт наш слой и под F1, причём в конце того же метода, что и миксин (Fabric
     * HudRenderCallback до 1.21.5): тогда миксин молчит, иначе порядок не гарантирован и вышло бы дважды.
     */
    public static boolean mixinFallback = true;
    /** Слой уже нарисован в этом кадре. */
    private static boolean drawn;

    public static void render(Canvas c) {
        drawn = true;
        Cinematic.drawBars(c);
        if (HudConfigScreen.OPEN && Game.guiOpen()) return;   // в окне настроек вместо HUD рисуется предпросмотр

        HudConfig cfg = HudConfig.get();
        float hidden = Cinematic.hudHidden();
        if (hidden <= 0f && Game.hudHidden()) {
            // F1: интерфейс спрятан, остаются только субтитры, если их попросили оставить
            if (cfg.lyricsOnF1) LyricsRenderer.render(c, false);
            return;
        }
        c.setAlpha(1f - hidden);
        WidgetRenderer.render(c, false);
        VolumeRenderer.render(c, false);
        c.setAlpha(cfg.cineKeepMusicHud ? 1f : 1f - hidden);
        LyricsRenderer.render(c, false);
        VisualizerRenderer.render(c, false);
        c.setAlpha(1f);
        dev.musicplayer.ui.ShareHud.render(c);
    }

    /**
     * Из миксина в конце ванильного HUD. Слои Fabric с 1.21.8 висят внутри блока «если HUD не скрыт», и под F1
     * (и в «кино», которое прячет HUD так же) наш слой не вызывался вовсе. Здесь он дорисовывается, если в этом
     * кадре его ещё не было.
     */
    public static void afterVanillaHud(Supplier<Canvas> canvas) {
        boolean was = drawn;
        drawn = false;
        if (was || !mixinFallback || !Game.hudHidden()) return;
        render(canvas.get());
        drawn = false;
    }
}
