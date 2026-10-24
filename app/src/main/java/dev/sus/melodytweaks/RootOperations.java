package dev.sus.melodytweaks;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

final class RootOperations {
    private static final String MARKER = "MELODY_TWEAKS_VERIFIED";
    private static final String BUDS4_ORIGINAL = "192489a387cdc0c3aa176557a7e9d1220d98cfa9ef3b6bd94de97e175860d62e";
    private RootOperations() {}

    static synchronized void applySettings(Context context, SharedPreferences prefs) throws IOException {
        File local = new File(context.getFilesDir(), "melodytweaks.properties");
        String text = Prefs.KEY_DRESS_SHA + "=" + prefs.getBoolean(Prefs.KEY_DRESS_SHA, true) + "\n"
                + Prefs.KEY_BATTERY_MEMORY + "=" + prefs.getBoolean(Prefs.KEY_BATTERY_MEMORY, true) + "\n"
                + Prefs.KEY_FIND_DEVICE + "=" + prefs.getBoolean(Prefs.KEY_FIND_DEVICE, false) + "\n"
                + Prefs.KEY_DEBUG_LOG + "=" + prefs.getBoolean(Prefs.KEY_DEBUG_LOG, false) + "\n";
        try (FileOutputStream out = new FileOutputStream(local)) { out.write(text.getBytes(StandardCharsets.UTF_8)); }
        StringBuilder command = new StringBuilder("set -e; wrote=0; for base in ");
        command.append(quote(filesRoot(true))).append(' ').append(quote(filesRoot(false)));
        command.append("; do if test -d \"$base\"; then test ! -L \"$base\"; target=\"$base/").append(Prefs.SETTINGS_NAME)
                .append("\"; temp=\"$target.new\"; test ! -L \"$target\"; test ! -L \"$temp\"; ")
                .append("owner=$(stat -c '%u:%g' \"$base\"); cp ").append(quote(local.getAbsolutePath()))
                .append(" \"$temp\"; chown \"$owner\" \"$temp\"; chmod 600 \"$temp\"; ")
                .append("label=$(ls -Zd \"$base\"); label=${label%% *}; chcon \"$label\" \"$temp\"; ")
                .append("mv \"$temp\" \"$target\"; cmp -s ").append(quote(local.getAbsolutePath()))
                .append(" \"$target\"; wrote=$((wrote + 1)); fi; done; test \"$wrote\" -gt 0");
        verified(command.toString());
    }

    static synchronized List<String> targets() throws IOException {
        String output = execute("found=0; for base in " + quote(filesRoot(true) + "/melody-model-dress") + " "
                + quote(filesRoot(false) + "/melody-model-dress")
                + "; do if test -d \"$base\"; then find \"$base\" -type f -name '*.bin' || exit 1; found=$((found + 1)); fi; done; "
                + "test \"$found\" -gt 0 && echo " + MARKER);
        List<String> result = new ArrayList<>();
        for (String path : output.split("\n")) {
            if (validTarget(path) && !result.contains(path)) result.add(path);
        }
        java.util.Collections.sort(result);
        return result;
    }

    static synchronized void install(File source, String path, String expectedSha) throws IOException {
        if (!validTarget(path)) throw new IOException("Выберите существующий .bin внутри melody-model-dress");
        ToneContainer custom = ToneContainer.read(source);
        if (!custom.sha256.equals(expectedSha)) throw new IOException("Выбранный файл изменился. Подтвердите набор заново");
        File snapshot = File.createTempFile("root-custom-", ".bin", source.getParentFile());
        try {
            try (FileOutputStream out = new FileOutputStream(snapshot)) { out.write(custom.data); }
            installSnapshot(snapshot, path, custom);
        } finally { java.nio.file.Files.deleteIfExists(snapshot.toPath()); }
    }

