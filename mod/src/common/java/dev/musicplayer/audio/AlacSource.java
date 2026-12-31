package dev.musicplayer.audio;

import dev.musicplayer.util.T;
import javax.sound.sampled.AudioFormat;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

/** Decodes one independent Apple Lossless packet at a time into the player's signed 16-bit PCM. */
final class AlacSource implements StreamPlayer.Source {
    private final Mp4Audio stream;
    private final int rate, channels, depth, packetSize, initial, factor, maxK;
    private final int[][] samples, low;
    private final byte[] pcm;
    private final AudioFormat format;
    private int frame, cursor, end;

    AlacSource(Mp4Audio stream, long ms) throws IOException {
        this.stream = stream;
        // ALACSpecificConfig, big endian. See Apple's ALACMagicCookieDescription.txt.
        ByteBuffer config = ByteBuffer.wrap(stream.decoderConfig());
        packetSize = config.getInt();
        int version = config.get() & 255;
        depth = config.get() & 255;
        factor = config.get() & 255;
        initial = config.get() & 255;
        maxK = config.get() & 255;
        channels = config.get() & 255;
        rate = config.getInt(20);
        if (packetSize < 1 || packetSize > 65536 || version != 0 || channels < 1 || channels > 2
                || rate < 8000 || rate > 384000 || maxK < 1 || maxK > 16
                || (depth != 16 && depth != 20 && depth != 24 && depth != 32)) throw invalid();
        samples = new int[channels][packetSize];
        low = new int[channels][packetSize];
        pcm = new byte[packetSize * channels * 2];
        format = new AudioFormat(rate, 16, channels, true, false);
        frame = stream.indexAt(ms);
        long skip = Math.clamp(ms, 0L, stream.durationMs()) * rate / 1000 - stream.sampleStart(frame, rate);
        decode();
        cursor = (int) Math.clamp(skip, 0L, end / (channels * 2)) * channels * 2;
    }

    @Override public AudioFormat format() { return format; }
    @Override public void close() {}
    @Override public int read(byte[] output) throws IOException {
        if (cursor == end) {
            if (frame == stream.count()) return -1;
            decode();
        }
        int n = Math.min(output.length, end - cursor);
        System.arraycopy(pcm, cursor, output, 0, n);
        cursor += n;
        return n;
    }

    private static IOException invalid() { return new IOException(T.get("err.alac")); }

    private void decode() throws IOException {
        Bits bits = new Bits(stream.frame(frame++));
        int element = bits.take(3);
        if (element != channels - 1) throw invalid();
        bits.take(16); // instance and reserved fields
        boolean partial = bits.take(1) != 0;
        int extra = bits.take(2) * 8;
        boolean raw = bits.take(1) != 0;
        int n = partial ? bits.take(32) : packetSize;
        if (n < 1 || n > packetSize) throw invalid();
        if (raw) {
            for (int i = 0; i < n; i++)
                for (int c = 0; c < channels; c++) samples[c][i] = bits.signed(depth);
        } else {
            int width = depth - extra + channels - 1;
            int shift = bits.take(8), weight = bits.take(8);
            if (extra >= depth || width > 32 || shift > 31) throw invalid();
            Predictor[] filters = new Predictor[channels];
            for (int c = 0; c < channels; c++) filters[c] = new Predictor(bits);
            if (extra != 0) {
                for (int i = 0; i < n; i++)
                    for (int c = 0; c < channels; c++) low[c][i] = bits.take(extra);
            }
            for (int c = 0; c < channels; c++) {
                residuals(bits, samples[c], n, width, filters[c].rice * factor / 4);
                filters[c].restore(samples[c], n, width);
            }
            if (channels == 2 && weight != 0) {
                for (int i = 0; i < n; i++) {
                    int difference = samples[1][i];
                    int right = samples[0][i] - (int) (((long) difference * weight) >> shift);
                    samples[0][i] = right + difference;
                    samples[1][i] = right;
                }
            }
            if (extra != 0) {
                for (int c = 0; c < channels; c++)
                    for (int i = 0; i < n; i++) samples[c][i] = (samples[c][i] << extra) | low[c][i];
            }
        }
        end = cursor = 0;
        for (int i = 0; i < n; i++) {
            for (int c = 0; c < channels; c++) {
                int value = samples[c][i] >> (depth - 16);
                pcm[end++] = (byte) value;
                pcm[end++] = (byte) (value >> 8);
            }
        }
    }

