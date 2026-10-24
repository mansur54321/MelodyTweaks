package dev.sus.melodytweaks;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int PICK_BIN = 100;
    private static final int BLUETOOTH_PERMISSION = 200;
    private static final int NOTIFICATION_PERMISSION = 201;
    private static final String REPO = "https://github.com/mansur54321/MelodyTweaks";
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<View> idleControls = new ArrayList<>();
    private SharedPreferences prefs;
    private Ui ui;
    private LinearLayout body;
    private TextView fileInfo;
    private TextView deviceInfo;
    private TextView status;
    private ProgressBar progress;
    private Button install;
    private Button cancel;
    private boolean working;
    private boolean binding;
    private int tab;
    private ToneContainer tone;
    private TransferProfile profile;
    private String address;
    private String deviceName;
    private String message = "Выберите набор и спаренные наушники";
    private TransferService service;
    private final TransferService.Listener transferListener = state -> {
        message = state.message;
        refresh();
    };
    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((TransferService.LocalBinder) binder).service();
            service.listen(transferListener);
        }
        @Override public void onServiceDisconnected(ComponentName name) { service = null; refresh(); }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences(Prefs.NAME, MODE_PRIVATE);
        ui = new Ui(this);
        profile = loadProfile();
        address = prefs.getString("address", null);
        deviceName = prefs.getString("device_name", "Наушники не выбраны");
        tab = saved == null ? 0 : saved.getInt("tab", 0);
        createContent();
        File selected = new File(getFilesDir(), TransferService.TONE_FILE);
        if (selected.isFile()) background("Проверка сохранённого набора", () -> {
            ToneContainer loaded = ToneContainer.read(selected);
            post(() -> { tone = loaded; showMessage("Сохранённый набор проверен"); });
        });
    }

    @Override protected void onStart() {
        super.onStart();
        binding = bindService(new Intent(this, TransferService.class), connection, Context.BIND_AUTO_CREATE);
    }

    @Override protected void onStop() {
        if (service != null) service.unlisten(transferListener);
        if (binding) { unbindService(connection); binding = false; }
        service = null;
        super.onStop();
    }

    @Override protected void onDestroy() { io.shutdownNow(); super.onDestroy(); }
    @Override protected void onSaveInstanceState(Bundle out) { out.putInt("tab", tab); super.onSaveInstanceState(out); }

    private void createContent() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BASE);
        scroll.setFillViewport(true);
        LinearLayout page = ui.column();
        page.setPadding(ui.dp(24), ui.dp(20), ui.dp(24), ui.dp(24));
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.ic_launcher);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(mark, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        LinearLayout heading = ui.column();
        heading.setPadding(ui.dp(12), 0, 0, 0);
        heading.addView(ui.title("Melody Tweaks", 23));
        heading.addView(ui.caption("v" + BuildConfig.VERSION_NAME));
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        page.addView(header);
        page.addView(ui.gap(24));
        LinearLayout navigation = new LinearLayout(this);
        boolean stackNavigation = getResources().getConfiguration().screenWidthDp < 360
                || getResources().getConfiguration().fontScale > 1.3f;
        navigation.setOrientation(stackNavigation ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        String[] labels = {"Звуки", "Melody", "Помощь"};
        for (int i = 0; i < labels.length; i++) {
            final int selected = i;
            Button button = ui.button(labels[i], tab == i, v -> { tab = selected; render(); });
            LinearLayout.LayoutParams params = stackNavigation ? new LinearLayout.LayoutParams(-1, -2)
                    : new LinearLayout.LayoutParams(0, -2, 1);
            if (i != 2) {
                if (stackNavigation) params.bottomMargin = ui.dp(8);
                else params.setMarginEnd(ui.dp(8));
            }
            navigation.addView(button, params);
        }
        page.addView(navigation);
        page.addView(ui.gap(24));
        body = ui.column();
        page.addView(body);
        page.addView(ui.gap(28));
        Button author = ui.button("mansur54321 · GitHub", false,
                v -> openUrl("https://github.com/mansur54321"));
        page.addView(author);
        FrameLayout centered = new FrameLayout(this);
        centered.addView(page, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        centered.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int width = Math.min(right - left, ui.dp(720));
            if (width > 0 && page.getLayoutParams().width != width) {
                page.getLayoutParams().width = width;
                page.requestLayout();
            }
        });
        scroll.addView(centered);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(scroll);
        renderBody();
    }

    private void render() { createContent(); }

    private void renderBody() {
        body.removeAllViews();
        idleControls.clear();
        fileInfo = null; deviceInfo = null; install = null; progress = null; cancel = null;
        if (tab == 0) sounds();
        else if (tab == 1) melody();
        else help();
        body.addView(ui.gap(20));
        status = ui.caption(message);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setTextIsSelectable(true);
        body.addView(status);
        refresh();
    }

    private void sounds() {
        body.addView(ui.title("Свои звуки.\nВ ваших наушниках.", 30));
        body.addView(ui.gap(8));
        body.addView(ui.caption("Установите tone-набор напрямую по Bluetooth. Root для этого не нужен."));
        body.addView(ui.gap(24));
        LinearLayout file = ui.panel();
        file.addView(ui.title("Звуковой набор", 18));
        file.addView(ui.gap(10));
        fileInfo = ui.caption("");
        fileInfo.setTextIsSelectable(true);
        file.addView(fileInfo);
        file.addView(ui.gap(16));
        file.addView(idle(ui.button("Выбрать .bin", false, v -> pickBin())));
        body.addView(file);
        body.addView(ui.gap(20));
        body.addView(ui.title("Наушники", 18));
        deviceInfo = ui.caption(deviceName);
        body.addView(deviceInfo);
        body.addView(ui.gap(10));
        body.addView(idle(ui.button("Выбрать устройство", false, v -> chooseDevice())));
        body.addView(ui.gap(16));
        body.addView(idle(ui.button("Профиль: " + profile.name(), false, v -> chooseProfile())));
        body.addView(ui.gap(8));
        body.addView(ui.caption(profile.experimental
                ? "Экспериментальный режим. Нужны параметры tone-сервиса и набор именно для вашей модели."
                : "На OnePlus Buds 4 проверен протокол v1.1.0. Новая реализация v1.2.0 проверена на emulator и mock transport."));
        body.addView(ui.gap(24));
        install = ui.button("Установить в наушники", true, v -> confirmInstall());
        body.addView(install);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        body.addView(ui.gap(12));
        body.addView(progress, new LinearLayout.LayoutParams(-1, ui.dp(8)));
        cancel = ui.button("Отменить передачу", false, v -> {
            if (service != null) service.cancel();
        });
        body.addView(ui.gap(12));
        body.addView(cancel);
        body.addView(ui.gap(16));
        body.addView(ui.button("Скачать готовые наборы", false, v -> openUrl(REPO + "/releases/latest")));
    }

    private void melody() {
        body.addView(ui.title("Твики для Melody", 28));
        body.addView(ui.gap(8));
        body.addView(ui.caption("Нужны root и LSPosed со scope com.oplus.melody. Настройки применяются кнопкой ниже, без запроса su при запуске приложения."));
        body.addView(ui.gap(20));
        toggle("Замена звукового набора", "Обход проверки оригинальности скачанной темы.", Prefs.KEY_DRESS_SHA, true);
        toggle("Память заряда и виджет", "Сохранение последнего известного заряда, не измерение в реальном времени.", Prefs.KEY_BATTERY_MEMORY, true);
        toggle("Find Device (экспериментально)", "Последняя сохранённая точка. Не GPS-трекер, точка может отсутствовать.", Prefs.KEY_FIND_DEVICE, false);
        toggle("Диагностические логи", "Длина и начало protocol-пакетов. По умолчанию выключено.", Prefs.KEY_DEBUG_LOG, false);
        body.addView(ui.gap(12));
        body.addView(idle(ui.button("Применить настройки через root", true,
                v -> background("Применение настроек", () -> {
                    RootOperations.applySettings(this, prefs);
                    post(() -> showMessage("Настройки записаны. Перезапустите Melody"));
                }))));
        body.addView(ui.gap(12));
        body.addView(idle(ui.button("Перезапустить Melody", false,
                v -> background("Перезапуск Melody", () -> {
                    RootOperations.restartMelody(); post(() -> showMessage("Успешно: Melody перезапущена"));
                }))));
        body.addView(ui.gap(28));
        body.addView(ui.title("Замена файла в Melody", 20));
        body.addView(ui.gap(8));
        body.addView(ui.caption("Выберите .bin на вкладке «Звуки». Здесь можно заменить только уже скачанную тему. Перед первой заменой сохраняется .bak рядом с оригиналом."));
        body.addView(ui.gap(12));
        body.addView(idle(ui.button("Выбрать тему Melody и заменить .bin", false, v -> chooseRootTarget())));
    }

    private void toggle(String title, String description, String key, boolean defaultValue) {
        Switch control = new Switch(this);
        control.setText(title);
        control.setTextSize(16);
        control.setTextColor(Ui.TEXT);
        control.setMinHeight(ui.dp(52));
        control.setSwitchPadding(ui.dp(12));
        control.setChecked(prefs.getBoolean(key, defaultValue));
        control.setOnCheckedChangeListener((button, checked) -> prefs.edit().putBoolean(key, checked).apply());
        body.addView(idle(control));
        body.addView(ui.caption(description));
        body.addView(ui.gap(16));
    }

    private void help() {
        body.addView(ui.title("Перед установкой", 28));
        body.addView(ui.gap(12));
        body.addView(ui.text("1. Спарьте наушники в настройках Android.\n\n2. Выберите совместимый .bin и нужное устройство.\n\n3. Проверьте профиль и подтвердите установку. Не отключайте Bluetooth до ответа наушников.", 16, Ui.TEXT));
        body.addView(ui.gap(24));
        body.addView(ui.title("Совместимость", 20));
        body.addView(ui.gap(8));
        body.addView(ui.caption("Подтверждённая модель: OnePlus Buds 4. Для других OnePlus/OPlus есть пользовательский профиль: UUID, channel, deviceType, id и размеры пакетов. Это не гарантия поддержки, чужой .bin использовать нельзя."));
        body.addView(ui.gap(20));
        body.addView(ui.title("Если нет ответа", 20));
        body.addView(ui.gap(8));
        body.addView(ui.caption("Закройте Melody/HeyMelody и отключите второй телефон с multipoint. Проверьте заряд и профиль. Автоматического перебора RFCOMM channels нет. Повторная установка начинается только после нового подтверждения."));
        body.addView(ui.gap(20));
        body.addView(ui.title("Где заводские звуки?", 20));
        body.addView(ui.gap(8));
        body.addView(ui.caption("Папка melody-model-dress хранит скачанные темы. Приложение не умеет читать заводские звуки из памяти наушников и не обещает восстановить их произвольным .bin."));
        body.addView(ui.gap(20));
        body.addView(ui.button("Инструкция и исходный код", false, v -> openUrl(REPO)));
        body.addView(ui.gap(12));
        body.addView(ui.button("Сообщить о проблеме", false, v -> openUrl(REPO + "/issues/new/choose")));
        body.addView(ui.gap(12));
        body.addView(ui.button("Настройки Bluetooth", false,
                v -> openIntent(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS))));
    }

    private void pickBin() {
        if (busy()) return;
        openIntentForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK_BIN);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_BIN || result != RESULT_OK || data == null || data.getData() == null || busy()) return;
        Uri uri = data.getData();
        background("Чтение и проверка .bin", () -> {
            String name = displayName(uri);
            byte[] bytes;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("Не удалось открыть выбранный файл");
                bytes = ToneContainer.readLimited(in);
            }
            ToneContainer loaded = ToneContainer.parse(bytes);
            File temp = new File(getFilesDir(), TransferService.TONE_FILE + ".new");
            try {
                try (FileOutputStream out = new FileOutputStream(temp)) { out.write(bytes); }
                Files.move(temp.toPath(), new File(getFilesDir(), TransferService.TONE_FILE).toPath(), StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(temp.toPath()); }
            prefs.edit().putString("tone_name", name).apply();
            post(() -> { tone = loaded; showMessage("Контейнер проверен: PROMPT_CRC совпадает"); });
        });
    }

    private void chooseDevice() {
        if (busy()) return;
        if (!hasBluetoothPermission()) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, BLUETOOTH_PERMISSION);
            return;
        }
        try {
            BluetoothAdapter adapter = getSystemService(BluetoothManager.class).getAdapter();
            if (adapter == null || !adapter.isEnabled()) {
                showMessage("Включите Bluetooth и спарьте наушники в настройках Android"); return;
            }
            List<BluetoothDevice> devices = new ArrayList<>(adapter.getBondedDevices());
            devices.sort(Comparator.comparing(this::deviceLabel));
            if (devices.isEmpty()) { showMessage("Нет спаренных устройств. Добавьте наушники в настройках Bluetooth"); return; }
            String[] names = new String[devices.size()];
            for (int i = 0; i < names.length; i++) names[i] = deviceLabel(devices.get(i)) + "\n" + devices.get(i).getAddress();
            new AlertDialog.Builder(this).setTitle("Спаренные устройства").setItems(names, (dialog, index) -> {
                address = devices.get(index).getAddress();
                deviceName = deviceLabel(devices.get(index));
                prefs.edit().putString("address", address).putString("device_name", deviceName).apply();
                showMessage("Выбраны: " + deviceName);
            }).setNegativeButton("Отмена", null).setNeutralButton("Настройки", (d, w) ->
                    openIntent(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS))).show();
        } catch (SecurityException e) { showMessage("Нет разрешения «Устройства поблизости»"); }
    }

    private String deviceLabel(BluetoothDevice device) {
        try {
            String name = device.getName();
            return name == null || name.trim().isEmpty() ? device.getAddress() : name;
        } catch (SecurityException e) { return device.getAddress(); }
    }

    private void chooseProfile() {
        if (busy()) return;
        new AlertDialog.Builder(this).setTitle("Профиль tone-протокола")
                .setItems(new String[]{"OnePlus Buds 4 (протокол v1.1.0)", "Свой профиль (экспериментально)"}, (d, which) -> {
                    if (which == 0) { profile = TransferProfile.buds4(); saveProfile(); render(); }
                    else editProfile();
                }).setNegativeButton("Отмена", null).show();
    }

    private void editProfile() {
        TransferProfile initial = profile.experimental ? profile : TransferProfile.customDefault();
        LinearLayout form = ui.column();
        form.setPadding(ui.dp(24), ui.dp(12), ui.dp(24), ui.dp(8));
        form.addView(ui.caption("Только для совместимого OPlus tone-сервиса. Параметры не определяются по Bluetooth-имени."));
        TextView error = ui.caption("");
        error.setVisibility(View.GONE);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        form.addView(error);
        EditText uuid = field(form, "RFCOMM UUID", initial.uuid.toString(), false);
        EditText channel = field(form, "Channel (0 = UUID / SDP)", "" + initial.channel, true);
        EditText type = field(form, "deviceType", "" + initial.deviceType, true);
        EditText id = field(form, "id набора (auto = из .bin)", initial.themeId == -1 ? "auto" : "" + initial.themeId, false);
        EditText chunk = field(form, "Chunk, bytes", "" + initial.chunkSize, true);
        EditText block = field(form, "Block, bytes", "" + initial.blockSize, true);
        EditText frame = field(form, "OPOv1 frame, bytes", "" + initial.frameSize, true);
        ScrollView scroll = new ScrollView(this); scroll.addView(form);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Свой профиль").setView(scroll)
                .setNegativeButton("Отмена", null).setPositiveButton("Сохранить", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                String theme = id.getText().toString().trim();
                profile = new TransferProfile(true, Integer.parseInt(type.getText().toString()),
                        uuid.getText().toString().trim(), Integer.parseInt(channel.getText().toString()),
                        theme.equalsIgnoreCase("auto") ? -1 : Long.parseLong(theme),
                        Integer.parseInt(chunk.getText().toString()), Integer.parseInt(block.getText().toString()),
                        Integer.parseInt(frame.getText().toString()));
                saveProfile(); dialog.dismiss(); render();
            } catch (IllegalArgumentException e) {
                error.setText("Ошибка профиля: " + e.getMessage());
                error.setVisibility(View.VISIBLE);
                scroll.smoothScrollTo(0, 0);
            }
        }));
        dialog.show();
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    private EditText field(LinearLayout parent, String label, String value, boolean numeric) {
        parent.addView(ui.gap(12));
        TextView caption = ui.caption(label);
        parent.addView(caption);
        EditText field = new EditText(this);
        field.setId(View.generateViewId()); caption.setLabelFor(field.getId());
        field.setText(value); field.setTextSize(15); field.setTextColor(Ui.TEXT);
        field.setMinHeight(ui.dp(48));
        field.setInputType(numeric ? InputType.TYPE_CLASS_NUMBER : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setSingleLine(true);
        parent.addView(field, new LinearLayout.LayoutParams(-1, -2));
        return field;
    }

    private void confirmInstall() {
        if (busy() || tone == null || address == null || service == null) return;
        if (!hasBluetoothPermission()) { chooseDevice(); return; }
        String note = profile.experimental ? "Экспериментальный профиль. Эта модель не подтверждена аппаратным тестом. "
                : "Профиль OnePlus Buds 4. ";
        new AlertDialog.Builder(this).setTitle("Установить звуковой набор?")
                .setMessage(deviceName + "\n" + prefs.getString("tone_name", "Набор .bin") + "\n\nid = "
                        + (profile.themeId == -1 ? tone.themeId : profile.themeId) + "\n\n" + note
                        + "Набор должен быть для вашей модели. Закройте Melody и не отключайте наушники до завершения.")
                .setNegativeButton("Отмена", null).setPositiveButton("Установить", (d, w) -> {
                    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_PERMISSION);
                    else startTransfer();
                }).show();
    }

    private void startTransfer() {
        if (busy() || tone == null || address == null || service == null || !hasBluetoothPermission()) return;
        try {
            startForegroundService(TransferService.request(this, address, profile, tone.sha256));
            message = "Запуск передачи";
        } catch (RuntimeException e) { showMessage("Не удалось начать передачу: " + e.getMessage()); }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == BLUETOOTH_PERMISSION) {
            if (hasBluetoothPermission()) chooseDevice();
            else showMessage("Разрешите «Устройства поблизости» в настройках приложения");
        } else if (request == NOTIFICATION_PERMISSION) startTransfer();
    }

    private boolean hasBluetoothPermission() {
        return Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    private void chooseRootTarget() {
        if (busy()) return;
        if (tone == null) { showMessage("Сначала выберите .bin на вкладке «Звуки»"); return; }
        background("Поиск скачанных тем Melody через root", () -> {
            List<String> paths = RootOperations.targets();
            post(() -> {
                if (paths.isEmpty()) { showMessage("Темы не найдены. Скачайте совместимую тему в Melody"); return; }
                new AlertDialog.Builder(this).setTitle("Заменить скачанную тему")
                        .setItems(paths.toArray(new String[0]), (dialog, index) ->
                                new AlertDialog.Builder(this).setTitle("Заменить файл?")
                                        .setMessage(paths.get(index) + "\n\nЕсли тема заменялась в v1.1.0, сначала заново скачайте оригинал в Melody. Не принимайте изменённый файл за исходник. Новая резервная копия останется рядом с суффиксом .melodytweaks.bak.")
                                        .setNegativeButton("Отмена", null).setPositiveButton("Заменить", (d, w) ->
                                                background("Замена .bin в Melody", () -> {
                                                    RootOperations.install(new File(getFilesDir(), TransferService.TONE_FILE), paths.get(index), tone.sha256);
                                                    post(() -> showMessage("Успешно: файл заменён и проверен. Примените тему в Melody"));
                                                })).show()).setNegativeButton("Отмена", null).show();
            });
        });
    }

    private TransferProfile loadProfile() {
        try {
            if (!prefs.getBoolean("custom_profile", false)) return TransferProfile.buds4();
            return new TransferProfile(true, prefs.getInt("deviceType", 4), prefs.getString("uuid", TransferProfile.OPLUS_UUID),
                    prefs.getInt("channel", 0), prefs.getLong("themeId", -1), prefs.getInt("chunk", 4560),
                    prefs.getInt("block", 36480), prefs.getInt("frame", 660));
        } catch (IllegalArgumentException e) { return TransferProfile.buds4(); }
    }

    private void saveProfile() {
        prefs.edit().putBoolean("custom_profile", profile.experimental).putInt("deviceType", profile.deviceType)
                .putString("uuid", profile.uuid.toString()).putInt("channel", profile.channel).putLong("themeId", profile.themeId)
                .putInt("chunk", profile.chunkSize).putInt("block", profile.blockSize).putInt("frame", profile.frameSize).apply();
    }

    private boolean busy() { return working || (service != null && service.state().busy); }
    private View idle(View view) { idleControls.add(view); return view; }

    private void refresh() {
        if (body == null || isDestroyed()) return;
        boolean running = service != null && service.state().busy;
        for (View view : idleControls) view.setEnabled(!busy());
        if (fileInfo != null) fileInfo.setText(tone == null
                ? "Файл не выбран. Подойдёт Melody tone-контейнер с корректным PROMPT_CRC."
                : prefs.getString("tone_name", "Набор .bin") + "\n" + String.format(Locale.ROOT, "%.1f KiB · %d слотов · id %d",
                tone.data.length / 1024.0, tone.slotCount, tone.themeId) + "\nPROMPT_CRC проверен");
        if (deviceInfo != null) deviceInfo.setText(address == null ? "Устройство не выбрано" : deviceName + "\n" + address);
        if (install != null) install.setEnabled(!busy() && tone != null && address != null && service != null);
        if (progress != null) { progress.setVisibility(running ? View.VISIBLE : View.GONE); progress.setProgress(running ? service.state().percent : 0); }
        if (cancel != null) { cancel.setVisibility(running ? View.VISIBLE : View.GONE); cancel.setEnabled(running); }
        if (status != null) status.setText(message);
    }

    private interface Work { void run() throws Exception; }
    private void background(String label, Work work) {
        if (busy()) return;
        working = true; showMessage(label);
        io.execute(() -> {
            try { work.run(); }
            catch (Exception e) { post(() -> showMessage("Ошибка: " + e.getMessage())); }
            finally { post(() -> { working = false; refresh(); }); }
        });
    }

    private void post(Runnable task) { runOnUiThread(() -> { if (!isDestroyed()) task.run(); }); }
    private void showMessage(String value) { message = value; refresh(); }
    private void openUrl(String url) { openIntent(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
    private void openIntent(Intent intent) {
        try { startActivity(intent); }
        catch (RuntimeException e) { showMessage("Не найдено приложение для этого действия"); }
    }
    private void openIntentForResult(Intent intent, int request) {
        try { startActivityForResult(intent, request); }
        catch (RuntimeException e) { showMessage("Не найден системный выбор файлов"); }
    }
    private String displayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) { String name = cursor.getString(0); if (name != null) return name; }
        } catch (RuntimeException ignored) { }
        String last = uri.getLastPathSegment();
        return last == null ? "Набор .bin" : last;
    }
}
