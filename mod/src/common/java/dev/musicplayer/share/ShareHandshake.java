package dev.musicplayer.share;

/** Login gates can drop play packets even after the server advertises the channel. */
final class ShareHandshake {
    private static final long SECOND = 1_000_000_000L;
    private long next, delay;
    private int rgb;
    private boolean visible, ready;

    boolean ready() { return ready; }

    void reset() {
        ready = false;
        delay = 0;
    }

    void acknowledge() { ready = true; }

    void tick(long now, boolean show, int color) {
        if (ready && visible == show && rgb == color) return;
        if (!ready && delay != 0 && now - next < 0) return;
        // Store the deadline before sending, including for a synchronous LAN reply.
        delay = delay == 0 ? SECOND : Math.min(8 * SECOND, delay * 2);
        next = now + delay;
        visible = show;
        rgb = color;
        if (!ShareNet.send(ShareProto.hello(show, color))) ready = false;
    }
}
