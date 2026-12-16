// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.content.SharedPreferences;
import android.media.audiofx.AudioEffect;
import android.media.audiofx.Equalizer;
import android.os.Handler;
import android.util.Log;
import java.util.Arrays;

/**
 * Process-owned, optional playback EQ. All handle and preference access is on the audio worker.
 */
public final class ShengTone {
  public static final class State {
    public final String[] presets;
    public final int preset, minLevel, maxLevel;
    public final int[] frequenciesHz, levels;

    final long attachment;

    // The configured bundle stores gain in whole dB. Android exposes millibels.
    int dolbyBandLevel(int level) {
      int rounded = Integer.signum(level) * ((Math.abs(level) + 50) / 100) * 100;
      return Math.max(minLevel, Math.min(maxLevel, rounded));
    }

    private State(long attachment, String[] names, int selected, short[] range, int[] frequencies, int[] gains) {
      this.attachment = attachment;
      presets = names;
      preset = selected;
      minLevel = range[0];
      maxLevel = range[1];
      frequenciesHz = frequencies;
      levels = gains;
    }
  }

  private static final String TAG = "ShengTone";
  private final Handler worker;
  private final SharedPreferences preferences;
  private final Runnable changed;
  private Equalizer equalizer;
  private int selectedEffect = AtmosApplication.EFFECT_UNKNOWN;
  private State state;
  private int port, session;
  private long attachment;

  ShengTone(Handler handler, SharedPreferences prefs, Runnable onChanged) {
    worker = handler;
    preferences = prefs;
    changed = onChanged;
  }

  State getState(int effect) {
    return selectedEffect == effect ? state : null;
  }

  private String key(String parameter) {
    return "tone." + selectedEffect + "." + parameter;
  }

  void activate(int effect, int outputPort, int playbackSession) {
    if (!AtmosApplication.supportsTone(effect) || playbackSession < 0) {
      release();
      return;
    }
    if (equalizer != null && (selectedEffect != effect || port != outputPort || session != playbackSession))
      release();
    try {
      if (equalizer == null) {
        selectedEffect = effect;
        port = outputPort;
        session = playbackSession;
        attachment++;
        final Equalizer eq = new Equalizer(0, session);
        equalizer = eq;
        eq.setControlStatusListener(
            (unused, control) ->
                worker.post(
                    () -> {
                      if (equalizer != eq) return;
                      // Losing priority invalidates the curve. Keep the handle for the regain
                      // event.
                      if (!control) publish(null);
                      reconcile();
                    }));
        eq.setEnableStatusListener(
            (unused, enabled) ->
                worker.post(
                    () -> {
                      if (equalizer == eq) reconcile();
                    }));
      }
      reconcile();
    } catch (RuntimeException | LinkageError e) {
      fail("attach", e);
    }
  }

  private void reconcile() {
    try {
      if (!equalizer.hasControl()) {
        publish(null);
        return;
      }
      if (state != null && equalizer.getEnabled()) return;
      int preset = preferences.getInt(key("preset"), -1);
      int[] expected = null;
      if (preset >= 0 && preset < equalizer.getNumberOfPresets()) {
        equalizer.usePreset((short) preset);
      } else {
        preset = -1;
        expected = savedLevels("levels");
        applyLevels(expected);
      }
      if (!equalizer.getEnabled() && equalizer.setEnabled(true) != AudioEffect.SUCCESS) {
        throw new IllegalStateException("Unable to enable EQ");
      }
      capture(preset, expected);
    } catch (RuntimeException | LinkageError e) {
      fail("restore", e);
    }
  }

  private int[] savedLevels(String parameter) {
    int[] result = new int[equalizer.getNumberOfBands()];
    String text = preferences.getString(key(parameter), null);
    if (text == null) return result;
    String[] parts = text.split(",", -1);
    if (parts.length != result.length) return result;
    short[] range = equalizer.getBandLevelRange();
    try {
      for (int i = 0; i < result.length; i++) {
        result[i] = Math.max(range[0], Math.min(range[1], Integer.parseInt(parts[i])));
      }
    } catch (NumberFormatException e) {
      Arrays.fill(result, 0);
    }
    return result;
  }

  private void applyLevels(int[] levels) {
    for (short i = 0; i < levels.length; i++) equalizer.setBandLevel(i, (short) levels[i]);
  }

  private boolean editable() {
    if (state == null || equalizer == null) return false;
    if (equalizer.hasControl() && equalizer.getEnabled()) return true;
    publish(null);
    reconcile();
    return false;
  }

