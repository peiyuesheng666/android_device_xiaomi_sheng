// SPDX-License-Identifier: Apache-2.0
package com.xiaomi.sheng.touch;

import android.app.ActivityManager;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.IServiceCallback;
import android.os.Looper;
import android.os.RemoteException;
import android.os.ServiceManager;
import android.os.PowerManager;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;

import vendor.lineage.touch.IHighTouchPollingRate;

/** Keeps the standard Android switch synchronized through the stock THP V2 ABI. */
public final class ShengTouchApplication extends Application {
    private static final String TAG = "ShengTouch";
    private static final String KEY = "double_tap_to_wake";
    private static final int MAX_RETRIES = 4;
    private static final int APPLIED = 0;
    private static final int INVALID = 2;

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private Handler mWorker;
    private Handler mRateWorker;
    private static final String RATE = "high_touch_polling_rate_enable";
    private static final String SERVICE = IHighTouchPollingRate.DESCRIPTOR + "/default";
    // Only accessed on the rate worker. A matching persisted value cannot
    // prove that firmware retained mode 202 over suspend or a cold boot.
    private boolean mReplay;
    private int mAttempts;
    private final Runnable mSyncRate = this::syncRate;
    private final IServiceCallback mRegistration = new IServiceCallback.Stub() {
        @Override public void onRegistration(String name, IBinder binder) {
            requestRateSync(true);
        }
    };

    private void requestRateSync(boolean replay) {
        mRateWorker.post(() -> {
            mReplay |= replay;
            mAttempts = 0;
            mRateWorker.removeCallbacks(mSyncRate);
            mRateWorker.post(mSyncRate);
        });
    }

    // The framework may still hold the previous binder after a HAL restart.
    // Re-read the active user's preference and the live service on each event.
    private void syncRate() {
        try {
            if (!awake()) return;
            int user = ActivityManager.getCurrentUser();
            int value = Settings.System.getIntForUser(getContentResolver(), RATE, -1, user);
            if (value != 0 && value != 1) return;
            IHighTouchPollingRate service = IHighTouchPollingRate.Stub.asInterface(
                    ServiceManager.checkService(SERVICE));
            if (service == null) throw new IllegalStateException("Touch HAL unavailable");
            if (!mReplay && service.getEnabled() == (value == 1)) return;
            if (user != ActivityManager.getCurrentUser()
                    || Settings.System.getIntForUser(getContentResolver(), RATE, -1, user) != value) return;
            if (!awake()) return;
            service.setEnabled(value == 1);
            mReplay = false;
            Log.i(TAG, "High report requested=" + value + " readback=" + service.getEnabled());
        } catch (RemoteException | RuntimeException e) {
            Log.w(TAG, "High report sync failed", e);
            if (awake() && mAttempts++ < MAX_RETRIES) {
                mReplay = true;
                mRateWorker.postDelayed(mSyncRate, 1000);
            }
        }
    }
    private DisplayManager mDisplays;
    private PowerManager mPower;
    private long mGeneration;
    private boolean mObservedAwake;

    private static native long nativeInvalidate();
    private static native int nativeApply(int value, long generation);

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            System.loadLibrary("sheng_touch_jni");
        } catch (UnsatisfiedLinkError error) {
            Log.e(TAG, "Native touch backend unavailable; no controller changes", error);
            return;
        }
        mDisplays = getSystemService(DisplayManager.class);
        mPower = getSystemService(PowerManager.class);
        HandlerThread thread = new HandlerThread("ShengTouchControl");
        thread.start();
        mWorker = new Handler(thread.getLooper());
        HandlerThread rateThread = new HandlerThread("ShengTouchRate");
        rateThread.start();
        mRateWorker = new Handler(rateThread.getLooper());
        getContentResolver().registerContentObserver(Settings.System.getUriFor(RATE), false,
                new ContentObserver(mMain) {
                    @Override public void onChange(boolean selfChange) { requestRateSync(false); }
                }, UserHandle.USER_ALL);
        try {
            ServiceManager.registerForNotifications(SERVICE, mRegistration);
        } catch (RemoteException | RuntimeException e) {
            Log.w(TAG, "High report service notifications unavailable", e);
        }
        requestRateSync(true);

        getContentResolver().registerContentObserver(Settings.Secure.getUriFor(KEY), false,
                new ContentObserver(mMain) {
                    @Override
                    public void onChange(boolean selfChange) { reconcile(); }
                }, UserHandle.USER_ALL);
        mDisplays.registerDisplayListener(new DisplayManager.DisplayListener() {
            @Override
            public void onDisplayAdded(int id) { if (id == Display.DEFAULT_DISPLAY) displayChanged(); }
            @Override
            public void onDisplayRemoved(int id) { if (id == Display.DEFAULT_DISPLAY) displayChanged(); }
            @Override
            public void onDisplayChanged(int id) { if (id == Display.DEFAULT_DISPLAY) displayChanged(); }
        }, mMain);

        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_USER_SWITCHED);
        filter.addAction(Intent.ACTION_USER_UNLOCKED);
        filter.addAction(Intent.ACTION_BOOT_COMPLETED);
        registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (Intent.ACTION_SCREEN_ON.equals(intent.getAction()) ||
                        Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                    displayChanged();
                } else {
                    requestRateSync(true);
                    reconcile();
                }
            }
        }, filter, Context.RECEIVER_NOT_EXPORTED);
        reconcile();
    }

    private boolean awake() {
        Display display = mDisplays.getDisplay(Display.DEFAULT_DISPLAY);
        return display != null && display.getState() == Display.STATE_ON && mPower.isInteractive();
    }

    private void displayChanged() {
        // Refresh-rate, brightness and geometry changes are not wake transitions.
        boolean current = awake();
        if (current != mObservedAwake) {
            reconcile();
            if (current) requestRateSync(true);
        }
    }

    private void reconcile() {
        // Main-thread events cancel a settling native worker even if sysfs still says On.
        mGeneration = nativeInvalidate();
        mWorker.removeCallbacksAndMessages(null);
        mObservedAwake = awake();
        if (!mObservedAwake) return;
        final int value;
        try {
            value = Settings.Secure.getIntForUser(getContentResolver(), KEY,
                    ActivityManager.getCurrentUser());
        } catch (Settings.SettingNotFoundException | RuntimeException error) {
            // Unknown is not an implicit ON. A later setting/user/display event retries.
            Log.w(TAG, "Double-tap setting unavailable; keep controller unchanged", error);
            return;
        }
        if (value != 0 && value != 1) return;
        submit(value, mGeneration, 0);
    }

    private void submit(int value, long expectedGeneration, int attempt) {
        mWorker.post(() -> {
            final int result = nativeApply(value, expectedGeneration);
            mMain.post(() -> {
                if (expectedGeneration != mGeneration || !awake()) return;
                if (result == APPLIED) {
                    Log.i(TAG, "mode=14 configured=" + value + "; hardware wake unverified");
                } else if (result != INVALID && attempt < MAX_RETRIES) {
                    // Bounded awake-only retries for firmware resume/provider timing.
                    mMain.postDelayed(() -> {
                        if (expectedGeneration == mGeneration && awake()) {
                            submit(value, expectedGeneration, attempt + 1);
                        }
                    }, 1000);
                } else {
                    Log.w(TAG, "mode=14 deferred/failed result=" + result);
                }
            });
        });
    }
}
