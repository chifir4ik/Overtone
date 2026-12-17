package dev.musicplayer.ui;

import dev.musicplayer.Env;
import dev.musicplayer.MusicPlayerMod;
import dev.musicplayer.compat.Canvas;
import dev.musicplayer.compat.Tex;
import dev.musicplayer.compat.Textures;
import dev.musicplayer.config.HudConfig;
import dev.musicplayer.config.PlayerConfig;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.stream.ImageInputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Своя картинка на фоне окон и виджетов (PNG, JPG или анимированный GIF). Файл копируется в папку настроек,
 * декодируется один раз в фоне; цвета интерфейса берутся из самой картинки.
 */
public final class CustomBg {
    private CustomBg() {}

    private static final long MAX_BYTES = 40L * 1024 * 1024;
    private static final int MAX_STATIC = 1024, MAX_GIF = 256, MAX_FRAMES = 90;

    private record Decoded(int[][] frames, int[] delays, int w, int h, int size, int base, int accent) {}

    private static volatile Decoded decoded;
    private static String loadedName;
    private static volatile boolean loading;
    private static Tex[] textures;
    private static int uploaded;
    private static int w, h, size, base = 0x202028, accent = 0xA0A8B8;
    private static int[] delays;
    private static long totalMs;

    public static boolean isImage(Path p) {
        String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
        return n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".gif");
    }

    private static Path dir() { return Env.configDir().resolve("musicplayer-bg"); }

    /** Перетащенный файл становится фоном: копируется к нам, стиль переключается на «Своя картинка». */
    public static boolean importFile(Path src) {
        try {
            if (!isImage(src) || !Files.isRegularFile(src) || Files.size(src) > MAX_BYTES) return false;
            String n = src.getFileName().toString().toLowerCase(Locale.ROOT);
            String ext = n.substring(n.lastIndexOf('.'));
            Files.createDirectories(dir());
            String name = "background-" + Long.toString(System.currentTimeMillis(), 36) + ext;
            Files.copy(src, dir().resolve(name), StandardCopyOption.REPLACE_EXISTING);
            PlayerConfig pc = PlayerConfig.get();
            String old = pc.customBg;
            pc.customBg = name;
            pc.style = PlayerConfig.Style.CUSTOM;
            pc.save();
            if (old != null && !old.isEmpty() && !old.equals(name)) {
                try { Files.deleteIfExists(dir().resolve(old)); } catch (Exception ignored) {}
            }
            return true;
        } catch (Exception e) {
            MusicPlayerMod.LOGGER.warn("Failed to import background image", e);
            return false;
        }
    }

    /** Своя картинка выбрана (файл задан в настройках). */
    public static boolean has() {
        String n = PlayerConfig.get().customBg;
        return n != null && !n.isEmpty();
    }

    /** Убрать свою картинку: файл удаляется, стиль возвращается к классике, акцент — к прежнему. */
    public static void clear() {
        PlayerConfig pc = PlayerConfig.get();
        String old = pc.customBg;
        pc.customBg = "";
        if (pc.style == PlayerConfig.Style.CUSTOM) pc.style = PlayerConfig.Style.CLASSIC;
        pc.save();
        loadedName = null;
        decoded = null;
        release();
        if (old != null && !old.isEmpty()) {
            try { Files.deleteIfExists(dir().resolve(old)); } catch (Exception ignored) {}
        }
    }

    /** Картинка готова к рисованию. Заодно запускает загрузку и выгружает кадры в видеопамять. */
    public static boolean ready() {
        String want = PlayerConfig.get().customBg;
        if (want == null || want.isEmpty()) return false;
        if (!want.equals(loadedName)) start(want);
        Decoded d = decoded;
        if (d != null && textures == null) {
            release();
            textures = new Tex[d.frames.length];
            uploaded = 0;
            w = d.w; h = d.h; size = d.size; base = d.base; accent = d.accent; delays = d.delays;
            totalMs = 0;
            for (int ms : delays) totalMs += ms;
            applyAccent(d.accent);
        }
        if (d != null && textures != null && uploaded < textures.length) {
            // по несколько кадров за кадр игры, чтобы большая гифка не подвешивала окно
            for (int i = 0; i < 4 && uploaded < textures.length; i++, uploaded++)
                textures[uploaded] = Textures.upload("custombg/" + uploaded, d.frames[uploaded], d.size);
            if (uploaded == textures.length) decoded = null;
        }
        return textures != null && uploaded > 0 && textures[0] != null;
    }

    public static int base() { return base; }

    public static int accent() { return accent; }

    private static void applyAccent(int a) {
        PlayerConfig pc = PlayerConfig.get();
        HudConfig c = HudConfig.get();
        if (pc.style != PlayerConfig.Style.CUSTOM || (pc.syncAccent && c.customAccent == a)) return;
        pc.syncAccent = true;
        c.customAccent = a;
        pc.save();
        c.save();
    }

    private static void release() {
        if (textures != null) for (Tex t : textures) Textures.release(t);
        textures = null;
        uploaded = 0;
    }

    private static void start(String name) {
        loadedName = name;
        release();
        decoded = null;
        if (loading) return;
        loading = true;
        Thread t = new Thread(() -> {
            try {
                Path f = dir().resolve(name).normalize();
                if (f.startsWith(dir()) && Files.isRegularFile(f) && Files.size(f) <= MAX_BYTES) {
                    Decoded d = name.endsWith(".gif") ? decodeGif(f) : decodeStatic(f);
                    if (d != null && name.equals(loadedName)) decoded = d;
                }
            } catch (Throwable e) {
                MusicPlayerMod.LOGGER.warn("Failed to load background image {}", name, e);
            } finally {
                loading = false;
            }
        }, "Overtone background");
        t.setDaemon(true);
        t.start();
    }

    /** Рисует картинку «на заполнение» прямоугольника (лишнее по краям обрезается). */
    public static boolean draw(Canvas g, int x, int y, int bw, int bh, int alpha) {
        return drawShaped(g, x, y, bw, bh, alpha, row -> 0, row -> 0);
    }

    /** То же в скруглённом прямоугольнике (форма как у {@link Shapes#fill}): для «острова», кассеты, подсказки. */
    public static boolean drawRounded(Canvas g, int x, int y, int bw, int bh, int r, int alpha) {
        int rr = Math.max(0, Math.min(r, Math.min(bw, bh) / 2));
        java.util.function.IntUnaryOperator in = row -> Shapes.inset(rr, row, bh);
        return drawShaped(g, x, y, bw, bh, alpha, in, in);
    }

    /** То же в прямоугольнике со срезанными углами слева сверху и справа снизу (как {@link Shapes#chamfer}). */
    public static boolean drawChamfer(Canvas g, int x, int y, int bw, int bh, int cut, int alpha) {
        int c = Math.max(0, Math.min(cut, Math.min(bw, bh) / 2));
        return drawShaped(g, x, y, bw, bh, alpha, row -> row < c ? c - row : 0, row -> row >= bh - c ? row - (bh - c) + 1 : 0);
    }

    /**
     * Картинка «на заполнение», у каждой строки свои отступы слева и справа. Строки с одинаковыми отступами
     * рисуются одной полосой, поэтому у фигуры со скруглением это пара десятков блитов, а не по одному на строку.
     */
    private static boolean drawShaped(Canvas g, int x, int y, int bw, int bh, int alpha,
                                      java.util.function.IntUnaryOperator left, java.util.function.IntUnaryOperator right) {
        if (!ready() || bw <= 0 || bh <= 0) return false;
        int frame = 0;
        if (textures.length > 1 && totalMs > 0) {
            long t = System.currentTimeMillis() % totalMs;
            for (int i = 0; i < uploaded; i++) { t -= delays[i]; if (t < 0) { frame = i; break; } }
        }
        Tex tex = textures[Math.min(frame, uploaded - 1)];
        if (tex == null) return false;
        float s = Math.max(bw / (float) w, bh / (float) h);
        int uw = Math.max(1, Math.round(bw / s)), vh = Math.max(1, Math.round(bh / s));
        int u0 = (w - uw) / 2, v0 = (h - vh) / 2, tint = PlayerTheme.argb(0xFFFFFF, alpha);
        int row = 0;
        while (row < bh) {
            int l = left.applyAsInt(row), r = right.applyAsInt(row), end = row + 1;
            while (end < bh && left.applyAsInt(end) == l && right.applyAsInt(end) == r) end++;
            int sw = bw - l - r;
            if (sw > 0) {
                int u = u0 + Math.round(l / s), v = v0 + Math.round(row / s);
                int su = Math.max(1, Math.round(sw / s)), sv = Math.max(1, Math.round((end - row) / s));
                g.blit(tex, x + l, y + row, sw, end - row, u, v, su, sv, size, tint);
            }
            row = end;
        }
        return true;
    }

    // ---------------------------------------------------------------------------------------------- декодирование

    private static Decoded decodeStatic(Path f) throws Exception {
        BufferedImage src = ImageIO.read(f.toFile());
        if (src == null) return null;
        BufferedImage img = fit(src, MAX_STATIC);
        int s = pow2(Math.max(img.getWidth(), img.getHeight()));
        int[] px = pixels(img, s);
        int[] pal = palette(img);
        return new Decoded(new int[][]{px}, new int[]{1000}, img.getWidth(), img.getHeight(), s, pal[0], pal[1]);
    }

    private static Decoded decodeGif(Path f) throws Exception {
        try (ImageInputStream in = ImageIO.createImageInputStream(f.toFile())) {
            var it = ImageIO.getImageReadersByFormatName("gif");
            if (!it.hasNext()) return decodeStatic(f);
            ImageReader r = it.next();
            r.setInput(in, false);
            int n = Math.min(MAX_FRAMES, r.getNumImages(true));
            if (n <= 0) return null;
            int sw = 0, sh = 0;
            IIOMetadata sm = r.getStreamMetadata();
            if (sm != null) {
                Node lsd = child(sm.getAsTree("javax_imageio_gif_stream_1.0"), "LogicalScreenDescriptor");
                sw = attr(lsd, "logicalScreenWidth");
                sh = attr(lsd, "logicalScreenHeight");
            }
            BufferedImage first = r.read(0);
            if (sw <= 0 || sh <= 0) { sw = first.getWidth(); sh = first.getHeight(); }
            BufferedImage canvas = new BufferedImage(sw, sh, BufferedImage.TYPE_INT_ARGB);
            Graphics2D cg = canvas.createGraphics();
            List<int[]> frames = new ArrayList<>();
            List<Integer> delays = new ArrayList<>();
            int outW = 0, outH = 0, s = 0;
            int[] pal = null;
            for (int i = 0; i < n; i++) {
                BufferedImage fr = i == 0 ? first : r.read(i);
                Node meta = r.getImageMetadata(i).getAsTree("javax_imageio_gif_image_1.0");
                Node desc = child(meta, "ImageDescriptor"), gce = child(meta, "GraphicControlExtension");
                int fx = attr(desc, "imageLeftPosition"), fy = attr(desc, "imageTopPosition");
                int delay = Math.max(20, attr(gce, "delayTime") * 10);
                String disposal = gce == null ? "" : String.valueOf(gce.getAttributes().getNamedItem("disposalMethod").getNodeValue());
                BufferedImage before = disposal.equals("restoreToPrevious") ? copy(canvas) : null;
                cg.drawImage(fr, fx, fy, null);
                BufferedImage small = fit(canvas, MAX_GIF);
                if (s == 0) { outW = small.getWidth(); outH = small.getHeight(); s = pow2(Math.max(outW, outH)); pal = palette(small); }
                frames.add(pixels(small, s));
                delays.add(delay);
                if (disposal.equals("restoreToBackgroundColor")) {
                    cg.setComposite(java.awt.AlphaComposite.Clear);
                    cg.fillRect(fx, fy, fr.getWidth(), fr.getHeight());
                    cg.setComposite(java.awt.AlphaComposite.SrcOver);
                } else if (before != null) {
                    cg.setComposite(java.awt.AlphaComposite.Src);
                    cg.drawImage(before, 0, 0, null);
                    cg.setComposite(java.awt.AlphaComposite.SrcOver);
                }
            }
            cg.dispose();
            r.dispose();
            int[] d = new int[delays.size()];
            for (int i = 0; i < d.length; i++) d[i] = delays.get(i);
            return new Decoded(frames.toArray(new int[0][]), d, outW, outH, s, pal[0], pal[1]);
        }
    }

    private static Node child(Node n, String name) {
        if (n == null) return null;
        for (Node c = n.getFirstChild(); c != null; c = c.getNextSibling()) if (name.equals(c.getNodeName())) return c;
        return null;
    }

    private static int attr(Node n, String name) {
        if (n == null) return 0;
        NamedNodeMap m = n.getAttributes();
        Node a = m == null ? null : m.getNamedItem(name);
        try { return a == null ? 0 : Integer.parseInt(a.getNodeValue()); } catch (NumberFormatException e) { return 0; }
    }

    private static BufferedImage copy(BufferedImage b) {
        BufferedImage c = new BufferedImage(b.getWidth(), b.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = c.createGraphics();
        g.drawImage(b, 0, 0, null);
        g.dispose();
        return c;
    }

    private static int pow2(int v) { int s = 1; while (s < v) s <<= 1; return s; }

    private static BufferedImage fit(BufferedImage src, int max) {
        int sw = src.getWidth(), sh = src.getHeight();
        float k = Math.min(1f, max / (float) Math.max(sw, sh));
        int nw = Math.max(1, Math.round(sw * k)), nh = Math.max(1, Math.round(sh * k));
        BufferedImage out = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(src, 0, 0, nw, nh, null);
        g.dispose();
        return out;
    }

    private static int[] pixels(BufferedImage img, int s) {
        int[] px = new int[s * s];
        int iw = img.getWidth(), ih = img.getHeight();
        int[] row = img.getRGB(0, 0, iw, ih, null, 0, iw);
        for (int y = 0; y < ih; y++) System.arraycopy(row, y * iw, px, y * s, iw);
        return px;
    }

    /**
     * Цвета из картинки: [0] — средний (из него фон панелей), [1] — акцент: самый «весомый» насыщенный оттенок,
     * доведённый до яркого. Серая картинка даёт спокойный серо-голубой акцент.
     */
    static int[] palette(BufferedImage img) {
        int iw = img.getWidth(), ih = img.getHeight(), step = Math.max(1, Math.max(iw, ih) / 96);
        long r = 0, g = 0, b = 0, n = 0;
        float[] weight = new float[24];
        float[][] sum = new float[24][3];
        float[] hsb = new float[3];
        for (int y = 0; y < ih; y += step)
            for (int x = 0; x < iw; x += step) {
                int c = img.getRGB(x, y);
                if ((c >>> 24) < 128) continue;
                int cr = (c >> 16) & 255, cg = (c >> 8) & 255, cb = c & 255;
                r += cr; g += cg; b += cb; n++;
                java.awt.Color.RGBtoHSB(cr, cg, cb, hsb);
                if (hsb[1] < 0.3f || hsb[2] < 0.3f) continue;
                int bin = Math.min(23, (int) (hsb[0] * 24));
                float wgt = hsb[1] * hsb[2] * hsb[2];
                weight[bin] += wgt;
                sum[bin][0] += hsb[0] * wgt; sum[bin][1] += hsb[1] * wgt; sum[bin][2] += hsb[2] * wgt;
            }
        int avg = n == 0 ? 0x303038 : (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
        int best = -1;
        for (int i = 0; i < 24; i++) if (weight[i] > 0 && (best < 0 || weight[i] > weight[best])) best = i;
        int acc = 0xA0A8B8;
        if (best >= 0 && weight[best] > n * 0.01f) {
            float wt = weight[best];
            float hh = sum[best][0] / wt, ss = Math.max(0.55f, sum[best][1] / wt), vv = Math.max(0.85f, sum[best][2] / wt);
            acc = java.awt.Color.HSBtoRGB(hh, Math.min(1f, ss), Math.min(1f, vv)) & 0xFFFFFF;
        }
        return new int[]{avg, acc};
    }
}
