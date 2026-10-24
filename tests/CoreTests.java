package dev.sus.melodytweaks;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.zip.CRC32;

public final class CoreTests {
    private static int assertions;
    private interface Checked { void run() throws Exception; }
    private static void check(boolean value, String name) {
        assertions++;
        if (!value) throw new AssertionError(name);
    }
    private static void rejects(Checked work) throws Exception {
        try { work.run(); throw new AssertionError("Invalid input accepted"); }
        catch (IOException | IllegalArgumentException expected) { assertions++; }
    }

    public static void main(String[] args) throws Exception {
        File root = new File(args[0]);
        ToneContainer tone = ToneContainer.read(new File(root, "examples/oneplus-buds4-fnaf.bin"));
        check(tone.themeId == 1011 && tone.slotCount == 9 && tone.crc32 == 0x14222c79L, "golden FNAF metadata");
        check(tone.sha256.equals("ce0fab108db6350f80e4e3e52b6fcd6b9888647341beab2470ff35e8b6c81745"), "golden SHA identity");
        tone.checkReplacementFor(tone);
        check(ToneContainer.read(new File(root, "examples/oneplus-buds4-airpods-rkos.bin")).slotCount == 9, "golden AirPods");
        rejects(() -> ToneContainer.parse(new byte[5]));
        rejects(() -> ToneContainer.readLimited(new ByteArrayInputStream(new byte[ToneContainer.MAX_SIZE + 1])));
        byte[] corrupt = tone.data.clone(); corrupt[200] ^= 1;
        rejects(() -> ToneContainer.parse(corrupt));
        byte[] count = tone.data.clone(); Arrays.fill(count, 40, 44, (byte) 0xff); fixCrc(count);
        rejects(() -> ToneContainer.parse(count));
        byte[] overlap = tone.data.clone(); System.arraycopy(overlap, 48, overlap, 60, 4); fixCrc(overlap);
        rejects(() -> ToneContainer.parse(overlap));
        byte[] headerPayload = tone.data.clone(); Arrays.fill(headerPayload, 48, 52, (byte) 0); fixCrc(headerPayload);
        rejects(() -> ToneContainer.parse(headerPayload));
        rejects(() -> ToneContainer.parse(Arrays.copyOf(tone.data, tone.data.length + 1)));
        byte[] renamed = tone.data.clone(); Arrays.fill(renamed, 8, 24, (byte) 0);
        System.arraycopy("BUYUNQIN".getBytes("US-ASCII"), 0, renamed, 8, 8); fixCrc(renamed);
        check(ToneContainer.parse(renamed).themeId == 1011, "theme name is not a fixed magic");
        rejects(() -> ToneContainer.parse(renamed).checkReplacementFor(tone));

        for (int size : new int[]{0, 1, 119, 120, 121, 124, 125, 126, 649, 650, 651, 4559, 4560, 4561, 65520}) {
            byte[] payload = new byte[size];
            for (int i = 0; i < size; i++) payload[i] = (byte) i;
            ToneProtocol.Packet packet = new ToneProtocol.Packet(0x8302, 255, payload);
            for (int frameSize : new int[]{660, 129, 128, 4096}) {
                List<byte[]> frames;
                try { frames = ToneProtocol.wrap(packet, frameSize); }
                catch (IllegalArgumentException tooMany) { check(size > 30000, "fragment limit"); continue; }
                ToneProtocol.Decoder decoder = new ToneProtocol.Decoder();
                List<ToneProtocol.Packet> parsed = new ArrayList<>();
                for (byte[] frame : frames) {
                    check(frame.length <= frameSize, "frame length");
                    for (byte b : frame) parsed.addAll(decoder.feed(new byte[]{b}, 1));
                }
                check(parsed.size() == 1 && Arrays.equals(parsed.get(0).payload, payload), "bytewise fragmented roundtrip");
            }
        }
        byte[] cfm = ToneProtocol.wrap(new ToneProtocol.Packet(0x8300, 7, new byte[]{0}), 660).get(0);
        for (int split = 1; split < cfm.length; split++) {
            ToneProtocol.Decoder decoder = new ToneProtocol.Decoder();
            check(decoder.feed(Arrays.copyOf(cfm, split), split).isEmpty(), "incomplete CFM held");
            check(decoder.feed(Arrays.copyOfRange(cfm, split, cfm.length), cfm.length - split).size() == 1, "split CFM restored");
        }
        ToneProtocol.Decoder multiple = new ToneProtocol.Decoder();
        byte[] pair = ToneProtocol.concat(cfm, cfm);
        check(multiple.feed(pair, pair.length).size() == 2, "coalesced CFMs");
        rejects(() -> new ToneProtocol.Decoder().feed(new byte[]{(byte) 0xaa, 0}, 2));
        rejects(() -> new ToneProtocol.Decoder().feed(new byte[]{(byte) 0xaa, (byte) 0x80, (byte) 0x80, (byte) 0x80}, 4));
        rejects(() -> ToneProtocol.Packet.decode(new byte[]{0, (byte) 0x83, 7, 1, 0}));
        rejects(() -> ToneProtocol.wrap(new ToneProtocol.Packet(0x302, 0, new byte[1000]), 5));
        List<byte[]> broken = ToneProtocol.wrap(new ToneProtocol.Packet(0x8300, 0, new byte[1000]), 660);
        broken.get(1)[5] = 6;
        ToneProtocol.Decoder decoder = new ToneProtocol.Decoder();
        decoder.feed(broken.get(0), broken.get(0).length);
        rejects(() -> decoder.feed(broken.get(1), broken.get(1).length));

        FakeConnection link = new FakeConnection(false, false);
        ToneTransfer transfer = new ToneTransfer(link, TransferProfile.buds4());
        transfer.sync();
        transfer.upload(tone, (stage, percent) -> check(percent >= 0 && percent <= 100, "real progress bounds"));
        verifyTransfer(link.requests, tone);
        byte[] alternate = tone.data.clone();
        System.arraycopy(ToneProtocol.le32(1009), 0, alternate, 0, 4); fixCrc(alternate);
        FakeConnection sequenceWrap = new FakeConnection(false, false);
        ToneTransfer longTransfer = new ToneTransfer(sequenceWrap,
                new TransferProfile(true, 4, TransferProfile.OPLUS_UUID, 0, -1, 64, 512, 128));
        longTransfer.sync();
        ToneContainer other = ToneContainer.parse(alternate);
        longTransfer.upload(other, (stage, percent) -> {});
        verifyTransfer(sequenceWrap.requests, other);
        check(sequenceWrap.requests.size() > 256 && sequenceWrap.requests.get(179).sequence == 0, "sequence wraps");
        rejects(() -> new ToneTransfer(new FakeConnection(true, false), TransferProfile.buds4()).sync());
        rejects(() -> new ToneTransfer(new FakeConnection(false, true), TransferProfile.buds4()).sync());
        rejects(() -> new TransferProfile(true, -1, TransferProfile.OPLUS_UUID, 0, -1, 4560, 36480, 660));
        rejects(() -> new TransferProfile(true, 4, "1-2-3-4-5", 0, -1, 4560, 36480, 660));
        rejects(() -> new TransferProfile(true, 4, TransferProfile.OPLUS_UUID, 31, -1, 4560, 36480, 660));
        check(TransferProfile.buds4().channel == 0, "SDP first");
        new TransferProfile(true, 4, TransferProfile.OPLUS_UUID, 0, -1, 1000, 2500, 660);

        Properties settings = new Properties();
        check(!HookPolicy.enabled(settings, "find_device"), "missing settings fail closed");
        settings.setProperty("find_device", "wrong"); check(!HookPolicy.enabled(settings, "find_device"), "malformed false");
        settings.setProperty("find_device", "true"); check(HookPolicy.enabled(settings, "find_device"), "explicit opt-in");
        check(HookPolicy.battery(0, 99) == 0, "zero is a real battery value");
        check(HookPolicy.battery(-1, 50) == 50 && HookPolicy.battery(101, -1) == -1, "unknown battery");
        check(HookPolicy.coordinates(0, 0) && HookPolicy.coordinates(-90, 180), "valid coordinate boundaries");
        check(!HookPolicy.coordinates(Double.NaN, 0) && !HookPolicy.coordinates(0, 181), "invalid coordinates");
        check(RootCommandResult.verifiedOutput(0, "a.bin\nVERIFIED\n", "VERIFIED").equals("a.bin"), "verified root output");
        rejects(() -> RootCommandResult.verifiedOutput(1, "VERIFIED\n", "VERIFIED"));
        rejects(() -> RootCommandResult.verifiedOutput(0, "cp: /path/VERIFIED.bin failed\n", "VERIFIED"));
        rejects(() -> RootCommandResult.verifiedOutput(0, "not confirmed\n", "VERIFIED"));
        System.out.println("Java core: " + assertions + " assertions passed");
    }

