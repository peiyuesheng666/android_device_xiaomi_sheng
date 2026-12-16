// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.media.AudioDeviceAttributes;
import android.media.AudioSystem;
import android.media.audiofx.AudioEffect;
import java.util.function.Supplier;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;

/** Single worker-owned output-mix handle shared by the routed insert effects. */
final class RoutedEffect {
  static final UUID HISTEN_SPEAKER = UUID.fromString("20cc2639-f52a-44e0-916b-7beead839d54");
  static final UUID VIPER_SPEAKER = UUID.fromString("90380da3-8536-4744-a6a3-5731970e640f");
  private static final int VIPER_SPEAKER_OPTIMIZATION = 65603;
  private final IntFunction<UUID> targetForMode;
  private final Supplier<AudioDeviceAttributes> currentEndpoint;
  private AudioDeviceAttributes openedEndpoint;
  private final Supplier<ViperCure.Endpoint> cureEndpoint;
  private final java.util.function.ToIntFunction<String> savedCureStrength;
  private ViperCure.Selection cure;
  private int cureGeneration;
  private boolean genericCure;
  private boolean classified;
  private int sampledGrant;
  private final HvsClassification hvsGrant = new HvsClassification();
  private final HvsClassification hvsRevoke = new HvsClassification();
  private final HvsHeadphones wet = new HvsHeadphones();
  private final IntSupplier speakerLevel;
  private final Consumer<AudioEffect> watch;
  private AudioEffect engine;
  private UUID implementation;

  RoutedEffect(IntFunction<UUID> targetForMode, Supplier<AudioDeviceAttributes> currentEndpoint,
      Supplier<ViperCure.Endpoint> cureEndpoint, java.util.function.ToIntFunction<String> savedCureStrength,
      IntSupplier speakerLevel, Consumer<AudioEffect> watch) {
    this.cureEndpoint = cureEndpoint;
    this.savedCureStrength = savedCureStrength;
    this.currentEndpoint = currentEndpoint;
    this.targetForMode = targetForMode;
    this.speakerLevel = speakerLevel;
    this.watch = watch;
  }

  boolean owns(AudioEffect instance) { return instance != null && engine == instance; }
  boolean isHvs() { return HvsHeadphones.UUID_HP.equals(implementation) || HvsDevice.UUID_HP.equals(implementation); }
  void resetWetEvidence() { wet.reset(); }
  HistenStatus readHvs(HvsHeadphones.Reader reader, BooleanSupplier playing) {
    if (!HvsDevice.UUID_HP.equals(implementation)) return wet.read(reader, playing);
    HvsDevice.Snapshot snapshot = HvsDevice.read(engine::command);
    if (snapshot == null || snapshot.grant() == 0) {
      wet.reset();
      return HistenStatus.UNAVAILABLE;
    }
    if (sampledGrant != snapshot.grant()) {
      wet.reset();
      sampledGrant = snapshot.grant();
    }
    return wet.read(snapshot::get, playing);
  }
  int getHvsParameter(int key, int[] words) {
    if (!isHvs() || engine == null || !engine.hasControl())
      throw new IllegalStateException("HVS handle/control unavailable");
    if (HvsDevice.UUID_HP.equals(implementation)) {
      var snapshot = HvsDevice.read(engine::command);
      return snapshot == null ? -1 : snapshot.get(key, words);
    }
    return engine.getParameter(key, words);
  }

  private int writeHvsClassification(int value, HvsClassification history) {
    return history.write(value, openedEndpoint.getInternalType(), openedEndpoint.getAddress(),
        () -> HvsDevice.UUID_HP.equals(implementation) ? HvsDevice.classify(engine::command, value)
            : engine.setParameter(HvsHeadphones.CLASSIFY, value), engine::getId,
        this::getHvsParameter, message -> android.util.Log.w("ShengDolby", message));
  }

  private boolean matchesEndpoint(AudioDeviceAttributes next) {
    return openedEndpoint != null && next != null && openedEndpoint.getInternalType() == next.getInternalType()
        && openedEndpoint.getAddress().equals(next.getAddress());
  }

  ViperCure.Selection cureSelection() { return cure; }

  private boolean cureRouteMatches(ViperCure.Endpoint endpoint) {
    return ViperCure.UUID_HP.equals(targetForMode.apply(AtmosApplication.EFFECT_VIPER))
        && endpoint.matches(cureEndpoint.get()) && engine.hasControl();
  }

  private int nativeGeneration() {
    int[] word = {0};
    return engine.getParameter(ViperCure.GENERATION, word) == 1 ? word[0] : 0;
  }

