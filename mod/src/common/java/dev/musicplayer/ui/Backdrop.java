package dev.musicplayer.ui;

import dev.musicplayer.MusicPlayerMod;
import dev.musicplayer.compat.Canvas;
import dev.musicplayer.compat.Tex;
import dev.musicplayer.compat.Textures;
import dev.musicplayer.config.PlayerConfig.Style;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Фоны окон и виджетов для стилей. Каждая сцена (небо с облаками, дно океана, закат с пальмами, плакат…) рисуется
 * один раз попиксельно в фоновом потоке и запекается в текстуру ровно под размер окна. Дальше на кадр уходит один
 * прямоугольник с текстурой — дешевле, чем десяток заливок, поэтому стили не грузят слабые компьютеры.
 * Пока сцена готовится (доли секунды), вызывающий рисует простую заливку.
 */
public final class Backdrop {
    private Backdrop() {}

    private static final int MAX_WINDOW = 1024, MAX_HUD = 512, KEEP = 12;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Overtone backdrop");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    private static final class Entry {
        volatile int[] pixels;
        volatile boolean failed;
        Tex tex;
        int size, pw, ph;
    }

    private static final LinkedHashMap<String, Entry> CACHE = new LinkedHashMap<>(16, 0.75f, true);
    private static int seq;

    /** Высота «шапки» окна в стилях, где она нарисована (Windows XP, плакат): заголовок окна стоит в ней. */
    public static final int TITLE_H = 22;

    /**
     * Рисует фон стиля в прямоугольнике. false — фона ещё нет (сцена печётся) или стиль без сцены: тогда рисует вызывающий.
     *
     * @param unit сколько настоящих пикселей экрана в одном пикселе интерфейса (масштаб игры × масштаб HUD)
     * @param tint белый с нужной прозрачностью
     */
    public static boolean draw(Canvas g, Style s, int x, int y, int w, int h, int radius, int accent, boolean hud, float unit, int tint) {
        if (s != Style.CYBER || w < 6 || h < 6) return false;
        int max = hud ? MAX_HUD : MAX_WINDOW;
        float f = Math.max(1f, Math.min(hud ? 3f : 2f, unit));
        f = Math.min(f, max / (float) Math.max(w, h));
        f = Math.max(0.5f, (float) Math.floor(f * 4f) / 4f);
        String key = s.name() + '|' + w + 'x' + h + '|' + f + '|' + radius + '|' + Integer.toHexString(accent & 0xFFFFFF) + (hud ? "|h" : "");
        Entry e = CACHE.get(key);
        if (e == null) {
            Entry ne = new Entry();
            ne.pw = Math.max(1, (int) Math.ceil(w * f));
            ne.ph = Math.max(1, (int) Math.ceil(h * f));
            ne.size = Math.max(ne.pw, ne.ph);
            CACHE.put(key, ne);
            final float ff = f;
            WORKER.submit(() -> {
                try {
                    ne.pixels = Scene.paint(s, w, h, ff, radius, accent & 0xFFFFFF, hud, ne.size);
                } catch (Throwable t) {
                    ne.failed = true;
                    MusicPlayerMod.LOGGER.warn("Overtone: failed to paint {} backdrop", s, t);
                }
            });
            trim();
            e = ne;
        }
        if (e.tex == null && e.pixels != null) {
            e.tex = Textures.upload("skin/b" + (seq++), e.pixels, e.size);
            e.pixels = null;
            if (e.tex == null) e.failed = true;
        }
        if (e.tex == null) return false;
        g.blit(e.tex, x, y, w, h, 0, 0, e.pw, e.ph, e.size, tint);
        return true;
    }

    private static void trim() {
        if (CACHE.size() <= KEEP) return;
        Iterator<Map.Entry<String, Entry>> it = CACHE.entrySet().iterator();
        while (CACHE.size() > KEEP && it.hasNext()) {
            Entry old = it.next().getValue();
            if (old.tex != null) Textures.release(old.tex);
            it.remove();
        }
    }


    // ------------------------------------------------------------------------------------------------------------

    /** Попиксельная «кисть»: всё в координатах интерфейса, внутри переводится в пиксели текстуры. */
    private static final class Scene {
        final float W, H, f;
        final int pw, ph, size;
        final float[] r, gr, b, a;

        Scene(int w, int h, float f, int size) {
            this.W = w; this.H = h; this.f = f; this.size = size;
            pw = Math.max(1, (int) Math.ceil(w * f));
            ph = Math.max(1, (int) Math.ceil(h * f));
            r = new float[pw * ph]; gr = new float[pw * ph]; b = new float[pw * ph]; a = new float[pw * ph];
        }

        float gx(int px) { return (px + 0.5f) / f; }
        float gy(int py) { return (py + 0.5f) / f; }

        void over(int i, int rgb, float al) {
            if (al <= 0f) return;
            if (al > 1f) al = 1f;
            float sr = ((rgb >> 16) & 255) / 255f, sg = ((rgb >> 8) & 255) / 255f, sb = (rgb & 255) / 255f;
            float da = a[i], oa = al + da * (1f - al);
            if (oa <= 0f) return;
            float k = da * (1f - al);
            r[i] = (sr * al + r[i] * k) / oa;
            gr[i] = (sg * al + gr[i] * k) / oa;
            b[i] = (sb * al + b[i] * k) / oa;
            a[i] = oa;
        }

        /** Осветлить/затемнить на d (−1..1), не трогая прозрачность. */
        void shade(int i, float d) {
            r[i] = clamp(r[i] + d); gr[i] = clamp(gr[i] + d); b[i] = clamp(b[i] + d);
        }

        /** Вертикальный градиент по опорным точкам, непрозрачный (alpha задаёт прозрачность всего слоя). */
        void grad(float[] at, int[] col, float alpha) {
            for (int py = 0; py < ph; py++) {
                float t = gy(py) / H;
                int c = sample(at, col, t);
                for (int px = 0; px < pw; px++) over(py * pw + px, c, alpha);
            }
        }

        void glow(float cx, float cy, float rad, int rgb, float al) {
            box(cx - rad, cy - rad, cx + rad, cy + rad, (i, x, y) -> {
                float d = (float) Math.hypot(x - cx, y - cy) / rad;
                if (d < 1f) over(i, rgb, al * (1f - d) * (1f - d));
            });
        }

        void disc(float cx, float cy, float rad, int rgb, float al) {
            box(cx - rad - 1, cy - rad - 1, cx + rad + 1, cy + rad + 1, (i, x, y) -> {
                float cov = cover(rad - (float) Math.hypot(x - cx, y - cy));
                if (cov > 0) over(i, rgb, al * cov);
            });
        }

        void ring(float cx, float cy, float rad, float th, int rgb, float al) {
            box(cx - rad - th - 1, cy - rad - th - 1, cx + rad + th + 1, cy + rad + th + 1, (i, x, y) -> {
                float cov = cover(th / 2f - Math.abs((float) Math.hypot(x - cx, y - cy) - rad));
                if (cov > 0) over(i, rgb, al * cov);
            });
        }

        void ellipse(float cx, float cy, float rx, float ry, int rgb, float al) {
            box(cx - rx - 1, cy - ry - 1, cx + rx + 1, cy + ry + 1, (i, x, y) -> {
                float dx = (x - cx) / rx, dy = (y - cy) / ry;
                float d = (float) Math.sqrt(dx * dx + dy * dy);
                float cov = cover((1f - d) * Math.min(rx, ry));
                if (cov > 0) over(i, rgb, al * cov);
            });
        }

        void rect(float x0, float y0, float w, float h, int rgb, float al) {
            float x1 = x0 + w, y1 = y0 + h;
            box(x0, y0, x1, y1, (i, x, y) -> {
                float cov = cover(Math.min(Math.min(x - x0, x1 - x), Math.min(y - y0, y1 - y)));
                if (cov > 0) over(i, rgb, al * cov);
            });
        }

        void line(float x0, float y0, float x1, float y1, float w, int rgb, float al) {
            float pad = w / 2f + 1;
            float dx = x1 - x0, dy = y1 - y0, len2 = Math.max(1e-4f, dx * dx + dy * dy);
            box(Math.min(x0, x1) - pad, Math.min(y0, y1) - pad, Math.max(x0, x1) + pad, Math.max(y0, y1) + pad, (i, x, y) -> {
                float t = Math.max(0f, Math.min(1f, ((x - x0) * dx + (y - y0) * dy) / len2));
                float d = (float) Math.hypot(x - (x0 + dx * t), y - (y0 + dy * t));
                float cov = cover(w / 2f - d);
                if (cov > 0) over(i, rgb, al * cov);
            });
        }

        /** Кривая Безье с сужением от w0 к w1 — стволы, ветки, листья пальм. */
        void curve(float x0, float y0, float cx, float cy, float x1, float y1, float w0, float w1, int rgb, float al) {
            int n = 18;
            float px = x0, py = y0;
            for (int k = 1; k <= n; k++) {
                float t = k / (float) n, u = 1 - t;
                float qx = u * u * x0 + 2 * u * t * cx + t * t * x1, qy = u * u * y0 + 2 * u * t * cy + t * t * y1;
                float w = w0 + (w1 - w0) * t;
                line(px, py, qx, qy, w, rgb, al);
                if (k < n) disc(qx, qy, w / 2f, rgb, al);
                px = qx; py = qy;
            }
        }

        float[] onCurve(float x0, float y0, float cx, float cy, float x1, float y1, float t) {
            float u = 1 - t;
            return new float[]{u * u * x0 + 2 * u * t * cx + t * t * x1, u * u * y0 + 2 * u * t * cy + t * t * y1};
        }

        void tri(float ax, float ay, float bx, float by, float cx, float cy, int rgb, float al) {
            float area = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax);
            if (Math.abs(area) < 1e-4f) return;
            float s = Math.signum(area);
            float l0 = len(bx - ax, by - ay), l1 = len(cx - bx, cy - by), l2 = len(ax - cx, ay - cy);
            box(min3(ax, bx, cx), min3(ay, by, cy), max3(ax, bx, cx), max3(ay, by, cy), (i, x, y) -> {
                float e0 = s * ((bx - ax) * (y - ay) - (by - ay) * (x - ax)) / l0;
                float e1 = s * ((cx - bx) * (y - by) - (cy - by) * (x - bx)) / l1;
                float e2 = s * ((ax - cx) * (y - cy) - (ay - cy) * (x - cx)) / l2;
                float cov = cover(Math.min(e0, Math.min(e1, e2)));
                if (cov > 0) over(i, rgb, al * cov);
            });
        }

        /** Холм: всё ниже волнистой линии заливается градиентом от top к bottom. */
        void hill(float base, float a1, float f1, float p1, float a2, float f2, float p2, int top, int bottom, float al, int rim) {
            for (int px = 0; px < pw; px++) {
                float x = gx(px);
                float yc = base + a1 * (float) Math.sin(f1 * x / W * 6.2832f + p1) + a2 * (float) Math.sin(f2 * x / W * 6.2832f + p2);
                int from = Math.max(0, (int) ((yc - 1) * f));
                for (int py = from; py < ph; py++) {
                    float y = gy(py);
                    float cov = cover(y - yc);
                    if (cov <= 0) continue;
                    float t = Math.max(0f, Math.min(1f, (y - yc) / Math.max(1f, H - yc)));
                    int i = py * pw + px;
                    over(i, lerp(top, bottom, t), al * cov);
                    if (rim >= 0 && y - yc < 1.6f) over(i, rim, al * 0.8f * cov);
                }
            }
        }

        /** Ель ярусами; snow ≥ 0 — снежные шапки на ярусах. */
        void fir(float cx, float base, float hgt, float wid, int rgb, float al, int snow) {
            int tiers = 4;
            float tierH = hgt * 0.42f, top = base - hgt;
            rect(cx - wid * 0.05f, base - hgt * 0.14f, wid * 0.1f, hgt * 0.14f, rgb, al);
            for (int k = 0; k < tiers; k++) {
                float ay = top + k * (hgt - tierH - hgt * 0.1f) / (tiers - 1);
                float by = ay + tierH;
                float hw = wid / 2f * (0.42f + 0.58f * (k + 1) / tiers);
                tri(cx, ay, cx - hw, by, cx + hw, by, rgb, al);
                if (snow >= 0) {
                    tri(cx, ay, cx - hw * 0.45f, ay + tierH * 0.45f, cx + hw * 0.45f, ay + tierH * 0.45f, snow, al * 0.9f);
                    rect(cx - hw, by - 1.2f, hw * 2, 1.2f, snow, al * 0.6f);
                }
            }
        }

        void flower(float cx, float cy, float rad, float rot, int petal, int edge, int center, float al) {
            for (int k = 0; k < 5; k++) {
                double ang = rot + k * Math.PI * 2 / 5;
                float px = cx + (float) Math.cos(ang) * rad * 0.55f, py = cy + (float) Math.sin(ang) * rad * 0.55f;
                if (edge >= 0) disc(px, py, rad * 0.5f, edge, al);
                disc(px, py, rad * 0.42f, petal, al);
            }
            disc(cx, cy, rad * 0.26f, center, al);
        }

        void star(float cx, float cy, float rad, int rgb, float al) {
            float[] xs = new float[10], ys = new float[10];
            for (int k = 0; k < 10; k++) {
                double ang = -Math.PI / 2 + k * Math.PI / 5;
                float rr = k % 2 == 0 ? rad : rad * 0.4f;
                xs[k] = cx + (float) Math.cos(ang) * rr;
                ys[k] = cy + (float) Math.sin(ang) * rr;
            }
            for (int k = 0; k < 10; k++) tri(cx, cy, xs[k], ys[k], xs[(k + 1) % 10], ys[(k + 1) % 10], rgb, al);
        }

        /** Мыльный пузырь: радужная кромка, лёгкий блик и светлая середина у края. */
        void bubble(float cx, float cy, float rad) {
            int[] irid = {0xA8F4FF, 0xFFB8F0, 0xFFF2A8, 0xA8FFC8, 0xA8F4FF};
            box(cx - rad - 2, cy - rad - 2, cx + rad + 2, cy + rad + 2, (i, x, y) -> {
                float d = (float) Math.hypot(x - cx, y - cy);
                if (d > rad + 1.5f) return;
                float in = cover(rad - d);
                if (in > 0) over(i, 0xFFFFFF, in * (0.05f + 0.3f * (float) Math.pow(d / rad, 4)));
                float edge = cover(0.9f - Math.abs(d - rad));
                if (edge > 0) {
                    float ang = (float) ((Math.atan2(y - cy, x - cx) / (Math.PI * 2) + 1) % 1);
                    over(i, sample(new float[]{0, .25f, .5f, .75f, 1}, irid, ang), edge * 0.85f);
                }
            });
            ellipse(cx - rad * 0.38f, cy - rad * 0.42f, rad * 0.26f, rad * 0.16f, 0xFFFFFF, 0.85f);
            disc(cx + rad * 0.4f, cy + rad * 0.38f, Math.max(0.6f, rad * 0.07f), 0xFFFFFF, 0.6f);
        }

        void cloud(float cx, float cy, float s, int shadeRgb) {
            float[][] parts = {{-1.25f, 0.12f, 0.48f}, {-0.6f, -0.28f, 0.72f}, {0.25f, -0.45f, 0.86f}, {1.0f, -0.12f, 0.66f}, {1.55f, 0.15f, 0.42f}};
            for (float[] p : parts) disc(cx + p[0] * s, cy + p[1] * s + s * 0.12f, p[2] * s, shadeRgb, 0.9f);
            for (float[] p : parts) disc(cx + p[0] * s, cy + p[1] * s, p[2] * s, 0xFFFFFF, 0.95f);
            rect(cx - 1.25f * s, cy, 2.8f * s, 0.45f * s, 0xFFFFFF, 0.95f);
            rect(cx - 1.25f * s, cy + 0.32f * s, 2.8f * s, 0.16f * s, shadeRgb, 0.6f);
        }

        void noise(float amount, long seed) {
            for (int i = 0; i < r.length; i++) {
                float n = (hash(i * 0x9E3779B1L + seed) - 0.5f) * amount;
                shade(i, n);
            }
        }

        interface Px { void at(int i, float x, float y); }

        void box(float x0, float y0, float x1, float y1, Px fn) {
            int a0 = Math.max(0, (int) Math.floor(x0 * f)), a1 = Math.min(pw - 1, (int) Math.ceil(x1 * f));
            int b0 = Math.max(0, (int) Math.floor(y0 * f)), b1 = Math.min(ph - 1, (int) Math.ceil(y1 * f));
            for (int py = b0; py <= b1; py++) {
                float y = gy(py);
                for (int px = a0; px <= a1; px++) fn.at(py * pw + px, gx(px), y);
            }
        }

        /** Покрытие пикселя по расстоянию до края (в единицах интерфейса): сглаживание в один пиксель текстуры. */
        float cover(float dist) { return Math.max(0f, Math.min(1f, dist * f + 0.5f)); }

        int[] pixels() {
            int[] out = new int[size * size];
            for (int py = 0; py < ph; py++)
                for (int px = 0; px < pw; px++) {
                    int i = py * pw + px;
                    int al = Math.round(clamp(a[i]) * 255f);
                    if (al == 0) continue;
                    out[py * size + px] = al << 24 | Math.round(clamp(r[i]) * 255f) << 16 | Math.round(clamp(gr[i]) * 255f) << 8 | Math.round(clamp(b[i]) * 255f);
                }
            return out;
        }

        // ---- форма окна и кромка ----

        interface Edge { void at(int i, float x, float y, float d, float nx, float ny); }

        /** kind: 0 — скругление r, 1 — срезанные углы r, 2 — сверху скругление r, снизу прямые. */
        void finish(int kind, float rad, Edge edge) {
            float hw = W / 2f, hh = H / 2f;
            for (int py = 0; py < ph; py++) {
                float y = gy(py);
                for (int px = 0; px < pw; px++) {
                    float x = gx(px);
                    float dx = Math.abs(x - hw), dy = Math.abs(y - hh);
                    float sd;
                    if (kind == 1) {
                        float box = Math.max(dx - hw, dy - hh);
                        float cut = (dx + dy - (hw + hh - rad)) * 0.7071f;
                        sd = Math.max(box, cut);
                    } else {
                        float rr = kind == 2 && y > hh ? 0f : rad;
                        rr = Math.min(rr, Math.min(hw, hh));
                        float qx = dx - (hw - rr), qy = dy - (hh - rr);
                        sd = (float) Math.hypot(Math.max(qx, 0), Math.max(qy, 0)) + Math.min(Math.max(qx, qy), 0) - rr;
                    }
                    int i = py * pw + px;
                    float cov = cover(-sd);
                    if (cov <= 0f) { a[i] = 0; continue; }
                    float d = -sd;
                    if (edge != null && d < 16f) {
                        float l = x, rgt = W - x, t = y, bt = H - y;
                        float m = Math.min(Math.min(l, rgt), Math.min(t, bt));
                        float nx = m == l ? -1 : m == rgt ? 1 : 0, ny = m == t ? -1 : m == bt ? 1 : 0;
                        if (nx != 0 && ny != 0) ny = 0;
                        edge.at(i, x, y, d, nx, ny);
                    }
                    a[i] *= cov;
                }
            }
        }

        /** Обычная кромка: светлая линия внутри по краю, сверху ярче. */
        Edge rim(int rgb, float al) {
            return (i, x, y, d, nx, ny) -> {
                float k = ny < 0 ? 1f : ny > 0 ? 0.45f : 0.7f;
                if (d < 1f) over(i, rgb, al * k);
                else if (d < 2f) over(i, rgb, al * k * 0.3f);
            };
        }

        // ---------------------------------------------------------------- сцены

        static int[] paint(Style s, int w, int h, float f, int radius, int accent, boolean hud, int size) {
            Scene p = new Scene(w, h, f, size);
            Random rnd = new Random(s.ordinal() * 7919L + w * 31L + h);
            if (s == Style.CYBER) p.cyber(rnd, hud, accent);
            else p.grad(new float[]{0, 1}, new int[]{0x111115, 0x111115}, 1f);
            return p.pixels();
        }

        float m() { return Math.min(W, H); }

        /** Киберпанк: тёмная панель со срезанными углами, сетка, развёртка, полосы-предупреждения и неон по кромке. */
        void cyber(Random rnd, boolean hud, int accent) {
            grad(new float[]{0, 1}, new int[]{0x07070D, 0x0E0B1A}, 1f);
            float cell = hud ? 8 : 12;
            for (int py = 0; py < ph; py++) {
                float y = gy(py);
                boolean hl = (y % cell) < 1f / f + 0.01f, big = (y % (cell * 4)) < 1f / f + 0.01f;
                for (int px = 0; px < pw; px++) {
                    float x = gx(px);
                    boolean vl = (x % cell) < 1f / f + 0.01f, vbig = (x % (cell * 4)) < 1f / f + 0.01f;
                    int i = py * pw + px;
                    if (hl || vl) over(i, 0x00F0FF, big || vbig ? 0.17f : 0.075f);
                    if (py % 2 == 0) over(i, 0x000000, 0.18f);
                }
            }
            glow(W * 0.85f, H * 0.1f, m() * 0.7f, 0xFF2A6D, 0.16f);
            glow(W * 0.1f, H * 0.95f, m() * 0.6f, 0x00F0FF, 0.12f);
            if (!hud) {
                float sx = W - 120, sy = H - 9;
                for (int k = 0; k < 14; k++) {
                    float x0 = sx + k * 7;
                    tri(x0, sy + 6, x0 + 3.5f, sy, x0 + 7, sy, accent, 0.85f);
                    tri(x0, sy + 6, x0 + 7, sy, x0 + 3.5f, sy + 6, accent, 0.85f);
                }
                for (int k = 0; k < 18; k++) {
                    float bw = 0.6f + rnd.nextFloat() * 1.6f;
                    rect(W - 70 + k * 3.2f, 6, bw, 6, 0xFFFFFF, 0.45f);
                }
                for (int k = 0; k < 9; k++) {
                    boolean left = rnd.nextBoolean();
                    float gx = left ? 3 + rnd.nextFloat() * 30 : W - 33 + rnd.nextFloat() * 30;
                    rect(gx, H * (0.2f + rnd.nextFloat() * 0.6f), 2 + rnd.nextFloat() * 18, 1 + rnd.nextFloat() * 2,
                            rnd.nextBoolean() ? 0xFF2A6D : 0x00F0FF, 0.45f);
                }
            }
            if (!hud) {
                tri(W * 0.62f, H, W * 0.7f, H, W, H * 0.45f, 0xFF2A6D, 0.08f);
                tri(W * 0.7f, H, W, H * 0.45f, W, H * 0.52f, 0xFF2A6D, 0.08f);
                line(W * 0.66f, H, W, H * 0.48f, 1f, 0xFF2A6D, 0.5f);
            }
            float cut = hud ? 6 : 10;
            finish(1, cut, (i, x, y, d, nx, ny) -> {
                if (d < 1.3f) over(i, accent, 1f);
                else if (d < 5f) over(i, accent, 0.22f * (1f - d / 5f));
            });
            float L = hud ? 8 : 16;
            line(2, cut + 4, 2, cut + 4 + L, 1.4f, 0x00F0FF, 0.9f);
            line(W - 2, H - cut - 4, W - 2, H - cut - 4 - L, 1.4f, 0x00F0FF, 0.9f);
        }

    }

    // ------------------------------------------------------------------------------------------------------------

    static float clamp(float v) { return v < 0 ? 0 : v > 1 ? 1 : v; }

    static float len(float x, float y) { return Math.max(1e-4f, (float) Math.sqrt(x * x + y * y)); }

    static float min3(float a, float b, float c) { return Math.min(a, Math.min(b, c)); }

    static float max3(float a, float b, float c) { return Math.max(a, Math.max(b, c)); }

    static float hash(long v) {
        v ^= v >>> 33; v *= 0xff51afd7ed558ccdL; v ^= v >>> 33; v *= 0xc4ceb9fe1a85ec53L; v ^= v >>> 33;
        return (v & 0xFFFFFF) / (float) 0x1000000;
    }

    static int lerp(int from, int to, float t) {
        t = clamp(t);
        int r = Math.round(((from >> 16) & 255) + (((to >> 16) & 255) - ((from >> 16) & 255)) * t);
        int g = Math.round(((from >> 8) & 255) + (((to >> 8) & 255) - ((from >> 8) & 255)) * t);
        int b = Math.round((from & 255) + ((to & 255) - (from & 255)) * t);
        return r << 16 | g << 8 | b;
    }

    static int sample(float[] at, int[] col, float t) {
        if (t <= at[0]) return col[0];
        for (int k = 1; k < at.length; k++)
            if (t <= at[k]) return lerp(col[k - 1], col[k], (t - at[k - 1]) / Math.max(1e-4f, at[k] - at[k - 1]));
        return col[col.length - 1];
    }
}
