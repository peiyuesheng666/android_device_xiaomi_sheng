// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.audiofx.AudioEffect;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.ServiceManager;
import android.os.SystemClock;
import android.util.Log;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Serializes controls and retains the native effect while its page is closed. */
public final class AtmosApplication extends ContextWrapper {
  private static final UUID DAP = UUID.fromString("9d4921da-8225-4f29-aefa-39537a04bcaa");
  private static final UUID TYPE_NULL = UUID.fromString("ec7178ec-e5e1-4432-a3f4-4657e6795210");
  static final int EFFECT_UNKNOWN = -1,
      EFFECT_OFF = 0,
      EFFECT_XIAOMI = 1,
      EFFECT_HARMAN = 2,
      EFFECT_DOLBY = 3,
      EFFECT_OREALITY = 4,
      EFFECT_HISTEN = 5,
      EFFECT_VIPER = 6, EFFECT_BOSE = 7;
  private static final UUID MI_SOUND = UUID.fromString("5b8e36a5-144a-4c38-b1d7-0002a5d5c51b");
  static final int SCENE_MUSIC = 1, SCENE_MOVIE = 2, SCENE_AUTO = 4;
  private static final int MI_SCENE_PARAMETER = 15;
  private static final AudioAttributes MEDIA = new AudioAttributes.Builder()
      .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
  private static final int[] PARAMETERS = {104, 105, 106, 108, 110};

  public static final class State {
    public final long version;
    public final boolean requested, active, ready, failed, dialog;
    public final int selectedEffect, miScene;
    public final int profile, ieq, dialogAmount;
    public final int[] gains;
    public final ShengTone.State tone;
    final HistenStatus histen;
    final ViperCure.Selection cure;
    final int cureMessage;

    State(
        long v,
        boolean wanted,
        boolean on,
        boolean valid,
        boolean error,
        int selected,
        int mode,
        int toneMode,
        boolean voice,
        int amount,
        int[] bands) {
      this(v, wanted, on, valid, error, selected, mode, toneMode, voice, amount, bands, null, -1, HistenStatus.NONE, null, 0);
    }

    State(
        long v,
        boolean wanted,
        boolean on,
        boolean valid,
        boolean error,
        int selected,
        int mode,
        int toneMode,
        boolean voice,
        int amount,
        int[] bands,
        ShengTone.State toneState, int scene, HistenStatus histen, ViperCure.Selection cure, int cureMessage) {
      this.cure = cure;
      this.cureMessage = cureMessage;
      this.histen = histen;
      miScene = scene;
      version = v;
      requested = wanted;
      active = on;
      ready = valid;
      failed = error;
      selectedEffect = selected;
      profile = mode;
      ieq = toneMode;
      dialog = voice;
      dialogAmount = amount;
      gains = bands.clone();
      tone = toneState;
    }
  }

  private volatile State state =
      new State(0, true, false, false, false, EFFECT_UNKNOWN, 0, 1, false, 6, new int[20]);
  // Only the audio worker mutates the handles, persisted selection and published state.
  private int desiredEffect, committedEffect;
  private volatile long requestGeneration;
  private long workerGeneration;
  private final OppoSpatial spatial;
  private final BoseOfferRefresh boseOffers;
  private final BoseClassic bose;
  private final BoseHeadphones boseHeadphones;
  private int desiredBosePort;
  private volatile int verifiedBosePort;
  private volatile String offeredBoseExit;
  private BoseSpatialExit boseExit;
  private int desiredBoseProgram;
  private volatile int verifiedBoseProgram;
  private final HarmanMusic harman;
  private final HarmanCodec harmanCodec;
  private volatile int harmanHint = R.string.effect_picker_unavailable;
  int harmanRouteHint() { return harmanHint; }
  private volatile int harmanStatus;
  int harmanStatus() { return harmanStatus; }
  private volatile int boseRouteHint = R.string.effect_picker_unavailable;
  private int desiredProfile;
  private boolean restored;
  private SharedPreferences preferences;
  private final Handler worker;
  private AudioEffect effect;
  private AudioEffect miSound;
  private final RoutedEffect routedEffect;
  private boolean monitoringRoute;
  private boolean headphonesRegistered, speakerRegistered, histenRegistered, hvsRegistered, hvsDeviceRegistered, viperRegistered;
  private boolean cureRegistered, miRegistered;
  private ViperCure.Endpoint cureEndpoint;
  private android.media.AudioDeviceAttributes musicHeadphones;
  private volatile int oRealityRouteHint = R.string.effect_picker_unavailable;
  private volatile int histenRouteHint = R.string.effect_picker_unavailable;
  private volatile int viperRouteHint = R.string.effect_picker_unavailable;
  private IBinder audioServer;
  private long version;
  private final ConcurrentHashMap<String, AtomicLong> parameterVersions = new ConcurrentHashMap<>();
  private final ShengTone shengTone;

  private final Runnable reconcile = this::applyEffect;
  private final IBinder.DeathRecipient serverDeath;
  private final Runnable renewCure = this::renewCureOnWorker;

  private void renewCureOnWorker() {
    if (workerGeneration != requestGeneration || desiredEffect != EFFECT_VIPER || state.cure == null) return;
    try {
      routedEffect.renewCure(state.cure.endpoint);
      if (!routedEffect.verified(EFFECT_VIPER)) throw new IllegalStateException("Cure lease changed");
      worker.postDelayed(renewCure, 1000);
    } catch (RuntimeException changed) {
      applyEffect();
    }
  }

  private void onAudioServerDeath() {
    worker.removeCallbacks(restoreHarmanPlayback);
    harmanCodec.monitor(false);
    harman.forgetGraph();
    spatial.stop();
    if (boseExit != null) {
      boseExit = null;
      desiredEffect = committedEffect;
    }
    offeredBoseExit = null;
    spatial.registry(null);
    audioServer = null;
    try { routedEffect.serverDied(); }
    catch (RuntimeException error) { Log.w("ShengDolby", "Release after server death", error); }
    headphonesRegistered = speakerRegistered = histenRegistered = hvsRegistered = hvsDeviceRegistered = viperRegistered = cureRegistered = false;
    harmanHint = oRealityRouteHint = histenRouteHint = boseRouteHint = viperRouteHint = R.string.effect_picker_unavailable;
    if (effect != null) {
      try {
        effect.release();
      } catch (RuntimeException ignored) {
      }
      effect = null;
    }
    if (miSound != null) {
      try {
        miSound.release();
      } catch (RuntimeException ignored) {
      }
      miSound = null;
    }
    invalidate(false);
    restored = false;
    worker.removeCallbacks(reconcile);
    worker.postDelayed(reconcile, 1000);
  }

