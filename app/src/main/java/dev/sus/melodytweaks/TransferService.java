package dev.sus.melodytweaks;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class TransferService extends Service {
    private static final String CHANNEL = "tone_transfer";
    private static final int NOTIFICATION = 42;
    private static final String CANCEL = "dev.sus.melodytweaks.CANCEL";
    public static final String TONE_FILE = "selected_tone.bin";
    public interface Listener { void changed(State state); }
    public static final class State {
        public final boolean busy;
        public final int percent;
        public final String message;
        State(boolean busy, int percent, String message) {
            this.busy = busy; this.percent = percent; this.message = message;
        }
    }
    public final class LocalBinder extends Binder {
        public TransferService service() { return TransferService.this; }
    }
    private final LocalBinder binder = new LocalBinder();
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile State state = new State(false, 0, "Выберите набор и спаренные наушники");
    private volatile boolean cancelled;
    private volatile boolean timedOut;
    private volatile BluetoothSocket activeSocket;
    private volatile long socketDeadline;
    private volatile long sessionDeadline;
    private Thread worker;
    private volatile boolean destroyed;

    public static Intent request(android.content.Context context, String address, TransferProfile p, String sha256) {
        return new Intent(context, TransferService.class).putExtra("address", address)
                .putExtra("experimental", p.experimental).putExtra("deviceType", p.deviceType)
                .putExtra("uuid", p.uuid.toString()).putExtra("channel", p.channel)
                .putExtra("themeId", p.themeId).putExtra("chunk", p.chunkSize)
                .putExtra("block", p.blockSize).putExtra("frame", p.frameSize).putExtra("sha256", sha256);
    }

    @Override public IBinder onBind(Intent intent) { return binder; }
    public State state() { return state; }
    public void listen(Listener listener) { listeners.add(listener); listener.changed(state); }
    public void unlisten(Listener listener) { listeners.remove(listener); }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) { stopSelf(); return START_NOT_STICKY; }
        if (CANCEL.equals(intent.getAction())) { cancel(); return START_NOT_STICKY; }
        if (state.busy) return START_NOT_STICKY;
        cancelled = false;
        timedOut = false;
        try {
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel(CHANNEL, "Установка звуков", NotificationManager.IMPORTANCE_LOW));
            Notification notification = notification("Проверка набора", 0);
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            } else startForeground(NOTIFICATION, notification);
            TransferProfile profile = new TransferProfile(intent.getBooleanExtra("experimental", false),
                    intent.getIntExtra("deviceType", 4), intent.getStringExtra("uuid"),
                    intent.getIntExtra("channel", 0), intent.getLongExtra("themeId", -1),
                    intent.getIntExtra("chunk", 4560), intent.getIntExtra("block", 36480),
                    intent.getIntExtra("frame", 660));
            update(true, 0, "Проверка набора");
            worker = new Thread(() -> runTransfer(intent.getStringExtra("address"), profile, intent.getStringExtra("sha256")), "ToneTransfer");
            worker.start();
        } catch (Exception e) {
            update(false, 0, "Не удалось начать: " + e.getMessage());
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    public void cancel() {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post(this::cancel); return; }
        if (!state.busy) return;
        cancelled = true;
        closeSocket();
        if (worker != null) worker.interrupt();
        update(true, state.percent, "Отмена передачи");
    }

    private void runTransfer(String address, TransferProfile profile, String expectedSha) {
        State finished;
        sessionDeadline = System.nanoTime() + 600_000_000_000L;
        PowerManager.WakeLock lock = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MelodyTweaks:ToneTransfer");
        ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor();
        watchdog.scheduleWithFixedDelay(() -> {
            synchronized (TransferService.this) {
                if (activeSocket != null && (System.nanoTime() > socketDeadline || System.nanoTime() > sessionDeadline)) {
                    timedOut = true;
                    closeSocket();
                }
            }
        }, 1, 1, TimeUnit.SECONDS);
        try {
            lock.acquire(10 * 60 * 1000L);
            ToneContainer tone = ToneContainer.read(new File(getFilesDir(), TONE_FILE));
            if (!tone.sha256.equals(expectedSha)) throw new IOException("Выбранный файл изменился. Выберите набор и подтвердите его заново");
            if (tone.data.length / Math.min(profile.chunkSize, profile.blockSize) > 65536)
                throw new IOException("Слишком много packets: увеличьте chunk/block");
            if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) throw new IOException("Нет разрешения Bluetooth");
            BluetoothAdapter adapter = getSystemService(android.bluetooth.BluetoothManager.class).getAdapter();
            if (adapter == null || !adapter.isEnabled()) throw new IOException("Включите Bluetooth");
            BluetoothDevice device = adapter.getRemoteDevice(address);
            if (device.getBondState() != BluetoothDevice.BOND_BONDED) throw new IOException("Сначала спарьте наушники в настройках Android");
            List<Integer> channels = new ArrayList<>();
            channels.add(profile.channel);
            if (!profile.experimental) channels.add(15);
            ToneTransfer transfer = null;
            Exception last = null;
            for (int channel : channels) {
                checkCancelled();
                try {
                    update(true, 0, channel == 0 ? "Подключение по UUID / SDP" : "Подключение: RFCOMM channel " + channel);
                    BluetoothSocket socket = channel == 0 ? device.createRfcommSocketToServiceRecord(profile.uuid)
                            : (BluetoothSocket) BluetoothDevice.class.getMethod("createRfcommSocket", int.class).invoke(device, channel);
                    synchronized (this) {
                        try { checkCancelled(); }
                        catch (IOException e) { socket.close(); throw e; }
                        activeSocket = socket;
                        socketDeadline = System.nanoTime() + 15_000_000_000L;
                    }
                    socket.connect();
                    ToneTransfer candidate = new ToneTransfer(new SocketConnection(socket), profile);
                    update(true, 0, "Проверка tone-протокола");
                    candidate.sync();
                    transfer = candidate;
                    break;
                } catch (Exception e) {
                    last = e;
                    closeSocket();
                    if (cancelled || Thread.currentThread().isInterrupted()) throw e;
                    timedOut = false;
                }
            }
            if (transfer == null) throw new IOException("Нет соединения с tone-сервисом. "
                    + (last == null ? "Проверьте профиль" : last.getMessage()), last);
            transfer.upload(tone, (stage, percent) -> update(true, percent, stage));
            finished = new State(false, 100, "Набор установлен. Наушники подтвердили применение");
        } catch (Exception e) {
            finished = new State(false, state.percent, cancelled ? "Передача отменена. Набор не подтверждён"
                    : "Ошибка: " + (timedOut ? "Истекло время Bluetooth-операции" : e.getMessage()));
        } finally {
            closeSocket();
            watchdog.shutdownNow();
            if (lock.isHeld()) lock.release();
        }
        State result = finished;
        main.post(() -> {
            update(false, result.percent, result.message);
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        });
    }

    private void checkCancelled() throws IOException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new IOException("Передача отменена");
        if (timedOut) throw new IOException("Истекло время Bluetooth-операции");
        if (System.nanoTime() > sessionDeadline) throw new IOException("Превышен лимит передачи 10 минут");
    }

    private final class SocketConnection implements ToneTransfer.Connection {
        private final BluetoothSocket socket;
        SocketConnection(BluetoothSocket socket) { this.socket = socket; }
        @Override public InputStream input() throws IOException { return socket.getInputStream(); }
        @Override public OutputStream output() throws IOException {
            checkCancelled();
            socketDeadline = System.nanoTime() + 20_000_000_000L;
            return socket.getOutputStream();
        }
        @Override public void checkCancelled() throws IOException { TransferService.this.checkCancelled(); }
    }

    private synchronized void closeSocket() {
        BluetoothSocket socket = activeSocket;
        activeSocket = null;
        if (socket != null) try { socket.close(); } catch (IOException ignored) { }
    }

    private void update(boolean busy, int percent, String message) {
        State next = new State(busy, percent, message);
        state = next;
        main.post(() -> {
            if (destroyed || state != next) return;
            for (Listener listener : listeners) listener.changed(next);
            if (next.busy) getSystemService(NotificationManager.class).notify(NOTIFICATION,
                    notification(next.message, next.percent));
        });
    }

    private Notification notification(String message, int progress) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent cancel = PendingIntent.getService(this, 1, new Intent(this, TransferService.class).setAction(CANCEL), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Melody Tweaks").setContentText(message).setContentIntent(open)
                .setOngoing(true).setOnlyAlertOnce(true).setProgress(100, progress, false)
                .addAction(new Notification.Action.Builder(null, "Отменить", cancel).build()).build();
    }

    @Override public void onDestroy() {
        destroyed = true;
        cancelled = true;
        closeSocket();
        if (worker != null && worker.isAlive()) worker.interrupt();
        listeners.clear();
        super.onDestroy();
    }
}
