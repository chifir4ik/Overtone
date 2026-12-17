package dev.musicplayer.provider;

import dev.musicplayer.Env;
import dev.musicplayer.MusicPlayerMod;
import dev.musicplayer.config.PlayerConfig;
import dev.musicplayer.net.SafeHttp;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * yt-dlp для звука YouTube. В мод он не встроен: при каждом запуске игры мод сверяет свой экземпляр с последним
 * релизом на GitHub (yt-dlp/yt-dlp или ночные сборки yt-dlp/yt-dlp-nightly-builds) по файлу SHA2-256SUMS и, если
 * он устарел, скачивает новый и проверяет его хэш. YouTube меняет правила почти каждый день, а yt-dlp успевает за ним.
 * Выключается в настройках («yt-dlp: выкл»), тогда работают только встроенные клиенты.
 */
public final class YtDlp {
    private static final SafeHttp HTTP = new SafeHttp(Set.of("github.com", "githubusercontent.com"), java.time.Duration.ofSeconds(60));
    private static final long MAX_BYTES = 80L << 20;

    public enum Status { OFF, UNSUPPORTED, CHECKING, DOWNLOADING, READY, FAILED }

    private static volatile Status status = Status.OFF;
    private static volatile String version = "";
    private static volatile String error = "";
    private static Thread worker;

    private YtDlp() {}

    public static Status status() { return status; }
    public static String version() { return version; }
    public static String error() { return error; }

    /** Готов ли бинарник (скачан и проверен хотя бы раз; обновление может идти в фоне). */
    public static boolean ready() {
        return PlayerConfig.get().ytDlp != PlayerConfig.YtDlpMode.OFF && asset() != null && Files.isExecutable(binary())
                && status != Status.UNSUPPORTED;
    }

    static Path folder() { return Env.configDir().resolve("overtone-ytdlp"); }

    public static Path binary() {
        String a = asset();
        return folder().resolve(a != null && a.endsWith(".exe") ? "yt-dlp.exe" : "yt-dlp");
    }

