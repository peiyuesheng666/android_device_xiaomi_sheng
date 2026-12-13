// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.keyboard;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.SystemClock;

/** Matches the two gravity vectors in the plane perpendicular to the sheng cover hinge. */
final class KeyboardHinge implements SensorEventListener {
    private final SensorManager sensors;
    private final Sensor accelerometer;
    private final Handler handler;
    private boolean listening;
    private int samplingDelay;
    final KeyboardFold fold = new KeyboardFold();
    private final Runnable changed;

    KeyboardHinge(Context context, Handler handler, Runnable changed) {
        this.changed = changed;
        sensors = context.getSystemService(SensorManager.class);
        accelerometer = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        this.handler = handler;
    }

    void listen(boolean enable) {
        enable = fold.listen(enable, SystemClock.elapsedRealtimeNanos());
        if (!enable || accelerometer == null) {
            if (listening) sensors.unregisterListener(this);
            listening = false;
            return;
        }
        int delay = fold.awaitingOpen ? SensorManager.SENSOR_DELAY_UI : SensorManager.SENSOR_DELAY_NORMAL;
        if (listening && samplingDelay == delay) return;
        if (listening) sensors.unregisterListener(this);
        samplingDelay = delay;
        listening = sensors.registerListener(this, accelerometer, delay, handler);
    }

    private static int axis(byte[] report, int offset) {
        return (short)((report[offset + 1] << 8) | (report[offset] & 255)) >> 4;
    }

    // Packed signed 12-bit axes. The accessory's Y and Z axes are inverted.
    void onGravity(byte[] report, long received) {
        if (!listening || report.length < 13 || (report[5] & 255) < 6) return;
        double scale = 9.8 / 256;
        double keyboardTilt = tilt(axis(report, 6) * scale, -axis(report, 8) * scale, -axis(report, 10) * scale);
        if (fold.sample(true, keyboardTilt, received)) changed.run();
    }

    private static double tilt(double x, double y, double z) {
        double magnitude = Math.sqrt(x*x + y*y + z*z);
        if (Math.abs(magnitude - 9.8) > 0.6 || Math.abs(y) > 0.98 * magnitude) return Double.NaN;
        return Math.toDegrees(Math.atan2(z, x));
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (!listening) return;
        float[] p = event.values;
        if (fold.sample(false, tilt(p[0], p[1], p[2]), event.timestamp)) changed.run();
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
}
