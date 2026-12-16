// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.app.Activity;

/** Binds the picker to the process-owned global effects. Leaving Settings only removes the listener. */
final class MiSoundAudition {
    static final int UNKNOWN = AtmosApplication.EFFECT_UNKNOWN, OFF = AtmosApplication.EFFECT_OFF,
            XIAOMI = AtmosApplication.EFFECT_XIAOMI, HARMAN = AtmosApplication.EFFECT_HARMAN,
            DOLBY = AtmosApplication.EFFECT_DOLBY, OREALITY = AtmosApplication.EFFECT_OREALITY,
            HISTEN = AtmosApplication.EFFECT_HISTEN, VIPER = AtmosApplication.EFFECT_VIPER,
            BOSE = AtmosApplication.EFFECT_BOSE;
    interface Listener { void onState(int selected, String message); }
    private final Activity activity;
    private final AtmosApplication controller;
    private final Listener listener;
    private final java.util.function.Consumer<AtmosApplication.State> changed = this::render;
    private boolean started;
    private int lastBoseHint;

    MiSoundAudition(Activity activity, AtmosApplication controller, Listener listener) {
        this.activity = activity;
        this.controller = controller;
        this.listener = listener;
    }

    void start() {
        started = true;
        controller.addListener(changed);
        render(controller.getState());
    }

    void choose(int option) {
        if (!started) return;
        if (option == HARMAN && controller.harmanRouteHint() != 0) { render(controller.getState()); return; }
        if (option == BOSE && controller.boseAvailabilityHint() != 0) { render(controller.getState()); return; }
        if (option == HARMAN || option == BOSE || option == OFF || option == XIAOMI || option == DOLBY || option == OREALITY || option == HISTEN || option == VIPER) {
            listener.onState(UNKNOWN, activity.getString(R.string.mi_pending));
            controller.setSelectedEffect(option);
        }
    }

    static int histenMessage(HistenStatus status) {
        switch (status) {
            case WAITING: return R.string.histen_waiting_playback;
            case ACTIVE: return R.string.enabled;
            case DENIED: return R.string.histen_read_denied;
            case UNREADABLE: return R.string.histen_unreadable;
            default: return R.string.histen_unavailable;
        }
    }

    // A route hint can change independently of the published effect state.
    void refreshBoseAvailability() {
        if (controller.getState().selectedEffect == BOSE && lastBoseHint != controller.boseAvailabilityHint())
            render(controller.getState());
    }

    private void render(AtmosApplication.State state) {
        if (!started) return;
        int selected = state.ready ? state.selectedEffect : UNKNOWN;
        lastBoseHint = controller.boseAvailabilityHint();
        if (selected == BOSE && (lastBoseHint != 0 || state.failed)) {
            String reason = state.failed ? activity.getString(R.string.apply_failed)
                    : activity.getString(lastBoseHint, activity.getString(R.string.effect_bose));
            listener.onState(UNKNOWN, reason);
            return;
        }
        int message = state.failed ? R.string.apply_failed
                : (selected == HARMAN || selected == OFF) && controller.harmanStatus() != 0 ? controller.harmanStatus()
                : selected == XIAOMI ? R.string.mi_global_enabled : selected == HISTEN ? histenMessage(state.histen)
                : selected == VIPER && state.cure != null ? state.cureMessage
                : (selected == HARMAN || selected == DOLBY || selected == OREALITY || selected == VIPER || selected == BOSE) ? R.string.enabled
                : selected == OFF ? R.string.disabled : R.string.waiting;
        listener.onState(selected, activity.getString(message));
    }

    void dismiss() {
        started = false;
        controller.removeListener(changed);
    }
}
