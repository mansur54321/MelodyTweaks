package dev.sus.melodytweaks;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class ToneProtocol {
    public static final int SYNC = 0x300;
    public static final int START = 0x301;
    public static final int DATA = 0x302;
    public static final int VERIFY = 0x303;
    public static final int VALIDATE = 0x304;
    public static final int COMMIT = 0x306;
    public static final int APPLY = 0x417;
    private static final int MAX_PACKET = 65540;

    private ToneProtocol() {}

    public static final class Packet {
        public final int command;
        public final int sequence;
        public final byte[] payload;

        public Packet(int command, int sequence, byte[] payload) {
            if (payload.length > 65535) throw new IllegalArgumentException("Packet слишком большой");
            this.command = command;
            this.sequence = sequence & 0xff;
            this.payload = payload;
        }

        public byte[] encode() {
            return concat(new byte[]{(byte) command, (byte) (command >>> 8), (byte) sequence,
                    (byte) payload.length, (byte) (payload.length >>> 8)}, payload);
        }

        public static Packet decode(byte[] data) throws IOException {
            if (data.length < 5) throw new IOException("Неполный header packet");
            int size = (data[3] & 0xff) | ((data[4] & 0xff) << 8);
            if (data.length != 5 + size) throw new IOException("Длина packet не совпадает с header");
            return new Packet((data[0] & 0xff) | ((data[1] & 0xff) << 8), data[2] & 0xff,
                    Arrays.copyOfRange(data, 5, data.length));
        }
    }

    public static List<byte[]> wrap(Packet packet, int frameSize) {
        if (frameSize < 16 || frameSize > 4096) throw new IllegalArgumentException("Frame: 16..4096");
        byte[] data = packet.encode();
        List<byte[]> result = new ArrayList<>();
        boolean fragmented = 1 + varintSize(data.length + 2) + 2 + data.length > frameSize;
        int pos = 0;
        int fsn = 0;
        while (pos < data.length) {
            if (fsn >= 256) throw new IllegalArgumentException("Больше 256 fragments: увеличьте frame или уменьшите chunk");
            int overhead = fragmented ? 3 : 2;
            int size = Math.min(data.length - pos, frameSize - overhead - 2);
            while (1 + varintSize(size + overhead) + overhead + size > frameSize) size--;
            int control = !fragmented ? 0 : pos == 0 ? 1 : pos + size == data.length ? 3 : 2;
            ByteArrayOutputStream frame = new ByteArrayOutputStream();
            frame.write(0xaa);
            writeVarint(frame, size + overhead);
            frame.write(control);
            frame.write(0);
            if (fragmented) frame.write(fsn++ & 0xff);
            frame.write(data, pos, size);
            result.add(frame.toByteArray());
            pos += size;
        }
        return result;
    }

    public static final class Decoder {
        private byte[] pending = new byte[0];
        private ByteArrayOutputStream fragments;
        private int nextFsn;

        public List<Packet> feed(byte[] bytes, int length) throws IOException {
            if (length < 0 || length > bytes.length || pending.length + length > MAX_PACKET * 2) {
                throw new IOException("Переполнен входной buffer");
            }
            pending = concat(pending, Arrays.copyOf(bytes, length));
            List<Packet> result = new ArrayList<>();
            int pos = 0;
            while (pos < pending.length) {
                if ((pending[pos] & 0xff) != 0xaa) { pos++; continue; }
                int value = 0;
                int count = 0;
                boolean complete = false;
                for (; count < 3 && pos + 1 + count < pending.length; count++) {
                    int b = pending[pos + 1 + count] & 0xff;
                    value |= (b & 0x7f) << (7 * count);
                    if ((b & 0x80) == 0) { count++; complete = true; break; }
                }
                if (!complete) {
                    if (count == 3) throw new IOException("Некорректный OPOv1 varint");
                    break;
                }
                if (value < 2 || value > MAX_PACKET + 3) throw new IOException("Некорректная длина OPOv1 frame");
                int body = pos + 1 + count;
                int end = body + value;
                if (end > pending.length) break;
                int control = pending[body] & 3;
                int skip = control == 0 ? 2 : 3;
                if (value < skip) throw new IOException("Неполный OPOv1 header");
                if (pending[body + 1] == 0) {
                    byte[] payload = Arrays.copyOfRange(pending, body + skip, end);
                    if (control == 0) {
                        fragments = null;
                        result.add(Packet.decode(payload));
                    } else if (control == 1) {
                        if (pending[body + 2] != 0) throw new IOException("Первый FSN должен быть 0");
                        fragments = new ByteArrayOutputStream();
                        fragments.write(payload, 0, payload.length);
                        nextFsn = 1;
                    } else {
                        if (fragments == null || (pending[body + 2] & 0xff) != nextFsn) {
                            throw new IOException("Пропущен OPOv1 fragment");
                        }
                        nextFsn = (nextFsn + 1) & 0xff;
                        if (fragments.size() + payload.length > MAX_PACKET) throw new IOException("Слишком много fragments");
                        fragments.write(payload, 0, payload.length);
                        if (control == 3) {
                            result.add(Packet.decode(fragments.toByteArray()));
                            fragments = null;
                        }
                    }
                }
                pos = end;
            }
            pending = Arrays.copyOfRange(pending, pos, pending.length);
            return result;
        }
    }

    public static byte[] le32(long value) {
        return new byte[]{(byte) value, (byte) (value >>> 8), (byte) (value >>> 16), (byte) (value >>> 24)};
    }

    public static byte[] concat(byte[]... arrays) {
        int size = 0;
        for (byte[] array : arrays) size += array.length;
        byte[] out = new byte[size];
        int pos = 0;
        for (byte[] array : arrays) {
            System.arraycopy(array, 0, out, pos, array.length);
            pos += array.length;
        }
        return out;
    }

    private static int varintSize(int value) {
        int size = 1;
        while ((value >>>= 7) != 0) size++;
        return size;
    }

    private static void writeVarint(ByteArrayOutputStream out, int value) {
        do {
            int b = value & 0x7f;
            value >>>= 7;
            out.write(value == 0 ? b : b | 0x80);
        } while (value != 0);
    }
}
