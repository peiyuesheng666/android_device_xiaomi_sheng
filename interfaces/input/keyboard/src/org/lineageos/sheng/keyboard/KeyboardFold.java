// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.keyboard;

/** Serialized with the Hall, sensor and HID callbacks on the presence handler. */
final class KeyboardFold {
    private boolean folded, listening;
    boolean awaitingOpen;
    private double keyboard = Double.NaN, tablet = Double.NaN;
    private long keyboardAt, tabletAt, since;

    void hall(boolean back) {
        if (back) awaitingOpen = true;
        if (back || folded != back) reset();
        folded = back;
    }

    void reset() {
        listening = false;
        keyboard = tablet = Double.NaN;
        keyboardAt = tabletAt = 0;
    }

    boolean listen(boolean active, long now) {
        if (!active || folded) reset();
        else if (!listening) { since = now; listening = true; }
        return listening;
    }

    boolean sample(boolean cover, double tilt, long timestamp) {
        if (!listening || timestamp < since) return false;
        if (cover) {
            if (timestamp < keyboardAt) return false;
            keyboard = tilt; keyboardAt = timestamp;
        } else {
            if (timestamp < tabletAt) return false;
            tablet = tilt; tabletAt = timestamp;
        }
        // Reject stale pairs, never delay a valid pair.
        if (Math.abs(keyboardAt - tabletAt) > 2_000_000_000L) return false;
        double angle = (tablet - keyboard + 540) % 360;
        if (!Double.isFinite(angle)) return false;
        boolean blocked = angle < 45 || angle >= 185;
        if (blocked == awaitingOpen) return false;
        awaitingOpen = blocked;
        return true;
    }
}
