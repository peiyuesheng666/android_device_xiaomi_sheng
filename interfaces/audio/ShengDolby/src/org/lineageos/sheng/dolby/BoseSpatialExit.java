// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import java.util.function.BooleanSupplier;

/** A single picker request, pinned to the app-enrolled headset until DMS readback. */
final class BoseSpatialExit {
    enum Step { WAIT, APPLY, CANCEL }
    final String endpoint;
    final long generation;
    private final long deadline;

    BoseSpatialExit(String endpoint, long generation, long now) {
        this.endpoint = endpoint;
        this.generation = generation;
        deadline = now + 5000;
    }

    static boolean canReleaseRender(int mode, boolean ownsInstance, boolean requireDry) {
        return mode == SpatialHeadphones.DRY
                || (!requireDry && ownsInstance && mode == SpatialHeadphones.TUNED);
    }

    Step next(long currentGeneration, String routed, boolean released, BooleanSupplier boseReady, long now) {
        if (currentGeneration != generation || now >= deadline || (routed != null && !endpoint.equals(routed)))
            return Step.CANCEL;
        return endpoint.equals(routed) && released && boseReady.getAsBoolean() ? Step.APPLY : Step.WAIT;
    }
}
