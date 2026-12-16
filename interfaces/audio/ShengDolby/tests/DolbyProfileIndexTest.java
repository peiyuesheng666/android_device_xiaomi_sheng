// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

public final class DolbyProfileIndexTest {
    public static void main(String[] args) {
        int[] ids = {0, 1, 2, 8};
        for (int index = 0; index < ids.length; index++) {
            if (AtmosActivity.profileIndex(ids[index]) != index) throw new AssertionError(ids[index]);
        }
        if (AtmosActivity.profileIndex(3) != -1) throw new AssertionError("retired Custom profile");
        if (AtmosActivity.profileIndex(4) != -1) throw new AssertionError("unknown profile");
        System.out.println("PASS Dolby sound mode indices");
    }
}