    /** Имя файла в релизе для этой системы; null — сборки нет (тогда работают встроенные клиенты). */
    static String asset() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        boolean arm64 = arch.equals("aarch64") || arch.equals("arm64");
        boolean x64 = arch.equals("amd64") || arch.equals("x86_64");
        if (os.contains("win")) return arm64 ? "yt-dlp_arm64.exe" : x64 ? "yt-dlp.exe" : "yt-dlp_x86.exe";
        if (os.contains("mac")) return "yt-dlp_macos";
        if (os.contains("linux")) {
            if (x64) return "yt-dlp_linux";
            if (arm64) return "yt-dlp_linux_aarch64";
        }
        return null;
    }

    private static String repo() {
        return PlayerConfig.get().ytDlp == PlayerConfig.YtDlpMode.STABLE ? "yt-dlp/yt-dlp" : "yt-dlp/yt-dlp-nightly-builds";
    }

    /** Проверка и обновление в фоне; при запуске игры и по кнопке в настройках. */
    public static synchronized void updateAsync() {
        if (PlayerConfig.get().ytDlp == PlayerConfig.YtDlpMode.OFF) { status = Status.OFF; return; }
        if (asset() == null) {
            status = Status.UNSUPPORTED;
            MusicPlayerMod.LOGGER.info("yt-dlp: no build for {} {}, using built-in YouTube clients",
                    System.getProperty("os.name"), System.getProperty("os.arch"));
            return;
        }
        if (worker != null && worker.isAlive()) return;
        worker = new Thread(YtDlp::update, "musicplayer-ytdlp-update");
        worker.setDaemon(true);
        worker.start();
    }

    private static void update() {
        String asset = asset();
        Path bin = binary();
        status = Status.CHECKING;
        error = "";
        try {
            Files.createDirectories(folder());
            installPending(bin);
            String base = "https://github.com/" + repo() + "/releases/latest/download/";
            for (int attempt = 0; attempt < 2; attempt++) {
                String expected = expectedHash(HTTP.get(base + "SHA2-256SUMS", headers()), asset);
                if (expected == null) throw new IOException("no checksum for " + asset + " in SHA2-256SUMS");
                if (Files.isRegularFile(bin) && expected.equalsIgnoreCase(sha256(bin))) {
                    if (!Files.isExecutable(bin)) bin.toFile().setExecutable(true);
                    finish(bin, false);
                    return;
                }
                status = Status.DOWNLOADING;
                Path tmp = folder().resolve(bin.getFileName() + ".download");
                String got = download(base + asset, tmp);
                if (!expected.equalsIgnoreCase(got)) {
                    // между двумя запросами мог выйти новый релиз (ночные сборки — каждый день): сверяем ещё раз
                    Files.deleteIfExists(tmp);
                    MusicPlayerMod.LOGGER.warn("yt-dlp: checksum mismatch for {} (attempt {})", asset, attempt + 1);
                    continue;
                }
                tmp.toFile().setExecutable(true);
                try {
                    Files.move(tmp, bin, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException busy) {
                    // на Windows запущенный exe не заменить: подставим при следующем запуске
                    Files.move(tmp, pending(bin), StandardCopyOption.REPLACE_EXISTING);
                    MusicPlayerMod.LOGGER.info("yt-dlp: update downloaded, will be installed on next start ({})", busy.getMessage());
                    if (Files.isRegularFile(bin)) { finish(bin, false); return; }
                    Files.move(pending(bin), bin, StandardCopyOption.REPLACE_EXISTING);
                }
                finish(bin, true);
                return;
            }
            throw new IOException("checksum mismatch");
        } catch (Exception e) {
            error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            status = Files.isExecutable(bin) ? Status.READY : Status.FAILED;
            if (status == Status.READY) version = runVersion(bin);
            MusicPlayerMod.LOGGER.warn("yt-dlp: update failed ({}){}", error, status == Status.READY ? ", keeping " + version : "");
        }
    }

    private static Path pending(Path bin) { return bin.resolveSibling(bin.getFileName() + ".new"); }

    private static void installPending(Path bin) {
        Path p = pending(bin);
        if (!Files.isRegularFile(p)) return;
        try {
            Files.move(p, bin, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) {
            // всё ещё занят — попробуем в следующий раз
        }
    }

    private static void finish(Path bin, boolean updated) {
        version = runVersion(bin);
        status = Status.READY;
        MusicPlayerMod.LOGGER.info("yt-dlp: {} {} ({})", updated ? "updated to" : "up to date,", version, repo());
    }

    private static Map<String, String> headers() {
        return Map.of("User-Agent", "Overtone-Minecraft-mod", "Accept", "*/*");
    }

    static String expectedHash(String sums, String asset) {
        for (String line : sums.split("\\R")) {
            String[] p = line.trim().split("\\s+");
            if (p.length == 2 && p[1].replaceFirst("^\\*", "").equals(asset) && p[0].matches("[0-9a-fA-F]{64}")) return p[0];
        }
        return null;
    }

    /** Качает файл и сразу считает SHA-256. */
    private static String download(String url, Path to) throws Exception {
        HttpResponse<InputStream> r = HTTP.open("GET", url, headers());
        if (r.statusCode() / 100 != 2) { r.body().close(); throw new IOException("HTTP " + r.statusCode()); }
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        long total = 0;
        try (InputStream in = r.body(); OutputStream out = Files.newOutputStream(to)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) >= 0) {
                total += n;
                if (total > MAX_BYTES) throw new IOException("file is too large");
                md.update(buf, 0, n);
                out.write(buf, 0, n);
            }
        }
        return HexFormat.of().formatHex(md.digest());
    }

    private static String sha256(Path file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) >= 0) md.update(buf, 0, n);
        }
        return HexFormat.of().formatHex(md.digest());
    }

    private static String runVersion(Path bin) {
        try {
            Process p = new ProcessBuilder(bin.toString(), "--version").redirectErrorStream(true).start();
            if (!p.waitFor(60, TimeUnit.SECONDS)) { p.destroyForcibly(); return "?"; }
            String v = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            int nl = v.lastIndexOf('\n');
            return nl >= 0 ? v.substring(nl + 1).trim() : v;
        } catch (Exception e) {
            return "?";
        }
    }

    /**
     * Команда, которая пишет звук ролика в stdout: m4a (itag 140) или другая дорожка AAC, в крайнем случае mp4 со звуком
     * (формат 18). Opus/WebM встроенный декодер не играет, поэтому их не просим. Свой конфиг пользователя yt-dlp не читает.
     */
    static List<String> audioCommand(String videoId) {
        List<String> cmd = new ArrayList<>();
        cmd.add(binary().toString());
        cmd.add("--ignore-config");
        cmd.add("--no-playlist");
        cmd.add("--no-part");
        cmd.add("--no-progress");
        cmd.add("--no-cache-dir");
        cmd.add("--socket-timeout");
        cmd.add("15");
        cmd.add("-f");
        cmd.add("140/bestaudio[ext=m4a]/bestaudio[acodec^=mp4a]/18");
        cmd.add("-o");
        cmd.add("-");
        cmd.add("https://music.youtube.com/watch?v=" + videoId);
        return cmd;
    }
}
