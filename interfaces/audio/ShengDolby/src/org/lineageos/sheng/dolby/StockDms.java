// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.media.audiofx.AudioEffect;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Stock DMS protocol through the HAL's existing protected AudioEffect bridge. */
final class StockDms {
    static final int IEQ = 104, DIALOG = 105, GEQ = 106, DIALOG_AMOUNT = 108, GAINS = 110;
    private static void send(AudioEffect effect, int opcode, int... values) {
        ByteBuffer bytes = ByteBuffer.allocate(8 + values.length * 4)
                .order(ByteOrder.LITTLE_ENDIAN).putInt(opcode << 24).putInt(0);
        for (int value : values) bytes.putInt(value);
        int status = effect.setParameter(5, bytes.array());
        if (status != AudioEffect.SUCCESS)
            throw new IllegalStateException("DMS command " + opcode + " returned " + status);
    }
    private static int[] read(AudioEffect effect, int opcode, int profile, int parameter, int count) {
        // Native getter packs bits 24/16/8 into opcode/parameter/profile.
        // Reserve room for its 12-byte request even for scalar replies.
        byte[] data = new byte[128];
        int key = (opcode << 24) | (parameter << 16) | (profile << 8) | 5;
        int status = effect.getParameter(key, data);
        if (status < count * 4) throw new IllegalStateException("DMS query returned " + status);
        ByteBuffer bytes = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int[] result = new int[count];
        for (int i = 0; i < count; i++) result[i] = bytes.getInt();
        return result;
    }
    static void setEnabled(AudioEffect effect, boolean enabled) { send(effect, 0, enabled ? 1 : 0); }
    static boolean isEnabled(AudioEffect effect) { return read(effect, 0, 0, 0, 1)[0] != 0; }
    static int getProfile(AudioEffect effect) { return read(effect, 10, 0, 0, 1)[0]; }
    static void setProfile(AudioEffect effect, int profile) {
        if (profile < 0 || profile > 8) throw new IllegalArgumentException("Unknown DMS profile");
        // Stock DsManager::setSelectedProfile subtracts 4 from every ID > 3
        // while Dolby surround is off, including Voice (8). Its getter and
        // parameter/reset commands use actual database IDs. Check the native
        // result rather than reading a vendor property from the app domain.
        // Retry only this verified remapping; other failures remain visible.
        if (getProfile(effect) == profile) return;
        send(effect, 10, profile);
        int actual = awaitProfile(effect, profile);
        if (actual != profile && profile > 3 && actual == profile - 4) {
            send(effect, 10, profile + 4);
            actual = awaitProfile(effect, profile);
        }
        if (actual != profile) throw new IllegalStateException(
                "DAP profile readback mismatch: requested=" + profile + " actual=" + actual);
    }
    private static int awaitProfile(AudioEffect effect, int expected) {
        long deadline = android.os.SystemClock.uptimeMillis() + 600;
        int actual = getProfile(effect);
        while (actual != expected && android.os.SystemClock.uptimeMillis() < deadline) {
            android.os.SystemClock.sleep(20);
            actual = getProfile(effect);
        }
        return actual;
    }
    // Only BoseHeadphones resolves the surround-dependent wire ID and checks the native result.
    static void requestBoseProfile(AudioEffect effect, int wireId) {
        if (wireId < 8 || wireId > 14) throw new IllegalArgumentException("Unknown Bose wire profile");
        send(effect, 10, wireId);
    }
    static void resetProfile(AudioEffect effect, int profile) { send(effect, 12, profile); }
    static int[] getParameter(AudioEffect effect, int profile, int parameter) {
        return read(effect, 1, profile, parameter, parameter == GAINS ? 20 : 1);
    }
    // Stock port table: internal_speaker, hdmi, miracast, headphone, bluetooth, usb, other.
    static int getPortScalar(AudioEffect effect, int profile, int port, int parameter) {
        checkPortScalar(profile, port, parameter);
        return read(effect, 2, (profile << 4) | port, parameter, 1)[0];
    }
    static void setSpeakerScalar(AudioEffect effect, int profile, int parameter, int value) {
        checkPortScalar(profile, 0, parameter);
        int max = parameter == IEQ ? 3 : parameter == DIALOG ? 1 : 16;
        if (value < 0 || value > max) throw new IllegalArgumentException("Invalid speaker scalar");
        send(effect, 2, profile, 0, parameter, value);
    }
    private static void checkPortScalar(int profile, int port, int parameter) {
        if (profile < 0 || profile > 8 || port < 0 || port > 6
                || (parameter != IEQ && parameter != DIALOG && parameter != DIALOG_AMOUNT))
            throw new IllegalArgumentException("Unsupported DMS endpoint scalar");
    }
    static void setParameter(AudioEffect effect, int profile, int parameter, int... data) {
        if (parameter == GAINS) {
            if (data.length != 20) throw new IllegalArgumentException("GEQ requires 20 bands");
            for (int value : data) if (value < -384 || value > 384)
                throw new IllegalArgumentException("GEQ limit is +/-6 dB");
        } else if (data.length != 1) throw new IllegalArgumentException("Scalar parameter required");
        int[] values = new int[2 + data.length];
        values[0] = profile; values[1] = parameter;
        System.arraycopy(data, 0, values, 2, data.length);
        send(effect, 1, values);
    }
}