    private static void verifyTransfer(List<ToneProtocol.Packet> requests, ToneContainer tone) throws Exception {
        ByteArrayOutputStream collected = new ByteArrayOutputStream();
        check(requests.get(0).command == 0x300 && requests.get(1).command == 0x301, "SYNC then START");
        check(requests.get(1).payload[1] == 0, "known START argument");
        for (ToneProtocol.Packet packet : requests) {
            if (packet.command == 0x302) {
                check(u32(packet.payload, 0) == collected.size(), "contiguous DATA offsets");
                collected.write(packet.payload, 4, packet.payload.length - 4);
            }
        }
        check(Arrays.equals(collected.toByteArray(), tone.data), "whole tone transmitted");
        ToneProtocol.Packet apply = requests.get(requests.size() - 1);
        check(apply.command == 0x417 && u32(apply.payload, 0) == tone.themeId, "auto theme id");
        check(u32(apply.payload, 4) == tone.data.length && u32(apply.payload, 8) == tone.crc32, "whole-file apply CRC");
    }

    private static long u32(byte[] bytes, int pos) {
        long value = 0; for (int i = 0; i < 4; i++) value |= (bytes[pos + i] & 255L) << (i * 8); return value;
    }
    private static void fixCrc(byte[] data) {
        int offset = data.length - 20;
        CRC32 crc = new CRC32(); crc.update(data, 0, offset);
        byte[] hex = String.format(java.util.Locale.ROOT, "%08X", crc.getValue()).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        System.arraycopy(hex, 0, data, data.length - 8, 8);
    }

