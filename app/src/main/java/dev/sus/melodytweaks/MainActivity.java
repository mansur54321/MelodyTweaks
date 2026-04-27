package dev.sus.melodytweaks;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.database.Cursor;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

public final class MainActivity extends Activity {
    private static final int PICK_BIN = 100;
    private static final String AUTHOR_GITHUB = "https://github.com/mansur54321";
    private static final int BASE = Color.rgb(30, 30, 46);
    private static final int MANTLE = Color.rgb(24, 24, 37);
    private static final int SURFACE = Color.rgb(49, 50, 68);
    private static final int SURFACE_SOFT = Color.rgb(40, 41, 54);
    private static final int BORDER = Color.rgb(69, 71, 90);
    private static final int TEXT = Color.rgb(205, 214, 244);
    private static final int SUBTEXT = Color.rgb(166, 173, 200);
    private static final int MUTED_MAUVE = Color.rgb(180, 142, 220);
    private static final int MUTED_BLUE = Color.rgb(116, 151, 205);
    private static final int MUTED_GREEN = Color.rgb(134, 181, 130);
    private static final int MUTED_PEACH = Color.rgb(204, 137, 102);

    private SharedPreferences preferences;
    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        preferences = getSharedPreferences(Prefs.NAME, MODE_PRIVATE);
        ensureDefaults();
        setContentView(createContent());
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
        subtitle.setText("Настройки применяются после перезапуска приложения наушников. Для установки звукового набора нужен root через su.");
        subtitle.setTextSize(14);
        subtitle.setTextColor(SUBTEXT);
        subtitle.setPadding(0, dp(8), 0, dp(16));
        root.addView(subtitle);

        root.addView(sectionTitle("Функции"));
        root.addView(card(checkBox("Замена звукового набора", Prefs.KEY_DRESS_SHA), MUTED_MAUVE));
        root.addView(card(checkBox("Память заряда и виджет", Prefs.KEY_BATTERY_MEMORY), MUTED_BLUE));
        root.addView(card(checkBox("Геопозиция / Find Device", Prefs.KEY_FIND_DEVICE), MUTED_GREEN));

        root.addView(sectionTitle("Тема"));

        Button pick = new Button(this);
        pick.setText("Выбрать и установить .bin набор");
        styleButton(pick, SURFACE, TEXT);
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
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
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
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, 0, dp(12));
        button.setLayoutParams(params);
    }

    private static int blend(int first, int second) {
        return Color.rgb(
                (Color.red(first) + Color.red(second)) / 2,
                (Color.green(first) + Color.green(second)) / 2,
                (Color.blue(first) + Color.blue(second)) / 2);
    }

    private void openBinPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, PICK_BIN);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_BIN || resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }

        Uri uri = data.getData();
        String name = displayName(uri);
        if (name == null || !name.toLowerCase().endsWith(".bin")) {
            Toast.makeText(this, "Выбери файл .bin", Toast.LENGTH_SHORT).show();
            return;
        }

        try {
            File local = new File(getFilesDir(), "selected_theme.bin");
            try (InputStream in = getContentResolver().openInputStream(uri);
                 FileOutputStream out = new FileOutputStream(local)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
            }

            String source = quote(local.getAbsolutePath());
            String target = quote(Prefs.TARGET_DRESS);
            String command = "owner=$(stat -c '%u:%g' /data/user_de/0/com.oplus.melody/files/melody-model-dress/tone_065414 2>/dev/null || echo 0:0); "
                    + "cp " + source + " " + target + " && chown $owner " + target + " && chmod 660 " + target;
            runSu(command);
        } catch (Throwable t) {
            status("Ошибка установки .bin: " + t.getMessage());
        }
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
            preferences.edit()
                    .putBoolean(Prefs.KEY_DRESS_SHA, true)
                    .putBoolean(Prefs.KEY_BATTERY_MEMORY, true)
                    .putBoolean(Prefs.KEY_FIND_DEVICE, true)
                    .commit();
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
}
