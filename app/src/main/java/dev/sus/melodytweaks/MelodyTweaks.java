package dev.sus.melodytweaks;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.view.View;
import android.widget.Toast;
import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.Field;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public final class MelodyTweaks implements IXposedHookLoadPackage {
    private static final String TARGET = "com.oplus.melody";
    private static final Map<String, Battery> batteries = new ConcurrentHashMap<>();
    private static final Properties settings = new Properties();
    private static final List<String> dataDirs = new ArrayList<>();
    private static boolean installed;

    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam load) {
        if (!TARGET.equals(load.packageName)) return;
        XposedHelpers.findAndHookMethod(Application.class, "attach", Context.class, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (param.args[0] instanceof Context) attach((Context) param.args[0]);
            }
        });
    }

    private static synchronized void attach(Context app) {
        if (installed) return;
        try {
            PackageInfo info = app.getPackageManager().getPackageInfo(TARGET, 0);
            long code = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
            if (code != 16005001 || !"16.5.1".equals(info.versionName)) {
                log("unsupported Melody " + info.versionName + " (" + code + "), hooks not installed");
                return;
            }
            dataDirs.clear();
            dataDirs.add(app.getApplicationInfo().dataDir);
            dataDirs.add(app.getApplicationInfo().deviceProtectedDataDir);
            try { dataDirs.add((String) XposedHelpers.getObjectField(app.getApplicationInfo(), "credentialProtectedDataDir")); }
            catch (Throwable ignored) { }
            settings.clear();
            File file = new File(app.getFilesDir(), Prefs.SETTINGS_NAME);
            try (FileInputStream in = new FileInputStream(file)) { settings.load(in); }
            catch (Exception e) { log("settings unavailable: all hooks disabled until Apply + restart"); return; }
            ClassLoader loader = app.getClassLoader();
            if (enabled(Prefs.KEY_DRESS_SHA)) hookDress(loader);
            if (enabled(Prefs.KEY_BATTERY_MEMORY)) {
                hookBatteryStore(loader);
                hookCardData(loader);
                hookSeedling(loader);
                hookCardRenderer(loader, "d6.a");
                hookCardRenderer(loader, "d6.b");
                hookDeviceCard(loader);
                hookProvider(loader);
            }
            if (enabled(Prefs.KEY_FIND_DEVICE)) {
                hookFindFeature(loader);
                hookMapButton(loader);
            }
            if (enabled(Prefs.KEY_DEBUG_LOG)) hookPacketLogs(loader);
            installed = true;
            log("adapter Melody 16.5.1 installed; each unsupported hook is skipped independently");
        } catch (Exception e) { log("attach failed: " + e.getClass().getSimpleName()); }
    }

    private static boolean enabled(String key) { return HookPolicy.enabled(settings, key); }

    private static void hookDress(ClassLoader loader) {
        attempt("dress SHA", () -> XposedHelpers.findAndHookMethod("com.oplus.melody.common.util.k", loader,
                "m", File.class, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            File file = (File) param.args[0];
                            if (file == null) return;
                            String root = dressRoot(file);
                            if (root == null || !file.getName().endsWith(".bin")) return;
                            File backup = new File(file.getPath() + ".melodytweaks.bak");
                            if (!backup.getCanonicalPath().startsWith(root) || !backup.isFile()) return;
                            ToneContainer custom = ToneContainer.read(file);
                            ToneContainer original = ToneContainer.read(backup);
                            custom.checkReplacementFor(original);
                            byte[] digest = MessageDigest.getInstance("SHA-256").digest(original.data);
                            StringBuilder hex = new StringBuilder(64);
                            for (byte value : digest) hex.append(String.format(java.util.Locale.ROOT, "%02x", value & 0xff));
                            param.setResult(hex.toString());
                        } catch (Exception ignored) { /* Original verifier remains in charge on unknown layouts. */ }
                    }
                }));
    }

    private static String dressRoot(File file) throws java.io.IOException {
        for (String dataDir : dataDirs) {
            if (dataDir == null) continue;
            String root = new File(dataDir, "files/melody-model-dress").getCanonicalPath() + "/";
            if (file.getCanonicalPath().startsWith(root)) return root;
        }
        return null;
    }

    private static void hookBatteryStore(ClassLoader loader) {
        attempt("battery store", () -> XposedHelpers.findAndHookMethod("z5.b", loader, "b", int.class, int.class,
                int.class, String.class, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        String mac = (String) param.args[3];
                        if (mac == null || mac.isEmpty()) return;
                        Battery old = battery(loader, mac);
                        Battery next = new Battery(HookPolicy.battery((Integer) param.args[0], old.box),
                                HookPolicy.battery((Integer) param.args[1], old.left),
                                HookPolicy.battery((Integer) param.args[2], old.right));
                        batteries.put(mac, next);
                        param.args[0] = next.box; param.args[1] = next.left; param.args[2] = next.right;
                    }
                }));
    }

    private static void hookCardData(ClassLoader loader) {
        attempt("card data", () -> XposedHelpers.findAndHookMethod("d6.d", loader, "apply", Object.class, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (param.hasThrowable()) return;
                Object data = param.getResult();
                if (data == null || !"d6.g".equals(data.getClass().getName())) return;
                String mac = string(data, "getMDeviceId");
                if (mac == null) return;
                Battery saved = battery(loader, mac);
                boolean connected = bool(data, "getConnected");
                try {
                    Object copy = XposedHelpers.newInstance(data.getClass(), mac, string(data, "getDeviceName"),
                            string(data, "getProductId"), number(data, "getProductColor"), string(data, "getProductType"),
                            string(data, "getProductImageSrc"), HookPolicy.battery(number(data, "getLeftBattery"), saved.left),
                            connected && bool(data, "getLeftCharging"), HookPolicy.battery(number(data, "getRightBattery"), saved.right),
                            connected && bool(data, "getRightCharging"), HookPolicy.battery(number(data, "getBoxBattery"), saved.box),
                            connected && bool(data, "getBoxCharging"), XposedHelpers.callMethod(data, "getNoiseReduction"),
                            XposedHelpers.callMethod(data, "getNoiseTransparent"), XposedHelpers.callMethod(data, "getNoiseClose"),
                            bool(data, "getNoiseEnabled"), connected);
                    param.setResult(copy);
                } catch (Throwable ignored) { }
            }
        }));
    }

    private static void hookSeedling(ClassLoader loader) {
        attempt("seedling", () -> XposedHelpers.findAndHookMethod("s7.d", loader, "a", XposedHelpers.findClass("s7.a", loader),
                new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        Object data = param.args[0];
                        if (data == null) return;
                        String mac = string(data, "getMAddress");
                        if (mac == null) return;
                        Battery saved = battery(loader, mac);
                        boolean connected = bool(data, "getMConnected");
                        try {
                            param.args[0] = XposedHelpers.newInstance(data.getClass(), mac, string(data, "getMName"),
                                    string(data, "getMType"), connected, HookPolicy.battery(number(data, "getMLeftPower"), saved.left),
                                    connected && bool(data, "getMLeftCharge"), HookPolicy.battery(number(data, "getMRightPower"), saved.right),
                                    connected && bool(data, "getMRightCharge"));
                        } catch (Throwable ignored) { }
                    }
                }));
    }

    private static void hookCardRenderer(ClassLoader loader, String name) {
        attempt(name + " battery renderer", () -> XposedHelpers.findAndHookMethod(name, loader, "h", int.class,
                boolean.class, String.class, XposedHelpers.findClass("com.oplus.smartenginehelper.dsl.DSLCoder", loader), new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            Object card = XposedHelpers.getObjectField(param.thisObject, "f18312a");
                            String mac = string(card, "getMDeviceId");
                            if (mac == null) return;
                            Battery b = battery(loader, mac);
                            String type = (String) param.args[2];
                            int saved = "Box".equals(type) ? b.box : "Left".equals(type) ? b.left : "Right".equals(type) ? b.right : -1;
                            param.args[0] = HookPolicy.battery((Integer) param.args[0], saved);
                            if (!bool(card, "getConnected")) param.args[1] = false;
                        } catch (Throwable ignored) { }
                    }
                }));
    }

    private static void hookDeviceCard(ClassLoader loader) {
        attempt("device card", () -> {
            int count = XposedBridge.hookAllConstructors(XposedHelpers.findClass("M6.a", loader), new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.hasThrowable()) return;
                    try {
                        Object card = param.thisObject;
                        String mac = string(card, "getAddress");
                        if (mac == null) return;
                        Battery saved = battery(loader, mac);
                        XposedHelpers.setIntField(card, "mBoxBatteryLevel", HookPolicy.battery(number(card, "getBoxBatteryLevel"), saved.box));
                        XposedHelpers.setIntField(card, "mLeftBatteryLevel", HookPolicy.battery(number(card, "getLeftBatteryLevel"), saved.left));
                        XposedHelpers.setIntField(card, "mRightBatteryLevel", HookPolicy.battery(number(card, "getRightBatteryLevel"), saved.right));
                    } catch (Throwable ignored) { }
                }
            }).size();
            if (count == 0) throw new IllegalStateException("no constructors");
        });
    }

    private static void hookProvider(ClassLoader loader) {
        for (String method : new String[]{"h", "i"}) attempt("provider " + method, () -> {
            int count = XposedBridge.hookAllMethods(XposedHelpers.findClass("m7.h", loader), method, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.hasThrowable()) return;
                    Object info = param.getResult();
                    if (info == null || !"com.oplus.mydevices.sdk.device.DeviceInfo".equals(info.getClass().getName())) return;
                    try {
                        Object live = XposedHelpers.callMethod(info, "getBatteryInfoList");
                        if (live instanceof List && !((List<?>) live).isEmpty()) return;
                        String mac = string(info, "getMacAddress");
                        if (mac == null) return;
                        Battery b = battery(loader, mac);
                        List<Object> list = new ArrayList<>();
                        addBattery(loader, list, "BOX", b.box);
                        addBattery(loader, list, "LEFT", b.left);
                        addBattery(loader, list, "RIGHT", b.right);
                        if (!list.isEmpty()) XposedHelpers.callMethod(info, "setBatteryInfoList", list);
                    } catch (Throwable ignored) { }
                }
            }).size();
            if (count == 0) throw new IllegalStateException("no matching methods");
        });
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void addBattery(ClassLoader loader, List<Object> list, String type, int level) {
        if (level < 0 || level > 100) return;
        Object kind = Enum.valueOf((Class) XposedHelpers.findClass("com.oplus.mydevices.sdk.device.BatteryType", loader), type);
        list.add(XposedHelpers.newInstance(XposedHelpers.findClass("com.oplus.mydevices.sdk.device.BatteryInfo", loader), kind, level, false));
    }

    private static Battery battery(ClassLoader loader, String mac) {
        Battery cached = batteries.get(mac);
        if (cached != null) return cached;
        return new Battery(persisted(loader, mac, 1), persisted(loader, mac, 2), persisted(loader, mac, 3));
    }

    private static int persisted(ClassLoader loader, String mac, int type) {
        try {
            Object value = XposedHelpers.callStaticMethod(XposedHelpers.findClass("z5.b", loader), "a", type, mac);
            return value instanceof Integer ? HookPolicy.battery((Integer) value, -1) : -1;
        } catch (Throwable ignored) { return -1; }
    }

    private static void hookFindFeature(ClassLoader loader) {
        for (String name : new String[]{"getFindDevice", "getHeyFindDevice"}) attempt(name, () ->
                XposedHelpers.findAndHookMethod("com.oplus.melody.common.data.WhitelistConfigDTO$Function", loader, name, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        if (!param.hasThrowable() && Integer.valueOf(0).equals(param.getResult())) param.setResult(1);
                    }
                }));
        attempt("FindDevice adapter", () -> XposedHelpers.findAndHookMethod("j7.n", loader, "c", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (!param.hasThrowable() && param.getResult() instanceof Boolean) param.setResult(true);
            }
        }));
    }

    private static void hookMapButton(ClassLoader loader) {
        attempt("FindDevice map", () -> XposedHelpers.findAndHookMethod(
                "com.oplus.melody.ui.component.finddevice.preference.FindDevicePreference", loader, "onBindViewHolder",
                XposedHelpers.findClass("androidx.preference.m", loader), new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        if (param.hasThrowable()) return;
                        try {
                            Context ctx = (Context) XposedHelpers.callMethod(param.thisObject, "getContext");
                            int id = ctx.getResources().getIdentifier("viewmap_select_button", "id", TARGET);
                            if (id == 0) return;
                            Object result = XposedHelpers.callMethod(param.args[0], "a", id);
                            if (!(result instanceof View)) return;
                            View button = (View) result;
                            button.setVisibility(View.VISIBLE);
                            Object preference = param.thisObject;
                            button.setOnClickListener(v -> openSavedMap(v.getContext(), preference));
                        } catch (Throwable ignored) { }
                    }
                }));
    }

    private static void openSavedMap(Context ctx, Object preference) {
        try {
            Object fragment = null;
            for (Class<?> type = preference.getClass(); type != null && fragment == null; type = type.getSuperclass()) {
                for (Field field : type.getDeclaredFields()) {
                    if (!"f9.k".equals(field.getType().getName())) continue;
                    field.setAccessible(true); fragment = field.get(preference); break;
                }
            }
            if (fragment == null) throw new IllegalStateException("Нет данных Melody для выбранных наушников");
            Object location = XposedHelpers.callMethod(fragment, "w");
            if (location == null) throw new IllegalStateException("Нет сохранённой точки для выбранных наушников");
            double lat = ((Number) XposedHelpers.callMethod(location, "getLatitude")).doubleValue();
            double lon = ((Number) XposedHelpers.callMethod(location, "getLongitude")).doubleValue();
            if (!HookPolicy.coordinates(lat, lon)) throw new IllegalStateException("Некорректные координаты Melody");
            try { ctx.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + lat + "," + lon + "?q=" + lat + "," + lon))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
            catch (android.content.ActivityNotFoundException e) { ctx.startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://maps.google.com/?q=" + lat + "," + lon)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        } catch (Throwable e) { Toast.makeText(ctx, "Нет доступной геопозиции выбранных наушников", Toast.LENGTH_SHORT).show(); }
    }

    private static void hookPacketLogs(ClassLoader loader) {
        attempt("diagnostics", () -> {
            int count = XposedBridge.hookAllMethods(XposedHelpers.findClass("K5.d", loader), "l", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args.length < 3 || !(param.args[1] instanceof Integer) || !(param.args[2] instanceof byte[])) return;
                    int cmd = (Integer) param.args[1];
                    if (cmd < 0x300 || cmd > 0x30a) return;
                    byte[] bytes = (byte[]) param.args[2];
                    StringBuilder head = new StringBuilder();
                    for (int i = 0; i < Math.min(12, bytes.length); i++) head.append(String.format(java.util.Locale.ROOT, "%02x", bytes[i] & 0xff));
                    log("cmd=0x" + Integer.toHexString(cmd) + " len=" + bytes.length + " head=" + head);
                }
            }).size();
            if (count == 0) throw new IllegalStateException("no matching methods");
        });
    }

    private interface Hook { void install() throws Throwable; }
    private static void attempt(String name, Hook hook) {
        try { hook.install(); log("installed: " + name); }
        catch (Throwable t) { log("unsupported: " + name + " (" + t.getClass().getSimpleName() + ")"); }
    }
    private static Object call(Object object, String method) {
        try { return XposedHelpers.callMethod(object, method); } catch (Throwable ignored) { return null; }
    }
    private static int number(Object o, String method) { Object v = call(o, method); return v instanceof Integer ? (Integer) v : -1; }
    private static String string(Object o, String method) { Object v = call(o, method); return v instanceof String ? (String) v : null; }
    private static boolean bool(Object o, String method) { return Boolean.TRUE.equals(call(o, method)); }
    private static void log(String value) { XposedBridge.log("MelodyTweaks: " + value); }
    private static final class Battery {
        final int box, left, right;
        Battery(int box, int left, int right) { this.box = box; this.left = left; this.right = right; }
    }
}
