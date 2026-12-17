package dev.musicplayer.ui;

import dev.musicplayer.compat.Canvas;
import dev.musicplayer.compat.Tex;
import dev.musicplayer.compat.Textures;
import dev.musicplayer.fx.SnowFx;

import java.util.HashMap;
import java.util.Map;

/** Снег рисует через это: прямоугольники как есть, а готовые картинки (снежки) — одной текстурой на размер. */
final class SnowPaint implements SnowFx.Paint {
    private static final Map<String, Tex> TEX = new HashMap<>();
    private final Canvas g;

    SnowPaint(Canvas g) { this.g = g; }

    @Override public void rect(int x, int y, int w, int h, int argb) { g.rect(x, y, w, h, argb); }

    @Override public boolean sprite(String key, int[] argb, int size, int x, int y) {
        Tex t = TEX.get(key);
        if (t == null) {
            if (TEX.containsKey(key)) return false;    // уже не вышло: дальше прямоугольниками
            t = Textures.upload(key, argb, size);
            TEX.put(key, t);
            if (t == null) return false;
        }
        g.blit(t, x, y, size, size, 0, 0, size, size, size, 0xFFFFFFFF);
        return true;
    }
}
