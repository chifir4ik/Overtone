package dev.musicplayer.ui;

import dev.musicplayer.MusicPlayerMod;
import dev.musicplayer.compat.Canvas;
import dev.musicplayer.compat.Tex;
import dev.musicplayer.compat.Textures;
import dev.musicplayer.config.PlayerConfig.Style;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * Пиксельные стили: палитра, рамка и маленькие картинки-баннеры (164x29, лежат в ресурсах мода). Всё рисуется
 * прямоугольниками и одной-двумя текстурами на окно — как ванильный интерфейс, ничего не считается попиксельно.
 */
public final class Skin {
    private Skin() {}

    /**
     * Палитра пиксельного стиля.
     *
     * @param head   пиксельная картинка на всё окно (null — фон рисует сам стиль)
     * @param hud    баннер фона виджетов
     * @param mirror баннер можно продолжать зеркальной копией (пейзаж без надписей)
     */
    public record Look(String head, String hud, boolean mirror, int top, int bottom, int outline, int hi, int lo,
                       boolean light, int text, int mid, int dim, int title, int field, int track, int hover, int row) {}

    private static final Map<Style, Look> LOOKS = new HashMap<>();

    private static void put(Style s, Look l) { LOOKS.put(s, l); }

    static {
        put(Style.AERO, new Look("bg_aero", "aero", true, 0x2F6FE0, 0x1C4FB8, 0x0B2F86, 0x7CA6FF, 0x173E9E, false,
                0xFFFFFF, 0xD6E4FF, 0x9DB8EE, 0xFFFFFF, 0x0E2D78, 0x2A5FD0, 0x3F78E6, 0x3468D8));
        put(Style.RAIN, new Look("bg_rain", "rain", true, 0x2D434B, 0x1E2E35, 0x15212A, 0x74A8B6, 0x1B2A33, false,
                0xEAF4F6, 0xA9C6CE, 0x6E8E98, 0xEAF4F6, 0x142128, 0x34505A, 0x41636E, 0x3A5A64));
        put(Style.CHERRY, new Look("bg_cherry", "cherry", true, 0x40305E, 0x2C2146, 0x1E0A24, 0xFCCBE7, 0x251838, false,
                0xFFF2FA, 0xE3C9F0, 0xA48CC0, 0xFFF2FA, 0x1C1430, 0x55407A, 0x6A5194, 0x5E4888));
        put(Style.VK, new Look(null, "vk", false, 0xF0F2F5, 0xE4E8EE, 0xB6C3D1, 0xFFFFFF, 0xC9D3DE, true,
                0xFF000000, 0xFF2A5885, 0xFF818C99, 0xFFFFFFFF, 0xFFFFFF, 0xDCE3EB, 0xCCD7E3, 0xDAE2EA));
        put(Style.CASINO, new Look(null, "casino", false, 0x3A0A24, 0x22041A, 0x1A0A10, 0xF4C430, 0xB8860B, false,
                0xFFF4D6, 0xF2C98A, 0xB48A5A, 0xFFE27A, 0x1A0410, 0x5A1238, 0x7A1A4A, 0x6A1642));
        put(Style.PROGRAM, new Look("bg_program", "program", true, 0xE6DCC0, 0xDCD0B0, 0x32322F, 0xF4EEDC, 0xB3A88A, true,
                0xFF32322F, 0xFF55524A, 0xFF8C8574, 0xFF32322F, 0xF4EEDC, 0xD2C6A4, 0xC6B993, 0xD0C59F));
        put(Style.CRT, new Look(null, "crt", true, 0x0E1712, 0x0A110D, 0x020403, 0x2A6746, 0x0A140F, false,
                0x9CF0C0, 0x68B08A, 0x3F7A5A, 0x9CF0C0, 0x050A07, 0x173323, 0x214A33, 0x1D402C));
        put(Style.GLOOM, new Look("bg_gloom", "gloom", true, 0x1C2337, 0x121726, 0x0A0E18, 0xAAB5D2, 0x2B344C, false,
                0xE4EAF8, 0xAAB5D2, 0x68718B, 0xE4EAF8, 0x0E1220, 0x2B344C, 0x3B445C, 0x343D56));
        put(Style.SUNSET, new Look("bg_sunset", "meadow", true, 0x4A0A6E, 0x2A0545, 0x1A0230, 0xFF63EF, 0x6D00A8, false,
                0xFFF0FA, 0xFFC6EE, 0xC07AD6, 0xFFF0FA, 0x1E0336, 0x6A1490, 0x8A1CB0, 0x7A18A0));
        put(Style.WEB, new Look(null, "web", false, 0x231570, 0x150A45, 0x0C0428, 0x5A6FE0, 0x1A0C50, false,
                0xFDFAD9, 0xC9C6F0, 0x8C86C8, 0x1A1A2A, 0x0C0630, 0x352690, 0x4634B0, 0x3E2EA0));
        put(Style.GRAVE, new Look("bg_grave", "grave", true, 0x3A424F, 0x262C36, 0x15191F, 0x92949D, 0x2A3038, false,
                0xECEEF2, 0xB8BEC8, 0x7C848F, 0xECEEF2, 0x1A1E25, 0x4A5361, 0x5B6575, 0x535C6B));
        put(Style.PUMPCAT, new Look(null, "pumpcat", false, 0x2A0632, 0x16021C, 0x0A000C, 0xE27C00, 0x871815, false,
                0xFFF0E0, 0xFFC08A, 0xB07AA8, 0xFFB050, 0x12001A, 0x4A0E52, 0x62146C, 0x581262));
        put(Style.MONSTER, new Look("bg_monster", "monster", true, 0x041E06, 0x010A02, 0x000000, 0x07A705, 0x014C00, false,
                0xD8FFD0, 0x7AD66A, 0x3E8A32, 0x9CFF7A, 0x000800, 0x0C3A0E, 0x145A16, 0x104A12));
        put(Style.WINTER, new Look("bg_winter", "winter", true, 0x4A0A2E, 0x2E0420, 0x1E0010, 0xFFAC07, 0x72003D, false,
                0xFFF6E0, 0xFFD9A0, 0xC48A8A, 0xFFE207, 0x220012, 0x6A1240, 0x8A1A52, 0x7A164A));
        put(Style.FOREST, new Look("bg_forest", "forest", true, 0x12350E, 0x0A1F08, 0x061204, 0x359997, 0x0C2309, false,
                0xE6F6F2, 0x9CD8D2, 0x5E9A90, 0xE6F6F2, 0x061204, 0x1E4A2A, 0x29604A, 0x245640));
        put(Style.GTA, new Look("bg_gta", "gta", true, 0x1A0048, 0x0C002A, 0x05001A, 0xFF008C, 0x45009B, false,
                0xFFF0FA, 0xFFC272, 0xB070D0, 0xFFC272, 0x08001C, 0x3A0A7A, 0x52109A, 0x48108A));
    }