  void renewCure(ViperCure.Endpoint expected) {
    if (!ViperCure.UUID_HP.equals(implementation) || !engine.hasControl())
      throw new IllegalStateException("Cure handle/control unavailable");
    int generation = nativeGeneration();
    // Re-read MEDIA, the connected port, category and CoD after obtaining the native generation.
    if (generation == 0 || !cureRouteMatches(expected)) throw new IllegalStateException("Cure generation unavailable");
    byte[] evidence = ViperCure.evidence(cureEndpoint.get(), generation);
    if (engine.setParameter(ViperCure.EVIDENCE, evidence) != AudioEffect.SUCCESS || nativeGeneration() != generation)
      throw new IllegalStateException("Cure endpoint evidence rejected");
    cureGeneration = generation;
  }

  void configureCure(ViperCure.Endpoint endpoint, int strength) {
    if (!ViperCure.UUID_HP.equals(implementation) || !cureRouteMatches(endpoint))
      throw new IllegalStateException("Cure endpoint changed");
    ViperCure.configure(engine::getParameter, engine::setParameter, strength);
    if (!cureRouteMatches(endpoint)) throw new IllegalStateException("Cure endpoint changed during SET");
    if (cure == null || cure.strength != strength) cure = new ViperCure.Selection(endpoint, strength);
  }

  boolean present() { return engine != null; }
  boolean isORealityHeadphones() { return OReality.HEADPHONES.equals(implementation); }
  boolean isORealitySpeaker() { return OReality.SPEAKER.equals(implementation); }

  void syncSpeakerLevel() {
    if (!isORealitySpeaker() || !OReality.SPEAKER.equals(targetForMode.apply(AtmosApplication.EFFECT_OREALITY)) || !engine.hasControl())
      throw new IllegalStateException("OReality speaker route or control changed");
    int level = speakerLevel.getAsInt();
    int[] current = {0};
    if (engine.getParameter(0, current) == 1 && current[0] == level) return;
    if (engine.setParameter(0, level) != AudioEffect.SUCCESS
        || engine.getParameter(0, current) != 1 || current[0] != level)
      throw new IllegalStateException("OReality speaker level readback mismatch");
  }

  private boolean viperOptimizationMatches(int expected) {
    // The system wrapper returns the last successful SET as one int32.
    int[] value = {-1};
    return engine.getParameter(VIPER_SPEAKER_OPTIMIZATION, value) == 1 && value[0] == expected;
  }

  private void setViperOptimization(int value) {
    if (!engine.hasControl() || engine.setParameter(VIPER_SPEAKER_OPTIMIZATION, value) != AudioEffect.SUCCESS
        || !viperOptimizationMatches(value))
      throw new IllegalStateException("Unable to verify ViPER speaker optimization " + value);
  }

  void enable(int mode) {
    UUID target = targetForMode.apply(mode);
    if (target == null)
      throw new IllegalStateException("No registered effect for media route");
    AudioDeviceAttributes endpoint = currentEndpoint.get();
    ViperCure.Endpoint nextCure = cureEndpoint.get();
    boolean useCure = ViperCure.UUID_HP.equals(target);
    if (!target.equals(implementation) || (useCure && (cure == null || !cure.endpoint.matches(nextCure)))
        || (isHvs() && !matchesEndpoint(endpoint))) {
      stop();
      engine = HvsDevice.UUID_HP.equals(target) ? new AudioEffect(target, endpoint)
          : new AudioEffect(AudioEffect.EFFECT_TYPE_NULL, target, 0, 0);
      implementation = target;
      if (isHvs()) openedEndpoint = endpoint;
      watch.accept(engine);
    }
    if (!target.equals(engine.getDescriptor().uuid))
      throw new IllegalStateException("Unexpected effect implementation for " + target);
    if (isHvs()) {
      if (!target.equals(targetForMode.apply(mode)) || !matchesEndpoint(currentEndpoint.get()) || !engine.hasControl())
        throw new IllegalStateException("HVS headphone route or control changed");
      if (openedEndpoint.getInternalType() == AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP) {
        // SET_DEVICE can revoke a previous generic classification, even for the same mask.
        if (writeHvsClassification(1, hvsGrant) != AudioEffect.SUCCESS)
          throw new IllegalStateException("HVS headset classification rejected");
        classified = true;
      }
    }
    if (useCure) {
      genericCure = nextCure.type == AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP;
      if (genericCure) renewCure(nextCure);
      configureCure(nextCure, savedCureStrength.applyAsInt(nextCure.preference()));
    }
    if (isORealitySpeaker()) syncSpeakerLevel();
    if (VIPER_SPEAKER.equals(target)) setViperOptimization(1);
    if (!target.equals(targetForMode.apply(mode)) || (isHvs() && !matchesEndpoint(currentEndpoint.get()))
        || (useCure && !nextCure.matches(cureEndpoint.get())) || !engine.hasControl()
        || (!engine.getEnabled() && engine.setEnabled(true) != AudioEffect.SUCCESS))
      throw new IllegalStateException("Unable to enable " + target + " on media route");
  }

