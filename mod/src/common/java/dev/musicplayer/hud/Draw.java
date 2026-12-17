package dev.musicplayer.hud;

import dev.musicplayer.compat.Canvas;
import dev.musicplayer.compat.Game;
import dev.musicplayer.config.HudConfig;
import dev.musicplayer.config.HudConfig.Anchor;

/** Общие примитивы: скруглённые прямоугольники, цвета, позиционирование. */
final class Draw {

    /** Скрыть все элементы HUD сейчас: открыт экран или зажат Tab. Сами элементы плавно гаснут по этому флагу. */
    static boolean hidden(HudConfig cfg) {
        return (cfg.hideWithGui && Game.guiOpen()) || (cfg.hideOnTab && Game.playerListHeld());
    }
    private Draw() {}

    static int argb(int rgb, int alpha) {
        return ((Math.max(0, Math.min(255, alpha)) & 0xFF) << 24) | (rgb & 0xFFFFFF);
    }

    static int a255(float alpha) { return Math.round(255 * Math.max(0f, Math.min(1f, alpha))); }

    static int lerpRgb(int from, int to, float t) {
        int r = Math.round(((from >> 16) & 0xFF) + (((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * t);
        int g = Math.round(((from >> 8) & 0xFF) + (((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * t);
        int b = Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * t);
        return (r << 16) | (g << 8) | b;
    }

    /** Масштаб из настроек; пока окно мода сменило масштаб интерфейса, HUD домножается, чтобы остаться прежнего размера. */
    static float clampScale(float s) { return Math.max(0.5f, Math.min(2.0f, s)) * dev.musicplayer.ui.GuiFit.hudFactor(); }

    static float easeOut(float t) { float u = 1 - Math.max(0f, Math.min(1f, t)); return 1 - u * u * u; }

    /** Рамка, посчитанная последним вызовом begin (читает рендерер сразу после рисования). */
    static HudBounds.Box lastBox;
    /** Масштаб последнего begin: по нему фон стиля печётся в нужном разрешении. */
    static float lastScale = 1f;

    /**
     * Считает левый-верхний угол блока w x h по якорю и отступам и включает масштаб (нужен pop()).
     * Вход/выход: блок «выезжает» от своего края экрана по мере роста alpha.
     */
    static int[] begin(Canvas c, Anchor anchor, int ox, int oy, float scale, int w, int h, float alpha) {
        scale = clampScale(scale);
        int sw = Math.round(c.screenWidth() / scale);
        int sh = Math.round(c.screenHeight() / scale);
        int x = anchor.h < 0 ? ox : anchor.h > 0 ? sw - w - ox : (sw - w) / 2 + ox;
        int y = anchor.v < 0 ? oy : anchor.v > 0 ? sh - h - oy : (sh - h) / 2 + oy;
        lastScale = scale;
        lastBox = new HudBounds.Box(Math.round(x * scale), Math.round(y * scale),
                Math.round(w * scale), Math.round(h * scale), w, h, scale);
        int slide = Math.round((1f - alpha) * 8f);
        if (anchor.h != 0) x += anchor.h < 0 ? -slide : slide;
        else y += anchor.v <= 0 ? -slide : slide;
        c.push(scale);
        return new int[]{x, y};
    }

    static void roundedRect(Canvas c, int x, int y, int w, int h, int r, int color) {
        dev.musicplayer.ui.Shapes.fill(c, x, y, w, h, Math.min(r, 3), color);
    }

    static void roundedOutline(Canvas c, int x, int y, int w, int h, int r, int color) {
        dev.musicplayer.ui.Shapes.ring(c, x, y, w, h, Math.min(r, 3), color);
    }

    static void panel(Canvas c, int x, int y, int w, int h, int opacityPercent, float alpha) {
        int pa = Math.round(255 * (opacityPercent / 100f) * alpha);
        dev.musicplayer.config.PlayerConfig pc = dev.musicplayer.config.PlayerConfig.get();
        if (pc.style != dev.musicplayer.config.PlayerConfig.Style.CLASSIC && pc.styleHud) {
            // фон в стиле окон мода: баннер стиля и пиксельная рамка, пара прямоугольников на кадр
            float unit = (float) net.minecraft.client.Minecraft.getInstance().getWindow().getGuiScale() * lastScale;
            if (dev.musicplayer.ui.Skin.hudPanel(c, x, y, w, h, pa, alpha, HudConfig.get().accentRgb(), unit)) return;
        }
        roundedRect(c, x, y, w, h, 2, argb(0x111115, pa));
        roundedOutline(c, x, y, w, h, 2, argb(0xFFFFFF, Math.round(pa * 0.12f)));
    }

    /**
     * Стиль «Своя картинка» с включённым «Стиль и для виджетов»: виджеты, как и окна, берут цвета из картинки.
     * Заодно догружает картинку, если окна мода в этой игре ещё не открывали.
     */
    static boolean customLook() {
        dev.musicplayer.config.PlayerConfig pc = dev.musicplayer.config.PlayerConfig.get();
        return pc.style == dev.musicplayer.config.PlayerConfig.Style.CUSTOM && pc.styleHud && dev.musicplayer.ui.CustomBg.ready();
    }

    /** Акцент виджетов: при своей картинке — её цвет (как у окон), иначе из настроек виджета. */
    static int accent(HudConfig cfg) { return customLook() ? dev.musicplayer.ui.CustomBg.accent() : cfg.accentRgb(); }

    /** Акцент для текста на тёмной карточке: слишком тёмный цвет (синий, чёрный) осветляется, чтобы строку было видно. */
    static int ink(int rgb) {
        int luma = (54 * (rgb >> 16 & 255) + 183 * (rgb >> 8 & 255) + 19 * (rgb & 255)) >> 8;
        return luma >= 110 ? rgb : lerpRgb(rgb, 0xFFFFFF, (110 - luma) / (255f - luma));
    }

    /** Тёмная подложка (корпус кассеты, «остров», неон, подсказка): при своей картинке — её тёмный тон. */
    static int body(int def) { return customLook() ? lerpRgb(dev.musicplayer.ui.CustomBg.base(), 0x000000, 0.62f) : def; }

    /** Второстепенный цвет (исполнитель, время, эквалайзер): при своей картинке чуть подкрашен её акцентом. */
    static int soft(int def) { return customLook() ? lerpRgb(def, dev.musicplayer.ui.CustomBg.accent(), 0.3f) : def; }

    /**
     * Своя картинка (и гифка) подложкой фигуры виджета: скругление r или, если cut > 0, срезанные углы. Сверху
     * затемнение по «Фону» из настроек, как у карточки, чтобы белый текст читался. false — стиль не «Своя картинка».
     */
    static boolean customFill(Canvas c, int x, int y, int w, int h, int r, int cut, int opacityPercent, float alpha) {
        if (!customLook()) return false;
        int a = a255(alpha);
        int pa = Math.round(255 * (opacityPercent / 100f) * alpha);
        int base = dev.musicplayer.ui.CustomBg.base();
        int scrim = argb(lerpRgb(base, 0x000000, 0.65f), pa * 55 / 100);
        if (cut > 0) {
            if (!dev.musicplayer.ui.CustomBg.drawChamfer(c, x, y, w, h, cut, a)) dev.musicplayer.ui.Shapes.chamfer(c, x, y, w, h, cut, argb(base, pa));
            dev.musicplayer.ui.Shapes.chamfer(c, x, y, w, h, cut, scrim);
        } else {
            if (!dev.musicplayer.ui.CustomBg.drawRounded(c, x, y, w, h, r, a)) dev.musicplayer.ui.Shapes.fill(c, x, y, w, h, r, argb(base, pa));
            dev.musicplayer.ui.Shapes.fill(c, x, y, w, h, r, scrim);
        }
        return true;
    }

    /** Пустая часть полос прогресса и громкости. */
    static int track() { return customLook() ? lerpRgb(dev.musicplayer.ui.CustomBg.base(), 0x000000, 0.3f) : 0x3A3A44; }

    static void progress(Canvas c, int x, int y, int w, int h, double fraction, int accentRgb, float alpha) {
        if (w <= 2) return;
        int filled = (int) Math.round(w * Math.max(0, Math.min(1, fraction)));
        int back = argb(track(), Math.round(200 * alpha));
        int fill = argb(accentRgb, a255(alpha));
        if (h >= 3) {
            roundedRect(c, x, y, w, h, h / 2, back);
            if (filled > 1) roundedRect(c, x, y, filled, h, h / 2, fill);
        } else {
            c.rect(x, y, w, h, back);
            if (filled > 0) c.rect(x, y, filled, h, fill);
        }
    }
}