    private void residuals(Bits bits, int[] values, int n, int width, int adapt) throws IOException {
        int history = initial, bias = 0;
        for (int i = 0; i < n; ) {
            int k = 31 - Integer.numberOfLeadingZeros(3 + (history >>> 9));
            int code = bits.scalar(Math.min(k, maxK), width) + bias;
            values[i++] = (code >>> 1) ^ -(code & 1);
            bias = 0;
            if (Integer.compareUnsigned(code, 65535) > 0) history = 65535;
            else history += code * adapt - ((history * adapt) >>> 9);
            if (history < 128 && i < n) {
                int runK = Integer.numberOfLeadingZeros(history) - 24 + ((history + 16) >>> 6);
                int zeros = bits.scalar(Math.min(maxK, runK), 16);
                if (zeros > n - i) throw invalid();
                Arrays.fill(values, i, i + zeros, 0);
                i += zeros;
                if (zeros < 65535) bias = 1;
                history = 0;
            }
        }
    }

    private static final class Predictor {
        final int mode, quant, rice;
        final short[] taps;

        Predictor(Bits bits) throws IOException {
            mode = bits.take(4);
            quant = bits.take(4);
            rice = bits.take(3);
            taps = new short[bits.take(5)];
            for (int i = 0; i < taps.length; i++) taps[i] = (short) bits.take(16);
            if (mode != 0 && mode != 15) throw invalid();
        }

        void restore(int[] a, int n, int width) throws IOException {
            int order = taps.length, padding = 32 - width;
            if (mode == 15) integrate(a, n, padding);
            if (order == 0) return;
            if (order == 31) { integrate(a, n, padding); return; }
            if (quant == 0) throw invalid();
            integrate(a, Math.min(n, order + 1), padding);
            for (int i = order + 1; i < n; i++) {
                int base = a[i - order - 1], residual = a[i];
                long sum = 1L << (quant - 1);
                for (int j = 0; j < order; j++) sum += (long) taps[j] * (a[i - 1 - j] - base);
                int value = base + residual + (int) (sum >> quant);
                a[i] = (value << padding) >> padding;
                int direction = Integer.signum(residual);
                for (int j = order - 1; j >= 0 && Integer.signum(residual) == direction && residual != 0; j--) {
                    int distance = a[i - 1 - j] - base;
                    taps[j] += (short) (Integer.signum(distance) * direction);
                    residual -= ((direction * Math.abs(distance)) >> quant) * (order - j);
                }
            }
        }

        private static void integrate(int[] a, int count, int padding) {
            for (int i = 1; i < count; i++) a[i] = ((a[i] + a[i-1]) << padding) >> padding;
        }
    }

    private static final class Bits {
        final byte[] packet;
        int at;
        Bits(byte[] packet) { this.packet = packet; }
        int take(int n) throws IOException {
            if (at + n > packet.length * 8L) throw invalid();
            int word = 0;
            while (n > 0) {
                int remaining = 8 - (at & 7);
                int used = Math.min(n, remaining);
                int part = (packet[at >>> 3] >>> (remaining - used)) & ((1 << used) - 1);
                word = (word << used) | part;
                n -= used;
                at += used;
            }
            return word;
        }
        int signed(int width) throws IOException { return (take(width) << (32-width)) >> (32-width); }
        int scalar(int k, int width) throws IOException {
            int prefix = 0;
            while (prefix < 9 && take(1) != 0) prefix++;
            if (prefix == 9) return take(width);
            if (k == 1) return prefix;
            int suffix = take(k);
            if (suffix < 2) at--;
            return prefix * ((1 << k) - 1) + Math.max(0, suffix - 1);
        }
    }
}