  public AtmosApplication(Context context) {
    super(context);
    preferences = createDeviceProtectedStorageContext().getSharedPreferences("atmos", MODE_PRIVATE);
    bose = new BoseClassic(preferences);
    boseHeadphones = new BoseHeadphones(preferences);
    desiredBoseProgram = preferences.getInt("bose.program", 0);
    if (!BoseClassic.valid(desiredBoseProgram)) desiredBoseProgram = 0;
    verifiedBoseProgram = desiredBoseProgram;
    int defaultEffect = EFFECT_HISTEN;
    if (preferences.contains("enabled")) {
      defaultEffect = preferences.getBoolean("enabled", true) ? EFFECT_DOLBY : EFFECT_OFF;
    }
    committedEffect = preferences.getInt("selected_effect", defaultEffect);
    if (!supported(committedEffect)) committedEffect = defaultEffect;
    desiredEffect = committedEffect;
    desiredProfile = preferences.getInt("profile", -1);
    HandlerThread thread = new HandlerThread("ShengAtmos");
    thread.start();
    worker = new Handler(thread.getLooper());
    harman = new HarmanMusic(preferences, this::harmanRoute);
    var primaryA2dp = new HarmanA2dpRoute(worker, this::onHarmanCodecChanged);
    harmanCodec = new HarmanCodec(this, worker, this::onHarmanCodecChanged, primaryA2dp::contains);
    boseOffers = new BoseOfferRefresh(worker::post, this::refreshBoseOffer);
    spatial = new OppoSpatial(this, worker, MEDIA, preferences, boseOffers);
    routedEffect = new RoutedEffect(this::availableImplementation, () -> musicHeadphones, () -> cureEndpoint,
        key -> {
          int strength = preferences.getInt(key, ViperCure.DEFAULT);
          return ViperCure.valid(strength) ? strength : ViperCure.DEFAULT;
        }, this::speakerLevel, this::watch);
    shengTone = new ShengTone(worker, preferences, this::onToneStateChanged);
    serverDeath = () -> worker.post(this::onAudioServerDeath);
    getSystemService(AudioManager.class).registerAudioPortUpdateListener(primaryA2dp);
    getSystemService(AudioManager.class).registerAudioPlaybackCallback(
        new AudioManager.AudioPlaybackCallback() {
          @Override public void onPlaybackConfigChanged(java.util.List<AudioPlaybackConfiguration> configs) {
            refreshDolbyTone();
            spatial.refresh();
            if (desiredEffect == EFFECT_VIPER && state.cure != null
                && cureMessage(state.cure, configs) != state.cureMessage) {
              try { readState(false); } catch (RuntimeException changed) { applyEffect(); }
            }
            if (desiredEffect == EFFECT_HISTEN && state.selectedEffect == EFFECT_HISTEN) {
              boolean media = hasActiveMedia(configs);
              if (media != histenMediaPlaying) {
                routedEffect.resetWetEvidence();
                histenMediaPlaying = media;
                histenAttempt = 0;
                worker.removeCallbacks(checkHisten);
                worker.post(checkHisten);
              }
            }
            boolean mediaPlaying = hasActiveMedia(configs);
            if (mediaPlaying != harmanMediaPlaying) {
              harmanMediaPlaying = mediaPlaying;
              worker.removeCallbacks(restoreHarmanPlayback);
              if (mediaPlaying && desiredEffect == EFFECT_HARMAN) worker.postDelayed(restoreHarmanPlayback, 180);
            }
            boolean active = !configs.isEmpty();
            if (active == playbackActive) return;
            playbackActive = active;
            worker.removeCallbacks(restorePlayingScene);
            if (active) worker.postDelayed(restorePlayingScene, 180);
          }
        }, worker);
    registerReceiver(new android.content.BroadcastReceiver() {
      @Override public void onReceive(Context context, android.content.Intent intent) {
        if (desiredEffect == EFFECT_OREALITY && workerGeneration == requestGeneration
            && routedEffect.isORealitySpeaker() && intent.getIntExtra(AudioManager.EXTRA_VOLUME_STREAM_TYPE, -1)
                == AudioManager.STREAM_MUSIC) {
          syncSpatial();
          spatial.refresh();
          try { routedEffect.syncSpeakerLevel(); }
          catch (RuntimeException error) {
            Log.w("ShengDolby", "Rechecking OReality after volume change", error);
            applyEffect();
          }
        }
      }
    }, new android.content.IntentFilter(AudioManager.VOLUME_CHANGED_ACTION), null, worker, Context.RECEIVER_NOT_EXPORTED);
    worker.post(() -> {
      try {
        getSystemService(AudioManager.class).getSpatializer().addOnSpatializerStateChangedListener(worker::post,
            new android.media.Spatializer.OnSpatializerStateChangedListener() {
              @Override public void onSpatializerEnabledChanged(android.media.Spatializer s, boolean enabled) {
                requestBoseOfferRefresh();
              }
              @Override public void onSpatializerAvailableChanged(android.media.Spatializer s, boolean available) {
                requestBoseOfferRefresh();
              }
            });
      } catch (RuntimeException unavailable) { Log.w("ShengDolby", "Spatializer state listener", unavailable); }
      try {
        getSystemService(AudioManager.class).addOnDevicesForAttributesChangedListener(
            MEDIA, worker::post, (attributes, devices) -> {
              if (desiredEffect == EFFECT_OREALITY) {
                spatial.route();
                if (spatial.hint != 0) spatial.stop();
              }
              if (isRouted(desiredEffect) || desiredEffect == EFFECT_BOSE || desiredEffect == EFFECT_HARMAN
                  || harman.pending()) applyEffect();
              else {
                int previous = harmanHint;
                availableImplementation(desiredEffect);
                if (previous != harmanHint) publishState();
              }
              refreshDolbyTone();
            });
        monitoringRoute = true;
      } catch (RuntimeException error) {
        Log.w("ShengDolby", "Media route monitoring unavailable", error);
      }
      applyEffect();
    });
  }

  String spatialKey() { return spatial.requestKey; }
  boolean spatialWanted(String key) { return key != null && preferences.getBoolean(key, false); }
  private boolean spatialBaseMatches(String key) {
    return key != null && routedEffect.isORealityHeadphones();
  }
  int spatialHint() { return spatial.hint; }
  String spatialStatus() { return spatial.summary; }
  void setSpatialWanted(String key, boolean wanted) {
    long generation = requestGeneration;
    worker.post(() -> {
      if (generation != requestGeneration || generation != workerGeneration || desiredEffect != EFFECT_OREALITY
          || !state.ready || state.selectedEffect != EFFECT_OREALITY) return;
      spatial.route();
      if (key == null || !key.equals(spatial.requestKey) || (wanted && (spatial.hint != 0 || !spatialBaseMatches(key)))) return;
      if (!preferences.edit().putBoolean(key, wanted).commit()) return;
      syncSpatial();
    });
  }

  synchronized void chooseORealityForEndpoint(String key, boolean spatialOn) {
    if (key == null) return;
    long generation = ++requestGeneration;
    worker.post(() -> {
      if (generation != requestGeneration) return;
      workerGeneration = generation;
      spatial.route();
      if (!key.equals(spatial.requestKey) || (spatialOn && spatial.hint != 0)) { applyEffect(); return; }
      desiredEffect = EFFECT_OREALITY;
      invalidate(false);
      applyEffect();
      if (generation == requestGeneration && !state.failed && state.ready && state.selectedEffect == EFFECT_OREALITY)
        setSpatialWanted(key, spatialOn); // Recheck the endpoint and the verified base insert on the worker.
    });
  }

  private void syncSpatial() {
    if (state.ready && !state.failed && desiredEffect == EFFECT_OREALITY && state.selectedEffect == EFFECT_OREALITY
        && workerGeneration == requestGeneration) {
      spatial.route();
      if (spatialWanted(spatial.requestKey) && spatial.hint == 0 && spatialBaseMatches(spatial.requestKey)) { spatial.select(); return; }
    }
    spatial.stop();
  }

