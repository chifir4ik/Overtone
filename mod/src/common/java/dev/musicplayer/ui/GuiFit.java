package dev.musicplayer.ui;

import com.mojang.blaze3d.platform.Window;
import dev.musicplayer.config.PlayerConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/**
 * Масштаб окон мода. Пока окно открыто, масштаб интерфейса игры временно меняется: на выбранный в настройках
 * («Масштаб окон»), а в режиме «как в игре» уменьшается ровно настолько, чтобы окно поместилось. При закрытии
 * возвращается. HUD при этом рисуется в прежнем размере (см. {@link #hudFactor()}), поэтому предпросмотр в настройках
 * совпадает с тем, что будет в игре.
 */
public final class GuiFit {
    private static double saved = -1, applied;

    private GuiFit() {}

    public static void fit(Screen screen, int needW, int needH) {
        Window w = Minecraft.getInstance().getWindow();
        double cur = w.getGuiScale();
        // после смены размера окна игра сама пересчитывает масштаб: это новое «родное» значение
        if (saved < 0 || cur != applied) saved = cur;
        double most = Math.max(1, Math.floor(Math.min((double) w.getWidth() / needW, (double) w.getHeight() / needH)));
        int pref = PlayerConfig.get().uiScale;
        double want = Math.min(most, pref > 0 ? pref : saved);
        want = Math.max(1, want);
        // с 1.21.8 setGuiScale(int), раньше setGuiScale(double)
        if (want != cur) w.setGuiScale((int) want);
        applied = w.getGuiScale();
        screen.width = w.getGuiScaledWidth();
        screen.height = w.getGuiScaledHeight();
    }

    public static void restore() {
        if (saved < 0) return;
        Minecraft.getInstance().getWindow().setGuiScale((int) saved);
        saved = -1;
    }

    /** Во сколько раз HUD нужно увеличить, чтобы при изменённом масштабе он остался прежнего размера. */
    public static float hudFactor() {
        if (saved < 0) return 1f;
        double cur = Minecraft.getInstance().getWindow().getGuiScale();
        return cur <= 0 ? 1f : (float) (saved / cur);
    }

    /** Самый крупный масштаб, который вообще возможен на этом мониторе (для подписи в настройках). */
    public static int maxScale() {
        Window w = Minecraft.getInstance().getWindow();
        return Math.max(1, Math.min(w.getWidth() / 320, w.getHeight() / 240));
    }
}
