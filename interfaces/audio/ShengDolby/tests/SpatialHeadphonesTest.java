// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class SpatialHeadphonesTest {
    private static final String A = "AA:BB:CC:DD:EE:01", B = "AA:BB:CC:DD:EE:02";
    private static final int HP = AudioManager.AUDIO_DEVICE_CATEGORY_HEADPHONES;
    private static final int BT = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, LE = AudioDeviceInfo.TYPE_BLE_HEADSET;
    private static final int CLASSIC = 0x80, CLASSIC_HP = 0x100, BLE = 0x20000000;

    private static void check(boolean value) { if (!value) throw new AssertionError(); }

    private static void routes() {
        for (int internal : new int[]{CLASSIC, CLASSIC_HP, BLE}) {
            int type = internal == BLE ? LE : BT;
            check(SpatialHeadphones.confirmed(type, internal, HP, false));
            check(!SpatialHeadphones.confirmed(type, internal, AudioManager.AUDIO_DEVICE_CATEGORY_SPEAKER, true));
            check(!SpatialHeadphones.confirmed(type, internal, AudioManager.AUDIO_DEVICE_CATEGORY_UNKNOWN, false));
            check(SpatialHeadphones.confirmed(type, internal, AudioManager.AUDIO_DEVICE_CATEGORY_UNKNOWN, true) == (type == BT));
            check(!SpatialHeadphones.key(internal, A).equals(SpatialHeadphones.key(internal, B)));
        }
        check(!SpatialHeadphones.key(CLASSIC, A).equals(SpatialHeadphones.key(BLE, A)));
        check(SpatialHeadphones.sameEndpoint(CLASSIC, A, CLASSIC, A));
        check(!SpatialHeadphones.sameEndpoint(CLASSIC, A, CLASSIC, B));
        check(!SpatialHeadphones.sameEndpoint(CLASSIC, A, BLE, A));
        check(!SpatialHeadphones.sameEndpoint(CLASSIC, "", CLASSIC, ""));
        check(!SpatialHeadphones.key(CLASSIC, A).equals(SpatialHeadphones.key(CLASSIC_HP, A)));
        for (int other : new int[]{0, 2, 0x10, 0x200, 0x20000001, CLASSIC | CLASSIC_HP}) {
            check(!SpatialHeadphones.confirmed(BT, other, HP, true));
            check(!SpatialHeadphones.confirmed(LE, other, HP, true));
        }
        check(!SpatialHeadphones.confirmed(BT, BLE, HP, true));
    }

    private static class Member extends SpatialHeadphones.Member {
        int state, writes;
        boolean owned, fail;
        Member(int state) { this.state = state; }
        int saved() { return state; }
        boolean enabled() { return state == SpatialHeadphones.ON; }
        void enable(boolean on) { state = on ? 1 : 0; writes++; }
        boolean remember(boolean value) { if (fail) return false; owned = value; return true; }
    }

    private static void memberships() {
        String a = BT + "," + A + ",0,0,0,128,1";
        String b = BT + "," + B + ",1,0,0,128,1";
        String both = a + "|" + b;
        check(SpatialHeadphones.membership(both, BT, CLASSIC, A) == 0);
        check(SpatialHeadphones.membership(both, BT, CLASSIC, B) == 1);
        check(SpatialHeadphones.membership(both, BT, CLASSIC_HP, A) == -1);
        check(SpatialHeadphones.membership(both + "|" + a.replace(",128,", ",256,"), BT, CLASSIC, A) == -1);
        check(SpatialHeadphones.membership(BT + "," + A + ",1,0,0", BT, CLASSIC, A) == -1);
        Member owned = new Member(0), inherited = new Member(1), ambiguous = new Member(-1);
        check(owned.acquire() && owned.owned && owned.writes == 1);
        check(owned.acquire() && owned.owned && owned.writes == 1);
        check(owned.release() && !owned.owned && owned.writes == 2);
        check(inherited.acquire() && !inherited.owned && inherited.writes == 0);
        check(!ambiguous.acquire() && !ambiguous.release() && ambiguous.writes == 0);
        owned.fail = true;
        check(!owned.acquire() && !owned.enabled() && !owned.owned);
    }

    private static void delayedEnrollment() {
        class Delayed extends Member {
            boolean live;
            Delayed() { super(SpatialHeadphones.OFF); }
            boolean enabled() { return live; }
            void enable(boolean on) { live = on; writes++; }
        }
        var ours = new Delayed();
        check(!ours.acquire() && ours.owned && ours.live && ours.writes == 1);
        for (int i = 0; i < 20; i++) {
            check(ours.awaitingEnabledSave());
            check(!ours.acquire() && ours.owned && ours.writes == 1);
        }
        ours.state = SpatialHeadphones.ON;
        check(!ours.awaitingEnabledSave() && ours.acquire() && ours.owned && ours.writes == 1);
        check(!ours.release() && !ours.live && ours.owned && ours.writes == 2);
        ours.state = SpatialHeadphones.OFF;
        check(ours.release() && !ours.owned && ours.writes == 2);

        var other = new Delayed();
        other.live = true;
        check(other.awaitingEnabledSave() && !other.acquire() && !other.owned && other.writes == 0);
        other.state = SpatialHeadphones.ON;
        check(!other.awaitingEnabledSave() && other.acquire() && !other.owned && other.writes == 0);
        other.state = SpatialHeadphones.UNKNOWN;
        check(!other.awaitingEnabledSave() && !other.acquire() && !other.owned && other.writes == 0);
    }

    private static OppoSpatialStatus sample(int io, long instance, int device, long frames, int flags) {
        byte[] b = ByteBuffer.allocate(88).order(ByteOrder.LITTLE_ENDIAN).putInt(0, 1).putInt(4, io)
                .putLong(8, instance).putLong(16, frames).putInt(52, 6).putInt(56, 16)
                .putFloat(60, 0f).putInt(64, 1).putInt(68, device).putInt(72, flags).array();
        return new OppoSpatialStatus(b, io);
    }

    private static void revoke() {
        long owner = 0x1000000aaL;
        class Render implements SpatialHeadphones.RenderControl {
            int mode = SpatialHeadphones.TUNED, writes;
            boolean acknowledge;
            public int mode(long id) { check(id == owner); return mode; }
            public void requestDry(long id) {
                check(id == owner);
                writes++;
                if (acknowledge) mode = SpatialHeadphones.DRY;
            }
        }
        var r = new Render();
        check(SpatialHeadphones.clearInstance(owner, owner + 1, r) && r.writes == 0);
        check(!SpatialHeadphones.clearInstance(owner, 0, r) && r.writes == 0);
        r.mode = SpatialHeadphones.UNKNOWN;
        check(!SpatialHeadphones.clearInstance(owner, owner, r) && r.writes == 0);
        r.mode = SpatialHeadphones.TUNED;
        check(!SpatialHeadphones.clearInstance(owner, owner, r) && r.writes == 1);
        r.acknowledge = true;
        check(SpatialHeadphones.clearInstance(owner, owner, r) && r.writes == 2);
        check(SpatialHeadphones.clearInstance(owner, owner, r) && r.writes == 2);
        check(!SpatialHeadphones.clearInstance(0, owner, r) && r.writes == 2);
    }

    private static void replay() {
        long instance = 0x10_00000022L;
        check(!SpatialHeadphones.binaural(new byte[]{1,1,0})); // transaural-only legacy library
        check(!SpatialHeadphones.binaural(new byte[3]));
        check(SpatialHeadphones.binaural(new byte[]{2,1,0}));
        ByteBuffer tuning = ByteBuffer.wrap(SpatialHeadphones.tuning()).order(ByteOrder.LITTLE_ENDIAN);
        check(tuning.remaining() == 16 && tuning.getInt() == 0 && tuning.getInt() == 16
                && tuning.getInt() == 0 && tuning.getInt() == 1);
        byte[] dry = SpatialHeadphones.dry(instance);
        check(SpatialHeadphones.mode(dry, instance) == SpatialHeadphones.DRY);
        check(SpatialHeadphones.mode(dry, instance + 1) == -1 && SpatialHeadphones.mode(new byte[16], instance) == -1);
        for (int device : new int[]{CLASSIC, CLASSIC_HP, BLE}) {
            var first = sample(77, instance, device, 480, 1);
            var next = sample(77, instance, device, 960, 1);
            check(SpatialHeadphones.applied(next, device, SpatialHeadphones.TUNED));
            check(!SpatialHeadphones.applied(next, device, SpatialHeadphones.DRY));
            check(!SpatialHeadphones.applied(next, 2, SpatialHeadphones.TUNED));
            check(next.advancing(first, device) && !next.advancing(next, device));
            check(!next.advancing(sample(77, instance + 1, device, 0, 1), device));
            check(!next.advancing(sample(78, instance, device, 0, 1), device));
            check(!next.advancing(sample(77, instance, 2, 0, 1), device));
            check(!next.advancing(sample(77, instance, device, 0, 3), device));
        }
    }

    public static void main(String[] args) { routes(); memberships(); delayedEnrollment(); revoke(); replay(); }
}
