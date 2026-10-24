package dev.sus.melodytweaks;

import java.util.UUID;

public final class TransferProfile {
    public static final String OPLUS_UUID = "0000079a-d102-11e1-9b23-00025b00a5a5";
    public final boolean experimental;
    public final int deviceType;
    public final UUID uuid;
    public final int channel;
    public final long themeId;
    public final int chunkSize;
    public final int blockSize;
    public final int frameSize;

    public TransferProfile(boolean experimental, int deviceType, String uuid, int channel,
                           long themeId, int chunkSize, int blockSize, int frameSize) {
        if (deviceType < 0 || deviceType > 255) throw new IllegalArgumentException("deviceType: 0..255");
        if (channel < 0 || channel > 30) throw new IllegalArgumentException("Channel: 0 (SDP) или 1..30");
        if (themeId < -1 || themeId > 0xffffffffL) throw new IllegalArgumentException("id: auto или uint32");
        if (chunkSize < 1 || chunkSize > 65520) throw new IllegalArgumentException("Chunk: 1..65520 bytes");
        if (blockSize < 1 || blockSize > ToneContainer.MAX_SIZE) {
            throw new IllegalArgumentException("Block: 1..8 MiB");
        }
        if (frameSize < 16 || frameSize > 4096) throw new IllegalArgumentException("Frame: 16..4096 bytes");
        ToneProtocol.wrap(new ToneProtocol.Packet(ToneProtocol.DATA, 0, new byte[Math.min(chunkSize, blockSize) + 4]), frameSize);
        this.experimental = experimental;
        this.deviceType = deviceType;
        this.uuid = UUID.fromString(uuid);
        if (!this.uuid.toString().equalsIgnoreCase(uuid)) throw new IllegalArgumentException("Полный UUID обязателен");
        this.channel = channel;
        this.themeId = themeId;
        this.chunkSize = chunkSize;
        this.blockSize = blockSize;
        this.frameSize = frameSize;
    }

    public static TransferProfile buds4() {
        return new TransferProfile(false, 4, OPLUS_UUID, 0, -1, 4560, 36480, 660);
    }

    public static TransferProfile customDefault() {
        return new TransferProfile(true, 4, OPLUS_UUID, 0, -1, 4560, 36480, 660);
    }

    public String name() {
        return experimental ? "Свой профиль (экспериментальный)" : "OnePlus Buds 4";
    }
}
