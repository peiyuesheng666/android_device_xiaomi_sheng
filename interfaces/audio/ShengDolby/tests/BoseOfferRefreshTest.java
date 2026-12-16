// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import java.util.ArrayDeque;

public final class BoseOfferRefreshTest {
    public static void main(String[] args) {
        var worker = new ArrayDeque<Runnable>();
        int[] reads = {0};
        var refresh = new BoseOfferRefresh(worker::add, () -> reads[0]++);
        String route = SpatialHeadphones.key(128, "AA:BB:CC:DD:EE:FF");
        var waiting = new BoseOfferRefresh.Sample(route, false, "starting", 0, 0, SpatialHeadphones.UNKNOWN);
        var active = new BoseOfferRefresh.Sample(route, false, "wet", 325, 123, SpatialHeadphones.TUNED);
        refresh.request(); // Picker opened from the UI; the read must be deferred.
        refresh.sample(waiting);
        refresh.sample(active); // Same pre-existing member, output attached before the worker reads.
        assert reads[0] == 0 && worker.size() == 1;
        worker.remove().run();
        refresh.sample(new BoseOfferRefresh.Sample(route, false, "wet", 325, 123, SpatialHeadphones.TUNED));
        assert reads[0] == 1 && worker.isEmpty();
        refresh.sample(new BoseOfferRefresh.Sample(route, false, "wet", 325, 124, SpatialHeadphones.TUNED));
        assert worker.size() == 1; // Same label and route, new renderer instance.
        worker.remove().run();
        refresh.sample(new BoseOfferRefresh.Sample(route, false, "wet", 325, 124, SpatialHeadphones.DRY));
        refresh.request();
        assert worker.size() == 1;
        worker.remove().run();
        refresh.sample(null); // Spatial selection stopped.
        worker.remove().run();
        refresh.sample(null);
        assert reads[0] == 4 && worker.isEmpty();
        refresh.request(); // Reopening the picker reads DMS again without a route callback.
        worker.remove().run();
        assert reads[0] == 5;
    }
}
