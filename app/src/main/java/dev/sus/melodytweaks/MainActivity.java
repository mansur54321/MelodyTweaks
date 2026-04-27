package dev.sus.melodytweaks;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.zip.CRC32;

public final class MainActivity extends Activity {
    private static final int PICK_BIN = 100;
    private static final int PICK_DIRECT_BIN = 101;
    private static final int REQUEST_BLUETOOTH = 200;
    private static final String AUTHOR_GITHUB = "https://github.com/mansur54321";
    private static final UUID TONE_UUID = UUID.fromString("0000079a-d102-11e1-9b23-00025b00a5a5");
    private static final int[] CHANNELS = {15, 29, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 30};
    private static final int CHUNK_SIZE = 4560;
    private static final int BLOCK_SIZE = 36480;
    private static final int FRAME_SIZE = 660;
    private static final int CMD_SYNC = 0x300;
    private static final int CMD_START = 0x301;
    private static final int CMD_DATA = 0x302;
    private static final int CMD_BLOCK_VERIFY = 0x303;
    private static final int CMD_VALIDATION_DONE = 0x304;
    private static final int CMD_COMMIT = 0x306;
    private static final int CMD_SET_TONE = 1047;

    private static final int BASE = Color.rgb(30, 30, 46);
    private static final int SURFACE = Color.rgb(49, 50, 68);
    private static final int SURFACE_SOFT = Color.rgb(40, 41, 54);
    private static final int BORDER = Color.rgb(69, 71, 90);
    private static final int TEXT = Color.rgb(205, 214, 244);
    private static final int SUBTEXT = Color.rgb(166, 173, 200);
    private static final int MUTED_MAUVE = Color.rgb(180, 142, 220);
    private static final int MUTED_BLUE = Color.rgb(116, 151, 205);
    private static final int MUTED_GREEN = Color.rgb(134, 181, 130);

