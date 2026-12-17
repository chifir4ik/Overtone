package dev.musicplayer.viz;

import dev.musicplayer.MusicPlayerMod;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * Слушает то, что играет компьютер (как cava): монитор устройства вывода по умолчанию через PulseAudio/PipeWire.
 * Нужно для Spotify, чей звук через мод не проходит. Пробует {@code parec}, затем {@code pw-record} (на системах
 * с одним PipeWire, где утилит PulseAudio нет). Если инструмент сразу падает, берётся следующий, а когда не
 * сработал ни один — новая попытка через минуту, а не 20 раз в секунду.
 */
public final class SystemCapture {
   private static final int RATE = 48000;
   private static final long RETRY_MS = 60_000, MIN_ALIVE_MS = 3_000;
   private static final boolean LINUX = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux");

   private record Tool(String name, List<String> cmd) {}

   private static final List<Tool> TOOLS = List.of(
         new Tool("parec", List.of("parec", "-d", "@DEFAULT_MONITOR@", "--format=s16le", "--rate=" + RATE, "--channels=2",
               "--latency-msec=20", "--client-name=Overtone")),
         new Tool("pw-record", List.of("pw-record", "-P", "{ stream.capture.sink = true node.name = Overtone }", "--format", "s16",
               "--rate", String.valueOf(RATE), "--channels", "2", "--latency", "20ms", "--raw", "-")));

   private static Process process;
   private static int tool;
   private static long startedAt, retryAt;
   private static volatile long bytes;
   private static boolean warned;

   private SystemCapture() {
   }

   public static boolean available() {
      return LINUX;
   }

   static synchronized void setRunning(boolean on) {
      Spectrum.useSystem(on && LINUX);
      if (!on || !LINUX) {
         if (process != null) {
            process.destroy();
            process = null;
         }
         return;
      }
      if (process != null && process.isAlive()) return;
      if (process != null) died();
      if (System.currentTimeMillis() >= retryAt) start();
   }

   /** Инструмент завершился: если быстро и без звука — он не работает здесь, пробуем следующий. */
   private static void died() {
      Process p = process;
      process = null;
      long lived = System.currentTimeMillis() - startedAt;
      int code = p.isAlive() ? -1 : p.exitValue();
      MusicPlayerMod.LOGGER.warn("Visualizer: {} exited (code {}) after {} ms, {} bytes captured", TOOLS.get(tool).name(), code, lived, bytes);
      if (lived < MIN_ALIVE_MS && bytes == 0) next();
   }

   private static void next() {
      tool++;
      if (tool >= TOOLS.size()) {
         tool = 0;
         retryAt = System.currentTimeMillis() + RETRY_MS;
         if (!warned) {
            warned = true;
            MusicPlayerMod.LOGGER.warn("Visualizer: system audio capture unavailable (tried parec and pw-record); install pulseaudio-utils"
                  + " (or libpulse) or pipewire-bin. Retrying every {} s", RETRY_MS / 1000);
         }
      }
   }

   private static void start() {
      Tool t = TOOLS.get(tool);
      try {
         Process p = new ProcessBuilder(t.cmd()).start();
         process = p;
         startedAt = System.currentTimeMillis();
         bytes = 0;
         Thread pump = new Thread(() -> pump(p, t.name()), "musicplayer-capture");
         pump.setDaemon(true);
         pump.start();
         Thread err = new Thread(() -> logErrors(p, t.name()), "musicplayer-capture-err");
         err.setDaemon(true);
         err.start();
         MusicPlayerMod.LOGGER.info("Visualizer: capturing system audio via {}", t.name());
      } catch (Exception e) {
         MusicPlayerMod.LOGGER.debug("Visualizer: cannot start {}: {}", t.name(), e.getMessage());
         next();
         if (System.currentTimeMillis() >= retryAt && tool != 0) start();
      }
   }

   private static void pump(Process p, String name) {
      byte[] buf = new byte[1920];
      boolean first = true;
      try (InputStream in = p.getInputStream()) {
         // всегда целые 4-байтовые кадры: обрезанное посередине чтение сдвинет все следующие сэмплы на байт и превратит музыку в шум
         while (in.readNBytes(buf, 0, buf.length) == buf.length) {
            bytes += buf.length;
            if (first) {
               first = false;
               MusicPlayerMod.LOGGER.debug("Visualizer: first audio from {}", name);
            }
            Spectrum.feedSystem(buf, buf.length, 2, RATE);
         }
      } catch (Exception ignored) {
      }
   }

   /** Первые строки stderr — в лог: там обычно и написано, почему не работает (нет сервера, нет доступа). */
   private static void logErrors(Process p, String name) {
      try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getErrorStream(), StandardCharsets.UTF_8))) {
         String line;
         int n = 0;
         while ((line = r.readLine()) != null) {
            if (n++ < 5 && !line.isBlank()) MusicPlayerMod.LOGGER.warn("Visualizer: {}: {}", name, line.trim());
         }
      } catch (Exception ignored) {
      }
   }
}