    /** Палитра пиксельного стиля или null (классика, стекло, киберпанк, плакат, своя картинка рисуются иначе). */
    public static Look look(Style s) { return LOOKS.get(s); }

    // ---------------------------------------------------------------------------------------------- текстуры

    /** Картинка из ресурсов: сама картинка в (0,0), её зеркальная копия ниже, на строке {@code mirrorV}. */
    public record Img(Tex tex, int w, int h, int size, int mirrorV, int sky) {}

    private static final Map<String, Img> IMGS = new HashMap<>();
    private static final Map<String, Boolean> FAILED = new HashMap<>();

    /** Program.exe: зелёный рабочий стол перекрашивается в цвет акцента. */
    private static final int G1 = 0x36AC69, G2 = 0x2C8A55;

    public static Img img(String name, int accent) {
        if (name == null) return null;
        boolean recolor = name.endsWith("program");
        String key = recolor ? name + "#" + Integer.toHexString(accent & 0xFFFFFF) : name;
        Img im = IMGS.get(key);
        if (im != null || FAILED.containsKey(key)) return im;
        try (InputStream in = Skin.class.getResourceAsStream("/assets/" + MusicPlayerMod.MOD_ID + "/textures/skin/" + name + ".png")) {
            BufferedImage b = in == null ? null : ImageIO.read(in);
            if (b == null) { FAILED.put(key, true); return null; }
            int w = b.getWidth(), h = b.getHeight(), mv = h + 2;
            int size = 1;
            while (size < Math.max(w, mv + h)) size <<= 1;
            int[] px = new int[size * size];
            int a1 = accent & 0xFFFFFF, a2 = PlayerTheme.mix(a1, 0x000000, 0.2f);
            for (int y = 0; y < h; y++)
                for (int x = 0; x < w; x++) {
                    int c = b.getRGB(x, y);
                    if (recolor) {
                        int rgb = c & 0xFFFFFF;
                        if (rgb == G1) c = 0xFF000000 | a1;
                        else if (rgb == G2) c = 0xFF000000 | a2;
                    }
                    px[y * size + x] = c;
                    px[(mv + y) * size + (w - 1 - x)] = c;
                }
            if (recolor) {
                // старые перекраски этого баннера больше не нужны
                IMGS.entrySet().removeIf(e -> {
                    if (!e.getKey().startsWith(name + "#")) return false;
                    Textures.release(e.getValue().tex());
                    return true;
                });
            }
            Tex tex = Textures.upload("skin/" + key.replace('#', '_'), px, size);
            if (tex == null) { FAILED.put(key, true); return null; }
            // цвет верхней строки картинки: им заливается окно выше сцены, и небо продолжается без шва
            long sr = 0, sg = 0, sb = 0;
            int row = Math.min(1, h - 1) * size;
            for (int x = 1; x < w - 1; x++) { int c = px[row + x]; sr += (c >> 16) & 255; sg += (c >> 8) & 255; sb += c & 255; }
            int n = Math.max(1, w - 2);
            im = new Img(tex, w, h, size, mv, (int) (sr / n) << 16 | (int) (sg / n) << 8 | (int) (sb / n));
            IMGS.put(key, im);
            return im;
        } catch (Exception e) {
            MusicPlayerMod.LOGGER.warn("Failed to load skin texture {}", name, e);
            FAILED.put(key, true);
            return null;
        }
    }