  int boseAvailabilityHint() { return boseRouteHint; }
  int getBoseProgram() { return verifiedBoseProgram; }
  void setBoseProgram(int program) {
    if (!BoseClassic.valid(program)) return;
    int port = verifiedBosePort;
    long generation = requestGeneration;
    worker.post(() -> {
      if (workerGeneration != generation || generation != requestGeneration || desiredEffect != EFFECT_BOSE
          || state.selectedEffect != EFFECT_BOSE || port != desiredBosePort
          || port != bosePort(mediaOutputType()) || port < 0) return;
      desiredBoseProgram = program;
      applyEffect();
      // finishSelection publishes the program only after DMS confirms the switch.
      // A failed click must not be replayed by the periodic audio-service check.
      if (desiredBosePort == port && verifiedBosePort == port)
        desiredBoseProgram = verifiedBoseProgram;
    });
  }
  int oRealityRouteHint() { return oRealityRouteHint; }

  int histenRouteHint() { return histenRouteHint; }

  boolean histenHeadphonesRoute() { return routedEffect.isHvs(); }

  int viperRouteHint() { return viperRouteHint; }

  void setCureStrength(ViperCure.Selection displayed, int strength) {
    if (displayed == null || !ViperCure.valid(strength)) return;
    long generation = requestGeneration;
    worker.post(() -> {
      if (generation != requestGeneration || generation != workerGeneration || desiredEffect != EFFECT_VIPER
          || displayed != state.cure || displayed != routedEffect.cureSelection()) return;
      try {
        if (!routedEffect.verified(EFFECT_VIPER)) { applyEffect(); return; }
        routedEffect.configureCure(displayed.endpoint, strength);
        if (!routedEffect.verified(EFFECT_VIPER)) throw new IllegalStateException("Cure preset not verified");
        if (!preferences.edit().putInt(displayed.endpoint.preference(), strength).commit())
          throw new IllegalStateException("Unable to save verified Cure preset");
        readState(false);
      } catch (RuntimeException error) {
        reportError(error);
        worker.removeCallbacks(reconcile);
        worker.post(reconcile);
      }
    });
  }

