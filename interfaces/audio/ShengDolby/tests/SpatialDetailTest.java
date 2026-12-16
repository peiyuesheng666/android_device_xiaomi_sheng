// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

/** A zero hint enables the OReality detail switch. Other values identify its subtitle. */
public final class SpatialDetailTest {
    private static void check(String key, int routeHint, boolean baseReady, int expected) {
        int actual = AtmosActivity.spatialDetailHint(key, routeHint, baseReady);
        if (actual != expected) throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    public static void main(String[] args) {
        int headphonesOnly = R.string.spatial_route;
        int unavailable = R.string.spatial_unavailable;
        check(null, headphonesOnly, true, headphonesOnly); // OReality on the speaker
        check(null, 0, true, headphonesOnly);             // No confirmed endpoint
        check("headphones", headphonesOnly, true, headphonesOnly);
        check("headphones", R.string.effect_picker_unavailable, true, unavailable);
        check("headphones", 0, false, unavailable);
        check("headphones", 0, true, 0);
    }
}