    /** Копии баннера подряд: каждая вторая зеркальная (пейзажи без шва), просто подряд или одна увеличенная. */
    public static final int MIRROR = 0, REPEAT = 1, COVER = 2;

    /**
     * Полоса из баннера: высота в целое число пикселей картинки, по ширине — копии по центру (см. {@link #MIRROR}).
     * Рамка картинки в 1 пиксель обрезается.
     */
    public static void strip(Canvas g, Img im, int x, int y, int w, int h, int mode, int tint) {
        if (im == null || w <= 0 || h <= 0) return;
        boolean mirror = mode == MIRROR;
        int sw = im.w() - 2, sh = im.h() - 2;
        int k = Math.max(1, (int) Math.ceil(h / (float) sh));
        if (mode == COVER) k = Math.max(k, (int) Math.ceil(w / (float) sw));
        int rows = Math.min(sh, (h + k - 1) / k);
        int v0 = 1 + (sh - rows) / 2;
        int tw = sw * k;
        int n = (w + tw - 1) / tw;
        if (((n * tw - w) / 2) % k != 0 || n % 2 == 0) n++;
        int start = x - (n * tw - w) / 2;
        for (int i = 0; i < n; i++) {
            int tx = start + i * tw;
            int a = Math.max(x, tx), b = Math.min(x + w, tx + tw);
            if (b <= a) continue;
            int u0 = (a - tx) / k, u1 = (b - tx + k - 1) / k;
            boolean flip = mirror && ((i - n / 2) & 1) != 0;
            int v = flip ? im.mirrorV() + v0 : v0;
            g.blit(im.tex(), a, y, b - a, h, 1 + u0, v, Math.max(1, u1 - u0), rows, im.size(), tint);
        }
    }

    /** Картинка «на заполнение» прямоугольника; обрезается по бокам и сверху, низ (земля) всегда виден. */
    public static void cover(Canvas g, Img im, int x, int y, int w, int h, int tint) {
        if (im == null || w <= 0 || h <= 0) return;
        float s = Math.max(w / (float) im.w(), h / (float) im.h());
        int uw = Math.max(1, Math.min(im.w(), Math.round(w / s))), vh = Math.max(1, Math.min(im.h(), Math.round(h / s)));
        g.blit(im.tex(), x, y, w, h, (im.w() - uw) / 2, im.h() - vh, uw, vh, im.size(), tint);
    }

    /** Картинка целиком в своём размере (табло казино, кот под плеером). */
    public static void sprite(Canvas g, Img im, int x, int y, int scale, int tint) {
        if (im == null) return;
        g.blit(im.tex(), x, y, im.w() * scale, im.h() * scale, 0, 0, im.w(), im.h(), im.size(), tint);
    }

    // ---------------------------------------------------------------------------------------------- рамки

