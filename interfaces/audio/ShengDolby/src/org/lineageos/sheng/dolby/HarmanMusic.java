// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.content.SharedPreferences;
import android.media.audiofx.AudioEffect;
import android.os.SystemClock;
import android.util.Log;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.function.Supplier;

/** Owns session-zero MiSound parameter 15 while the Mi 10S music program is selected. Worker only. */
final class HarmanMusic {
  private static final int MUSIC = 7;
  private static final int PARAMETER = 15;
  // Keep the existing key: a speaker-only install may already own the global selector.
  private static final String PREVIOUS = "harman.previousSpeakerScene";
  static final String SPEAKER_FORTE = "c6387f49833bc40a432ede34e82a09d35d98667d9cd5ae9d51c0736cf60666ea";
  static final String DUAL_FORTE = "17519fd49d919628db54f39499563df0e4eb3763870b3b92fc27992023c0a2be";
  static final String SPEAKER_BANK = "9fecd52389b78fb5db75fc522bc4ee11c28b9431a963629059410bb1bbcd588b";
  static final String HEADPHONE_BANK = "e64f1d27734461c6448043dc8cf5e17ac05f0d8cbd7f1b1d503218b3e703381b";
  private final SharedPreferences prefs;
  private final Supplier<String> route;
  private String selectedRoute;
  private String forte;
  private Boolean speakerInstalled, headphonesInstalled;

  HarmanMusic(SharedPreferences prefs, Supplier<String> route) {
    this.prefs = prefs;
    this.route = route;
  }

  static boolean supportsBank(boolean headphones, String forte, String bank) {
    if (headphones) return DUAL_FORTE.equals(forte) && HEADPHONE_BANK.equals(bank);
    return (SPEAKER_FORTE.equals(forte) || DUAL_FORTE.equals(forte)) && SPEAKER_BANK.equals(bank);
  }

  boolean installed(boolean headphones) {
    // Cache immutable ODM identities independently; a missing headphone bank cannot mask the speaker.
    try {
      if (forte == null) forte = digest("/odm/etc/acdbdata/Forte/Forte_acdb_cal.acdb");
      if (headphones) {
        if (!DUAL_FORTE.equals(forte)) return false;
        if (headphonesInstalled == null) headphonesInstalled = supportsBank(true, forte,
            digest("/odm/etc/audio/misound_res_headphone.bin"));
        return headphonesInstalled;
      }
      if (speakerInstalled == null) speakerInstalled = supportsBank(false, forte,
          digest("/odm/etc/audio/misound_res_spk.bin"));
      return speakerInstalled;
    } catch (IOException | NoSuchAlgorithmException | SecurityException e) {
      Log.w("ShengDolby", "Cannot verify Harman resources", e);
      return false;
    }
  }

  private static String digest(String path) throws IOException, NoSuchAlgorithmException {
    MessageDigest hash = MessageDigest.getInstance("SHA-256");
    try (FileInputStream in = new FileInputStream(path)) {
      byte[] buffer = new byte[32768];
      int count;
      while ((count = in.read(buffer)) != -1) hash.update(buffer, 0, count);
    }
    return java.util.HexFormat.of().formatHex(hash.digest());
  }

  boolean pending() { return prefs.contains(PREVIOUS); }

  void forgetGraph() { selectedRoute = null; }

  boolean ownsRoute(String endpoint) { return endpoint != null && endpoint.equals(selectedRoute); }

  private void requireControl(AudioEffect engine) {
    if (engine == null || !engine.hasControl())
      throw new IllegalStateException("MiSound control unavailable");
  }

  private int scene(AudioEffect engine) {
    requireControl(engine);
    int[] value = {-1};
    if (engine.getParameter(PARAMETER, value) != 1) throw new IllegalStateException("Missing MiSound scene");
    return value[0];
  }

  private void write(AudioEffect engine, int target, String endpoint) {
    requireControl(engine);
    if (target == MUSIC && (endpoint == null || !endpoint.equals(route.get())))
      throw new IllegalStateException("Harman output changed");
    if (engine.setParameter(PARAMETER, target) != AudioEffect.SUCCESS)
      throw new IllegalStateException("MiSound rejected scene " + target);
    for (int i = 0; i < 12; i++) {
      if (scene(engine) == target) return;
      SystemClock.sleep(60);
    }
    throw new IllegalStateException("MiSound scene did not settle: " + target);
  }

  void select(AudioEffect engine, boolean newGraph) {
    String endpoint = route.get();
    if (endpoint == null) throw new IllegalStateException("Unsupported Harman output");
    int current = scene(engine);
    if (!pending()) {
      if (!AtmosApplication.validScene(current) || !prefs.edit().putInt(PREVIOUS, current).commit())
        throw new IllegalStateException("Cannot preserve previous MiSound scene: " + current);
    }
    // On a newly opened playback graph the HAL can still cache 7 and suppress an identical write.
    if ((newGraph || !ownsRoute(endpoint)) && current == MUSIC) {
      current = prefs.getInt(PREVIOUS, -1);
      if (!AtmosApplication.validScene(current)) throw new IllegalStateException("Invalid saved MiSound scene");
      write(engine, current, endpoint);
    }
    if (current != MUSIC) write(engine, MUSIC, endpoint);
    selectedRoute = endpoint;
  }

  boolean selected(AudioEffect engine) {
    return pending() && ownsRoute(route.get()) && scene(engine) == MUSIC;
  }

  void restore(AudioEffect engine) {
    selectedRoute = null;
    if (!pending()) return;
    int previous = prefs.getInt(PREVIOUS, -1);
    if (!AtmosApplication.validScene(previous)) throw new IllegalStateException("Invalid saved MiSound scene");
    if (scene(engine) != previous) write(engine, previous, null);
    if (!prefs.edit().remove(PREVIOUS).commit()) throw new IllegalStateException("Cannot clear saved MiSound scene");
  }
}
