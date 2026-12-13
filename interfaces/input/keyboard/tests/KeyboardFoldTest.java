// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.keyboard;

public final class KeyboardFoldTest {
    private static int checks;
    private static void check(boolean valid) {
        if (!valid) throw new AssertionError("fold check " + checks);
        checks++;
    }
    public static void main(String[] args) {
        KeyboardFold f = new KeyboardFold();
        check(f.listen(true, 1));
        check(!f.sample(true, 0, 2));
        check(!f.sample(false, -90, 3));
        f.hall(true);
        check(f.awaitingOpen && !f.listen(true, 4));
        check(!f.sample(false, -90, 5));
        f.hall(false);
        check(f.awaitingOpen && f.listen(true, 6));
        check(!f.sample(true, 0, 5)); // queued before release
        check(!f.sample(false, -90, 6) && f.awaitingOpen);
        check(f.sample(true, 0, 7) && !f.awaitingOpen);
        for (int i = 0; i < 10000; i++) check(!f.sample(false, -90, 8+i));
        check(f.sample(false, 5, 10008) && f.awaitingOpen); // 185 excluded
        check(!f.sample(false, -135.01, 10009));
        check(f.sample(false, -135, 10010) && !f.awaitingOpen); // 45 included
        f.hall(true); f.hall(false); f.listen(true, 10011);
        check(!f.sample(true, 0, 10012));
        check(!f.sample(false, Double.NaN, 10013));
        check(!f.listen(false, 10014) && f.awaitingOpen);
        check(f.listen(true, 10015));
        check(!f.sample(false, 4.99, 10016));
        check(!f.sample(true, 0, 3000010017L)); // stale opposite vector
        check(f.sample(false, 4.99, 3000010018L) && !f.awaitingOpen);
        // Re-attach to the back between reports, then release twice.
        f.hall(true); f.hall(false); f.listen(true, 4000000000L);
        check(!f.sample(true, 0, 4000000001L));
        f.hall(true); f.hall(false); f.listen(true, 4000000002L);
        check(!f.sample(false, -90, 4000000003L) && f.awaitingOpen);
        f.hall(false);
        check(!f.sample(true, 0, 4000000001L) && f.awaitingOpen);
        check(f.sample(true, 0, 4000000003L) && !f.awaitingOpen);
        System.out.println("PASS fold checks=" + checks);
    }
}
