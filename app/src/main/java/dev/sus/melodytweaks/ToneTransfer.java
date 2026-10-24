package dev.sus.melodytweaks;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.zip.CRC32;

import static dev.sus.melodytweaks.ToneProtocol.*;

public final class ToneTransfer {
    public interface Connection {
        InputStream input() throws IOException;
        OutputStream output() throws IOException;
        void checkCancelled() throws IOException;
    }

    public interface Progress {
        void update(String stage, int percent);
    }

    private final Connection connection;
    private final TransferProfile profile;
    private final ToneProtocol.Decoder decoder = new ToneProtocol.Decoder();
    private int sequence = 0x4d;

    public ToneTransfer(Connection connection, TransferProfile profile) {
        this.connection = connection;
        this.profile = profile;
    }

    public void sync() throws IOException {
        byte[] token = new byte[4];
        new SecureRandom().nextBytes(token);
        exchange(SYNC, concat(token, new byte[]{(byte) profile.deviceType}));
    }

    public void upload(ToneContainer tone, Progress progress) throws IOException {
        progress.update("Начало передачи", 0);
        exchange(START, concat(new byte[]{(byte) profile.deviceType, 0}, le32(tone.data.length)));
        for (int block = 0; block < tone.data.length; block += profile.blockSize) {
            int end = Math.min(tone.data.length, block + profile.blockSize);
            CRC32 crc = new CRC32();
            for (int offset = block; offset < end; offset += profile.chunkSize) {
                int size = Math.min(profile.chunkSize, end - offset);
                crc.update(tone.data, offset, size);
                exchange(DATA, concat(le32(offset), Arrays.copyOfRange(tone.data, offset, offset + size)));
                progress.update("Передача звуков", (int) ((long) (offset + size) * 90 / tone.data.length));
            }
            exchange(VERIFY, concat(le32(block), le32(crc.getValue())));
        }
        progress.update("Проверка набора на наушниках", 92);
        exchange(VALIDATE, new byte[0]);
        exchange(COMMIT, new byte[0]);
        progress.update("Применение набора", 97);
        long id = profile.themeId == -1 ? tone.themeId : profile.themeId;
        exchange(APPLY, concat(le32(id), le32(tone.data.length), le32(tone.crc32),
                "1".getBytes(StandardCharsets.UTF_8)));
        progress.update("Набор установлен", 100);
    }

    private void exchange(int command, byte[] payload) throws IOException {
        connection.checkCancelled();
        ToneProtocol.Packet request = new ToneProtocol.Packet(command, sequence++, payload);
        OutputStream out = connection.output();
        for (byte[] frame : ToneProtocol.wrap(request, profile.frameSize)) {
            connection.checkCancelled();
            out.write(frame);
        }
        out.flush();
        long deadline = System.nanoTime() + 15_000_000_000L;
        InputStream in = connection.input();
        byte[] buffer = new byte[4096];
        while (System.nanoTime() < deadline) {
            connection.checkCancelled();
            int available = in.available();
            if (available > 0) {
                int count = in.read(buffer, 0, Math.min(buffer.length, available));
                if (count == -1) throw new IOException("Наушники закрыли соединение");
                for (ToneProtocol.Packet response : decoder.feed(buffer, count)) {
                    if (response.command != (command | 0x8000) || response.sequence != request.sequence) continue;
                    if (response.payload.length == 0) throw new IOException("Пустое подтверждение 0x" + Integer.toHexString(response.command));
                    if (response.payload[0] != 0) throw new IOException("Наушники отклонили команду 0x"
                            + Integer.toHexString(command) + ", status=0x" + Integer.toHexString(response.payload[0] & 0xff));
                    return;
                }
            } else {
                try {
                    Thread.sleep(15);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Операция отменена", e);
                }
            }
        }
        throw new IOException("Нет ответа 0x" + Integer.toHexString(command | 0x8000)
                + ". Проверьте профиль, соединение и закройте Melody перед повтором");
    }
}
