// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

public class SpatialSpeakerEnrollmentTest {
    static final class Speaker extends SpatialSpeakerEnrollment {
        boolean saved, member, ready = true, writable = true, responds = true, persistedOff = true;
        int adds, removes;
        boolean savedOff() { return persistedOff; }
        boolean owned() { return saved; }
        boolean available() { return ready; }
        boolean enabled() { return member; }
        boolean saveOwnership(boolean value) { if (writable) saved = value; return writable; }
        void setEnabledForSpeaker(boolean value) {
            if (!saved) throw new AssertionError("Mutation without durable ownership");
            if (value) adds++; else removes++;
            if (responds) member = value;
        }
    }
    public static void main(String[] args) {
        assert SpatialSpeakerEnrollment.speakerSavedOff("stereo_binaural_enabled|2,,0,0,0,2,0", 2, 2);
        assert !SpatialSpeakerEnrollment.speakerSavedOff("4,,0,0,0,8,0|2,,1,0,0,2,0", 2, 2);
        assert !SpatialSpeakerEnrollment.speakerSavedOff("2,,0,0,0,1024,0", 2, 2);
        assert !SpatialSpeakerEnrollment.speakerSavedOff(null, 2, 2);
        Speaker s = new Speaker();
        s.member = true;
        assert !s.acquire(); s.release(); assert s.member && s.removes == 0;
        s.member = false; s.writable = false;
        assert !s.acquire() && s.adds == 0;
        s.writable = true;
        assert s.acquire() && s.acquire() && s.adds == 1;
        s.ready = false; s.release(); assert s.saved && s.removes == 0;
        s.ready = true; s.responds = false; s.release(); assert s.saved && s.member;
        s.responds = true; s.persistedOff = false; s.release(); assert s.saved && !s.member;
        s.persistedOff = true; s.release(); assert !s.saved && !s.member;
        s.saved = true; s.member = false; // Interrupted after journaling, before the add.
        s.release(); assert !s.saved && !s.member;
        s.saved = s.member = true; // Relaunch with an app-added persisted entry.
        s.release(); assert !s.saved && !s.member;
    }
}
