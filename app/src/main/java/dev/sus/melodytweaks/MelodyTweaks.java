package dev.sus.melodytweaks;

import android.app.Application;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

import java.io.FileInputStream;
import java.util.Properties;

public final class MelodyTweaks implements IXposedHookLoadPackage {
    private static final String TARGET_PACKAGE = "com.oplus.melody";
    private static final String ORIGINAL_1011_SHA256 = "192489a387cdc0c3aa176557a7e9d1220d98cfa9ef3b6bd94de97e175860d62e";
    private static final String DRESS_1011_SUFFIX = "/melody-model-dress/tone_065414/1011.bin";
    private static final Map<String, SeedlingBattery> lastSeedlingBattery = new HashMap<>();
    private static final Map<String, BatterySet> lastBattery = new HashMap<>();
    private static final Map<String, Long> locationRecordStarts = new HashMap<>();
    private static boolean hooksInstalled;
    private static Context appContext;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!TARGET_PACKAGE.equals(lpparam.packageName)) {
            return;
        }

        log("loaded in " + lpparam.processName);
        hookAfterApplicationAttach();
        installHooks(lpparam.classLoader, "loadPackage");
    }

    private static void hookAfterApplicationAttach() {
        try {
            XposedHelpers.findAndHookMethod(
                    Application.class,
                    "attach",
                    Context.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            Context context = (Context) param.args[0];
                            if (context != null) {
                                appContext = context.getApplicationContext();
                                installHooks(context.getClassLoader(), "Application.attach");
                            }
                        }
                    });
        } catch (Throwable t) {
            log("failed to hook Application.attach", t);
        }
    }

    private static synchronized void installHooks(ClassLoader classLoader, String source) {
        if (hooksInstalled || classLoader == null) {
            return;
        }

        if (!hasClass(classLoader, "com.oplus.melody.common.util.k")) {
            log("classloader from " + source + " cannot see Melody classes yet: " + classLoader);
            return;
        }

        hooksInstalled = true;
        log("installing hooks from " + source + " with " + classLoader);
        if (enabled(Prefs.KEY_DRESS_SHA)) {
            hookDressSha(classLoader);
            hookToneTransferLogging(classLoader);
        }
        if (enabled(Prefs.KEY_BATTERY_MEMORY)) {
            hookBatteryStore(classLoader);
            hookCardData(classLoader);
            hookSeedlingBattery(classLoader);
            hookCardBattery(classLoader, "d6.a");
            hookCardBattery(classLoader, "d6.b");
            hookDeviceCardDO(classLoader);
            hookProviderDeviceInfo(classLoader);
        }
        if (enabled(Prefs.KEY_FIND_DEVICE)) {
            hookFindDeviceFeature(classLoader);
            hookFindDeviceLocation(classLoader);
            hookFindDevicePreferenceUi(classLoader);
        }
    }

    private static boolean enabled(String key) {
        try {
            Properties properties = new Properties();
            try (FileInputStream in = new FileInputStream(Prefs.SETTINGS_FILE)) {
                properties.load(in);
            }
            return Boolean.parseBoolean(properties.getProperty(key, "true"));
        } catch (Throwable t) {
            return true;
        }
    }

    private static boolean hasClass(ClassLoader classLoader, String name) {
        try {
            Class.forName(name, false, classLoader);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void hookDressSha(ClassLoader classLoader) {
        try {
            XposedHelpers.findAndHookMethod(
                    "com.oplus.melody.common.util.k",
                    classLoader,
                    "m",
                    File.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            File file = (File) param.args[0];
                            String path = file != null ? file.getAbsolutePath() : null;
                            if (path != null && path.endsWith(DRESS_1011_SUFFIX)) {
                                param.setResult(ORIGINAL_1011_SHA256);
                                log("spoofed dress SHA for " + path);
                            }
                        }
                    });
            log("hooked dress SHA check");
        } catch (Throwable t) {
            log("failed to hook dress SHA", t);
        }
    }

    private static void hookToneTransferLogging(ClassLoader classLoader) {
        hookToneIntentStart(classLoader);
        hookHeadsetStartUpgrade(classLoader);
        hookToneVerifyCommand(classLoader);
        hookUpgradePackets(classLoader);
        hookTlvFrames(classLoader);
        hookToneTransport(classLoader);
    }

    private static void hookToneIntentStart(ClassLoader classLoader) {
        try {
            XposedHelpers.findAndHookMethod(
                    "p2.e",
                    classLoader,
                    "w",
                    XposedHelpers.findClass("com.oplus.melody.MelodyApplication", classLoader),
                    int.class,
                    int.class,
                    String.class,
                    String.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            int upgradeType = (Integer) param.args[1];
                            int deviceType = (Integer) param.args[2];
                            String address = (String) param.args[3];
                            String path = (String) param.args[4];
                            if (deviceType == 4 || (path != null && path.endsWith(".bin"))) {
                                log("tone transfer intent type=" + upgradeType + " device=" + deviceType
                                        + " addr=" + safeAddress(address) + " file=" + path);
                            }
                        }
                    });
            log("hooked tone transfer intent");
        } catch (Throwable t) {
            log("failed to hook tone transfer intent", t);
        }
    }

    private static void hookHeadsetStartUpgrade(ClassLoader classLoader) {
        try {
            XposedHelpers.findAndHookMethod(
                    "com.oplus.melody.btsdk.multidevice.HeadsetCoreService",
                    classLoader,
                    "m",
                    int.class,
                    int.class,
                    String.class,
                    String.class,
                    XposedHelpers.findClass("D5.b", classLoader),
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            int upgradeType = (Integer) param.args[0];
                            int deviceType = (Integer) param.args[1];
                            String address = (String) param.args[2];
                            String path = (String) param.args[3];
                            if (deviceType == 4 || (path != null && path.endsWith(".bin"))) {
                                log("headset start upgrade type=" + upgradeType + " device=" + deviceType
                                        + " addr=" + safeAddress(address) + " file=" + path);
                            }
                        }
                    });
            log("hooked headset start upgrade");
        } catch (Throwable t) {
            log("failed to hook headset start upgrade", t);
        }
    }

    private static void hookToneVerifyCommand(ClassLoader classLoader) {
        try {
            XposedBridge.hookAllConstructors(
                    XposedHelpers.findClass("com.oplus.melody.btsdk.api.data.ToneFileVertifyInformation", classLoader),
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            Object info = param.thisObject;
                            log("tone verify info id=" + intMethod(info, "getId")
                                    + " size=" + intMethod(info, "getSize")
                                    + " crc32=0x" + Integer.toHexString(intMethod(info, "getCRC32"))
                                    + " name=" + stringMethod(info, "getName"));
                        }
                    });
            log("hooked tone verify command");
        } catch (Throwable t) {
            log("failed to hook tone verify command", t);
        }
    }

    private static void hookUpgradePackets(ClassLoader classLoader) {
        try {
            XposedBridge.hookAllMethods(
                    XposedHelpers.findClass("K5.d", classLoader),
                    "l",
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            int cmd = (Integer) param.args[1];
                            byte[] data = (byte[]) param.args[2];
                            if (cmd >= 768 && cmd <= 778) {
                                log("upgrade packet cmd=0x" + Integer.toHexString(cmd)
                                        + " len=" + (data != null ? data.length : 0)
                                        + " head=" + hexPrefix(data, 24));
                            }
                        }
                    });
            log("hooked upgrade packets");
        } catch (Throwable t) {
            log("failed to hook upgrade packets", t);
        }
    }

    private static void hookTlvFrames(ClassLoader classLoader) {
        try {
            XposedHelpers.findAndHookMethod(
                    "Y5.b",
                    classLoader,
                    "c",
                    XposedHelpers.findClass("I5.a", classLoader),
                    byte[].class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            Object packet = param.args[0];
                            byte[] frame = (byte[]) param.args[1];
                            int key = packet != null ? intMethod(packet, "a") : 0;
                            int cmd = key & 0x7fff;
                            if (cmd >= 768 && cmd <= 778) {
                                log("tlv frame key=0x" + Integer.toHexString(key)
                                        + " cmd=0x" + Integer.toHexString(cmd)
                                        + " len=" + (frame != null ? frame.length : 0)
                                        + " head=" + hexPrefix(frame, 24));
                            }
                        }
                    });
            log("hooked TLV frames");
        } catch (Throwable t) {
            log("failed to hook TLV frames", t);
        }
    }

    private static void hookToneTransport(ClassLoader classLoader) {
        hookBrClientUuid(classLoader);
        hookRfcommSocketCreate();
        hookBrClientSend(classLoader);
        hookBrQueueWrite(classLoader);
    }

    private static void hookBrClientUuid(ClassLoader classLoader) {
        try {
            XposedHelpers.findAndHookMethod(
                    "S5.b",
                    classLoader,
                    "n",
                    UUID.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            log("br client command uuid=" + param.args[0]);
                        }
                    });
            log("hooked BR client UUID");
        } catch (Throwable t) {
            log("failed to hook BR client UUID", t);
        }
    }

    private static void hookRfcommSocketCreate() {
        try {
            XposedHelpers.findAndHookMethod(
                    BluetoothDevice.class,
                    "createRfcommSocketToServiceRecord",
                    UUID.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            BluetoothDevice device = (BluetoothDevice) param.thisObject;
                            log("rfcomm socket create addr=" + safeAddress(device != null ? device.getAddress() : null)
                                    + " uuid=" + param.args[0]);
                        }
                    });
            log("hooked RFCOMM socket create");
        } catch (Throwable t) {
            log("failed to hook RFCOMM socket create", t);
        }
    }

    private static void hookBrClientSend(ClassLoader classLoader) {
        try {
            XposedBridge.hookAllMethods(
                    XposedHelpers.findClass("S5.b", classLoader),
                    "k",
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            byte[] data = param.args.length > 0 && param.args[0] instanceof byte[]
                                    ? (byte[]) param.args[0] : null;
                            if (isToneFrame(data)) {
                                log("br client send len=" + data.length + " head=" + hexPrefix(data, 24));
                            }
                        }
                    });
            log("hooked BR client send");
        } catch (Throwable t) {
            log("failed to hook BR client send", t);
        }
    }

    private static void hookBrQueueWrite(ClassLoader classLoader) {
        try {
            XposedBridge.hookAllMethods(
                    XposedHelpers.findClass("T5.a", classLoader),
                    "b",
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            byte[] data = param.args.length > 1 && param.args[1] instanceof byte[]
                                    ? (byte[]) param.args[1] : null;
                            if (isToneFrame(data)) {
                                long token = param.args.length > 2 && param.args[2] instanceof Long
                                        ? (Long) param.args[2] : 0L;
                                log("br queue write token=" + token + " len=" + data.length
                                        + " head=" + hexPrefix(data, 24));
                            }
                        }
                    });
            log("hooked BR queue write");
        } catch (Throwable t) {
            log("failed to hook BR queue write", t);
        }
    }

    private static void hookSeedlingBattery(ClassLoader classLoader) {
        try {
            XposedHelpers.findAndHookMethod(
                    "s7.d",
                    classLoader,
                    "a",
                    XposedHelpers.findClass("s7.a", classLoader),
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            Object input = param.args[0];
                            Object replacement = seedlingReplacement(classLoader, input);
                            if (replacement != null) {
                                param.args[0] = replacement;
                            }
                        }
                    });
            log("hooked seedling battery renderer");
        } catch (Throwable t) {
            log("failed to hook seedling battery", t);
        }
    }

    private static void hookBatteryStore(ClassLoader classLoader) {
        try {
            XposedHelpers.findAndHookMethod(
                    "z5.b",
                    classLoader,
                    "b",
                    int.class,
                    int.class,
                    int.class,
                    String.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            String address = (String) param.args[3];
                            if (address == null || address.length() == 0) {
                                return;
                            }

                            int box = (Integer) param.args[0];
                            int left = (Integer) param.args[1];
                            int right = (Integer) param.args[2];
                            BatterySet saved = lastBattery.get(address);
                            if (saved == null) {
                                saved = new BatterySet(
                                        readPersistedBattery(classLoader, 1, address),
                                        readPersistedBattery(classLoader, 2, address),
                                        readPersistedBattery(classLoader, 3, address));
                            }

                            box = keepLastPositive(box, saved.box);
                            left = keepLastPositive(left, saved.left);
                            right = keepLastPositive(right, saved.right);
                            param.args[0] = box;
                            param.args[1] = left;
                            param.args[2] = right;

                            if (box > 0 || left > 0 || right > 0) {
                                lastBattery.put(address, new BatterySet(box, left, right));
                                startLocationRecord(classLoader, address);
                                log("store last battery " + safeAddress(address) + " B=" + box + " L=" + left + " R=" + right);
                            }
                        }
                    });
            log("hooked battery store");
        } catch (Throwable t) {
            log("failed to hook battery store", t);
        }
    }

    private static void hookCardData(ClassLoader classLoader) {
        try {
            XposedHelpers.findAndHookMethod(
                    "d6.d",
                    classLoader,
                    "apply",
                    Object.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            Object data = param.getResult();
                            Object replacement = cardDataReplacement(classLoader, data);
                            if (replacement != null) {
                                param.setResult(replacement);
                            }
                        }
                    });
            log("hooked card data builder");
        } catch (Throwable t) {
            log("failed to hook card data builder", t);
        }
    }

    private static Object cardDataReplacement(ClassLoader classLoader, Object data) {
        if (data == null || !"d6.g".equals(data.getClass().getName())) {
            return null;
        }

        String deviceId = stringMethod(data, "getMDeviceId");
        if (deviceId == null || deviceId.length() == 0) {
            return null;
        }

        BatterySet saved = batterySet(classLoader, deviceId);
        int left = keepLastPositive(intMethod(data, "getLeftBattery"), saved.left);
        int right = keepLastPositive(intMethod(data, "getRightBattery"), saved.right);
        int box = keepLastPositive(intMethod(data, "getBoxBattery"), saved.box);
        boolean connected = booleanMethod(data, "getConnected") || left > 0 || right > 0 || box > 0;
        if (connected == booleanMethod(data, "getConnected")
                && left == intMethod(data, "getLeftBattery")
                && right == intMethod(data, "getRightBattery")
                && box == intMethod(data, "getBoxBattery")) {
            return null;
        }

        try {
            log("card data last battery " + safeAddress(deviceId) + " B=" + box + " L=" + left + " R=" + right + " connected=" + connected);
            return XposedHelpers.newInstance(
                    XposedHelpers.findClass("d6.g", classLoader),
                    deviceId,
                    stringMethod(data, "getDeviceName"),
                    stringMethod(data, "getProductId"),
                    intMethod(data, "getProductColor"),
                    stringMethod(data, "getProductType"),
                    stringMethod(data, "getProductImageSrc"),
                    left,
                    booleanMethod(data, "getLeftCharging"),
                    right,
                    booleanMethod(data, "getRightCharging"),
                    box,
                    booleanMethod(data, "getBoxCharging"),
                    XposedHelpers.callMethod(data, "getNoiseReduction"),
                    XposedHelpers.callMethod(data, "getNoiseTransparent"),
                    XposedHelpers.callMethod(data, "getNoiseClose"),
                    booleanMethod(data, "getNoiseEnabled"),
                    connected);
        } catch (Throwable t) {
            log("failed to create card data replacement", t);
            return null;
        }
    }

    private static Object seedlingReplacement(ClassLoader classLoader, Object input) {
        if (input == null) {
            return null;
        }

        String address = stringMethod(input, "getMAddress");
        if (address == null || address.length() == 0) {
            return null;
        }

        String name = stringMethod(input, "getMName");
        String type = stringMethod(input, "getMType");
        boolean connected = booleanMethod(input, "getMConnected");
        int left = intMethod(input, "getMLeftPower");
        boolean leftCharge = booleanMethod(input, "getMLeftCharge");
        int right = intMethod(input, "getMRightPower");
        boolean rightCharge = booleanMethod(input, "getMRightCharge");

        if (connected && (left > 0 || right > 0 || leftCharge || rightCharge)) {
            lastSeedlingBattery.put(address, new SeedlingBattery(name, type, left, leftCharge, right, rightCharge));
            return null;
        }

        SeedlingBattery cached = lastSeedlingBattery.get(address);
        if (cached == null) {
            BatterySet saved = batterySet(classLoader, address);
            int persistedLeft = saved.left;
            int persistedRight = saved.right;
            if (persistedLeft <= 0 && persistedRight <= 0) {
                return null;
            }
            cached = new SeedlingBattery(name, type, persistedLeft, false, persistedRight, false);
        }

        try {
            log("seedling last battery " + safeAddress(address) + " L=" + cached.left + " R=" + cached.right);
            return XposedHelpers.newInstance(
                    XposedHelpers.findClass("s7.a", classLoader),
                    address,
                    cached.name != null ? cached.name : name,
                    cached.type != null ? cached.type : type,
                    true,
                    cached.left,
                    cached.leftCharge,
                    cached.right,
                    cached.rightCharge);
        } catch (Throwable t) {
            log("failed to create seedling replacement", t);
            return null;
        }
    }

    private static void hookCardBattery(ClassLoader classLoader, String className) {
        try {
            XposedHelpers.findAndHookMethod(
                    className,
                    classLoader,
                    "h",
                    int.class,
                    boolean.class,
                    String.class,
                    XposedHelpers.findClass("com.oplus.smartenginehelper.dsl.DSLCoder", classLoader),
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            Object data = XposedHelpers.getObjectField(param.thisObject, "f18312a");
                            if (data == null || booleanMethod(data, "getConnected")) {
                                return;
                            }

                            String deviceId = stringMethod(data, "getMDeviceId");
                            int type = batteryType((String) param.args[2]);
                            int saved = type > 0 && deviceId != null ? batteryValue(classLoader, type, deviceId) : 0;
                            int current = (Integer) param.args[0];
                            if (saved <= 0 && current <= 0) {
                                return;
                            }

                            param.setObjectExtra("restoreConnected", Boolean.TRUE);
                            XposedHelpers.callMethod(data, "setConnected", true);
                            param.args[0] = saved > 0 ? saved : current;
                            param.args[1] = false;
                            log("card last battery " + safeAddress(deviceId) + " " + param.args[2] + "=" + param.args[0]);
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!Boolean.TRUE.equals(param.getObjectExtra("restoreConnected"))) {
                                return;
                            }
                            Object data = XposedHelpers.getObjectField(param.thisObject, "f18312a");
                            if (data != null) {
                                XposedHelpers.callMethod(data, "setConnected", false);
                            }
                        }
                    });
            log("hooked card battery " + className);
        } catch (Throwable t) {
            log("failed to hook card battery " + className, t);
        }
    }

    private static void hookDeviceCardDO(ClassLoader classLoader) {
        try {
            XposedBridge.hookAllConstructors(
                    XposedHelpers.findClass("M6.a", classLoader),
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            Object card = param.thisObject;
                            String address = stringMethod(card, "getAddress");
                            BatterySet saved = batterySet(classLoader, address);
                            if (!saved.hasAny()) {
                                return;
                            }

                            int box = keepLastPositive(intMethod(card, "getBoxBatteryLevel"), saved.box);
                            int left = keepLastPositive(intMethod(card, "getLeftBatteryLevel"), saved.left);
                            int right = keepLastPositive(intMethod(card, "getRightBatteryLevel"), saved.right);
                            XposedHelpers.setIntField(card, "mBoxBatteryLevel", box);
                            XposedHelpers.setIntField(card, "mLeftBatteryLevel", left);
                            XposedHelpers.setIntField(card, "mRightBatteryLevel", right);
                            XposedHelpers.setBooleanField(card, "mIsConnected", true);
                            startLocationRecord(classLoader, address);
                            log("device card last battery " + safeAddress(address) + " B=" + box + " L=" + left + " R=" + right);
                        }
                    });
            log("hooked device card DO");
        } catch (Throwable t) {
            log("failed to hook device card DO", t);
        }
    }

    private static void hookProviderDeviceInfo(ClassLoader classLoader) {
        try {
            Class<?> repoClass = findFirstClass(classLoader, "m7.h", "m7.C1314h");
            XposedBridge.hookAllMethods(repoClass, "h", providerDeviceInfoHook(classLoader, "h"));
            XposedBridge.hookAllMethods(repoClass, "i", providerDeviceInfoHook(classLoader, "i"));
            log("hooked provider device info");
        } catch (Throwable t) {
            log("failed to hook provider device info", t);
        }
    }

    private static void hookFindDeviceFeature(ClassLoader classLoader) {
        try {
            XC_MethodHook enableIntFeature = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object result = param.getResult();
                    if (result instanceof Integer && ((Integer) result) == 0) {
                        param.setResult(1);
                    }
                }
            };
            XposedHelpers.findAndHookMethod(
                    "com.oplus.melody.common.data.WhitelistConfigDTO$Function",
                    classLoader,
                    "getFindDevice",
                    enableIntFeature);
            XposedHelpers.findAndHookMethod(
                    "com.oplus.melody.common.data.WhitelistConfigDTO$Function",
                    classLoader,
                    "getHeyFindDevice",
                    enableIntFeature);
            XposedHelpers.findAndHookMethod(
                    "com.oplus.melody.common.data.WhitelistConfigDTO$Function",
                    classLoader,
                    "getDeviceLostRemind",
                    enableIntFeature);
            XposedHelpers.findAndHookMethod(
                    findFirstClass(classLoader, "j7.n", "j7.C1161n"),
                    "c",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            param.setResult(true);
                        }
                    });
            log("hooked find device feature");
        } catch (Throwable t) {
            log("failed to hook find device feature", t);
        }
    }

    private static void hookFindDeviceLocation(ClassLoader classLoader) {
        try {
            Class<?> fragmentClass = XposedHelpers.findClass("f9.k", classLoader);
            XposedHelpers.findAndHookMethod(
                    fragmentClass,
                    "w",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            Object current = param.getResult();
                            if (isValidLocation(current)) {
                                return;
                            }

                            Object fallback = fallbackLocation(classLoader);
                            if (fallback != null) {
                                XposedHelpers.setObjectField(param.thisObject, "f19627G", fallback);
                                param.setResult(fallback);
                                log("find device supplied fallback location");
                            }
                        }
                    });
            XposedHelpers.findAndHookMethod(
                    fragmentClass,
                    "u",
                    fragmentClass,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (Boolean.TRUE.equals(param.getResult())) {
                                return;
                            }

                            Object location = XposedHelpers.callMethod(param.args[0], "w");
                            if (isValidLocation(location)) {
                                param.setResult(true);
                            }
                        }
                    });
            log("hooked find device location");
        } catch (Throwable t) {
            log("failed to hook find device location", t);
        }
    }

    private static void hookFindDevicePreferenceUi(ClassLoader classLoader) {
        try {
            Class<?> preferenceClass = XposedHelpers.findClass("com.oplus.melody.ui.component.finddevice.preference.FindDevicePreference", classLoader);
            XposedHelpers.findAndHookMethod(
                    preferenceClass,
                    "onBindViewHolder",
                    XposedHelpers.findClass("androidx.preference.m", classLoader),
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            showFindDeviceMapButton(param.thisObject, param.args[0]);
                        }
                    });
            XposedHelpers.findAndHookMethod(
                    preferenceClass,
                    "m",
                    int.class,
                    boolean.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            showFindDeviceMapButton(param.thisObject, null);
                        }
                    });
            log("hooked find device preference UI");
        } catch (Throwable t) {
            log("failed to hook find device preference UI", t);
        }
    }

    private static void showFindDeviceMapButton(Object preference, Object holder) {
        try {
            Object button = holder != null ? viewFromHolder(preference, holder, "viewmap_select_button") : null;
            if (button == null) {
                button = firstFieldByType(preference, "android.widget.ImageView");
            }
            if (button != null) {
                XposedHelpers.callMethod(button, "setVisibility", 0);
                final Object pref = preference;
                ((View) button).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        openFindDeviceMap(view.getContext(), pref);
                    }
                });
                log("find device map button shown");
            }
        } catch (Throwable t) {
            log("failed to show find device map button", t);
        }
    }

    private static Object viewFromHolder(Object preference, Object holder, String idName) {
        try {
            Context context = (Context) XposedHelpers.callMethod(preference, "getContext");
            int id = context.getResources().getIdentifier(idName, "id", context.getPackageName());
            if (id == 0) {
                return null;
            }
            return XposedHelpers.callMethod(holder, "a", id);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object firstFieldByType(Object target, String typeName) {
        Class<?> cls = target.getClass();
        while (cls != null) {
            for (Field field : cls.getDeclaredFields()) {
                if (typeName.equals(field.getType().getName())) {
                    try {
                        field.setAccessible(true);
                        Object value = field.get(target);
                        if (value != null) {
                            return value;
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
            cls = cls.getSuperclass();
        }
        return null;
    }

    private static void openFindDeviceMap(Context context, Object preference) {
        Object savedLocation = savedFindDeviceLocation(preference);
        if (context == null) {
            log("find device map click without context");
            return;
        }

        try {
            if (savedLocation == null) {
                double[] coordinates = plainSavedCoordinates(context, preference);
                if (coordinates != null) {
                    openExternalMap(context, coordinates[0], coordinates[1]);
                    log("find device plain saved map opened lat=" + coordinates[0] + " lon=" + coordinates[1]);
                    return;
                }
                Toast.makeText(context, "No earphones location data", Toast.LENGTH_SHORT).show();
                log("find device map click without earphones location");
                return;
            }

            double latitude = ((Double) XposedHelpers.callMethod(savedLocation, "getLatitude"));
            double longitude = ((Double) XposedHelpers.callMethod(savedLocation, "getLongitude"));
            openExternalMap(context, latitude, longitude);
            log("find device external map opened lat=" + latitude + " lon=" + longitude);
        } catch (Throwable t) {
            openFindDeviceMapInBrowser(context, savedLocation, t);
        }
    }

    private static void requestFreshPhoneLocation(final Context context) {
        try {
            Toast.makeText(context, "Getting location...", Toast.LENGTH_SHORT).show();
            LocationManager manager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
            if (manager == null) {
                Toast.makeText(context, "No location service", Toast.LENGTH_SHORT).show();
                return;
            }

            LocationListener listener = new LocationListener() {
                @Override
                public void onLocationChanged(Location location) {
                    if (location == null) {
                        Toast.makeText(context, "No real location yet", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    openExternalMap(context, location.getLatitude(), location.getLongitude());
                    log("find device fresh location opened lat=" + location.getLatitude() + " lon=" + location.getLongitude());
                }

                @Override
                public void onStatusChanged(String provider, int status, Bundle extras) {
                }

                @Override
                public void onProviderEnabled(String provider) {
                }

                @Override
                public void onProviderDisabled(String provider) {
                }
            };

            boolean requested = false;
            for (String provider : manager.getProviders(true)) {
                try {
                    manager.requestSingleUpdate(provider, listener, null);
                    requested = true;
                } catch (Throwable ignored) {
                }
            }
            if (!requested) {
                Toast.makeText(context, "Location providers disabled", Toast.LENGTH_SHORT).show();
                log("find device no enabled location provider");
            }
        } catch (Throwable t) {
            Toast.makeText(context, "Location unavailable", Toast.LENGTH_SHORT).show();
            log("failed to request fresh location", t);
        }
    }

    private static void openExternalMap(Context context, double latitude, double longitude) {
        Uri uri = Uri.parse("geo:" + latitude + ',' + longitude + "?q=" + latitude + ',' + longitude + "(Earphones%20last%20location)");
        Intent intent = new Intent(Intent.ACTION_VIEW, uri);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    private static Object savedFindDeviceLocation(Object preference) {
        try {
            Object fragment = firstFieldByType(preference, "f9.k");
            if (fragment == null) {
                return null;
            }
            Object location = XposedHelpers.callMethod(fragment, "w");
            return isValidLocation(location) ? location : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void startLocationRecord(ClassLoader classLoader, String address) {
        if (address == null || address.length() == 0) {
            return;
        }

        Context context = appContext;
        if (context == null) {
            Application application = currentApplication();
            if (application != null) {
                context = application.getApplicationContext();
            }
            appContext = context;
        }
        if (context == null) {
            log("skip location record without context " + safeAddress(address));
            return;
        }

        long now = System.currentTimeMillis();
        Long lastStart = locationRecordStarts.get(address);
        if (lastStart != null && now - lastStart < 60000L) {
            return;
        }
        locationRecordStarts.put(address, now);

        try {
            Class<?> recordClass = XposedHelpers.findClass("x6.e", classLoader);
            Object manager = XposedHelpers.getStaticObjectField(recordClass, "f");
            if (manager == null) {
                manager = XposedHelpers.newInstance(recordClass, context.getApplicationContext());
                XposedHelpers.setStaticObjectField(recordClass, "f", manager);
            }

            Object addressSet = fieldValue(manager, "a", "f26132a");
            if (addressSet instanceof java.util.Collection) {
                ((java.util.Collection) addressSet).add(address);
            }

            Object listener = fieldValue(manager, "e", "f26136e");
            Object locationManager = XposedHelpers.callStaticMethod(
                    XposedHelpers.findClass("x6.d", classLoader),
                    "a",
                    context.getApplicationContext());
            log("requesting location record " + safeAddress(address));
            XposedHelpers.callMethod(locationManager, "b", listener);
            requestAndSaveLocation(classLoader, context.getApplicationContext(), address);
            log("started location record " + safeAddress(address));
        } catch (Throwable t) {
            log("failed to start location record", t);
        }
    }

    private static void requestAndSaveLocation(final ClassLoader classLoader, final Context context, final String address) {
        try {
            LocationManager manager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
            if (manager == null) {
                return;
            }

            LocationListener listener = new LocationListener() {
                @Override
                public void onLocationChanged(Location location) {
                    saveFindDeviceLocation(classLoader, address, location);
                    try {
                        ((LocationManager) context.getSystemService(Context.LOCATION_SERVICE)).removeUpdates(this);
                    } catch (Throwable ignored) {
                    }
                }

                @Override
                public void onStatusChanged(String provider, int status, Bundle extras) {
                }

                @Override
                public void onProviderEnabled(String provider) {
                }

                @Override
                public void onProviderDisabled(String provider) {
                }
            };

            boolean requested = false;
            for (String provider : manager.getProviders(true)) {
                try {
                    manager.requestSingleUpdate(provider, listener, null);
                    requested = true;
                } catch (Throwable ignored) {
                }
            }

            Location last = null;
            for (String provider : manager.getProviders(true)) {
                try {
                    Location candidate = manager.getLastKnownLocation(provider);
                    if (candidate != null && (last == null || candidate.getTime() > last.getTime())) {
                        last = candidate;
                    }
                } catch (Throwable ignored) {
                }
            }
            if (last != null) {
                saveFindDeviceLocation(classLoader, address, last);
            } else if (!requested) {
                log("no provider for direct location save " + safeAddress(address));
            }
        } catch (Throwable t) {
            log("failed direct location request", t);
        }
    }

    private static void saveFindDeviceLocation(ClassLoader classLoader, String address, Location location) {
        if (location == null || address == null || address.length() == 0) {
            return;
        }

        try {
            Object dbLocation = XposedHelpers.newInstance(
                    XposedHelpers.findClass("com.oplus.melody.model.db.s", classLoader),
                    location.getLatitude(),
                    location.getLongitude(),
                    "Earphones last location",
                    "",
                    "",
                    "",
                    System.currentTimeMillis());
            String serialized = (String) XposedHelpers.callStaticMethod(
                    XposedHelpers.findClass("com.oplus.melody.common.util.p", classLoader),
                    "m",
                    dbLocation);
            String key = (String) XposedHelpers.callStaticMethod(
                    XposedHelpers.findClass("com.oplus.melody.common.helper.MelodyAlivePreferencesHelper", classLoader),
                    "g",
                    13,
                    address);
            SharedPreferences preferences = (SharedPreferences) XposedHelpers.callStaticMethod(
                    XposedHelpers.findClass("com.oplus.melody.common.helper.MelodyAlivePreferencesHelper", classLoader),
                    "e");
            preferences.edit().putString(key, serialized).apply();
            contextSharedPreferences().edit()
                    .putString("location_" + address + "_lat", String.valueOf(location.getLatitude()))
                    .putString("location_" + address + "_lon", String.valueOf(location.getLongitude()))
                    .putString("latest_lat", String.valueOf(location.getLatitude()))
                    .putString("latest_lon", String.valueOf(location.getLongitude()))
                    .commit();
            log("saved find device location " + safeAddress(address) + " lat=" + location.getLatitude() + " lon=" + location.getLongitude());
        } catch (Throwable t) {
            log("failed to save find device location", t);
        }
    }

    private static SharedPreferences contextSharedPreferences() {
        return appContext.getSharedPreferences("melodytweaks-find-device", Context.MODE_PRIVATE);
    }

    private static double[] plainSavedCoordinates(Context context, Object preference) {
        try {
            SharedPreferences preferences = context.getApplicationContext()
                    .getSharedPreferences("melodytweaks-find-device", Context.MODE_PRIVATE);
            String address = findDeviceAddress(preference);
            String lat = null;
            String lon = null;
            if (address != null && address.length() > 0) {
                lat = preferences.getString("location_" + address + "_lat", null);
                lon = preferences.getString("location_" + address + "_lon", null);
            }
            if (lat == null || lon == null) {
                lat = preferences.getString("latest_lat", null);
                lon = preferences.getString("latest_lon", null);
            }
            if (lat == null || lon == null) {
                log("find device no plain saved location " + safeAddress(address));
                return null;
            }
            return new double[]{Double.parseDouble(lat), Double.parseDouble(lon)};
        } catch (Throwable t) {
            log("failed to read plain saved location", t);
            return null;
        }
    }

    private static String findDeviceAddress(Object preference) {
        try {
            Object fragment = firstFieldByType(preference, "f9.k");
            return fragment != null ? (String) XposedHelpers.getObjectField(fragment, "f19636y") : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Application currentApplication() {
        try {
            return (Application) XposedHelpers.callStaticMethod(
                    XposedHelpers.findClass("android.app.ActivityThread", null),
                    "currentApplication");
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object fieldValue(Object target, String... names) {
        for (String name : names) {
            try {
                return XposedHelpers.getObjectField(target, name);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static void openFindDeviceMapInBrowser(Context context, Object savedLocation, Throwable cause) {
        try {
            if (savedLocation == null) {
                log("find device browser map without earphones location after " + cause);
                return;
            }

            double latitude = ((Double) XposedHelpers.callMethod(savedLocation, "getLatitude"));
            double longitude = ((Double) XposedHelpers.callMethod(savedLocation, "getLongitude"));
            Uri uri = Uri.parse("https://maps.google.com/?q=" + latitude + ',' + longitude);
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            log("find device browser map opened after " + cause);
        } catch (Throwable t) {
            log("failed to open find device map", t);
        }
    }

    private static Object fallbackLocation(ClassLoader classLoader) {
        Location location = lastKnownPhoneLocation();
        if (location == null) {
            return null;
        }

        try {
            return XposedHelpers.newInstance(
                    XposedHelpers.findClass("com.oplus.melody.model.db.s", classLoader),
                    location.getLatitude(),
                    location.getLongitude(),
                    "Phone last known location",
                    "",
                    "",
                    "",
                    location.getTime() > 0 ? location.getTime() : System.currentTimeMillis());
        } catch (Throwable t) {
            log("failed to create fallback location", t);
            return null;
        }
    }

    private static Location lastKnownPhoneLocation() {
        Context context = appContext;
        if (context == null) {
            return null;
        }

        try {
            LocationManager manager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
            if (manager == null) {
                return null;
            }

            Location best = null;
            for (String provider : manager.getProviders(true)) {
                Location location = manager.getLastKnownLocation(provider);
                if (location != null && (best == null || location.getTime() > best.getTime())) {
                    best = location;
                }
            }
            return best;
        } catch (Throwable t) {
            log("failed to get phone location", t);
            return null;
        }
    }

    private static boolean isValidLocation(Object location) {
        if (location == null) {
            return false;
        }

        try {
            String address = stringMethod(location, "getAddress");
            double latitude = ((Double) XposedHelpers.callMethod(location, "getLatitude"));
            double longitude = ((Double) XposedHelpers.callMethod(location, "getLongitude"));
            return address != null && address.length() > 0 && Double.compare(latitude, 0.0d) != 0 && Double.compare(longitude, 0.0d) != 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Class<?> findFirstClass(ClassLoader classLoader, String... names) {
        for (String name : names) {
            try {
                return XposedHelpers.findClass(name, classLoader);
            } catch (Throwable ignored) {
            }
        }
        throw new RuntimeException("none of classes found");
    }

    private static XC_MethodHook providerDeviceInfoHook(final ClassLoader classLoader, final String methodName) {
        return new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                Object deviceInfo = param.getResult();
                if (patchProviderDeviceInfo(classLoader, deviceInfo)) {
                    log("provider " + methodName + " last battery " + safeAddress(stringMethod(deviceInfo, "getMacAddress")));
                }
            }
        };
    }

    private static boolean patchProviderDeviceInfo(ClassLoader classLoader, Object deviceInfo) {
        if (deviceInfo == null || !"com.oplus.mydevices.sdk.device.DeviceInfo".equals(deviceInfo.getClass().getName())) {
            return false;
        }

        String address = stringMethod(deviceInfo, "getMacAddress");
        BatterySet saved = batterySet(classLoader, address);
        if (!saved.hasAny()) {
            return false;
        }
        startLocationRecord(classLoader, address);

        List<Object> batteryInfoList = buildSdkBatteryList(classLoader, deviceInfo, saved);
        if (batteryInfoList.isEmpty()) {
            return false;
        }

        try {
            XposedHelpers.callMethod(deviceInfo, "setBatteryInfoList", batteryInfoList);
            Object connected = Enum.valueOf((Class<Enum>) XposedHelpers.findClass("com.oplus.mydevices.sdk.device.ConnectState", classLoader), "CONNECTED");
            XposedHelpers.callMethod(deviceInfo, "setMConnectState", connected);
            Object connection = XposedHelpers.newInstance(
                    XposedHelpers.findClass("com.oplus.mydevices.sdk.device.Connection", classLoader),
                    connected,
                    System.currentTimeMillis(),
                    0L,
                    null);
            XposedHelpers.callMethod(deviceInfo, "setConnectionCompat", connection);
            return true;
        } catch (Throwable t) {
            log("failed to patch provider device info", t);
            return false;
        }
    }

    private static List<Object> buildSdkBatteryList(ClassLoader classLoader, Object deviceInfo, BatterySet saved) {
        List<Object> result = new ArrayList<>();
        addSdkBattery(classLoader, result, "BOX", saved.box, existingCharge(deviceInfo, "BOX"));
        addSdkBattery(classLoader, result, "LEFT", saved.left, existingCharge(deviceInfo, "LEFT"));
        addSdkBattery(classLoader, result, "RIGHT", saved.right, existingCharge(deviceInfo, "RIGHT"));
        return result;
    }

    private static void addSdkBattery(ClassLoader classLoader, List<Object> result, String typeName, int value, boolean charging) {
        if (value <= 0) {
            return;
        }

        try {
            Object type = Enum.valueOf((Class<Enum>) XposedHelpers.findClass("com.oplus.mydevices.sdk.device.BatteryType", classLoader), typeName);
            result.add(XposedHelpers.newInstance(
                    XposedHelpers.findClass("com.oplus.mydevices.sdk.device.BatteryInfo", classLoader),
                    type,
                    value,
                    charging));
        } catch (Throwable t) {
            log("failed to add SDK battery " + typeName, t);
        }
    }

    private static boolean existingCharge(Object deviceInfo, String typeName) {
        try {
            Object list = XposedHelpers.callMethod(deviceInfo, "getBatteryInfoList");
            if (!(list instanceof List)) {
                return false;
            }
            for (Object battery : (List<?>) list) {
                Object type = XposedHelpers.callMethod(battery, "getBatteryType");
                if (type != null && typeName.equals(String.valueOf(type))) {
                    return booleanMethod(battery, "getCharge");
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static int readPersistedBattery(ClassLoader classLoader, int type, String mac) {
        try {
            Object value = XposedHelpers.callStaticMethod(XposedHelpers.findClass("z5.b", classLoader), "a", type, mac);
            return value instanceof Integer ? (Integer) value : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    private static BatterySet batterySet(ClassLoader classLoader, String mac) {
        BatterySet cached = lastBattery.get(mac);
        if (cached != null) {
            return cached;
        }
        return new BatterySet(
                readPersistedBattery(classLoader, 1, mac),
                readPersistedBattery(classLoader, 2, mac),
                readPersistedBattery(classLoader, 3, mac));
    }

    private static int batteryValue(ClassLoader classLoader, int type, String mac) {
        BatterySet set = batterySet(classLoader, mac);
        if (type == 1) {
            return set.box;
        }
        if (type == 2) {
            return set.left;
        }
        if (type == 3) {
            return set.right;
        }
        return 0;
    }

    private static int keepLastPositive(int incoming, int saved) {
        return incoming > 0 ? incoming : Math.max(saved, 0);
    }

    private static int batteryType(String label) {
        if ("Box".equals(label)) {
            return 1;
        }
        if ("Left".equals(label)) {
            return 2;
        }
        if ("Right".equals(label)) {
            return 3;
        }
        return 0;
    }

    private static String stringMethod(Object target, String method) {
        try {
            Object value = XposedHelpers.callMethod(target, method);
            return value instanceof String ? (String) value : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static int intMethod(Object target, String method) {
        try {
            Object value = XposedHelpers.callMethod(target, method);
            return value instanceof Integer ? (Integer) value : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    private static boolean booleanMethod(Object target, String method) {
        try {
            Object value = XposedHelpers.callMethod(target, method);
            return value instanceof Boolean && (Boolean) value;
        } catch (Throwable t) {
            return false;
        }
    }

    private static String safeAddress(String address) {
        if (address == null || address.length() < 5) {
            return "?";
        }
        return "***" + address.substring(address.length() - 5);
    }

    private static String hexPrefix(byte[] data, int maxBytes) {
        if (data == null || data.length == 0) {
            return "";
        }

        int count = Math.min(data.length, maxBytes);
        StringBuilder builder = new StringBuilder(count * 2);
        for (int i = 0; i < count; i++) {
            int value = data[i] & 0xff;
            if (value < 16) {
                builder.append('0');
            }
            builder.append(Integer.toHexString(value));
        }
        if (data.length > count) {
            builder.append("...");
        }
        return builder.toString();
    }

    private static boolean isToneFrame(byte[] data) {
        if (data == null || data.length < 9 || (data[0] & 0xff) != 0xaa) {
            return false;
        }

        int lenSize = ((data[1] & 0x80) != 0) ? 2 : 1;
        int control = data[1 + lenSize] & 0x03;
        int payloadOffset = 1 + lenSize + 2 + (control != 0 ? 1 : 0);
        if (data.length < payloadOffset + 2) {
            return false;
        }

        int cmd = (data[payloadOffset] & 0xff) | ((data[payloadOffset + 1] & 0xff) << 8);
        return cmd >= 0x300 && cmd <= 0x30a;
    }

    private static void log(String message) {
        XposedBridge.log("MelodyTweaks: " + message);
    }

    private static void log(String message, Throwable t) {
        XposedBridge.log("MelodyTweaks: " + message + " - " + t);
    }

    private static final class SeedlingBattery {
        final String name;
        final String type;
        final int left;
        final boolean leftCharge;
        final int right;
        final boolean rightCharge;

        SeedlingBattery(String name, String type, int left, boolean leftCharge, int right, boolean rightCharge) {
            this.name = name;
            this.type = type;
            this.left = left;
            this.leftCharge = leftCharge;
            this.right = right;
            this.rightCharge = rightCharge;
        }
    }

    private static final class BatterySet {
        final int box;
        final int left;
        final int right;

        BatterySet(int box, int left, int right) {
            this.box = box;
            this.left = left;
            this.right = right;
        }

        boolean hasAny() {
            return box > 0 || left > 0 || right > 0;
        }
    }
}
