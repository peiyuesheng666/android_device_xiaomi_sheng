// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.keyboard;

import java.util.function.IntPredicate;

/** Tracks submissions, not hardware acknowledgements, on the keyboard link worker. */
final class KeyboardBacklight {
    static final String SETTING = "sheng_keyboard_backlight_percent";
    private int target = -1;
    private int submitted = -1;

    // Use the same hinge decision as pogo input while preserving unknown hall state.
    static int foldMode(int tabletMode, boolean angleBlocked) {
        return tabletMode == 0 && angleBlocked ? 1 : tabletMode;
    }

    void update(Boolean connected, int percent, int tabletMode) {
        target = !Boolean.TRUE.equals(connected) || percent < 0 || percent > 100
                || (tabletMode != 0 && tabletMode != 1) ? -1 : tabletMode == 1 ? 0 : percent;
    }

    void invalidate() { submitted = -1; }

    void apply(boolean usable, IntPredicate submit) {
        if (usable) submitLevel(target, submit);
    }

    // Darkness is temporary. Preserve the target for the next interactive session.
    void screenOff(boolean mcuAwake, IntPredicate submit) {
        // SLEEP can precede ACTION_SCREEN_OFF. A late write can wake the MCU.
        if (mcuAwake) submitLevel(0, submit);
    }

    private void submitLevel(int level, IntPredicate submit) {
        if (level >= 0 && level != submitted && submit.test(level)) submitted = level;
    }
}
