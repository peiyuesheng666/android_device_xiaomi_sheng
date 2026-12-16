// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioPlaybackConfiguration;
import android.media.audiofx.Equalizer;
import android.os.Handler;
import java.util.List;

/** Run with test_dolby_eq.py. Device IDs and playback sessions are independent. */
public final class DolbyEqTest {
  private static AudioPlaybackConfiguration player(int session, AudioDeviceInfo... devices) {
    return new AudioPlaybackConfiguration(true, new AudioAttributes(1), List.of(devices), session);
  }

  public static void main(String[] args) {
    var speaker = new AudioDeviceInfo(7, 2, true);
    var headset = new AudioDeviceInfo(14, 22, true);
    var active = player(93, headset);
    assert DolbyEqRoute.session(speaker, List.of()) == 0;
    assert DolbyEqRoute.session(headset, List.of()) == -1;
    assert DolbyEqRoute.session(headset, List.of(active, active)) == 93;
    assert DolbyEqRoute.session(headset, List.of(active, player(94, headset))) == -1;
    assert DolbyEqRoute.session(headset, List.of(player(0, headset))) == -1;
    assert DolbyEqRoute.session(headset, List.of(player(93))) == -1;
    assert DolbyEqRoute.session(headset, List.of(player(93, speaker))) == -1;
    assert DolbyEqRoute.session(headset, List.of(player(93, headset, speaker))) == -1;
    var paused = new AudioPlaybackConfiguration(false, new AudioAttributes(1), List.of(headset), 2);
    var alert = new AudioPlaybackConfiguration(true, new AudioAttributes(4), List.of(headset), 2);
    assert DolbyEqRoute.session(headset, List.of(paused, alert, active)) == 93;

    var eq = new ShengTone(new Handler(), new SharedPreferences(), () -> {});
    eq.activate(3, 7, 0);
    var old = Equalizer.last;
    eq.activate(3, 14, 93);
    var current = Equalizer.last;
    assert old.released && !old.enabled && current.session == 93 && current.enabled;
    eq.setPreset(0);
    assert eq.getState(3).preset == 0;
    eq.setBand(0, -171);
    assert eq.getState(3).levels[0] == -200;
    eq.setBand(0, 176);
    assert eq.getState(3).levels[0] == 200 && eq.getState(3).preset == -1;
    long attachment = eq.getState(3).attachment;
    eq.activate(3, 14, 93);
    assert current == Equalizer.last;
    eq.activate(3, 15, 93);
    assert current.released && eq.getState(3).attachment != attachment;
    assert eq.getState(3).levels[0] == 200;
    Equalizer.last.ignore = true;
    eq.setBand(0, 400);
    assert eq.getState(3) == null && Equalizer.last.released;
    eq.activate(3, 15, 94);
    assert eq.getState(3).levels[0] == 200 && Equalizer.last.session == 94;
    eq.activate(3, 15, -1);
    assert eq.getState(3) == null && Equalizer.last.released;
    eq.activate(1, 0, 0);
    assert eq.getState(1) != null && Equalizer.last.session == 0;
    System.out.println("PASS Dolby EQ routes, session changes, readback, restore and other effects");
  }
}
