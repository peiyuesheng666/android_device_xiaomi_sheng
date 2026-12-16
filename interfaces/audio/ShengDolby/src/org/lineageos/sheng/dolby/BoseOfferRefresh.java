// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import java.util.Objects;
import java.util.function.Consumer;

/** Merge picker and audio notifications into one read of current state on the audio worker. */
final class BoseOfferRefresh {
    record Sample(String route, boolean ownsMember, String playbackStatus, int output, long instance, int mode) {}

    private final Consumer<Runnable> post;
    private final Runnable refresh;
    private boolean queued;
    private Sample previous;

    BoseOfferRefresh(Consumer<Runnable> post, Runnable refresh) {
        this.post = post;
        this.refresh = refresh;
    }

    synchronized void request() {
        if (queued) return;
        queued = true;
        post.accept(this::run);
    }

    private void run() {
        synchronized (this) { queued = false; }
        refresh.run();
    }

    // Called only on the audio worker. Frame counters advance even for unchanged picker state.
    void sample(Sample current) {
        if (Objects.equals(previous, current)) return;
        previous = current;
        request();
    }
}
