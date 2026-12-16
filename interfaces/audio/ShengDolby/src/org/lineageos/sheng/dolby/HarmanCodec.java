// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothCodecConfig;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.util.Log;
import java.util.function.Predicate;

/** Observe negotiation only while media is routed to a candidate A2DP headset. Worker owned. */
final class HarmanCodec {
  private final Context context;
  private final Handler worker;
  private final Runnable changed;
  private final BluetoothAdapter adapter;
  private final Predicate<String> primaryRoute;
  private Session session;

  HarmanCodec(Context context, Handler worker, Runnable changed, Predicate<String> primaryRoute) {
    this.primaryRoute = primaryRoute;
    this.context = context;
    this.worker = worker;
    this.changed = changed;
    adapter = BluetoothAdapter.getDefaultAdapter();
  }

  private final class Session extends BroadcastReceiver implements BluetoothProfile.ServiceListener {
    BluetoothA2dp proxy;
    boolean connected;

    @Override public void onReceive(Context c, Intent intent) {
      if (session == this) changed.run(); // Read fresh status, never trust intent extras.
    }

    @Override public void onServiceConnected(int profile, BluetoothProfile service) {
      worker.post(() -> {
        if (session != this) {
          adapter.closeProfileProxy(profile, service);
          return;
        }
        proxy = (BluetoothA2dp) service;
        connected = true;
        changed.run();
      });
    }

    @Override public void onServiceDisconnected(int profile) {
      worker.post(() -> {
        if (session != this) return;
        connected = false;
        changed.run();
      });
    }
  }

  void monitor(boolean needed) {
    if (needed == (session != null) || adapter == null) return;
    if (!needed) {
      Session previous = session;
      session = null;
      context.unregisterReceiver(previous);
      if (previous.proxy != null) adapter.closeProfileProxy(BluetoothProfile.A2DP, previous.proxy);
      return;
    }
    Session candidate = new Session();
    IntentFilter filter = new IntentFilter(BluetoothA2dp.ACTION_CODEC_CONFIG_CHANGED);
    filter.addAction(BluetoothA2dp.ACTION_ACTIVE_DEVICE_CHANGED);
    try {
      // Protected broadcasts originate in the Bluetooth process, not our application UID.
      context.registerReceiver(candidate, filter, null, worker, Context.RECEIVER_EXPORTED);
      session = candidate;
      if (!adapter.getProfileProxy(context, candidate, BluetoothProfile.A2DP)) monitor(false);
    } catch (SecurityException denied) {
      monitor(false);
      Log.w("ShengDolby", "Cannot monitor A2DP negotiation", denied);
    }
  }

  String musicCodec(String address) {
    if (session == null || !session.connected || !BluetoothAdapter.checkBluetoothAddress(address)) return null;
    try {
      var active = adapter.getActiveDevices(BluetoothProfile.A2DP);
      if (active.size() != 1 || active.get(0) == null || !address.equals(active.get(0).getAddress())) return null;
      var status = session.proxy.getCodecStatus(active.get(0));
      var config = status == null ? null : status.getCodecConfig();
      if (config == null) return null;
      switch (config.getCodecType()) {
        case BluetoothCodecConfig.SOURCE_CODEC_TYPE_AAC: return "AAC";
        case BluetoothCodecConfig.SOURCE_CODEC_TYPE_SBC: return "SBC";
        case 7: return primaryRoute.test(address) ? "LHDCv5" : null;
        default: return null;
      }
    } catch (RuntimeException unavailable) {
      Log.w("ShengDolby", "Cannot read active A2DP codec", unavailable);
      return null;
    }
  }
}