    private static void installSnapshot(File source, String path, ToneContainer custom) throws IOException {
        String target = quote(path);
        String temp = quote(path + ".melodytweaks.new");
        String backup = quote(path + ".melodytweaks.bak");
        String dressRoot = (path.startsWith(filesRoot(true) + "/") ? filesRoot(true) : filesRoot(false)) + "/melody-model-dress";
        String guard = "base=$(readlink -f " + quote(dressRoot) + "); test -n \"$base\" || exit 1; resolved=$(readlink -f "
                + target + "); case \"$resolved\" in \"$base\"/*) ;; *) exit 1 ;; esac; ";
        File reference = File.createTempFile("root-reference-", ".bin", source.getParentFile());
        String referencePath = quote(reference.getAbsolutePath());
        verified(guard + "test ! -L " + target + " && test ! -L " + backup + " && test ! -L " + referencePath + " && if test -f " + backup
                + "; then cp " + backup + " " + referencePath + "; else cp " + target + " " + referencePath
                + "; fi && chown " + android.os.Process.myUid() + " " + referencePath + " && chmod 600 " + referencePath);
        boolean refreshBackup = false;
        try {
            ToneContainer baseline = ToneContainer.read(reference);
            if (knownBuds4Family(baseline) && !BUDS4_ORIGINAL.equals(baseline.sha256)) {
                verified(guard + "cp " + target + " " + referencePath + " && chown " + android.os.Process.myUid()
                        + " " + referencePath + " && chmod 600 " + referencePath);
                baseline = ToneContainer.read(reference);
                if (!BUDS4_ORIGINAL.equals(baseline.sha256)) throw new IOException(
                        "Нет исходной темы Buds 4. После v1.1.0 заново скачайте оригинальную тему в Melody и повторите");
                refreshBackup = true;
            }
            custom.checkReplacementFor(baseline);
        }
        finally { java.nio.file.Files.deleteIfExists(reference.toPath()); }
        String saveBackup = refreshBackup ? "cp -p " + target + " " + backup
                : "(test -f " + backup + " || cp -p " + target + " " + backup + ")";
        verified(guard + "test ! -L " + target + " && test ! -L " + temp + " && test ! -L " + backup
                + " && test -f " + target + " && " + saveBackup
                + " && label=$(ls -Zd " + target + ") && label=${label%% *} && chcon \"$label\" " + backup
                + " && cp -p " + target + " " + temp + " && chcon \"$label\" " + temp
                + " && cat " + quote(source.getAbsolutePath()) + " > " + temp
                + " && mv " + temp + " " + target + " && cmp -s " + quote(source.getAbsolutePath()) + " " + target);
    }

    private static boolean knownBuds4Family(ToneContainer tone) {
        return tone.themeId == 1011 && tone.slotCount == 9 && tone.data[4] == 0 && tone.data[5] == 7
                && tone.data[6] == 0 && tone.data[7] == 0
                && new String(tone.data, 8, 16, StandardCharsets.US_ASCII).replace("\0", "").equals("MIAOYANMIAOYU");
    }

    static synchronized void restartMelody() throws IOException {
        verified("am force-stop com.oplus.melody && monkey -p com.oplus.melody -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1");
    }

    private static boolean validTarget(String path) {
        return path != null && !path.contains("..") && !path.contains("\n") && !path.contains("\r") && path.endsWith(".bin")
                && (path.startsWith(filesRoot(true) + "/melody-model-dress/")
                || path.startsWith(filesRoot(false) + "/melody-model-dress/"));
    }

    private static String filesRoot(boolean deviceProtected) {
        return (deviceProtected ? "/data/user_de/" : "/data/user/") + (android.os.Process.myUid() / 100000)
                + "/com.oplus.melody/files";
    }

    private static void verified(String command) throws IOException {
        execute("(" + command + "); result=$?; test \"$result\" -eq 0 && echo " + MARKER);
    }

    private static String execute(String command) throws IOException {
        Process process = new ProcessBuilder("su", "-c", command).redirectErrorStream(true).start();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (InputStream in = process.getInputStream()) {
                byte[] buffer = new byte[2048];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    synchronized (output) {
                        if (output.size() < 65536) output.write(buffer, 0, Math.min(count, 65536 - output.size()));
                    }
                }
            } catch (IOException ignored) { }
        }, "RootOutput");
        reader.start();
        try {
            if (!process.waitFor(25, TimeUnit.SECONDS)) throw new IOException("Нет ответа su за 25 секунд");
            reader.join(1000);
            String result;
            synchronized (output) { result = new String(output.toByteArray(), StandardCharsets.UTF_8); }
            return RootCommandResult.verifiedOutput(process.exitValue(), result, MARKER);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Root-операция прервана", e);
        } finally {
            process.destroyForcibly();
            reader.interrupt();
        }
    }

    private static String quote(String value) { return "'" + value.replace("'", "'\\''") + "'"; }
}