    private SharedPreferences preferences;
    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        preferences = getSharedPreferences(Prefs.NAME, MODE_PRIVATE);
        ensureDefaults();
        setContentView(createContent());
        requestBluetoothPermissionIfNeeded();
    }

    private View createContent() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BASE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(22), dp(24), dp(22), dp(24));
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("Melody Tweaks");
        title.setTextSize(28);
        title.setTextColor(TEXT);
        title.setGravity(Gravity.START);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Можно установить .bin набор напрямую в OnePlus Buds 4 без root. LSPosed-функции ниже работают после перезапуска Melody.");
        subtitle.setTextSize(14);
        subtitle.setTextColor(SUBTEXT);
        subtitle.setPadding(0, dp(8), 0, dp(16));
        root.addView(subtitle);

        root.addView(sectionTitle("Без root"));
        Button direct = new Button(this);
        direct.setText("Выбрать .bin и установить в наушники");
        styleButton(direct, SURFACE, TEXT);
        direct.setOnClickListener(v -> openDirectBinPicker());
        root.addView(direct);

        root.addView(sectionTitle("Функции LSPosed"));
        root.addView(card(checkBox("Замена звукового набора", Prefs.KEY_DRESS_SHA), MUTED_MAUVE));
        root.addView(card(checkBox("Память заряда и виджет", Prefs.KEY_BATTERY_MEMORY), MUTED_BLUE));
        root.addView(card(checkBox("Геопозиция / Find Device", Prefs.KEY_FIND_DEVICE), MUTED_GREEN));

        root.addView(sectionTitle("Root-установка в Melody"));
        Button pick = new Button(this);
        pick.setText("Выбрать и установить .bin в Melody");
        styleButton(pick, SURFACE_SOFT, TEXT);
        pick.setOnClickListener(v -> openBinPicker());
        root.addView(pick);

        Button restart = new Button(this);
        restart.setText("Перезапустить Melody");
        styleButton(restart, SURFACE_SOFT, TEXT);
        restart.setOnClickListener(v -> runSu("am force-stop com.oplus.melody && am start -n com.oplus.melody/.ui.component.detail.DetailMainActivity"));
        root.addView(restart);

        status = new TextView(this);
        status.setText("Готово");
        status.setTextSize(13);
        status.setTextColor(MUTED_GREEN);
        status.setPadding(dp(14), dp(12), dp(14), dp(12));
        root.addView(card(status, BORDER));

        TextView author = new TextView(this);
        author.setText("Автор: mansur54321\nGitHub: " + AUTHOR_GITHUB);
        author.setTextSize(13);
        author.setTextColor(SUBTEXT);
        author.setGravity(Gravity.CENTER);
        author.setPadding(0, dp(12), 0, 0);
        author.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(AUTHOR_GITHUB))));
        root.addView(author);
        return scroll;
    }

    private CheckBox checkBox(String text, String key) {
        CheckBox box = new CheckBox(this);
        box.setText(text);
        box.setTextSize(16);
        box.setTextColor(TEXT);
        box.setButtonTintList(android.content.res.ColorStateList.valueOf(MUTED_MAUVE));
        box.setChecked(preferences.getBoolean(key, true));
        box.setOnCheckedChangeListener((buttonView, isChecked) -> {
            preferences.edit().putBoolean(key, isChecked).commit();
            syncSettingsToSystem();
            status("Сохранено: " + text + " = " + (isChecked ? "вкл" : "выкл"));
        });
        return box;
    }

    private View card(View child, int accent) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(10), dp(14), dp(10));
        GradientDrawable background = new GradientDrawable();
        background.setColor(SURFACE);
        background.setCornerRadius(dp(14));
        background.setStroke(dp(1), blend(accent, BORDER));
        card.setBackground(background);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, 0, dp(12));
        card.setLayoutParams(params);
        card.addView(child);
        return card;
    }

    private TextView sectionTitle(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(12);
        view.setTextColor(SUBTEXT);
        view.setGravity(Gravity.START);
        view.setLetterSpacing(0.08f);
        view.setPadding(dp(2), dp(4), 0, dp(8));
        return view;
    }

    private void styleButton(Button button, int backgroundColor, int textColor) {
        button.setTextColor(textColor);
        button.setTextSize(15);
        GradientDrawable background = new GradientDrawable();
        background.setColor(backgroundColor);
        background.setCornerRadius(dp(14));
        background.setStroke(dp(1), BORDER);
        button.setBackground(background);
        button.setAllCaps(false);
        button.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, 0, dp(12));
        button.setLayoutParams(params);
    }

    private static int blend(int first, int second) {
        return Color.rgb((Color.red(first) + Color.red(second)) / 2, (Color.green(first) + Color.green(second)) / 2, (Color.blue(first) + Color.blue(second)) / 2);
    }

    private void openBinPicker() {
        openBinPicker(PICK_BIN);
    }

    private void openDirectBinPicker() {
        if (!hasBluetoothPermission()) {
            requestBluetoothPermissionIfNeeded();
            status("Разреши Bluetooth и повтори");
            return;
        }
        openBinPicker(PICK_DIRECT_BIN);
    }

    private void openBinPicker(int requestCode) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, requestCode);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if ((requestCode != PICK_BIN && requestCode != PICK_DIRECT_BIN) || resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }

        Uri uri = data.getData();
        String name = displayName(uri);
        if (name == null || !name.toLowerCase().endsWith(".bin")) {
            Toast.makeText(this, "Выбери файл .bin", Toast.LENGTH_SHORT).show();
            return;
        }

        try {
            File local = copyPickedFile(uri, requestCode == PICK_DIRECT_BIN ? "direct_theme.bin" : "selected_theme.bin");
            if (requestCode == PICK_DIRECT_BIN) {
                chooseDeviceAndInstall(local);
            } else {
                installIntoMelodyWithRoot(local);
            }
        } catch (Throwable t) {
            status("Ошибка .bin: " + t.getMessage());
        }
    }

    private File copyPickedFile(Uri uri, String fileName) throws IOException {
        File local = new File(getFilesDir(), fileName);
        try (InputStream in = getContentResolver().openInputStream(uri); FileOutputStream out = new FileOutputStream(local)) {
            if (in == null) {
                throw new IOException("не удалось открыть файл");
            }
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }
        return local;
    }

    private void installIntoMelodyWithRoot(File local) {
        String source = quote(local.getAbsolutePath());
        String target = quote(Prefs.TARGET_DRESS);
        String command = "owner=$(stat -c '%u:%g' /data/user_de/0/com.oplus.melody/files/melody-model-dress/tone_065414 2>/dev/null || echo 0:0); "
                + "cp " + source + " " + target + " && chown $owner " + target + " && chmod 660 " + target;
        runSu(command);
    }

    private void chooseDeviceAndInstall(File bin) {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) {
            status("Bluetooth недоступен");
            return;
        }
        if (!adapter.isEnabled()) {
            status("Включи Bluetooth");
            return;
        }
        if (!hasBluetoothPermission()) {
            requestBluetoothPermissionIfNeeded();
            status("Нет разрешения Bluetooth");
            return;
        }

        List<BluetoothDevice> devices = pairedToneDevices(adapter);
        if (devices.isEmpty()) {
            status("Нет спаренных OnePlus/OPlus Buds");
            return;
        }

        String[] labels = new String[devices.size()];
        for (int i = 0; i < devices.size(); i++) {
            BluetoothDevice device = devices.get(i);
            labels[i] = safeDeviceName(device) + "\n" + device.getAddress();
        }
        new AlertDialog.Builder(this)
                .setTitle("Выбери наушники")
                .setItems(labels, (dialog, which) -> installDirect(bin, devices.get(which)))
                .show();
    }

    private List<BluetoothDevice> pairedToneDevices(BluetoothAdapter adapter) {
        List<BluetoothDevice> result = new ArrayList<>();
        Set<BluetoothDevice> bonded = adapter.getBondedDevices();
        for (BluetoothDevice device : bonded) {
            String name = safeDeviceName(device).toLowerCase();
            if (name.contains("buds") || name.contains("oneplus") || name.contains("oppo") || name.contains("oplus")) {
                result.add(device);
            }
        }
        if (result.isEmpty()) {
            result.addAll(bonded);
        }
        return result;
    }

    private void installDirect(File bin, BluetoothDevice device) {
        status("Подключаюсь к " + safeDeviceName(device));
        new Thread(() -> {
            try {
                byte[] tone = readAll(bin);
                List<Packet> packets = buildPackets(tone);
                Packet apply = buildApplyPacket(tone, (packets.get(packets.size() - 1).seq + 1) & 0xff);
                try (BluetoothSocket socket = connectToneSocket(device)) {
                    socket.getInputStream().skip(socket.getInputStream().available());
                    for (int i = 0; i < packets.size(); i++) {
                        sendPacket(socket, packets.get(i), i + 1, packets.size());
                    }
                    postStatus("Применяю набор");
                    sendPacket(socket, apply, packets.size() + 1, packets.size() + 1);
                }
                postStatus("Успешно установлено без root");
            } catch (Throwable t) {
                postStatus("Ошибка установки: " + t.getMessage());
            }
        }, "ToneInstaller").start();
    }

    private BluetoothSocket connectToneSocket(BluetoothDevice device) throws Exception {
        Exception last = null;
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter != null && adapter.isDiscovering()) {
            adapter.cancelDiscovery();
        }
        try {
            for (int channel : CHANNELS) {
                try {
                    postStatus("Пробую RFCOMM channel " + channel);
                    Method method = device.getClass().getMethod("createRfcommSocket", int.class);
                    BluetoothSocket socket = (BluetoothSocket) method.invoke(device, channel);
                    socket.connect();
                    postStatus("Подключено: channel " + channel);
                    return socket;
                } catch (Exception e) {
                    last = e;
                }
            }

            postStatus("Пробую UUID socket");
            BluetoothSocket socket = device.createRfcommSocketToServiceRecord(TONE_UUID);
            socket.connect();
            postStatus("Подключено: UUID");
            return socket;
        } catch (Exception e) {
            last = e;
        }
        for (int channel : CHANNELS) {
            try {
                Method method = device.getClass().getMethod("createRfcommSocket", int.class);
                BluetoothSocket socket = (BluetoothSocket) method.invoke(device, channel);
                socket.connect();
                return socket;
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new IOException("не удалось открыть RFCOMM");
    }

    private void sendPacket(BluetoothSocket socket, Packet packet, int index, int total) throws IOException {
        postStatus("Отправка " + index + "/" + total + " cmd=0x" + Integer.toHexString(packet.cmd));
        OutputStream out = socket.getOutputStream();
        for (byte[] frame : wrapOpov1(packet)) {
            out.write(frame);
            out.flush();
        }
        Response response = waitForCfm(socket, packet.cmd);
        if (response.payload.length > 0 && response.payload[0] != 0) {
            throw new IOException("cmd=0x" + Integer.toHexString(packet.cmd) + " status=0x" + Integer.toHexString(response.payload[0] & 0xff));
        }
    }

    private Response waitForCfm(BluetoothSocket socket, int requestCmd) throws IOException {
        int expected = requestCmd | 0x8000;
        long deadline = System.currentTimeMillis() + 8000;
        InputStream in = socket.getInputStream();
        while (System.currentTimeMillis() < deadline) {
            int available = in.available();
            if (available <= 0) {
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("ожидание прервано", e);
                }
                continue;
            }
            byte[] buffer = new byte[Math.min(4096, available)];
            int read = in.read(buffer);
            for (byte[] payload : splitOpov1(Arrays.copyOf(buffer, read))) {
                Response response = parsePacket(payload);
                if (response != null && response.cmd == expected) {
                    return response;
                }
            }
        }
        throw new IOException("нет ответа 0x" + Integer.toHexString(expected));
    }

    private List<Packet> buildPackets(byte[] tone) {
        List<Packet> packets = new ArrayList<>();
        int seq = 0x4d;
        byte[] token = new byte[4];
        new SecureRandom().nextBytes(token);
        packets.add(new Packet(CMD_SYNC, seq++, concat(token, new byte[]{4})));
        packets.add(new Packet(CMD_START, seq++, leBytes(4, 0, tone.length)));
        for (int blockOffset = 0; blockOffset < tone.length; blockOffset += BLOCK_SIZE) {
            int blockEnd = Math.min(tone.length, blockOffset + BLOCK_SIZE);
            CRC32 crc = new CRC32();
            for (int offset = blockOffset; offset < blockEnd; offset += CHUNK_SIZE) {
                int len = Math.min(CHUNK_SIZE, blockEnd - offset);
                crc.update(tone, offset, len);
                packets.add(new Packet(CMD_DATA, seq++, concat(leInt(offset), Arrays.copyOfRange(tone, offset, offset + len))));
            }
            packets.add(new Packet(CMD_BLOCK_VERIFY, seq++, concat(leInt(blockOffset), leInt((int) crc.getValue()))));
        }
        packets.add(new Packet(CMD_VALIDATION_DONE, seq++, new byte[0]));
        packets.add(new Packet(CMD_COMMIT, seq++, new byte[0]));
        return packets;
    }

    private Packet buildApplyPacket(byte[] tone, int seq) {
        CRC32 crc = new CRC32();
        crc.update(tone);
        byte[] name = "1".getBytes();
        return new Packet(CMD_SET_TONE, seq, concat(leInt(1011), leInt(tone.length), leInt((int) crc.getValue()), name));
    }

    private List<byte[]> wrapOpov1(Packet packet) {
        byte[] data = packet.encoded();
        List<byte[]> frames = new ArrayList<>();
        int pos = 0;
        int left = data.length;
        int frameIndex = 0;
        while (left > 0) {
            int lenSize = FRAME_SIZE > 129 && (frameIndex != 0 ? left > 124 : left > 125) ? 2 : 1;
            int payloadAndFsnSize = FRAME_SIZE - lenSize - 3;
            int control;
            int curSize;
            if (frameIndex == 0) {
                if (left <= payloadAndFsnSize) {
                    control = 0;
                    curSize = left;
                } else {
                    control = 1;
                    curSize = FRAME_SIZE - lenSize - 4;
                }
            } else {
                int limit = FRAME_SIZE - lenSize - 4;
                if (left <= limit) {
                    control = 3;
                    curSize = left;
                } else {
                    control = 2;
                    curSize = limit;
                }
            }
            int framePayloadLen = curSize + (control != 0 ? 3 : 2);
            ByteArrayOutputStream frame = new ByteArrayOutputStream();
            frame.write(0xaa);
            writeVarint(frame, framePayloadLen);
            frame.write(control);
            frame.write(0);
            if (control != 0) {
                frame.write(frameIndex & 0xff);
            }
            frame.write(data, pos, curSize);
            frames.add(frame.toByteArray());
            pos += curSize;
            left -= curSize;
            frameIndex++;
        }
        return frames;
    }

    private List<byte[]> splitOpov1(byte[] data) {
        List<byte[]> payloads = new ArrayList<>();
        int pos = 0;
        while (pos < data.length) {
            if ((data[pos] & 0xff) != 0xaa) {
                pos++;
                continue;
            }
            Varint length = readVarint(data, pos + 1);
            int headerLen = 1 + length.size;
            int end = pos + headerLen + length.value;
            if (end > data.length) {
                break;
            }
            int control = data[pos + headerLen] & 0x03;
            int payloadOffset = pos + headerLen + 2 + (control != 0 ? 1 : 0);
            payloads.add(Arrays.copyOfRange(data, payloadOffset, end));
            pos = end;
        }
        return payloads;
    }

    private Response parsePacket(byte[] data) {
        if (data.length < 5) {
            return null;
        }
        int cmd = (data[0] & 0xff) | ((data[1] & 0xff) << 8);
        int seq = data[2] & 0xff;
        int len = (data[3] & 0xff) | ((data[4] & 0xff) << 8);
        return new Response(cmd, seq, Arrays.copyOfRange(data, 5, 5 + Math.min(len, data.length - 5)));
    }

    private static void writeVarint(ByteArrayOutputStream out, int value) {
        while (true) {
            int b = value & 0x7f;
            value >>>= 7;
            if (value == 0) {
                out.write(b);
                return;
            }
            out.write(b | 0x80);
        }
    }

    private static Varint readVarint(byte[] data, int pos) {
        int value = 0;
        int shift = 0;
        int count = 0;
        while (pos + count < data.length) {
            int b = data[pos + count] & 0xff;
            value |= (b & 0x7f) << shift;
            count++;
            if ((b & 0x80) == 0) {
                return new Varint(value, count);
            }
            shift += 7;
        }
        return new Varint(0, 0);
    }

    private static byte[] readAll(File file) throws IOException {
        try (InputStream in = new java.io.FileInputStream(file); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    private static byte[] leBytes(int deviceType, int startArg, int size) {
        return new byte[]{(byte) deviceType, (byte) startArg, (byte) size, (byte) (size >> 8), (byte) (size >> 16), (byte) (size >> 24)};
    }

    private static byte[] leInt(int value) {
        return new byte[]{(byte) value, (byte) (value >> 8), (byte) (value >> 16), (byte) (value >> 24)};
    }

    private static byte[] concat(byte[]... arrays) {
        int size = 0;
        for (byte[] array : arrays) {
            size += array.length;
        }
        byte[] out = new byte[size];
        int offset = 0;
        for (byte[] array : arrays) {
            System.arraycopy(array, 0, out, offset, array.length);
            offset += array.length;
        }
        return out;
    }

    private void requestBluetoothPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN}, REQUEST_BLUETOOTH);
        }
    }

    private boolean hasBluetoothPermission() {
        return Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    private static String safeDeviceName(BluetoothDevice device) {
        String name = device.getName();
        return name != null && name.length() > 0 ? name : "Bluetooth device";
    }

    private void runSu(String command) {
        try {
            Process process = new ProcessBuilder("su", "-c", command).redirectErrorStream(true).start();
            int exit = process.waitFor();
            status(exit == 0 || exit == 1 ? "Успешно" : "su вернул код " + exit);
        } catch (Throwable t) {
            status("Ошибка su: " + t.getMessage());
        }
    }

    private String displayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    return cursor.getString(index);
                }
            }
        } catch (Throwable ignored) {
        }
        String path = uri.getPath();
        int slash = path != null ? path.lastIndexOf('/') : -1;
        return slash >= 0 ? path.substring(slash + 1) : path;
    }

    private void ensureDefaults() {
        if (!preferences.contains(Prefs.KEY_DRESS_SHA)) {
            preferences.edit().putBoolean(Prefs.KEY_DRESS_SHA, true).putBoolean(Prefs.KEY_BATTERY_MEMORY, true).putBoolean(Prefs.KEY_FIND_DEVICE, true).commit();
        }
        syncSettingsToSystem();
    }

    private void syncSettingsToSystem() {
        try {
            File local = new File(getFilesDir(), "melodytweaks.properties");
            try (FileOutputStream out = new FileOutputStream(local)) {
                String text = Prefs.KEY_DRESS_SHA + "=" + preferences.getBoolean(Prefs.KEY_DRESS_SHA, true) + "\n"
                        + Prefs.KEY_BATTERY_MEMORY + "=" + preferences.getBoolean(Prefs.KEY_BATTERY_MEMORY, true) + "\n"
                        + Prefs.KEY_FIND_DEVICE + "=" + preferences.getBoolean(Prefs.KEY_FIND_DEVICE, true) + "\n";
                out.write(text.getBytes("UTF-8"));
            }
            runSuQuiet("cp " + quote(local.getAbsolutePath()) + " " + quote(Prefs.SETTINGS_FILE) + " && chmod 644 " + quote(Prefs.SETTINGS_FILE));
        } catch (Throwable ignored) {
        }
    }

    private void runSuQuiet(String command) {
        try {
            new ProcessBuilder("su", "-c", command).start().waitFor();
        } catch (Throwable ignored) {
        }
    }

    private void postStatus(String text) {
        runOnUiThread(() -> status.setText(text));
    }

    private void status(String text) {
        status.setText(text);
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private static final class Packet {
        final int cmd;
        final int seq;
        final byte[] payload;

        Packet(int cmd, int seq, byte[] payload) {
            this.cmd = cmd;
            this.seq = seq & 0xff;
            this.payload = payload;
        }

        byte[] encoded() {
            return concat(new byte[]{(byte) cmd, (byte) (cmd >> 8), (byte) seq, (byte) payload.length, (byte) (payload.length >> 8)}, payload);
        }
    }

    private static final class Response {
        final int cmd;
        final int seq;
        final byte[] payload;

        Response(int cmd, int seq, byte[] payload) {
            this.cmd = cmd;
            this.seq = seq;
            this.payload = payload;
        }
    }

    private static final class Varint {
        final int value;
        final int size;

        Varint(int value, int size) {
            this.value = value;
            this.size = size;
        }
    }
}