  private int mediaOutputType() {
    cureEndpoint = null;
    musicHeadphones = null;
    if (!monitoringRoute) return AudioDeviceInfo.TYPE_UNKNOWN;
    try {
      var audio = getSystemService(AudioManager.class);
      var outputs = audio.getDevicesForAttributes(MEDIA);
      // A mirrored mix keeps the physical endpoint's existing profile. A sole
      // default remote submix uses the stereo program without claiming a headset.
      var device = CastMediaRoute.select(outputs);
      if (device != null) {
        int category = AudioManager.AUDIO_DEVICE_CATEGORY_UNKNOWN;
        int deviceClass = 0;
        if (device.getInternalType() == android.media.AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP
            && BluetoothAdapter.checkBluetoothAddress(device.getAddress())) {
          category = audio.getBluetoothAudioDeviceCategory(device.getAddress());
          if (category == AudioManager.AUDIO_DEVICE_CATEGORY_UNKNOWN) {
            deviceClass = bluetoothClass(device.getAddress());
          }
        }
        int filtered = OReality.mediaEndpointType(device.getType(), device.getInternalType(), category,
            OReality.isBluetoothHeadphoneClass(deviceClass));
        if (CastMediaRoute.wired(filtered) || (filtered == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
            && BluetoothAdapter.checkBluetoothAddress(device.getAddress())))
          musicHeadphones = device;
        if (cureRegistered && ViperCure.supported(device.getInternalType(), device.getAddress())) {
          try {
            if (device.getInternalType() == android.media.AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP
                && category != AudioManager.AUDIO_DEVICE_CATEGORY_UNKNOWN) deviceClass = bluetoothClass(device.getAddress());
            cureEndpoint = ViperCure.connected(device, audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS), category, deviceClass);
          } catch (RuntimeException error) {
            Log.w("ShengDolby", "Unable to identify Cure endpoint", error);
          }
        }
        return filtered;
      }
    } catch (RuntimeException error) {
      Log.w("ShengDolby", "Unable to read media route", error);
    }
    return AudioDeviceInfo.TYPE_UNKNOWN;
  }

  private String harmanRoute() { return harmanRoute(mediaOutputType()); }

  private String harmanRoute(int output) {
    if (!miRegistered) return null;
    if (CastMediaRoute.wired(output) && musicHeadphones != null)
      return harman.installed(true) ? "wired/" + output + "/" + musicHeadphones.getAddress() : null;
    if (output == AudioDeviceInfo.TYPE_HDMI) return harman.installed(false) ? "dp" : null;
    if (output == AudioDeviceInfo.TYPE_REMOTE_SUBMIX) return harman.installed(false) ? "submix" : null;
    if (output == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) return harman.installed(false) ? "speaker" : null;
    if (output != AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || musicHeadphones == null || !harman.installed(true))
      return null;
    String address = musicHeadphones.getAddress();
    String codec = harmanCodec.musicCodec(address);
    // Renegotiation may reopen the playback graph at the same address.
    return codec == null ? null : address + "/" + codec;
  }

  private int harmanOffer(int output, String route) {
    if (route != null) return 0;
    if (!miRegistered || output == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) return R.string.effect_picker_unavailable;
    if (harman.installed(true)) return R.string.harman_picker_bluetooth;
    return harman.installed(false) ? R.string.effect_picker_speaker_only : R.string.effect_picker_unavailable;
  }

  private void onHarmanCodecChanged() {
    int output = mediaOutputType();
    String route = harmanRoute(output);
    int previous = harmanHint;
    harmanHint = harmanOffer(output, route);
    if (desiredEffect == EFFECT_HARMAN && (route == null ? harman.pending() || state.selectedEffect == EFFECT_HARMAN
        : !state.ready || state.selectedEffect != EFFECT_HARMAN || !harman.ownsRoute(route))) {
      applyEffect();
    } else if (previous != harmanHint) {
      publishState();
    }
  }

  private static int bluetoothClass(String address) {
    BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
    BluetoothClass value = adapter == null ? null : adapter.getRemoteDevice(address).getBluetoothClass();
    return value == null ? 0 : value.getDeviceClass();
  }

  private UUID availableImplementation(int mode) {
    spatial.route(); // Also update the earphone shortcut while a different effect is selected.
    int output = mediaOutputType();
    UUID oppo = OReality.forOutput(output);
    boolean generic = musicHeadphones != null && musicHeadphones.getInternalType() == android.media.AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP;
    UUID histen = HvsHeadphones.target(output, musicHeadphones != null, histenRegistered,
        generic ? hvsDeviceRegistered : hvsRegistered);
    if (generic && histen != null) histen = HvsDevice.UUID_HP;
    boolean oppoAvailable = (OReality.SPEAKER.equals(oppo) && speakerRegistered)
        || (OReality.HEADPHONES.equals(oppo) && headphonesRegistered);
    oRealityRouteHint = oppoAvailable ? 0 : oppo == null && (headphonesRegistered || speakerRegistered)
        ? R.string.effect_picker_speaker : R.string.effect_picker_unavailable;
    histenRouteHint = histen != null ? 0 : output == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        || output == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || !(histenRegistered || hvsRegistered || hvsDeviceRegistered)
        ? R.string.effect_picker_unavailable : R.string.effect_picker_speaker;
    boolean a2dp = output == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && musicHeadphones != null;
    harmanCodec.monitor(miRegistered && a2dp && harman.installed(true));
    harmanHint = harmanOffer(output, harmanRoute(output));
    updateBoseOffer(output);
    UUID viper = ViperCure.target(output, viperRegistered, cureRegistered, cureEndpoint);
    viperRouteHint = viper != null ? 0 : cureRegistered && output != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        ? R.string.effect_picker_speaker : speakerOnlyHint(viperRegistered, output);
    if (mode == EFFECT_VIPER) return viper;
    if (mode == EFFECT_HISTEN) return histen;
    return mode == EFFECT_OREALITY && oppoAvailable ? oppo : null;
  }

  void requestBoseOfferRefresh() { boseOffers.request(); }

  private void refreshBoseOffer() {
    try {
      if (boseExit != null || spatial.awaitingMemberSave()) {
        offeredBoseExit = null;
        boseRouteHint = R.string.effect_picker_unavailable;
        return;
      }
      spatial.route();
      updateBoseOffer(mediaOutputType());
    } catch (RuntimeException unavailable) {
      offeredBoseExit = null;
      boseRouteHint = R.string.effect_picker_unavailable;
      Log.w("ShengDolby", "Unable to read Bose picker state", unavailable);
    }
  }

  private void updateBoseOffer(int output) {
    String key = null;
    int port = bosePort(output);
    int hint = R.string.effect_picker_unavailable;
    int candidate = BoseHeadphones.port(output);
    if (desiredEffect == EFFECT_OREALITY && candidate > 0 && effect != null && effect.hasControl()) {
      try {
        key = spatial.boseExitEndpoint();
        if (key != null) {
          if (!BoseHeadphones.available(effect, candidate, true)) key = null;
        } else if (port < 0 && spatial.hasActiveSystemMember(candidate)
            && BoseHeadphones.available(effect, candidate, true)) {
          hint = R.string.bose_picker_system_spatial;
        }
      } catch (RuntimeException unavailable) { key = null; }
    }
    offeredBoseExit = key;
    boseRouteHint = port >= 0 || key != null ? 0 : hint;
  }

  // The pending request already pins a classified headset. Observe the policy route without
  // triggering Bluetooth profile synchronization. bosePort rechecks the connected headset.
  private String boseExitRouteKey() {
    var devices = getSystemService(AudioManager.class).getDevicesForAttributes(MEDIA);
    if (devices.size() != 1) return null;
    var device = devices.get(0);
    return SpatialHeadphones.key(device.getInternalType(), device.getAddress());
  }

  private int bosePort(int output) {
    if (effect == null || !effect.hasControl()) return -1;
    int port = BoseHeadphones.port(output);
    if (port <= 0) return boseExit == null ? port : -1;
    try {
      var spatializer = getSystemService(AudioManager.class).getSpatializer();
      if (spatializer.isEnabled() && spatializer.isAvailable()) return -1;
      if (boseExit != null && !boseExit.endpoint.equals(spatial.currentHeadphoneKey())) return -1;
      return BoseHeadphones.available(effect, port) ? port : -1;
    } catch (RuntimeException unavailable) {
      return -1;
    }
  }

  private static String boseProgramKey(int port) {
    return port == 0 ? "bose.program" : "bose.program.port." + port;
  }

  private static int speakerOnlyHint(boolean registered, int output) {
    if (!registered) return R.string.effect_picker_unavailable;
    return output == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ? 0 : R.string.effect_picker_speaker_only;
  }

  private void refreshRoutedRegistry() {
    headphonesRegistered = speakerRegistered = histenRegistered = hvsRegistered = hvsDeviceRegistered = viperRegistered = cureRegistered = false;
    viperRouteHint = R.string.effect_picker_unavailable;
    miRegistered = false;
    var descriptors = AudioEffect.queryEffects();
    spatial.registry(descriptors);
    if (descriptors != null) for (var descriptor : descriptors) {
      headphonesRegistered |= OReality.HEADPHONES.equals(descriptor.uuid);
      miRegistered |= MI_SOUND.equals(descriptor.uuid);
      cureRegistered |= ViperCure.UUID_HP.equals(descriptor.uuid);
      viperRegistered |= RoutedEffect.VIPER_SPEAKER.equals(descriptor.uuid);
      hvsRegistered |= HvsHeadphones.UUID_HP.equals(descriptor.uuid);
      hvsDeviceRegistered |= HvsDevice.UUID_HP.equals(descriptor.uuid);
      histenRegistered |= RoutedEffect.HISTEN_SPEAKER.equals(descriptor.uuid);
      speakerRegistered |= OReality.SPEAKER.equals(descriptor.uuid);
    }
  }

  public State getState() {
    return state;
  }

  // Session zero controls the speaker mix. For other outputs bind directly to the playing
  // media session. A policy route alone cannot establish which player the EQ would process.
  private void refreshDolbyTone() {
    if (desiredEffect != EFFECT_DOLBY || state.selectedEffect != EFFECT_DOLBY || !state.ready
        || state.failed || workerGeneration != requestGeneration) return;
    try {
      AudioManager audio = getSystemService(AudioManager.class);
      var devices = audio.getAudioDevicesForAttributes(MEDIA);
      if (monitoringRoute && devices.size() == 1) {
        AudioDeviceInfo output = devices.get(0);
        int session = DolbyEqRoute.session(output, audio.getActivePlaybackConfigurations());
        shengTone.activate(EFFECT_DOLBY, output.getId(), session);
        return;
      }
    } catch (RuntimeException | LinkageError error) {
      Log.w("ShengDolby", "Unable to confirm EQ playback route", error);
    }
    shengTone.release();
  }

  public void setTonePreset(int preset) {
    final long generation = requestGeneration;
    State source = state;
    if (source.tone != null)
      worker.post(
          () -> {
            if (toneAllowed(generation, source)) shengTone.setPreset(preset);
          });
  }

  public void setToneBand(int band, int level) {
    final long generation = requestGeneration;
    State source = state;
    if (source.tone == null || band < 0 || band >= source.tone.levels.length) return;
    AtomicLong sequence = parameterVersions.computeIfAbsent("toneBand." + band, k -> new AtomicLong());
    long edit = sequence.incrementAndGet();
    worker.post(() -> {
      if (sequence.get() == edit && toneAllowed(generation, source)) {
        shengTone.setBand(band, level);
      }
    });
  }

  public void resetTone() {
    final long generation = requestGeneration;
    State source = state;
    if (source.tone != null)
      worker.post(
          () -> {
            if (toneAllowed(generation, source)) shengTone.reset();
          });
  }

  private boolean toneAllowed(long generation, State source) {
    if (source.selectedEffect == EFFECT_DOLBY) refreshDolbyTone();
    return generation == requestGeneration
        && workerGeneration == generation
        && state.ready
        && source.selectedEffect == desiredEffect
        && source.selectedEffect == state.selectedEffect
        && state.tone != null && source.tone.attachment == state.tone.attachment;
  }

  private void onToneStateChanged() {
    State old = state;
    ShengTone.State value =
        old.ready && old.selectedEffect == desiredEffect && workerGeneration == requestGeneration
            ? shengTone.getState(desiredEffect)
            : null;
    if (old.tone == value) return;
    state =
        new State(
            ++version,
            old.requested,
            old.active,
            old.ready,
            old.failed,
            old.selectedEffect,
            old.profile,
            old.ieq,
            old.dialog,
            old.dialogAmount,
            old.gains,
            value, old.miScene, old.histen, old.cure, old.cureMessage);
    publishState();
  }

  private final Handler ui = new Handler(android.os.Looper.getMainLooper());
  private final java.util.concurrent.CopyOnWriteArrayList<java.util.function.Consumer<State>>
      listeners = new java.util.concurrent.CopyOnWriteArrayList<>();

  public void addListener(java.util.function.Consumer<State> listener) {
    listeners.addIfAbsent(listener);
  }

  public void removeListener(java.util.function.Consumer<State> listener) {
    listeners.remove(listener);
  }

  private void publishState() {
    final State value = state;
    ui.post(
        () -> {
          if (value != state) return;
          for (java.util.function.Consumer<State> listener : listeners) listener.accept(value);
        });
  }

  public void setRequested(boolean enabled) {
    setSelectedEffect(enabled ? EFFECT_DOLBY : EFFECT_OFF);
  }

  private static boolean isRouted(int mode) {
    return mode == EFFECT_OREALITY || mode == EFFECT_HISTEN || mode == EFFECT_VIPER;
  }

  private static boolean supported(int mode) {
    return mode == EFFECT_DOLBY || mode == EFFECT_BOSE || usesMiSound(mode) || isRouted(mode) || mode == EFFECT_OFF;
  }

  static boolean supportsTone(int mode) {
    return supported(mode) && mode != EFFECT_HARMAN && mode != EFFECT_OFF && mode != EFFECT_UNKNOWN;
  }

  public synchronized void setSelectedEffect(int mode) {
    if (!supported(mode)) return;
    String exitKey = mode == EFFECT_BOSE ? offeredBoseExit : null;
    long generation = ++requestGeneration;
    worker.post(
        () -> {
          if (generation != requestGeneration) return;
          workerGeneration = generation;
          boseExit = null;
          if (mode == EFFECT_BOSE && !beginBoseSelection(exitKey, generation)) {
            applyEffect();
            return;
          }
          desiredEffect = mode;
          invalidate(false);
          applyEffect();
        });
  }

  private boolean beginBoseSelection(String offeredKey, long generation) {
    try {
      if (spatial.awaitingMemberSave()) return false;
      int output = mediaOutputType();
      spatial.route();
      String owned = desiredEffect == EFFECT_OREALITY ? spatial.boseExitEndpoint() : null;
      if (offeredKey != null && !offeredKey.equals(owned)) return false;
      if (owned == null) return bosePort(output) >= 0;
      if (effect == null || !effect.hasControl()
          || !BoseHeadphones.available(effect, BoseHeadphones.port(output), true)
          || !spatial.prepareBoseExit(owned)) return false;
      boseExit = new BoseSpatialExit(owned, generation, SystemClock.elapsedRealtime());
      return true;
    } catch (RuntimeException unavailable) {
      Log.w("ShengDolby", "Unable to verify Bose headphone exit", unavailable);
      return false;
    }
  }

  public void setProfile(int profile) {
    if (profile != 0 && profile != 1 && profile != 2 && profile != 8) return;
    worker.post(
        () -> {
          if (!state.active || workerGeneration != requestGeneration) return;
          desiredProfile = profile;
          preferences.edit().putInt("profile", profile).apply();
          restored = false;
          applyEffect();
        });
  }

  public void setParameter(int parameter, int... values) {
    final int profile = state.profile;
    final int[] data = values.clone();
    final AtomicLong generation =
        parameterVersions.computeIfAbsent(key(profile, parameter), unused -> new AtomicLong());
    final long sequence = generation.incrementAndGet();
    worker.post(
        () -> {
          if (generation.get() != sequence
              || !state.active
              || workerGeneration != requestGeneration) return;
          try {
            if (effect == null || !effect.hasControl())
              throw new IllegalStateException("No DAP control");
            StockDms.setParameter(effect, profile, parameter, data);
            if (parameter == StockDms.GAINS) {
              StockDms.setParameter(effect, profile, StockDms.GEQ, 1);
            }
            worker.postDelayed(
                () -> {
                  if (generation.get() != sequence
                      || !state.active
                      || workerGeneration != requestGeneration) return;
                  try {
                    if (!Arrays.equals(data, StockDms.getParameter(effect, profile, parameter)))
                      throw new IllegalStateException("Parameter readback mismatch: " + parameter);
                    remember(profile, parameter, data);
                    if (parameter == StockDms.GAINS) remember(profile, StockDms.GEQ, new int[] {1});
                    readState(false);
                    Log.i(
                        "ShengDolby",
                        "Verified profile="
                            + profile
                            + " parameter="
                            + parameter
                            + " values="
                            + Arrays.toString(data));
                  } catch (RuntimeException error) {
                    reportError(error);
                  }
                },
                150);
          } catch (RuntimeException error) {
            reportError(error);
          }
        });
  }

  public void resetProfile() {
    final int profile = state.profile;
    worker.post(
        () -> {
          try {
            if (!state.active || workerGeneration != requestGeneration) return;
            StockDms.resetProfile(effect, profile);
            StockDms.setParameter(effect, profile, StockDms.GAINS, new int[20]);
            SharedPreferences.Editor edit = preferences.edit();
            for (int parameter : PARAMETERS) edit.remove(key(profile, parameter));
            edit.apply();
            worker.postDelayed(
                () -> {
                  try {
                    readState(false);
                  } catch (RuntimeException error) {
                    reportError(error);
                  }
                },
                150);
          } catch (RuntimeException error) {
            reportError(error);
          }
        });
  }

  private String key(int profile, int parameter) {
    return "param." + profile + "." + parameter;
  }

  private void remember(int profile, int parameter, int[] data) {
    StringBuilder value = new StringBuilder();
    for (int item : data) {
      if (value.length() != 0) value.append(',');
      value.append(item);
    }
    preferences.edit().putString(key(profile, parameter), value.toString()).apply();
  }

  private void restoreParameters(int profile) {
    for (int parameter : PARAMETERS) {
      String saved = preferences.getString(key(profile, parameter), null);
      if (saved == null) {
        // Start unsaved EQ profiles flat without replacing user presets.
        if (parameter == StockDms.GAINS)
          StockDms.setParameter(effect, profile, parameter, new int[20]);
        continue;
      }
      String[] parts = saved.split(",");
      int[] values = new int[parts.length];
      for (int i = 0; i < values.length; i++) values[i] = Integer.parseInt(parts[i]);
      StockDms.setParameter(effect, profile, parameter, values);
    }
  }

  private void invalidate(boolean failed) {
    worker.removeCallbacks(renewCure);
    spatial.stop();
    worker.removeCallbacks(checkHisten);
    histenAttempt = 0;
    State old = state;
    state =
        new State(
            ++version,
            desiredEffect == EFFECT_DOLBY,
            false,
            false,
            failed,
            EFFECT_UNKNOWN,
            old.profile,
            old.ieq,
            old.dialog,
            old.dialogAmount,
            old.gains);
    shengTone.release();
    publishState();
  }

  private void reportError(Exception error) {
    Log.w("ShengDolby", "Unable to verify audio settings", error);
    invalidate(true);
  }

  private void readState(boolean failed) {
    finishSelection(desiredEffect, failed);
  }

  private void finishSelection(int mode, boolean failed) {
    State old = state;
    boolean dolby = mode == EFFECT_DOLBY;
    int profile = old.profile, ieq = old.ieq, amount = old.dialogAmount;
    boolean dialog = old.dialog;
    int[] gains = old.gains;
    if (dolby) {
      profile = StockDms.getProfile(effect);
      if (profile != desiredProfile) throw new IllegalStateException("Dolby profile mismatch");
      ieq = StockDms.getParameter(effect, profile, StockDms.IEQ)[0];
      dialog = StockDms.getParameter(effect, profile, StockDms.DIALOG)[0] != 0;
      amount = StockDms.getParameter(effect, profile, StockDms.DIALOG_AMOUNT)[0];
      gains = StockDms.getParameter(effect, profile, StockDms.GAINS);
    }
    if (!verifyMode(mode)) throw new IllegalStateException("Exclusive engine readback mismatch");
    ViperCure.Selection cure = mode == EFFECT_VIPER ? routedEffect.cureSelection() : null;
    int cureMessage = cure == null ? 0 : cureMessage(cure, getSystemService(AudioManager.class).getActivePlaybackConfigurations());
    HistenStatus histen = mode == EFFECT_HISTEN ? readHistenStatus() : HistenStatus.NONE;
    synchronized (this) {
      if (workerGeneration != requestGeneration) return;
      // Keep the user's routed effect selection across a transient empty or unsupported route.
      boolean suspended = mode == EFFECT_OFF && (isRouted(desiredEffect) || desiredEffect == EFFECT_BOSE || desiredEffect == EFFECT_HARMAN);
      harmanStatus = mode == EFFECT_HARMAN && !harman.ownsRoute("speaker") && !harman.ownsRoute("submix") && !harman.ownsRoute("dp") ? R.string.harman_headphones_enabled
          : suspended && desiredEffect == EFFECT_HARMAN ? R.string.harman_suspended : 0;
      if (mode == EFFECT_BOSE && (desiredBoseProgram != verifiedBoseProgram || desiredBosePort != verifiedBosePort)) {
        if (!preferences.edit().putInt(boseProgramKey(desiredBosePort), desiredBoseProgram).commit())
          throw new IllegalStateException("Unable to save verified Bose program");
        verifiedBoseProgram = desiredBoseProgram;
        verifiedBosePort = desiredBosePort;
      }
      if (!suspended && (mode != committedEffect || !preferences.contains("selected_effect"))) {
        if (!preferences
            .edit()
            .putInt("selected_effect", mode)
            .putBoolean("enabled", dolby)
            .commit()) throw new IllegalStateException("Unable to save verified selection");
        committedEffect = mode;
      }
      state =
          new State(
              ++version,
              dolby,
              dolby,
              true,
              failed,
              mode,
              profile,
              ieq,
              dialog,
              amount,
              gains,
              shengTone.getState(mode), mode == EFFECT_XIAOMI ? readSpeakerScene() : -1, histen, cure, cureMessage);
      publishState();
    }
    if (cure != null && cure.endpoint.type == android.media.AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP) {
      if (!worker.hasCallbacks(renewCure)) worker.postDelayed(renewCure, 1000);
    } else { worker.removeCallbacks(renewCure); }
    if (mode == EFFECT_HISTEN) {
      if (old.selectedEffect != mode) histenAttempt = 0;
      scheduleHistenCheck(histen);
    } else {
      worker.removeCallbacks(checkHisten);
    }
    syncSpatial();
    // The selection is already verified and committed before optional EQ setup.
    if (workerGeneration == requestGeneration) {
      if (mode == EFFECT_DOLBY && failed) shengTone.release();
      else if (mode == EFFECT_DOLBY) refreshDolbyTone();
      else shengTone.activate(mode, 0, 0);
    }
  }

  static boolean validScene(int value) {
    return value == SCENE_AUTO || value == SCENE_MUSIC || value == SCENE_MOVIE;
  }

  private boolean speakerRouted() {
    var outputs = getSystemService(AudioManager.class).getAudioDevicesForAttributes(MEDIA);
    return outputs.size() == 1 && outputs.get(0).getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER;
  }

  private int readSpeakerScene() {
    try {
      if (miSound == null || !miSound.hasControl() || !miSound.getEnabled() || !speakerRouted()) return -1;
      int[] value = {-1};
      if (miSound.getParameter(MI_SCENE_PARAMETER, value) == 1 && validScene(value[0])) return value[0];
    } catch (RuntimeException error) {
      Log.w("ShengDolby", "Unable to read speaker scene", error);
    }
    return -1;
  }

  private void publishScene(int value) {
    State old = state;
    if (old.miScene == value) return;
    state = new State(++version, old.requested, old.active, old.ready, old.failed,
        old.selectedEffect, old.profile, old.ieq, old.dialog, old.dialogAmount, old.gains, old.tone, value, old.histen, old.cure, old.cureMessage);
    publishState();
  }

  private boolean histenMediaPlaying;
  private int histenAttempt;

  private static boolean hasActiveMedia(java.util.List<AudioPlaybackConfiguration> configs) {
    for (var config : configs) {
      if (config.isActive() && config.getAudioAttributes().getUsage() == AudioAttributes.USAGE_MEDIA)
        return true;
    }
    return false;
  }

  private static int cureMessage(ViperCure.Selection cure, java.util.List<AudioPlaybackConfiguration> configs) {
    boolean media = false;
    for (var config : configs) {
      if (!config.isActive() || config.getAudioAttributes().getUsage() != AudioAttributes.USAGE_MEDIA) continue;
      media = true;
      java.util.List<AudioDeviceInfo> devices;
      try { devices = config.getAudioDeviceInfos(); }
      catch (SecurityException | UnsupportedOperationException | NoSuchMethodError unavailable) { continue; }
      if (devices.size() != 1) continue;
      var device = devices.get(0);
      if (device.getId() == cure.endpoint.port && device.getInternalType() == cure.endpoint.type
          && cure.endpoint.address.equals(device.getAddress())) return R.string.cure_playing;
    }
    return media ? R.string.cure_unknown_playback : R.string.cure_waiting;
  }

  private HistenStatus readHistenStatus() {
    if (routedEffect.isHvs()) return routedEffect.readHvs(routedEffect::getHvsParameter,
        () -> hasActiveMedia(getSystemService(AudioManager.class).getActivePlaybackConfigurations()));
    return routedEffect.readHistenStatus(() -> {
      histenMediaPlaying = hasActiveMedia(getSystemService(AudioManager.class).getActivePlaybackConfigurations());
      return histenMediaPlaying;
    });
  }

  private void scheduleHistenCheck(HistenStatus status) {
    worker.removeCallbacks(checkHisten);
    if (status == HistenStatus.ACTIVE) histenAttempt = 0;
    // A silent start can become audible without another playback/route callback.
    long delay = routedEffect.isHvs() ? (status == HistenStatus.WAITING ? 2000 : 750)
        : status.nextCheckMillis(histenAttempt);
    if (delay > 0) {
      if (status == HistenStatus.UNAVAILABLE) histenAttempt++;
      worker.postDelayed(checkHisten, delay);
    }
  }

  private final Runnable checkHisten = this::checkHistenOnWorker;

  private void checkHistenOnWorker() {
    State old = state;
    if (workerGeneration != requestGeneration || desiredEffect != EFFECT_HISTEN
        || !old.ready || old.selectedEffect != EFFECT_HISTEN) return;
    try {
      if (!routedEffect.renewDeviceGrant(EFFECT_HISTEN) || !routedEffect.verified(EFFECT_HISTEN)) {
        applyEffect();
        return;
      }
      HistenStatus status = readHistenStatus();
      synchronized (this) {
        if (workerGeneration != requestGeneration) return;
        if (status != old.histen) {
          state = new State(++version, old.requested, old.active, old.ready, old.failed,
              old.selectedEffect, old.profile, old.ieq, old.dialog, old.dialogAmount, old.gains,
              old.tone, old.miScene, status, null, 0);
          publishState();
        }
      }
      scheduleHistenCheck(status);
    } catch (RuntimeException error) {
      reportError(error);
      worker.post(reconcile);
    }
  }

  // Opening a new speaker playback path resets the DSP selector while MiSound
  // retains its cached mode. Reapply the selected fixed scene on playback changes.
  private boolean harmanMediaPlaying;
  private final Runnable restoreHarmanPlayback = this::restoreHarmanPlaybackOnWorker;

  private void restoreHarmanPlaybackOnWorker() {
    if (!state.ready || state.selectedEffect != EFFECT_HARMAN || desiredEffect != EFFECT_HARMAN
        || workerGeneration != requestGeneration || harmanRoute() == null) return;
    try {
      harman.select(miSound, true);
    } catch (RuntimeException error) {
      reportError(error);
      worker.post(reconcile);
    }
  }

  private boolean playbackActive;
  private final Runnable restorePlayingScene = () -> {
    if (!state.ready || state.selectedEffect != EFFECT_XIAOMI || desiredEffect != EFFECT_XIAOMI
        || workerGeneration != requestGeneration) return;
    int scene = readSpeakerScene();
    if (scene != SCENE_MUSIC && scene != SCENE_MOVIE) return;
    try {
      // The vendor library suppresses identical writes even when a new graph
      // has reverted to the stock music selector. Transition through another
      // verified stock scene so the fixed selection reaches the new graph.
      int intermediate = scene == SCENE_MOVIE ? SCENE_MUSIC : SCENE_AUTO;
      if (miSound.setParameter(MI_SCENE_PARAMETER, intermediate) != AudioEffect.SUCCESS)
        Log.w("ShengDolby", "Speaker scene transition rejected");
      if (miSound.setParameter(MI_SCENE_PARAMETER, scene) != AudioEffect.SUCCESS)
        Log.w("ShengDolby", "Speaker scene restore rejected");
    } catch (RuntimeException error) {
      Log.w("ShengDolby", "Unable to restore speaker scene", error);
    }
  };

  private final Runnable readScene = () -> {
    if (state.ready && state.selectedEffect == EFFECT_XIAOMI && desiredEffect == EFFECT_XIAOMI)
      publishScene(readSpeakerScene());
  };

  public void refreshSpeakerScene() {
    if (!worker.hasCallbacks(readScene)) worker.post(readScene);
  }

  public void setSpeakerScene(int scene) {
    if (!validScene(scene)) return;
    final long generation = requestGeneration;
    worker.post(() -> {
      if (generation != requestGeneration || generation != workerGeneration || !state.ready
          || state.selectedEffect != EFFECT_XIAOMI || desiredEffect != EFFECT_XIAOMI) return;
      int current = readSpeakerScene();
      if (current < 0 || current == scene) { publishScene(current); return; }
      try {
        if (miSound.setParameter(MI_SCENE_PARAMETER, scene) != AudioEffect.SUCCESS)
          Log.w("ShengDolby", "Speaker scene write rejected");
      } catch (RuntimeException error) {
        Log.w("ShengDolby", "Unable to set speaker scene", error);
      }
      publishScene(readSpeakerScene());
    });
  }

  private void ensureMiSound(int mode) {
    if (miSound != null) return;
    AudioEffect.Descriptor[] descriptors = AudioEffect.queryEffects();
    if (descriptors == null) throw new IllegalStateException("Effect registry unavailable");
    for (AudioEffect.Descriptor d : descriptors) {
      if (!MI_SOUND.equals(d.uuid)) continue;
      miSound = new AudioEffect(TYPE_NULL, MI_SOUND, 0, 0);
      watch(miSound);
      return;
    }
    if (usesMiSound(mode)) throw new IllegalStateException("MiSound not registered");
  }

  private void watch(AudioEffect engine) {
    engine.setControlStatusListener((unused, control) -> {
      if (engine == effect || engine == miSound || routedEffect.owns(engine)) worker.post(reconcile);
    });
    engine.setEnableStatusListener((unused, enabled) -> {
      if (engine != effect && engine != miSound && !routedEffect.owns(engine)) return;
      boolean wanted = (engine == effect && (desiredEffect == EFFECT_DOLBY || (desiredEffect == EFFECT_BOSE && boseRouteHint == 0)))
          || (engine == miSound && (desiredEffect == EFFECT_XIAOMI || (desiredEffect == EFFECT_HARMAN && harmanHint == 0)))
          || (routedEffect.owns(engine) && isRouted(desiredEffect));
      if (enabled != wanted) worker.post(reconcile);
    });
  }

  private void setMiSoundEnabled(boolean enabled) {
    if (miSound == null && !enabled) return;
    if (miSound == null) throw new IllegalStateException("MiSound is not registered");
    boolean actual = miSound.getEnabled();
    if (actual != enabled) {
      if (!miSound.hasControl())
        throw new IllegalStateException("MiSound temporarily lacks control");
      int result = miSound.setEnabled(enabled);
      if (result != AudioEffect.SUCCESS)
        throw new IllegalStateException("MiSound switch: " + result);
    }
    if (miSound.getEnabled() != enabled || (enabled && !miSound.hasControl()))
      throw new IllegalStateException("MiSound enabled/control readback mismatch");
  }

  private void setDolbyEnabled(boolean enabled) {
    if (!effect.hasControl()) throw new IllegalStateException("DAP temporarily lacks control");
    if (StockDms.isEnabled(effect) != enabled) StockDms.setEnabled(effect, enabled);
    if (effect.getEnabled() != enabled) {
      int result = effect.setEnabled(enabled);
      if (result != AudioEffect.SUCCESS) throw new IllegalStateException("DAP switch: " + result);
    }
    if (!effect.hasControl()
        || StockDms.isEnabled(effect) != enabled
        || effect.getEnabled() != enabled)
      throw new IllegalStateException("DAP switch readback mismatch");
  }

  private int speakerLevel() {
    AudioManager audio = getSystemService(AudioManager.class);
    return OReality.volumeLevel(audio.getStreamVolume(AudioManager.STREAM_MUSIC),
        audio.getStreamMinVolume(AudioManager.STREAM_MUSIC), audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
  }

  private static boolean usesMiSound(int mode) { return mode == EFFECT_XIAOMI || mode == EFFECT_HARMAN; }
  private static boolean usesDap(int selection) { return selection == EFFECT_DOLBY || selection == EFFECT_BOSE; }
  private void applyMode(int selection) {
    int port = selection == EFFECT_BOSE ? bosePort(mediaOutputType()) : -1;
    if (selection == EFFECT_BOSE && port < 0) throw new IllegalStateException("Bose route changed");
    boseHeadphones.releaseExcept(effect, port);
    if (port != 0) bose.restore(effect);
    if (!isRouted(selection)) routedEffect.stop();
    if (selection != EFFECT_HARMAN && miSound != null && harman.pending()) {
      try {
        harman.restore(miSound);
      } catch (RuntimeException failure) {
        // Keep the saved baseline for a retry, but do not leave scene 7 enabled on route loss.
        setMiSoundEnabled(false);
        throw failure;
      }
    }
    if (usesMiSound(selection)) {
      setDolbyEnabled(false);
      boolean resumeHarman = selection == EFFECT_HARMAN && !miSound.getEnabled();
      setMiSoundEnabled(true);
      if (selection == EFFECT_HARMAN) {
        boolean playbackRestart = worker.hasCallbacks(restoreHarmanPlayback);
        worker.removeCallbacks(restoreHarmanPlayback);
        harman.select(miSound, resumeHarman || playbackRestart);
      }
    } else {
      // Disable MiSound before changing DAP so both engines never overlap.
      setMiSoundEnabled(false);
      setDolbyEnabled(usesDap(selection));
      if (selection == EFFECT_BOSE) {
        if (desiredBosePort != port) {
          desiredBosePort = port;
          desiredBoseProgram = preferences.getInt(boseProgramKey(port), 0);
          if (!BoseClassic.valid(desiredBoseProgram)) desiredBoseProgram = 0;
        }
        if (port == 0) bose.apply(effect, desiredBoseProgram);
        else boseHeadphones.apply(effect, port, desiredBoseProgram);
      }
      if (isRouted(selection)) routedEffect.enable(selection);
    }
  }

  private boolean verifyMode(int selection) {
    if (!effect.hasControl()
        || (usesMiSound(selection) && (miSound == null || !miSound.hasControl()))) return false;
    boolean dapEngine = StockDms.isEnabled(effect);
    boolean dapInstance = effect.getEnabled();
    boolean miEngine = miSound != null && miSound.getEnabled();
    if (isRouted(selection)) {
      if (!routedEffect.verified(selection)) return false;
    } else if (routedEffect.present()) return false;
    return dapEngine == usesDap(selection)
        && dapInstance == usesDap(selection)
        && (selection != EFFECT_BOSE || (bosePort(mediaOutputType()) == desiredBosePort
            && (desiredBosePort == 0 ? bose.matches(effect, desiredBoseProgram)
                : boseHeadphones.matches(effect, desiredBosePort, desiredBoseProgram))))
        && miEngine == usesMiSound(selection)
        && (selection != EFFECT_HARMAN || harman.selected(miSound));
  }

  private void switchAndVerify(int mode, boolean failed) {
    ensureMiSound(mode);
    applyMode(mode);
    if (mode == EFFECT_DOLBY && !restored) {
      if (desiredProfile < 0) desiredProfile = StockDms.getProfile(effect);
      // Old builds exposed database profile 3 as an inert Custom row.
      if (desiredProfile == 3) {
        desiredProfile = 0;
        preferences.edit().putInt("profile", desiredProfile).apply();
      }
      if (StockDms.getProfile(effect) != desiredProfile)
        StockDms.setProfile(effect, desiredProfile);
      restoreParameters(desiredProfile);
      restored = true;
    }
    // Second observation after the HAL switch has had time to settle, on the worker only.
    SystemClock.sleep(180);
    finishSelection(mode, failed);
  }

  private boolean unavailable(int selection, UUID target) {
    return (selection == EFFECT_HARMAN && harmanHint != 0)
        || (selection == EFFECT_BOSE && bosePort(mediaOutputType()) < 0) || (isRouted(selection) && target == null);
  }
  private void applyEffect() {
    worker.removeCallbacks(reconcile);
    if (workerGeneration != requestGeneration) return;
    if (boseExit != null && boseExit.generation != workerGeneration) boseExit = null;
    long retryDelay = 0;
    try {
      IBinder current = ServiceManager.checkService("media.audio_flinger");
      if (current == null || !current.isBinderAlive())
        throw new IllegalStateException("Audio server unavailable");
      if (audioServer == null) {
        current.linkToDeath(serverDeath, 0);
        audioServer = current;
      }
      if (effect == null) {
        effect = new AudioEffect(TYPE_NULL, DAP, 10, 0);
        watch(effect);
      }
      if (boseExit != null) {
        spatial.refresh();
        String route = boseExitRouteKey();
        boolean released = !spatial.headphoneCleanupPending();
        // Let AudioService persist the disabled member before polling category-dependent gates.
        var step = boseExit.next(requestGeneration, route, released,
            () -> bosePort(mediaOutputType()) > 0, SystemClock.elapsedRealtime());
        if (step == BoseSpatialExit.Step.WAIT) { retryDelay = 150; return; }
        if (step == BoseSpatialExit.Step.CANCEL) throw new IllegalStateException(
            "Spatial headphone exit changed or timed out: routed=" + (route != null)
                + " sameEndpoint=" + boseExit.endpoint.equals(route) + " cleanupComplete=" + released);
      }
      if (desiredEffect == EFFECT_OREALITY && spatial.awaitingMemberSave()) {
        retryDelay = 750;
        return;
      }
      refreshRoutedRegistry();
      UUID target = availableImplementation(desiredEffect);
      boolean rejected = unavailable(desiredEffect, target) && desiredEffect != committedEffect;
      if (rejected) {
        desiredEffect = committedEffect;
        target = availableImplementation(desiredEffect);
      }
      switchAndVerify(unavailable(desiredEffect, target) ? EFFECT_OFF : desiredEffect, rejected);
      boseExit = null;
    } catch (android.os.RemoteException | RuntimeException failure) {
      boseExit = null;
      try { routedEffect.stop(); }
      catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
      try { if (effect != null) boseHeadphones.releaseExcept(effect, -1); }
      catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
      reportError(failure);
      // An explicit Off request must never roll back by reactivating ViPER.
      if (workerGeneration == requestGeneration
          && desiredEffect != committedEffect
          && !(desiredEffect == EFFECT_OFF && committedEffect == EFFECT_VIPER)
          && effect != null) {
        desiredEffect = committedEffect;
        try {
          int rollbackMode = unavailable(desiredEffect, availableImplementation(desiredEffect))
              ? EFFECT_OFF : desiredEffect;
          switchAndVerify(rollbackMode, true);
        } catch (RuntimeException rollback) {
          try { routedEffect.stop(); }
          catch (RuntimeException cleanup) { rollback.addSuppressed(cleanup); }
          reportError(rollback);
        }
      }
    } finally {
      worker.removeCallbacks(reconcile);
      worker.postDelayed(reconcile, retryDelay > 0 ? retryDelay : state.ready && !state.failed ? 30000 : 2000);
    }
  }
}
