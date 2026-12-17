package dev.musicplayer.compat;

import dev.musicplayer.font.LyricFonts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/**
 * Тонкая обёртка над контекстом отрисовки; реализация зависит от версии игры.
 * Основано на SpotifyMusicMod (Kart-Modding, MIT): https://github.com/Kart-Modding/SpotifyMusicMod,
 * см. LICENSE-SpotifyMusicMod.txt.
 */
public abstract class Canvas {
    /**
     * Тень у текста окон мода. На светлых стилях (Windows XP, сакура, плакат) тёмный текст с тенью выглядит грязно,
     * поэтому тема выключает её на время отрисовки окна; после кадра окно возвращает true.
     */
    public static boolean uiShadow = true;

    /**
     * Тень вдвое темнее букв, поэтому у тёмного текста (на светлой кнопке) она сливается с буквами в кашу:
     * такие строки рисуем без тени в любом стиле.
     */
    private static boolean shadowFor(int argb) {
        int luma = 54 * (argb >> 16 & 255) + 183 * (argb >> 8 & 255) + 19 * (argb & 255);
        return uiShadow && luma > 80 * 256;
    }

    /** Прозрачность, которая домножается на всё, что рисуется (выцветание окон). */
    protected float opacity = 1f;

    public float opacity() { return opacity; }

    public void setAlpha(float a) { opacity = Math.max(0f, Math.min(1f, a)); }

    protected final int faded(int argb) {
        if (opacity >= 1f) return argb;
        return (Math.round((argb >>> 24) * opacity) << 24) | (argb & 0xFFFFFF);
    }

    /** 0 — цвет получился бы невидимым. Шрифт считает альфу меньше 4 за непрозрачную, поэтому её чиним заранее. */
    protected final int fadedText(int argb) {
        if (opacity >= 1f) return argb;
        int a = (argb >>> 24) < 4 ? 255 : argb >>> 24;
        a = Math.round(a * opacity);
        return a < 5 ? 0 : (a << 24) | (argb & 0xFFFFFF);
    }

    public abstract int screenWidth();
    public abstract int screenHeight();

    /** Углы, а не размер: как у ванильного fill. */
    public abstract void fill(int x1, int y1, int x2, int y2, int argb);
    public abstract void text(Font font, String value, int x, int y, int argb, boolean shadow);
    /** Строка с тенью по умолчанию для окон мода (см. {@link #uiShadow}). */
    public void text(Font font, FormattedCharSequence value, int x, int y, int argb) { textSeq(font, value, x, y, argb, shadowFor(argb)); }
    /** То же, но с выбором тени: нужно тексту песен своим шрифтом. */
    public abstract void textSeq(Font font, FormattedCharSequence value, int x, int y, int argb, boolean shadow);
    public abstract void texture(Tex texture, int x, int y, int width, int height, int textureSize, float alpha);
    /** Кусок квадратной текстуры (u, v, uw×vh текселей), растянутый на w×h и окрашенный argb. */
    public abstract void blit(Tex texture, int x, int y, int w, int h, int u, int v, int uw, int vh, int textureSize, int argb);

    public abstract void pushMatrix();
    public abstract void translate(float x, float y);
    public abstract void scale(float x, float y);
    public abstract void rotate(float rad);
    public abstract void popMatrix();

    private static Font font() { return Minecraft.getInstance().font; }

    public void rect(int x, int y, int width, int height, int argb) {
        if (width <= 0 || height <= 0) return;
        fill(x, y, x + width, y + height, argb);
    }

    /** Пока включено (и в каталоге выбран свой шрифт), строки идут через него: рисование, ширина, обрезка. Иначе всё как раньше. */
    private boolean lyricMode;

    public void lyricMode(boolean on) { lyricMode = on && LyricFonts.active(); }

    private int measure(String value) { return lyricMode ? font().width(LyricFonts.seq(value)) : font().width(value); }

    public void text(String value, int x, int y, int argb, boolean shadow) {
        if (lyricMode) textSeq(font(), LyricFonts.seq(value), x, y, argb, shadow);
        else text(font(), value, x, y, argb, shadow);
    }
    public void text(Font font, String value, int x, int y, int argb) { text(font, value, x, y, argb, shadowFor(argb)); }

    public void push(float scale) {
        pushMatrix();
        if (scale != 1.0F) scale(scale, scale);
    }

    public void pop() { popMatrix(); }

    public int textWidth(String value) { return measure(value); }
    public int lineHeight() { return font().lineHeight; }

    public String trim(String value, int maxWidth) {
        if (value == null) return "";
        Font font = font();
        if (measure(value) <= maxWidth) return value;
        int ellipsis = measure("...");
        StringBuilder sb = new StringBuilder();
        int w = 0;
        for (int i = 0; i < value.length(); i++) {
            int cw = measure(String.valueOf(value.charAt(i)));
            if (w + cw + ellipsis > maxWidth) break;
            w += cw;
            sb.append(value.charAt(i));
        }
        return sb.append("...").toString();
    }

    /** Перенос по словам, не больше maxLines строк; последняя строка получает «...», если текст обрезан. */
    public List<String> wrap(String text, int maxWidth, int maxLines) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isBlank()) return out;
        StringBuilder cur = new StringBuilder();
        String[] words = text.trim().split("\\s+");
        int i = 0;
        for (; i < words.length; i++) {
            String test = cur.length() == 0 ? words[i] : cur + " " + words[i];
            if (measure(test) <= maxWidth) {
                cur.setLength(0);
                cur.append(test);
            } else {
                if (cur.length() > 0) {
                    out.add(cur.toString());
                    cur.setLength(0);
                    if (out.size() >= maxLines) break;
                }
                cur.append(words[i]);
            }
        }
        boolean truncated = i < words.length;
        if (!truncated && cur.length() > 0 && out.size() < maxLines) out.add(cur.toString());
        for (int k = 0; k < out.size(); k++) {
            String line = out.get(k);
            if (truncated && k == out.size() - 1) line = line + "...";
            out.set(k, trim(line, maxWidth));
        }
        return out;
    }

    /** False в творческом режиме и спектаторе: там нет полос здоровья/опыта. */
    public static boolean statusBarsVisible() {
        Minecraft mc = Minecraft.getInstance();
        return mc.gameMode != null && mc.gameMode.canHurtPlayer();
    }
}
