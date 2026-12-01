package com.mcvoice.phone;

import com.mcvoice.McVoice;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * adb helpers.
 * <p>
 * {@code adb reverse tcp:PORT tcp:PORT} is what makes the phone side work: it opens the PC's
 * loopback port on the phone's own loopback, so the browser page runs on
 * {@code http://localhost:PORT} - a secure origin - and is therefore allowed to use the
 * microphone. No app has to be installed on the phone, only USB debugging has to be enabled.
 */
public final class AdbHelper {

    private static final String PLATFORM_TOOLS_URL =
            "https://dl.google.com/android/repository/platform-tools-latest-windows.zip";

    private AdbHelper() {
    }

    public static Path adbDir() {
        return FMLPaths.CONFIGDIR.get().resolve("mcvoice").resolve("adb");
    }

    /** bundled / manual locations first, then PATH */
    public static String locate() {
        Path direct = adbDir().resolve("adb.exe");
        if (Files.isRegularFile(direct)) return direct.toAbsolutePath().toString();
        Path flat = FMLPaths.CONFIGDIR.get().resolve("mcvoice").resolve("adb.exe");
        if (Files.isRegularFile(flat)) return flat.toAbsolutePath().toString();
        if (Files.isRegularFile(adbDir().resolve("adb"))) return adbDir().resolve("adb").toAbsolutePath().toString();
        // fall back to PATH: let the shell resolve it
        return "adb";
    }

    public static boolean isAvailable() {
        try {
            Result r = run(15, locate(), "version");
            return r.exit == 0 && r.output.toLowerCase().contains("android debug bridge");
        } catch (Exception e) {
            return false;
        }
    }

    /** runs `adb reverse tcp:port tcp:port`; returns a human readable result */
    public static String setupReverse(int port) {
        String adb = locate();
        Result devices = run(20, adb, "devices");
        if (devices.exit != 0) {
            return "adb 运行失败: " + devices.output.trim();
        }
        boolean deviceFound = false;
        for (String line : devices.output.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("List of devices")) continue;
            if (trimmed.endsWith("\tdevice") || trimmed.contains(" device")) {
                deviceFound = true;
                break;
            }
        }
        if (!deviceFound) {
            return "没有检测到手机。请用数据线连接手机，并在「开发者选项」里打开 USB 调试，手机上点允许。\n"
                    + "adb 输出: " + devices.output.trim();
        }
        Result start = run(20, adb, "start-server");
        if (start.exit != 0) {
            McVoice.LOG.warn("[Voice] adb start-server: {}", start.output);
        }
        Result reverse = run(20, adb, "reverse", "tcp:" + port, "tcp:" + port);
        if (reverse.exit != 0) {
            return "adb reverse 失败: " + reverse.output.trim();
        }
        return null; // success
    }

    public static void removeReverse(int port) {
        try {
            run(10, locate(), "reverse", "--remove", "tcp:" + port);
        } catch (Exception ignored) {
        }
    }

    /** downloads platform-tools and unpacks just adb + its two dlls */
    public static boolean download(Consumer<String> status) {
        Path dir = adbDir();
        try {
            Files.createDirectories(dir);
            status.accept("正在下载 adb (platform-tools)…");
            HttpURLConnection connection = (HttpURLConnection) URI.create(PLATFORM_TOOLS_URL).toURL().openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(60000);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0");
            connection.setInstanceFollowRedirects(true);
            int code = connection.getResponseCode();
            if (code != 200) {
                status.accept("下载失败: HTTP " + code);
                return false;
            }
            int extracted = 0;
            try (ZipInputStream zip = new ZipInputStream(connection.getInputStream())) {
                ZipEntry entry;
                byte[] buf = new byte[1 << 16];
                while ((entry = zip.getNextEntry()) != null) {
                    String name = entry.getName();
                    if (entry.isDirectory()) continue;
                    String file = name.substring(name.lastIndexOf('/') + 1);
                    boolean wanted = file.equals("adb.exe") || file.equals("AdbWinApi.dll")
                            || file.equals("AdbWinUsbApi.dll") || file.equals("adb");
                    if (!wanted) continue;
                    Path target = dir.resolve(file);
                    try (OutputStream out = Files.newOutputStream(target)) {
                        int n;
                        while ((n = zip.read(buf)) > 0) out.write(buf, 0, n);
                    }
                    extracted++;
                }
            }
            if (extracted == 0) {
                status.accept("下载的压缩包里没有找到 adb");
                return false;
            }
            status.accept("adb 已就绪: " + dir.resolve("adb.exe"));
            return true;
        } catch (Exception e) {
            status.accept("下载 adb 失败: " + e.getMessage() + "（可手动安装 platform-tools）");
            return false;
        }
    }

    // ------------------------------------------------------------------ process

    public static final class Result {
        public final int exit;
        public final String output;

        Result(int exit, String output) {
            this.exit = exit;
            this.output = output;
        }
    }

    public static Result run(int timeoutSeconds, String... command) {
        try {
            List<String> args = new ArrayList<>();
            for (String c : command) args.add(c);
            ProcessBuilder builder = new ProcessBuilder(args);
            builder.redirectErrorStream(true);
            Process process = builder.start();
            ByteArrayOutputStream sink = new ByteArrayOutputStream();
            Thread reader = new Thread(() -> {
                byte[] buf = new byte[4096];
                try (InputStream in = process.getInputStream()) {
                    int n;
                    while ((n = in.read(buf)) > 0) sink.write(buf, 0, n);
                } catch (Exception ignored) {
                }
            }, "McVoice-adb-reader");
            reader.setDaemon(true);
            reader.start();
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return new Result(-1, "超时: " + String.join(" ", args));
            }
            reader.join(2000);
            return new Result(process.exitValue(), sink.toString(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return new Result(-1, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }
}
