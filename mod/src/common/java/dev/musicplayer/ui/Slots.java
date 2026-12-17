package dev.musicplayer.ui;

import dev.musicplayer.compat.Canvas;
import dev.musicplayer.controller.PlayerController;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Однорукий бандит стиля «Казино»: табло над окном с тремя барабанами и рычагом. Клик по табло или рычагу крутит
 * барабаны, они встают по очереди; три одинаковых — джекпот: лампочки сходят с ума, сыплются монеты, а плеер ставит
 * случайный бэнгер ({@link PlayerController#playJackpot()}).
 */
final class Slots {
    /** Окошки барабанов на casino_board.png и ячейка ленты slots.png. */
    private static final int REEL_X = 9, REEL_DX = 40, REEL_Y = 7, CELL_W = 34, CELL_H = 26, SYMBOLS = 4;
    private static final long SPIN_MS = 900, STOP_GAP_MS = 420, SETTLE_MS = 160, WIN_MS = 3200;

    private static long spinAt;
    private static final int[] result = {0, 1, 2};
    private static boolean settled = true;
    private static long winAt;
    /** Где табло нарисовано в последний раз (для клика и снега); время — чтобы не ловить клики по старому месту. */
    private static int bx, by, bw, bh, winTop;
    private static long drawnAt;

    private Slots() {}

    static boolean winning() { return winAt != 0 && System.currentTimeMillis() - winAt < WIN_MS; }

    private static boolean fresh() { return System.currentTimeMillis() - drawnAt < 250; }

    /** Попадание по табло или рычагу. */
    static boolean hit(int mx, int my) {
        return fresh() && PlayerTheme.current().style == dev.musicplayer.config.PlayerConfig.Style.CASINO
                && mx >= bx && mx < bx + bw + 12 && my >= by && my < by + bh - 7;
    }

    static void spin() {
        if (!settled) return;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int i = 0; i < 3; i++) result[i] = r.nextInt(SYMBOLS);
        spinAt = System.currentTimeMillis();
        settled = false;
        winAt = 0;
    }

    /**
     * Полка для снега: {x0, x1, подъём над верхом окна}. Снег ложится на табло, а не на кромку окна под ним.
     * null — табло сейчас нет.
     */
    static int[] shelf() {
        if (!fresh() || PlayerTheme.current().style != dev.musicplayer.config.PlayerConfig.Style.CASINO) return null;
        return new int[]{bx, bx + bw, winTop - by};
    }

    /** Табло, барабаны и рычаг над окном; рисуется вместе с окном, под его содержимым. */
    static void draw(Canvas g, int x, int y, int w, int accent, int tick) {
        Skin.Img board = Skin.img("casino_board", accent);
        if (board == null || w <= board.w() + 40) return;
        int sx = x + (w - board.w()) / 2, sy = Math.max(0, y - board.h() + 7);
        bx = sx; by = sy; bw = board.w(); bh = board.h(); winTop = y; drawnAt = System.currentTimeMillis();
        Skin.sprite(g, board, sx, sy, 1, 0xFFFFFFFF);

        long now = System.currentTimeMillis(), t = now - spinAt;
        Skin.Img strip = Skin.img("slots", accent);
        if (strip != null) {
            int total = CELL_H * SYMBOLS;
            for (int i = 0; i < 3; i++) {
                long stopAt = SPIN_MS + i * STOP_GAP_MS;
                int off;
                if (settled || t >= stopAt + SETTLE_MS) off = result[i] * CELL_H;
                else if (t >= stopAt) off = result[i] * CELL_H - Math.round(7f * (1f - (t - stopAt) / (float) SETTLE_MS)); // качнулся и встал
                else off = (int) ((t * 0.45f) + i * 37);
                off = Math.floorMod(off, total);
                reel(g, strip, sx + REEL_X + i * REEL_DX, sy + REEL_Y, off, total);
            }
            if (!settled && t >= SPIN_MS + 2 * STOP_GAP_MS + SETTLE_MS) {
                settled = true;
                if (result[0] == result[1] && result[1] == result[2]) {
                    winAt = now;
                    PlayerController.I.playJackpot();
                }
            }
        }

        // лампочки табло: на джекпоте мигают все разом
        boolean win = winning();
        boolean flash = win ? (now / 90) % 2 == 0 : (tick / 3) % 2 == 0;
        for (int k = 0; k < 6; k++) {
            int lx = sx + 8 + k * (board.w() - 18) / 5;
            boolean on = win ? flash : ((k + tick) % 2 == 0) == flash;
            g.fill(lx, sy + 1, lx + 2, sy + 3, on ? 0xFFFFFFFF : 0xFFFFC000);
        }
        lever(g, sx + board.w() + 1, sy + 4, !settled && t < 320);
    }

    /** Окошко барабана: лента прокручивается, на стыке берётся её начало. */
    private static void reel(Canvas g, Skin.Img strip, int x, int y, int off, int total) {
        int h1 = Math.min(CELL_H, total - off);
        g.blit(strip.tex(), x, y, CELL_W, h1, 0, off, CELL_W, h1, strip.size(), 0xFFFFFFFF);
        if (h1 < CELL_H) g.blit(strip.tex(), x, y + h1, CELL_W, CELL_H - h1, 0, 0, CELL_W, CELL_H - h1, strip.size(), 0xFFFFFFFF);
        // затенение сверху и снизу: барабан круглый
        g.fill(x, y, x + CELL_W, y + 2, 0x40000000);
        g.fill(x, y + CELL_H - 2, x + CELL_W, y + CELL_H, 0x40000000);
    }

    /** Рычаг справа от табло: красный шар на хромированной ручке; при броске опущен. */
    private static void lever(Canvas g, int x, int y, boolean pulled) {
        g.fill(x, y + 14, x + 4, y + 26, 0xFF161210);          // крепление
        g.fill(x + 1, y + 15, x + 3, y + 25, 0xFF8A8A96);
        int top = pulled ? y + 20 : y + 2;
        int stickTop = Math.min(top + 4, y + 18), stickBot = y + 18;
        g.fill(x + 5, stickTop, x + 7, stickBot + 1, 0xFF161210);
        g.fill(x + 5, stickTop, x + 6, stickBot, 0xFFD8D8E0);
        g.fill(x + 4, stickBot, x + 7, stickBot + 2, 0xFF161210);
        // шарик 5x5 с бликом
        g.fill(x + 4, top, x + 8, top + 5, 0xFF161210);
        g.fill(x + 3, top + 1, x + 9, top + 4, 0xFF161210);
        g.fill(x + 4, top + 1, x + 8, top + 4, 0xFFE0203A);
        g.fill(x + 5, top + 1, x + 6, top + 2, 0xFFFFB0B8);
    }

    // ---------------------------------------------------------------------------------------------- джекпот

    private static final String[] FONT = {
            // J      A      C      K      P      O      T      !
            "..#", "###", "###", "#.#", "##.", "###", "###", "#",
            "..#", "#.#", "#..", "#.#", "#.#", "#.#", ".#.", "#",
            "..#", "###", "#..", "##.", "##.", "#.#", ".#.", "#",
            "#.#", "#.#", "#..", "#.#", "#..", "#.#", ".#.", ".",
            "###", "#.#", "###", "#.#", "#..", "###", ".#.", "#"};
    private static final String WORD = "JACKPOT!", LETTERS = "JACKPOT!";

    /** Поверх всего окна: надпись над табло и дождь монет. */
    static void overlay(Canvas g, int x, int y, int w, int h) {
        if (!winning() || !fresh()) return;
        long t = System.currentTimeMillis() - winAt;
        // монеты: вылетают из табло веером и падают, золотые квадратики с тёмным краем
        float s = t / 1000f;
        for (int i = 0; i < 28; i++) {
            float vx = (hash(i * 7 + 1) - 0.5f) * 170f, vy = -60f - hash(i * 13 + 5) * 90f;
            float delay = hash(i * 3) * 0.6f, ts = s - delay;
            if (ts < 0) continue;
            int cx = Math.round(bx + bw / 2f + vx * ts), cy = Math.round(by + bh / 2f + vy * ts + 220f * ts * ts);
            if (cy > y + h + 10) continue;
            boolean edge = ((int) (ts * 10) + i) % 4 == 0;   // монета вертится: иногда видна ребром
            int cw = edge ? 1 : 4;
            g.fill(cx - cw / 2 - 1, cy - 1, cx - cw / 2 + cw + 1, cy + 5, 0xFF5A3A00);
            g.fill(cx - cw / 2, cy, cx - cw / 2 + cw, cy + 4, 0xFFF4C430);
            if (!edge) g.fill(cx - 1, cy + 1, cx, cy + 2, 0xFFFFF6D0);
        }
        // надпись пиксельными буквами ×2 над табло, мигает золотым и белым
        int k = 2, gap = 1, width = 0;
        for (int i = 0; i < WORD.length(); i++) width += (glyphW(WORD.charAt(i)) + gap) * k;
        int tx = bx + (bw - width) / 2 + 6, ty = Math.max(1, by - 5 * k - 4);
        int c = (t / 120) % 2 == 0 ? 0xFFFFE070 : 0xFFFFFFFF;
        for (int i = 0; i < WORD.length(); i++) {
            char ch = WORD.charAt(i);
            glyph(g, ch, tx + k, ty + k, k, 0xFF5A1A00);
            glyph(g, ch, tx, ty, k, c);
            tx += (glyphW(ch) + gap) * k;
        }
    }

    private static int glyphW(char ch) { return FONT[LETTERS.indexOf(ch)].length(); }

    private static void glyph(Canvas g, char ch, int x, int y, int k, int c) {
        int col = LETTERS.indexOf(ch);
        if (col < 0) return;
        for (int row = 0; row < 5; row++) {
            String line = FONT[row * LETTERS.length() + col];
            for (int i = 0; i < line.length(); i++) if (line.charAt(i) == '#') g.fill(x + i * k, y + row * k, x + i * k + k, y + row * k + k, c);
        }
    }

    private static float hash(int n) {
        int v = n * 0x27D4EB2D;
        v ^= v >>> 15;
        v *= 0x165667B1;
        v ^= v >>> 13;
        return (v & 0xFFFF) / 65535f;
    }
}
