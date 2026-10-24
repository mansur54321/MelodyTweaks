package dev.sus.melodytweaks;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.zip.CRC32;

public final class ToneContainer {
    public static final int MAX_SIZE = 8 * 1024 * 1024;
    private static final byte[] FOOTER = "\nPROMPT_CRC=".getBytes(StandardCharsets.US_ASCII);
    public final byte[] data;
    public final long themeId;
    public final int slotCount;
    public final long crc32;
    public final String sha256;

    private ToneContainer(byte[] data, long themeId, int slotCount) {
        this.data = data;
        this.themeId = themeId;
        this.slotCount = slotCount;
        CRC32 crc = new CRC32();
        crc.update(data);
        this.crc32 = crc.getValue();
        try {
            StringBuilder hex = new StringBuilder(64);
            for (byte value : java.security.MessageDigest.getInstance("SHA-256").digest(data))
                hex.append(String.format(java.util.Locale.ROOT, "%02x", value & 0xff));
            this.sha256 = hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    public static ToneContainer read(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            return parse(readLimited(in));
        }
    }

    public static byte[] readLimited(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = in.read(buffer)) != -1) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("Операция отменена");
            if (out.size() + count > MAX_SIZE) throw new IOException("Файл больше 8 MiB");
            out.write(buffer, 0, count);
        }
        return out.toByteArray();
    }

    public static ToneContainer parse(byte[] data) throws IOException {
        if (data.length < 0x30 + 12 + FOOTER.length + 8 || data.length > MAX_SIZE) {
            throw new IOException("Некорректный размер tone-контейнера");
        }
        // Bytes 8..23 are a theme name, not a model identifier or a fixed magic.
        boolean named = false;
        boolean ended = false;
        for (int i = 8; i < 24; i++) {
            int value = data[i] & 0xff;
            if (value == 0) ended = true;
            else if (ended || value < 32 || value > 126) throw new IOException("Неизвестный header tone-контейнера");
            else named = true;
        }
        if (!named) throw new IOException("Пустое имя в tone header");
        long count = u32(data, 0x28);
        if (count < 1 || count > 1024 || 0x30 + count * 12 > data.length) {
            throw new IOException("Повреждена таблица звуков");
        }
        int tableEnd = 0x30 + (int) count * 12;
        List<long[]> ranges = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int row = 0x30 + i * 12;
            long offset = u32(data, row);
            long size = u32(data, row + 4);
            if (offset < tableEnd || offset > data.length || size > data.length - offset) {
                throw new IOException("Слот " + i + " выходит за пределы файла");
            }
            if (size > 0) {
                validateAdts(data, (int) offset, (int) size);
                ranges.add(new long[]{offset, offset + size});
            }
        }
        if (ranges.isEmpty()) throw new IOException("Нет звуковых слотов");
        ranges.sort(Comparator.comparingLong(range -> range[0]));
        long end = ranges.get(0)[0];
        for (long[] range : ranges) {
            if (range[0] < end) throw new IOException("Звуковые слоты пересекаются");
            end = range[1];
        }
        int footer = (int) end;
        if (data.length - footer != FOOTER.length + 8) throw new IOException("Некорректный PROMPT_CRC footer");
        for (int i = 0; i < FOOTER.length; i++) {
            if (data[footer + i] != FOOTER[i]) throw new IOException("Не найден PROMPT_CRC");
        }
        String hex = new String(data, footer + FOOTER.length, 8, StandardCharsets.US_ASCII);
        if (!hex.matches("[0-9a-fA-F]{8}")) throw new IOException("Некорректная запись PROMPT_CRC");
        CRC32 crc = new CRC32();
        crc.update(data, 0, footer);
        if (crc.getValue() != Long.parseLong(hex, 16)) throw new IOException("PROMPT_CRC не совпадает: файл повреждён");
        return new ToneContainer(data.clone(), u32(data, 0), (int) count);
    }

    private static long u32(byte[] data, int offset) {
        return (data[offset] & 0xffL) | ((data[offset + 1] & 0xffL) << 8)
                | ((data[offset + 2] & 0xffL) << 16) | ((data[offset + 3] & 0xffL) << 24);
    }

    private static void validateAdts(byte[] bytes, int offset, int size) throws IOException {
        int end = offset + size;
        for (int pos = offset; pos < end;) {
            if (end - pos < 7 || (bytes[pos] & 0xff) != 0xff || (bytes[pos + 1] & 0xf6) != 0xf0)
                throw new IOException("Повреждён AAC ADTS stream");
            int a = bytes[pos + 2] & 0xff, b = bytes[pos + 3] & 0xff;
            int frequency = (a >>> 2) & 15, channels = ((a & 1) << 2) | (b >>> 6);
            if ((a >>> 6) != 1 || frequency != 8 || channels != 1)
                throw new IOException("Поддерживается AAC LC, 16000 Hz, mono");
            int length = ((b & 3) << 11) | ((bytes[pos + 4] & 0xff) << 3) | ((bytes[pos + 5] & 0xff) >>> 5);
            int header = (bytes[pos + 1] & 1) == 1 ? 7 : 9;
            if (length < header || length > end - pos) throw new IOException("Неполный AAC ADTS frame");
            pos += length;
        }
    }

    public void checkReplacementFor(ToneContainer original) throws IOException {
        if (themeId != original.themeId || slotCount != original.slotCount
                || !Arrays.equals(Arrays.copyOfRange(data, 4, 48), Arrays.copyOfRange(original.data, 4, 48))) {
            throw new IOException("Header набора не совпадает с исходной темой");
        }
        for (int i = 0; i < slotCount; i++) {
            int row = 48 + i * 12;
            long size = u32(data, row + 4), limit = u32(original.data, row + 4);
            if (u32(data, row + 8) != u32(original.data, row + 8) || (size == 0) != (limit == 0) || size > limit) {
                throw new IOException("Слот " + i + " не соответствует оригиналу или превышает его размер");
            }
        }
    }
}
