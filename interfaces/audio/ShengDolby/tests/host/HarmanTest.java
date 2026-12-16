// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.bluetooth.*;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.audiofx.AudioEffect;
import android.os.Handler;
import java.util.List;

public final class HarmanTest {
  private static final String ADDRESS = "01:02:03:04:05:06";

  private static void resources() {
    for (String forte : List.of(HarmanMusic.DUAL_FORTE, HarmanMusic.SPEAKER_FORTE)) {
      assert HarmanMusic.supportsBank(false, forte, HarmanMusic.SPEAKER_BANK);
      assert !HarmanMusic.supportsBank(false, forte, HarmanMusic.HEADPHONE_BANK);
      assert !HarmanMusic.supportsBank(true, forte, HarmanMusic.SPEAKER_BANK);
      assert HarmanMusic.supportsBank(true, forte, HarmanMusic.HEADPHONE_BANK) == forte.equals(HarmanMusic.DUAL_FORTE);
    }
    assert !HarmanMusic.supportsBank(true, "unknown", HarmanMusic.HEADPHONE_BANK);
  }

  private static void scenes(int baseline) {
    var prefs = new SharedPreferences();
    var engine = new AudioEffect();
    engine.scene = baseline;
    String[] route = {ADDRESS + "/AAC"};
    var music = new HarmanMusic(prefs, () -> route[0]);
    music.select(engine, false);
    music.select(engine, false);
    assert engine.writes == 1 && music.selected(engine);
    route[0] = ADDRESS + "/SBC";
    music.select(engine, false);
    music.select(engine, false);
    assert engine.writes == 3 && music.selected(engine);
    route[0] = "speaker";
    assert !music.selected(engine);
    music.select(engine, false);
    assert engine.writes == 5 && music.selected(engine);
    music = new HarmanMusic(prefs, () -> route[0]); // Restart with the native selector still at 7.
    music.select(engine, false);
    assert engine.writes == 7 && music.selected(engine);
    route[0] = null;
    try { music.select(engine, true); throw new AssertionError(); } catch (IllegalStateException expected) {}
    engine.control = false;
    try { music.restore(engine); throw new AssertionError(); } catch (IllegalStateException expected) {}
    assert music.pending() && engine.writes == 7;
    engine.control = true;
    music.restore(engine);
    music.restore(engine);
    assert engine.scene == baseline && !music.pending() && engine.writes == 8;
  }

  private static void negotiation() {
    var context = new Context();
    int[] events = {0};
    boolean[] primary = {false};
    var codec = new HarmanCodec(context, new Handler(), () -> events[0]++, address -> primary[0]);
    var adapter = BluetoothAdapter.getDefaultAdapter();
    var proxy = new BluetoothA2dp();
    codec.monitor(true);
    codec.monitor(true);
    assert adapter.binds == 1 && codec.musicCodec(ADDRESS) == null;
    adapter.listener.onServiceConnected(2, proxy);
    adapter.devices = List.of(new BluetoothDevice(ADDRESS));
    assert codec.musicCodec(ADDRESS) == null;
    for (int type : new int[]{0, 1, 5, 42}) {
      proxy.status = new BluetoothA2dp.Status(new BluetoothCodecConfig(type));
      context.receiver.onReceive(context, null);
      String expected = type == 0 ? "SBC" : type == 1 ? "AAC" : null;
      assert java.util.Objects.equals(codec.musicCodec(ADDRESS), expected);
    }
    proxy.status = new BluetoothA2dp.Status(new BluetoothCodecConfig(7));
    assert codec.musicCodec(ADDRESS) == null;
    primary[0] = true;
    assert "LHDCv5".equals(codec.musicCodec(ADDRESS));
    primary[0] = false;
    assert codec.musicCodec(ADDRESS) == null;
    proxy.status = new BluetoothA2dp.Status(new BluetoothCodecConfig(1));
    assert codec.musicCodec("01:02:03:04:05:07") == null;
    adapter.devices = List.of(new BluetoothDevice(ADDRESS), new BluetoothDevice("01:02:03:04:05:07"));
    assert codec.musicCodec(ADDRESS) == null;
    adapter.listener.onServiceDisconnected(2);
    adapter.devices = List.of(new BluetoothDevice(ADDRESS));
    assert codec.musicCodec(ADDRESS) == null;
    codec.monitor(false);
    assert adapter.closes == 1 && context.receiver == null;
    codec.monitor(true);
    var stale = adapter.listener;
    codec.monitor(false);
    stale.onServiceConnected(2, proxy);
    assert events[0] == 6 && adapter.closes == 2 && codec.musicCodec(ADDRESS) == null;
  }

  public static void main(String[] args) {
    resources();
    for (int scene : new int[]{1, 2, 4}) scenes(scene);
    negotiation();
    System.out.println("PASS Harman resources, negotiated codec, observer cleanup, selector replay and recovery");
  }
}
