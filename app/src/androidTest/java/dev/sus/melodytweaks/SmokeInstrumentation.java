package dev.sus.melodytweaks;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Emulator-only integration checks; never attempts a transfer to paired hardware. */
public final class SmokeInstrumentation extends Instrumentation {
    private int assertions;
    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            check("ranchu".equals(Build.HARDWARE) || "goldfish".equals(Build.HARDWARE), "Only an Android emulator may run this test");
            Context target = getTargetContext();
            try (InputStream in = getContext().getAssets().open("oneplus-buds4-fnaf.bin");
                 FileOutputStream out = new FileOutputStream(new File(target.getFilesDir(), TransferService.TONE_FILE))) {
                byte[] buffer = new byte[8192]; int count;
                while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            }
            target.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE).edit().putString("tone_name", "FNAF.bin").commit();
            Activity activity = startActivitySync(new Intent(target, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitForIdleSync();
            check(!activity.isFinishing(), "Activity launched");
            CountDownLatch connected = new CountDownLatch(1);
            TransferService[] service = new TransferService[1];
            ServiceConnection binding = new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                    service[0] = ((TransferService.LocalBinder) binder).service(); connected.countDown();
                }
                @Override public void onServiceDisconnected(ComponentName name) { }
            };
            check(target.bindService(new Intent(target, TransferService.class), binding, Context.BIND_AUTO_CREATE), "Service binding");
            check(connected.await(5, TimeUnit.SECONDS), "Service connected");
            check(!service[0].state().busy, "Idle service");
            // The all-zero MAC is deliberately not a bonded device. The service must reject before connect/write.
            CountDownLatch failed = new CountDownLatch(1);
            TransferService.Listener listener = state -> {
                if (!state.busy && (state.message.startsWith("Ошибка:") || state.message.startsWith("Не удалось"))) failed.countDown();
            };
            runOnMainSync(() -> service[0].listen(listener));
            target.startForegroundService(TransferService.request(target, "00:00:00:00:00:00", TransferProfile.buds4(),
                    ToneContainer.read(new File(target.getFilesDir(), TransferService.TONE_FILE)).sha256));
            check(failed.await(10, TimeUnit.SECONDS), "Foreground service reports failure");
            runOnMainSync(() -> service[0].unlisten(listener));
            check(!service[0].state().busy, "Service failure terminates");
            check(service[0].state().message.startsWith("Ошибка:") || service[0].state().message.startsWith("Не удалось"), "No false success without Bluetooth");
            check(service[0].state().percent != 100, "No 100 percent on failure");
            CountDownLatch changedFile = new CountDownLatch(1);
            TransferService.Listener mismatch = state -> {
                if (!state.busy && state.message.contains("Выбранный файл изменился")) changedFile.countDown();
            };
            runOnMainSync(() -> service[0].listen(mismatch));
            target.startForegroundService(TransferService.request(target, "00:00:00:00:00:00", TransferProfile.buds4(), "wrong-sha"));
            check(changedFile.await(10, TimeUnit.SECONDS), "Changed file rejected before Bluetooth");
            runOnMainSync(() -> service[0].unlisten(mismatch));
            service[0].cancel();
            check(!service[0].state().busy, "Cancel while idle is a no-op");
            File incoming = new File(target.getFilesDir(), "Melody-FNAF.bin");
            ToneContainer original = ToneContainer.read(new File(target.getFilesDir(), TransferService.TONE_FILE));
            try (FileOutputStream out = new FileOutputStream(incoming)) { out.write(original.data); }
            MainActivity mainActivity = (MainActivity) activity;
            java.lang.reflect.Field executorField = MainActivity.class.getDeclaredField("io");
            executorField.setAccessible(true);
            java.util.concurrent.ExecutorService executor = (java.util.concurrent.ExecutorService) executorField.get(mainActivity);
            runOnMainSync(() -> mainActivity.onActivityResult(100, Activity.RESULT_OK, new Intent().setData(android.net.Uri.fromFile(incoming))));
            executor.submit(() -> {}).get(5, TimeUnit.SECONDS);
            waitForIdleSync();
            check(target.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE).getString("tone_name", "").equals("Melody-FNAF.bin"), "Picker result is imported");
            File invalid = new File(target.getFilesDir(), "invalid.bin");
            try (FileOutputStream out = new FileOutputStream(invalid)) { out.write(new byte[]{1, 2, 3}); }
            runOnMainSync(() -> mainActivity.onActivityResult(100, Activity.RESULT_OK, new Intent().setData(android.net.Uri.fromFile(invalid))));
            executor.submit(() -> {}).get(5, TimeUnit.SECONDS);
            waitForIdleSync();
            check(ToneContainer.read(new File(target.getFilesDir(), TransferService.TONE_FILE)).sha256.equals(original.sha256), "Invalid picker result does not replace valid file");
            runOnMainSync(activity::recreate);
            waitForIdleSync();
            target.unbindService(binding);
            result.putString("stream", "Android integration: " + assertions + " assertions passed\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable e) {
            result.putString("stream", "FAILED: " + android.util.Log.getStackTraceString(e));
            finish(Activity.RESULT_CANCELED, result);
        }
    }
    private void check(boolean value, String description) {
        if (!value) throw new AssertionError(description);
        assertions++;
    }
}
