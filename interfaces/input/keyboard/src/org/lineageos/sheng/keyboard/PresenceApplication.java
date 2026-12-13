// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.keyboard;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.InputDevice;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Synchronizes permanent pogo HID endpoints with physical attachment and cover fold. */
public final class PresenceApplication extends Application
        implements InputManager.InputDeviceListener {
    private static final String TAG = "ShengKeyboardPresence";
    private static final String[] STATUS = {
        "/sys/class/nanodev/nanodev0/_version176x",
        "/sys/class/misc/nanodev0/connection",
    };
    private static final Pattern KEY = Pattern.compile("(?<![A-Za-z0-9_])Connected\\s*=");
    private static final Pattern VALUE = Pattern.compile("\\s*\\[\\s*([01])\\s*\\]");
    private static final String IME = Settings.Secure.SHOW_IME_WITH_HARD_KEYBOARD;
    private KeyboardFold fold;
    private int tabletMode = -1;
    private boolean screenOn;
    private boolean endpointsChanged = true;
    private Boolean lastConnection;
    private Boolean imeApplied;
    private final Runnable refresh = this::reconcile;
    private Handler handler;
    private InputManager manager;
    private PowerManager power;
    private SharedPreferences journal;
    private InputAccess input;
    private KeyboardController controller;
    private Set<String> owned = new HashSet<>();
    private int bootCount = -1;
    private Boolean applied;
    private long nextErrorLog;
    private long firmwareGeneration = -1;

    @Override public void onCreate() {
        super.onCreate();
        journal = createDeviceProtectedStorageContext()
                .getSharedPreferences("pogo_input_ownership", Context.MODE_PRIVATE);
        manager = getSystemService(InputManager.class);
        power = getSystemService(PowerManager.class);
        HandlerThread worker = new HandlerThread("sheng-keyboard-presence");
        worker.start();
        handler = new Handler(worker.getLooper());
        controller = new KeyboardController(this, handler, this::reconcile);
        fold = controller.hinge.fold;
        fold.awaitingOpen = journal.contains("imeBeforeFold");
        screenOn = power.isInteractive();
        KeyboardPointerReceiver.register(this, handler);
        IntentFilter screenFilter = new IntentFilter();
        screenFilter.addAction(Intent.ACTION_SCREEN_ON);
        screenFilter.addAction(Intent.ACTION_SCREEN_OFF);
        screenFilter.addAction(Intent.ACTION_USER_UNLOCKED);
        registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                screenOn = !Intent.ACTION_SCREEN_OFF.equals(intent.getAction()) && power.isInteractive();
                if (Intent.ACTION_USER_UNLOCKED.equals(intent.getAction())) controller.userUnlocked();
                reconcile();
            }
        }, screenFilter, null, handler, Context.RECEIVER_NOT_EXPORTED);
        manager.registerInputDeviceListener(this, handler);
        manager.registerOnTabletModeChangedListener((when, back) -> {
            tabletMode = back ? 1 : 0;
            fold.hall(back);
            if (back) {
                controller.hinge.listen(false);
                // Do not put sysfs discovery in front of a Hall close edge.
                try {
                    prepareJournal();
                    if (input == null) input = new InputAccess();
                    applyState(lastConnection);
                } catch (Exception error) {
                    Log.w(TAG, "Hall close failed; reconciling current endpoints", error);
                    reconcile();
                }
            } else {
                // Arm both sources before sysfs reads. A release alone never enables input.
                controller.resumeHinge();
                reconcile();
            }
        }, handler);
        ContentObserver settings = new ContentObserver(handler) {
            @Override public void onChange(boolean self) { reconcile(); }
        };
        getContentResolver().registerContentObserver(Settings.System.getUriFor("touchpad_enabled"), false, settings);
        for (String key : new String[]{KeyboardBacklight.SETTING, KeyboardAutomaticBacklight.AUTO}) {
            getContentResolver().registerContentObserver(Settings.Secure.getUriFor(key), false, settings);
        }
        handler.post(refresh);
    }

    static Boolean connected(String text) {
        Matcher key = KEY.matcher(text);
        if (!key.find()) return null;
        Matcher value = VALUE.matcher(text.substring(key.end()));
        if (!value.lookingAt() || key.find()) return null;
        return "1".equals(value.group(1));
    }

    static boolean pogo(InputDevice device) {
        if (device == null || device.getVendorId() != 0x15d9) return false;
        switch (device.getProductId()) {
            case 0x00a1: return "Xiaomi Touch".equals(device.getName());
            case 0x00a2: return "Xiaomi Mouse".equals(device.getName());
            case 0x00a3: return "Xiaomi Keyboard".equals(device.getName());
            case 0x00a4: return "Xiaomi Consumer".equals(device.getName());
            default: return false;
        }
    }

    private void prepareJournal() {
        if (bootCount >= 0) return;
        int currentBoot = Settings.Global.getInt(getContentResolver(), "boot_count", -1);
        if (currentBoot < 0) throw new IllegalStateException("Boot identity unavailable");
        Set<String> records = new HashSet<>(journal.getStringSet("owned", Collections.emptySet()));
        if (journal.getInt("boot_count", -1) != currentBoot) {
            // InputManager's disabled-device set does not survive a system reboot.
            records.clear();
            if (!journal.edit().putInt("boot_count", currentBoot)
                    .putStringSet("owned", records).commit()) {
                throw new IllegalStateException("Cannot reset stale ownership journal");
            }
        }
        owned = records;
        bootCount = currentBoot;
    }

    private void saveOwned(Set<String> next) {
        if (!journal.edit().putInt("boot_count", bootCount)
                .putStringSet("owned", new HashSet<>(next)).commit()) {
            throw new IllegalStateException("Cannot commit input ownership");
        }
        owned = new HashSet<>(next);
    }

    private void disableDisconnected() throws Exception {
        Set<String> next = new HashSet<>(owned);
        int[] ids = input.ids();
        int count = 0;
        for (int id : ids) {
            InputDevice device = input.device(id);
            if (!pogo(device) || !device.isEnabled()) continue;
            String descriptor = device.getDescriptor();
            if (descriptor == null || descriptor.isEmpty()) {
                throw new IllegalStateException("Pogo input has no stable identity");
            }
            next.add(descriptor);
            ids[count++] = id;
        }
        // One durable write for the complete group before any disable RPC.
        if (!next.equals(owned)) saveOwned(next);
        for (int i = 0; i < count; i++) input.disable(ids[i]);
    }

    private void restoreOwned() throws Exception {
        if (owned.isEmpty()) return;
        Set<String> next = new HashSet<>(owned);
        for (int id : input.ids()) {
            InputDevice device = input.device(id);
            if (!pogo(device) || !owned.contains(device.getDescriptor())) continue;
            if (device.isEnabled()) {
                next.remove(device.getDescriptor());
            } else {
                input.enable(id);
                // Keep the durable record until a later device snapshot confirms enable.
            }
        }
        if (!next.equals(owned)) saveOwned(next);
    }

    private void syncIme() {
        if (imeApplied != null && imeApplied == fold.awaitingOpen) return;
        String key = "imeBeforeFold";
        if (fold.awaitingOpen) {
            if (!journal.contains(key)) {
                String original = Settings.Secure.getString(getContentResolver(), IME);
                if (!journal.edit().putString(key, original == null ? "" : original).commit())
                    throw new IllegalStateException("Cannot save IME preference");
            }
            if (Settings.Secure.getInt(getContentResolver(), IME, 0) != 1
                    && !Settings.Secure.putInt(getContentResolver(), IME, 1))
                throw new IllegalStateException("Cannot allow IME");
        } else if (journal.contains(key)) {
            String original = journal.getString(key, "");
            if (!Settings.Secure.putString(getContentResolver(), IME, original.isEmpty() ? null : original)
                    || !journal.edit().remove(key).commit())
                throw new IllegalStateException("Cannot restore IME preference");
        }
        imeApplied = fold.awaitingOpen;
    }

    private void reconcile() {
        try {
            prepareJournal();
            if (input == null) input = new InputAccess();
            Boolean state;
            try {
                state = null;
                for (String path : STATUS) {
                    try {
                        state = connected(new String(Files.readAllBytes(Paths.get(path)),
                                StandardCharsets.UTF_8));
                        if (state != null) break;
                    } catch (java.nio.file.NoSuchFileException missing) {
                        // The stock and source kernels expose different real state nodes.
                    }
                }
            } catch (Exception unavailable) {
                state = null;
            }
            try {
                long nextGeneration = Long.parseLong(new String(Files.readAllBytes(Paths.get(
                        "/sys/class/misc/nanodev0/firmware_generation")),
                        StandardCharsets.UTF_8).trim());
                if (nextGeneration < 0) throw new IllegalStateException("Invalid firmware generation");
                if (firmwareGeneration >= 0 && firmwareGeneration != nextGeneration) {
                    controller.firmwareReloaded();
                }
                firmwareGeneration = nextGeneration;
            } catch (java.io.IOException | NumberFormatException stockKernel) {
                // The stock transport manages its firmware lifecycle itself.
            }
            if (tabletMode < 0) {
                tabletMode = input.tabletMode();
                if (tabletMode >= 0) fold.hall(tabletMode == 1);
            }
            if (state != null) lastConnection = state;
            applyState(state);
        } catch (Exception error) {
            long now = SystemClock.uptimeMillis();
            if (now >= nextErrorLog) {
                Log.w(TAG, "Presence synchronization pending: " + error.getClass().getSimpleName()
                        + ": " + error.getMessage());
                nextErrorLog = now + 30000;
            }
        }
    }

    private void applyState(Boolean state) throws Exception {
        boolean blocked = fold.awaitingOpen || tabletMode == 1;
        Boolean usable = blocked || Boolean.FALSE.equals(state) ? Boolean.FALSE
                : Boolean.TRUE.equals(state) && tabletMode == 0 ? Boolean.TRUE : null;
        if (usable != null && (endpointsChanged || !usable.equals(applied))) {
            if (usable) restoreOwned(); else disableDisconnected();
            endpointsChanged = false;
            if (!usable.equals(applied)) Log.i(TAG, "Pogo connected=" + state
                    + " hall=" + tabletMode + " awaitingOpen=" + fold.awaitingOpen + " usable=" + usable);
            applied = usable;
        }
        try { syncIme(); }
        catch (RuntimeException error) { Log.w(TAG, "IME preference pending", error); }
        controller.update(state, !blocked && tabletMode == 0 && Settings.System.getInt(
                getContentResolver(), "touchpad_enabled", 1) != 0,
                Settings.Secure.getInt(getContentResolver(), KeyboardBacklight.SETTING, -1),
                KeyboardBacklight.foldMode(tabletMode, blocked), screenOn && power.isInteractive());
    }

    private void inputChanged() {
        endpointsChanged = true;
        handler.removeCallbacks(refresh);
        handler.post(refresh);
    }
    @Override public void onInputDeviceAdded(int id) { inputChanged(); }
    @Override public void onInputDeviceRemoved(int id) { inputChanged(); }
    @Override public void onInputDeviceChanged(int id) { inputChanged(); }

    /** The same Binder ABI validated by the device-only presence probe. */
    private static final class InputAccess {
        private final Object service;
        private final Method ids;
        private final Method device;
        private final Method enable;
        private final Method disable;
        private final Method tabletMode;
        InputAccess() throws Exception {
            IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, "input");
            if (binder == null) throw new IllegalStateException("Input service unavailable");
            Class<?> api = Class.forName("android.hardware.input.IInputManager");
            service = Class.forName("android.hardware.input.IInputManager$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, binder);
            ids = api.getMethod("getInputDeviceIds");
            device = api.getMethod("getInputDevice", int.class);
            enable = api.getMethod("enableInputDevice", int.class);
            disable = api.getMethod("disableInputDevice", int.class);
            tabletMode = api.getMethod("isInTabletMode");
        }
        int[] ids() throws Exception { return (int[]) ids.invoke(service); }
        InputDevice device(int id) throws Exception { return (InputDevice) device.invoke(service, id); }
        void enable(int id) throws Exception { enable.invoke(service, id); }
        void disable(int id) throws Exception { disable.invoke(service, id); }
        int tabletMode() throws Exception { return (Integer) tabletMode.invoke(service); }
    }
}