  boolean verified(int mode) {
    return engine != null && implementation.equals(targetForMode.apply(mode))
        && (!isHvs() || matchesEndpoint(currentEndpoint.get()))
        // A recreated patch inherits proxy enable, but not its generic headset grant.
        && (!HvsDevice.UUID_HP.equals(implementation) || deviceGranted())
        && implementation.equals(engine.getDescriptor().uuid) && engine.hasControl() && engine.getEnabled()
        && (!ViperCure.UUID_HP.equals(implementation) || (cure != null && cure.endpoint.matches(cureEndpoint.get())
            && (!genericCure || (cureGeneration != 0 && cureGeneration == nativeGeneration()))
            && ViperCure.matches(engine::getParameter, ViperCure.ENABLE, 1)
            && ViperCure.matches(engine::getParameter, ViperCure.STRENGTH, cure.strength)))
        && (!VIPER_SPEAKER.equals(implementation) || viperOptimizationMatches(1));
  }

  // A proxy forwards commands to every current patch, and exposes the last reply.
  // Newly created children inherit enable but start with classification revoked.
  boolean renewDeviceGrant(int mode) {
    if (!HvsDevice.UUID_HP.equals(implementation)) return true;
    return implementation.equals(targetForMode.apply(mode)) && matchesEndpoint(currentEndpoint.get())
        && engine.hasControl() && writeHvsClassification(1, hvsGrant) == AudioEffect.SUCCESS;
  }

  private boolean deviceGranted() {
    var snapshot = HvsDevice.read(engine::command);
    return snapshot != null && snapshot.grant() != 0;
  }

  HistenStatus readHistenStatus(BooleanSupplier mediaPlaying) {
    if (isHvs()) return readHvs(this::getHvsParameter, mediaPlaying);
    if (!HISTEN_SPEAKER.equals(implementation) || engine == null)
      return HistenStatus.UNAVAILABLE;
    return HistenStatus.read(value -> engine.getParameter(0, value), mediaPlaying);
  }

  void stop() {
    if (engine == null) return;
    if (ViperCure.UUID_HP.equals(implementation)) {
      try {
        if (engine.hasControl()) {
          try {
            if (engine.getEnabled() && engine.setEnabled(false) != AudioEffect.SUCCESS)
              throw new IllegalStateException("Cure disable rejected");
          } finally {
            if (genericCure && engine.setParameter(ViperCure.EVIDENCE, 0) != AudioEffect.SUCCESS)
              android.util.Log.w("ShengDolby", "Cure endpoint revoke rejected");
            if (engine.setParameter(ViperCure.ENABLE, 0) != AudioEffect.SUCCESS)
              android.util.Log.w("ShengDolby", "Cure switch clear rejected");
          }
        }
      } finally { serverDied(); }
      return;
    }
    if (isHvs()) {
      try {
        if (engine.hasControl()) {
          try {
            if (engine.getEnabled() && engine.setEnabled(false) != AudioEffect.SUCCESS)
              throw new IllegalStateException("HVS disable rejected");
          } finally {
            // A new non-generic SET_DEVICE has already revoked the old classification.
            if (classified) writeHvsClassification(0, hvsRevoke);
          }
        }
      } finally {
        serverDied(); // Release even if the HAL rejected a command after a route change.
      }
      return;
    }
    try {
      if (VIPER_SPEAKER.equals(implementation) && VIPER_SPEAKER.equals(engine.getDescriptor().uuid))
        setViperOptimization(0);
    } finally {
      // Even a rejected parameter command must not leave the insert processing audio.
      disableAndRelease();
    }
  }

  private void disableAndRelease() {
    if (engine.getEnabled() && (!engine.hasControl()
        || engine.setEnabled(false) != AudioEffect.SUCCESS || engine.getEnabled()))
      throw new IllegalStateException("Unable to disable previous effect " + implementation);
    engine.release();
    engine = null;
    implementation = null;
  }

  void serverDied() {
    try {
      if (engine != null) engine.release();
    } finally {
      engine = null;
      implementation = null;
      genericCure = false;
      cureGeneration = 0;
      cure = null;
      openedEndpoint = null;
      classified = false;
      sampledGrant = 0;
      wet.reset();
    }
  }
}