    /** Пиксельная рамка: контур без угловых пикселей (скругление в один пиксель) и фаска — светлая сверху-слева. */
    public static void frame(Canvas g, int x, int y, int w, int h, int outline, int hi, int lo) {
        if (w < 4 || h < 4) return;
        g.fill(x + 1, y, x + w - 1, y + 1, outline);
        g.fill(x + 1, y + h - 1, x + w - 1, y + h, outline);
        g.fill(x, y + 1, x + 1, y + h - 1, outline);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, outline);
        g.fill(x + 1, y + 1, x + w - 1, y + 2, hi);
        g.fill(x + 1, y + 2, x + 2, y + h - 1, hi);
        g.fill(x + 2, y + h - 2, x + w - 1, y + h - 1, lo);
        g.fill(x + w - 2, y + 2, x + w - 1, y + h - 2, lo);
    }

    /** Пиксельный градиент: несколько ровных полос, как в старых играх (одна заливка на полосу). */
    public static void bands(Canvas g, int x, int y, int w, int h, int top, int bottom, int alpha, int n) {
        if (h <= 0 || w <= 0) return;
        n = Math.max(1, Math.min(n, h));
        for (int i = 0; i < n; i++) {
            int y0 = y + h * i / n, y1 = y + h * (i + 1) / n;
            int c = PlayerTheme.mix(top, bottom, n == 1 ? 0 : i / (float) (n - 1));
            g.fill(x, y0, x + w, y1, PlayerTheme.argb(c, alpha));
        }
    }


    // ---------------------------------------------------------------------------------------------- виджеты

    /**
     * Фон виджета на экране в духе стиля окон. false — стиль классический, рисует вызывающий.
     *
     * @param pa    непрозрачность фона из настроек виджета (0..255) с учётом появления
     * @param alpha появление виджета 0..1
     */
    public static boolean hudPanel(Canvas c, int x, int y, int w, int h, int pa, float alpha, int accent, float unit) {
        Style s = dev.musicplayer.config.PlayerConfig.get().style;
        int a = Math.round(255 * Math.max(0f, Math.min(1f, alpha)));
        if (a <= 0 || w < 4 || h < 4) return s != Style.CLASSIC;
        switch (s) {
            case CLASSIC -> { return false; }
            case GLASS -> {
                Shapes.fill(c, x, y, w, h, 4, PlayerTheme.argb(0x14161E, pa * 45 / 100));
                Shapes.fill(c, x, y, w, h, 4, PlayerTheme.argb(0xFFFFFF, Math.round(28 * alpha)));
                Shapes.ring(c, x, y, w, h, 4, PlayerTheme.argb(0xFFFFFF, Math.round(70 * alpha)));
                c.fill(x + 4, y + 1, x + w - 4, y + 2, PlayerTheme.argb(0xFFFFFF, Math.round(90 * alpha)));
                return true;
            }
            case CYBER -> {
                if (Backdrop.draw(c, s, x, y, w, h, 4, accent, true, unit, PlayerTheme.argb(0xFFFFFF, pa))) return true;
                c.fill(x, y, x + w, y + h, PlayerTheme.argb(0x07070D, pa));
                return true;
            }
            case SOVIET -> {
                c.fill(x + 2, y + 2, x + w + 2, y + h + 2, PlayerTheme.argb(0x000000, pa / 2));
                c.fill(x, y, x + w, y + h, PlayerTheme.argb(0xC8231B, pa));
                c.fill(x, y, x + 3, y + h, PlayerTheme.argb(0x161210, a));
                Shapes.ring(c, x, y, w, h, 0, PlayerTheme.argb(0x161210, a));
                return true;
            }
            case CUSTOM -> {
                int base = CustomBg.base();
                if (!CustomBg.draw(c, x, y, w, h, a)) c.fill(x, y, x + w, y + h, PlayerTheme.argb(base, pa));
                c.fill(x, y, x + w, y + h, PlayerTheme.argb(PlayerTheme.mix(base, 0x000000, 0.65f), pa * 55 / 100));
                frame(c, x, y, w, h, PlayerTheme.argb(0x000000, a * 3 / 4), PlayerTheme.argb(CustomBg.accent(), a * 3 / 4),
                        PlayerTheme.argb(PlayerTheme.mix(CustomBg.accent(), 0x000000, 0.5f), a * 3 / 4));
                return true;
            }
            default -> { }
        }
        Look l = look(s);
        if (l == null) return false;
        Img im = img(l.hud(), accent);
        if (im != null) strip(c, im, x + 1, y + 1, w - 2, h - 2, l.mirror() ? MIRROR : COVER, PlayerTheme.argb(0xFFFFFF, a));
        else bands(c, x + 1, y + 1, w - 2, h - 2, l.top(), l.bottom(), pa, 3);
        // затемнение по прозрачности фона из настроек: текст виджета белый и должен читаться поверх картинки
        int scrim = l.light() ? 0x101018 : l.bottom();
        c.fill(x + 1, y + 1, x + w - 1, y + h - 1, PlayerTheme.argb(scrim, pa * 62 / 100));
        frame(c, x, y, w, h, PlayerTheme.argb(l.outline(), a), PlayerTheme.argb(l.hi(), a), PlayerTheme.argb(l.lo(), a));
        return true;
    }

    /** Окно, нарисованное в этом кадре (x, y, w, h): поверх него после всего содержимого кладутся эффекты стиля. */
    static int[] pending;

    /** Эффекты поверх готового окна (развёртка монитора, блики): вызывается после отрисовки экрана. */
    public static void afterFrame(Canvas c) {
        int[] r = pending;
        pending = null;
        if (r != null) PlayerTheme.current().overlay(c, r[0], r[1], r[2], r[3]);
    }
}