  void setPreset(int preset) {
    try {
      if (!editable() || preset < -1 || preset >= state.presets.length) return;
      int[] expected = null;
      if (preset >= 0) {
        equalizer.usePreset((short) preset);
      } else if (selectedEffect == MiSoundAudition.XIAOMI && preferences.contains(key("customLevels"))) {
        expected = savedLevels("customLevels");
        applyLevels(expected);
      }
      capture(preset, expected);
    } catch (RuntimeException | LinkageError e) {
      fail("select preset", e);
    }
  }

  void setBand(int band, int level) {
    try {
      if (!editable() || band < 0 || band >= state.levels.length) return;
      int clamped = Math.max(state.minLevel, Math.min(state.maxLevel, level));
      boolean dolby = selectedEffect == AtmosApplication.EFFECT_DOLBY;
      if (dolby) clamped = state.dolbyBandLevel(clamped);
      equalizer.setBandLevel((short) band, (short) clamped);
      int[] levels = state.levels.clone();
      levels[band] = equalizer.getBandLevel((short) band);
      if (!equalizer.hasControl() || !equalizer.getEnabled()) {
        publish(null);
        return;
      }
      if (dolby && levels[band] != clamped) throw new IllegalStateException("EQ band readback mismatch");
      if (state.preset == -1 && Arrays.equals(state.levels, levels)) return;
      State next = new State(attachment, state.presets, -1, new short[]{(short)state.minLevel, (short)state.maxLevel},
          state.frequenciesHz, levels);
      saveCurve(next.preset, levels);
      publish(next);
    } catch (RuntimeException | LinkageError e) {
      fail("edit band", e);
    }
  }

  void reset() {
    try {
      if (!editable()) return;
      int[] flat = new int[equalizer.getNumberOfBands()];
      applyLevels(flat);
      capture(-1, flat);
    } catch (RuntimeException | LinkageError e) {
      fail("reset", e);
    }
  }

  private void capture(int preset, int[] expected) {
    int bands = equalizer.getNumberOfBands();
    short[] range = equalizer.getBandLevelRange();
    if (bands <= 0 || range[0] >= range[1] || range[0] > 0 || range[1] < 0) {
      throw new IllegalStateException("Invalid EQ capabilities");
    }
    String[] names = new String[equalizer.getNumberOfPresets()];
    for (short i = 0; i < names.length; i++) {
      // String.trim() also removes the NUL padding returned for stock preset names.
      names[i] = equalizer.getPresetName(i).trim();
    }
    if (preset >= 0 && (preset >= names.length || equalizer.getCurrentPreset() != preset)) {
      throw new IllegalStateException("EQ preset readback mismatch");
    }
    int[] frequencies = new int[bands];
    int[] levels = new int[bands];
    for (short i = 0; i < bands; i++) {
      frequencies[i] = equalizer.getCenterFreq(i) / 1000;
      levels[i] = equalizer.getBandLevel(i);
      if (levels[i] < range[0] || levels[i] > range[1]) {
        throw new IllegalStateException("Invalid EQ band level");
      }
    }
    if (!equalizer.hasControl() || !equalizer.getEnabled()) {
      publish(null);
      return;
    }
    if (expected != null && !Arrays.equals(levels, expected)) {
      throw new IllegalStateException("EQ curve readback mismatch");
    }
    saveCurve(preset, levels);
    publish(new State(attachment, names, preset, range, frequencies, levels));
  }

  private void saveCurve(int preset, int[] levels) {
    StringBuilder saved = new StringBuilder();
    for (int level : levels) {
      if (saved.length() != 0) saved.append(',');
      saved.append(level);
    }
    SharedPreferences.Editor edit = preferences.edit();
    if (selectedEffect == MiSoundAudition.XIAOMI && preset == -1) {
      edit.putString(key("customLevels"), saved.toString());
    }
    edit.putInt(key("preset"), preset).putString(key("levels"), saved.toString()).apply();
  }

  private void publish(State value) {
    if (state == value) return;
    state = value;
    changed.run();
  }

  void release() {
    Equalizer old = equalizer;
    equalizer = null;
    selectedEffect = AtmosApplication.EFFECT_UNKNOWN;
    if (old != null) {
      try {
        if (old.hasControl() && old.getEnabled() && old.setEnabled(false) != AudioEffect.SUCCESS) {
          Log.w(TAG, "Unable to disable EQ before release");
        }
      } catch (RuntimeException | LinkageError e) {
        Log.w(TAG, "Unable to disable EQ before release", e);
      } finally {
        try {
          old.release();
        } catch (RuntimeException | LinkageError e) {
          Log.w(TAG, "Unable to release EQ", e);
        }
      }
    }
    publish(null);
  }

  private void fail(String operation, Throwable e) {
    Log.w(TAG, "Optional platform EQ failed during " + operation, e);
    release();
  }
}