    private static final class FakeConnection implements ToneTransfer.Connection {
        final List<ToneProtocol.Packet> requests = new ArrayList<>();
        final ArrayDeque<Byte> queue = new ArrayDeque<>();
        final ToneProtocol.Decoder outbound = new ToneProtocol.Decoder();
        final boolean empty, error;
        FakeConnection(boolean empty, boolean error) { this.empty = empty; this.error = error; }
        @Override public void checkCancelled() {}
        @Override public InputStream input() {
            return new InputStream() {
                @Override public int available() { return Math.min(1, queue.size()); }
                @Override public int read() { return queue.isEmpty() ? -1 : queue.removeFirst() & 255; }
            };
        }
        @Override public OutputStream output() {
            return new OutputStream() {
                @Override public void write(int b) throws IOException { write(new byte[]{(byte) b}); }
                @Override public void write(byte[] bytes, int offset, int length) throws IOException {
                    for (ToneProtocol.Packet request : outbound.feed(Arrays.copyOfRange(bytes, offset, offset + length), length)) {
                        requests.add(request);
                        byte[] status = empty ? new byte[0] : new byte[]{(byte) (error ? 1 : 0)};
                        for (int seq : new int[]{(request.sequence + 10) & 255, request.sequence}) {
                            for (byte[] frame : ToneProtocol.wrap(new ToneProtocol.Packet(request.command | 0x8000, seq, status), 660))
                                for (byte b : frame) queue.addLast(b);
                        }
                    }
                }
            };
        }
    }
}
