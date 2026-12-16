// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioDeviceAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioDeviceInfo;
import android.media.Spatializer;
import android.media.audiofx.AudioEffect;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import java.util.UUID;

/** AudioService owns the native handle. This worker manages its personal tuning and device membership. */
final class OppoSpatial {
    private static final UUID TYPE = UUID.fromString("ccd4cf09-a79d-46c2-9aae-06a1698d6c8f");
    private static final UUID IMPL = UUID.fromString("d82572da-6b88-48c9-a2f2-3a4861713f86");
    private static final int STATUS = 0x53485002, TUNING = 0x53485001;
    private static final AudioDeviceAttributes SPEAKER = new AudioDeviceAttributes(
            AudioDeviceAttributes.ROLE_OUTPUT, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "");
    private static final String ENROLLED = "oreality.spatial.enrolledSpeaker";
    private static final AudioFormat FIVE_ONE = new AudioFormat.Builder().setSampleRate(48000)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_5POINT1).build();
    private final AudioManager audio;
    private final Context context;
    private final Handler worker;
    private final BoseOfferRefresh boseOffers;
    private OppoSpatialStatus sampledRenderer;
    private int sampledMode;
    private final AudioAttributes media;

    private final Runnable poll = this::observe;
    private boolean registered, selected;
    private AudioDeviceAttributes endpoint;
    volatile String requestKey;
    private String selectedKey;
    private final SpatialHeadphoneControl headphones;
    private final Runnable cleanup = this::retryCleanup;
    private OppoSpatialStatus previous;
    private OppoSpatialStatus appliedOutput;
    private final Spatializer spatializer;
    private final SpatialSpeakerEnrollment enrollment;
    private long nextTuningAttempt;
    private String lastObservation;
    volatile int hint = R.string.spatial_route;

    volatile String summary = "";

    OppoSpatial(Context context, Handler worker, AudioAttributes media, SharedPreferences prefs, BoseOfferRefresh boseOffers) {
        this.boseOffers = boseOffers;
        this.context = context;
        this.worker = worker;
        this.media = media;
        audio = context.getSystemService(AudioManager.class);
        spatializer = audio.getSpatializer();
        headphones = new SpatialHeadphoneControl(context, prefs, audio, spatializer);
        enrollment = new SpatialSpeakerEnrollment() {
            boolean savedOff() {
                String saved = android.provider.Settings.Secure.getString(context.getContentResolver(),
                        android.provider.Settings.Secure.AUDIO_DEVICE_INVENTORY);
                return speakerSavedOff(saved, SPEAKER.getType(), SPEAKER.getInternalType());
            }
            boolean owned() { return prefs.getBoolean(ENROLLED, false); }
            boolean saveOwnership(boolean owned) {
                return prefs.edit().putBoolean(ENROLLED, owned).commit();
            }
            boolean available() { return spatializer.isAvailableForDevice(SPEAKER); }
            boolean enabled() {
                return spatializer.getCompatibleAudioDevices().stream().anyMatch(SPEAKER::equalTypeAddress);
            }
            void setEnabledForSpeaker(boolean enabled) {
                if (enabled) spatializer.addCompatibleAudioDevice(SPEAKER);
                else spatializer.removeCompatibleAudioDevice(SPEAKER);
            }
        };
    }

    void registry(AudioEffect.Descriptor[] all) {
        registered = false;
        if (all == null && endpoint != null) hint = R.string.effect_picker_unavailable;
        if (all != null) for (var d : all) if (TYPE.equals(d.type)) {
            registered = IMPL.equals(d.uuid); // Native Spatializer creates the first descriptor of this type.
            break;
        }
    }

    private AudioDeviceAttributes mediaEndpoint() {
        var devices = audio.getDevicesForAttributes(media);
        if (devices.size() != 1) return null;
        var d = devices.get(0);
        if (!headphones.confirmed(d)) return null;
        for (var connected : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (connected.isSink() && SpatialHeadphones.sameEndpoint(d.getInternalType(), d.getAddress(),
                    connected.getInternalType(), connected.getAddress())) return d;
        }
        return null;
    }

    private boolean stillRouted() {
        var d = mediaEndpoint();
        return d != null && endpoint != null && endpoint.getInternalType() == d.getInternalType()
                && endpoint.equalTypeAddress(d);
    }

    // PixelOS refreshes and reschedules inventory persistence on a BT category query.
    // Match the selected policy endpoint using identity alone while live ON is being saved.
    boolean awaitingMemberSave() {
        if (!selected || endpoint == null || selectedKey == null || !selectedKey.equals(requestKey)) return false;
        var devices = audio.getDevicesForAttributes(media);
        if (devices.size() != 1) return false;
        var routed = devices.get(0);
        return SpatialHeadphones.sameEndpoint(endpoint.getInternalType(), endpoint.getAddress(),
                routed.getInternalType(), routed.getAddress()) && headphones.awaitingEnabledSave(routed);
    }

    void route() {
        try {
            if (awaitingMemberSave()) return;
            hint = R.string.effect_picker_unavailable;
            requestKey = null;
            endpoint = mediaEndpoint();
            if (endpoint == null) { hint = R.string.spatial_route; return; }
            if (!registered) return;
            requestKey = SpatialHeadphones.key(endpoint.getInternalType(), endpoint.getAddress());
            if (!spatializer.isAvailableForDevice(endpoint) || !spatializer.canBeSpatialized(media, FIVE_ONE)) return;
            // A compatible idle route can have no native Spatializer handle yet.
            // Validate its render mode once playback has attached an output.
            if (spatializer.isEnabled() && spatializer.getOutput() > 0 && !headphones.binaural()) return;
            hint = 0;
        } catch (RuntimeException error) {
            endpoint = null;
            requestKey = null;
            hint = R.string.effect_picker_unavailable;
            Log.w("ShengDolby", "Spatial route capability", error);
        }
    }

    String currentHeadphoneKey() {
        var device = mediaEndpoint();
        return device == null ? null : SpatialHeadphones.key(device.getInternalType(), device.getAddress());
    }

    // Admission to the picker can use our enrollment receipt. Activation must wait for release.
    String boseExitEndpoint() {
        if (!selected || endpoint == null || selectedKey == null || !selectedKey.equals(requestKey)
                || !headphones.ownsMember(endpoint) || !stillRouted()) return null;
        return renderCanExit(selectedKey, false) ? selectedKey : null;
    }

    // Positive evidence for the picker explanation only. Never claims a membership or writes DRY.
    boolean hasActiveSystemMember(int port) {
        if (hint != 0 || !selected || endpoint == null || selectedKey == null || !selectedKey.equals(requestKey)
                || port != BoseHeadphones.port(endpoint.getType()) || !stillRouted()
                || !spatializer.isEnabled() || !spatializer.isAvailable()
                || !headphones.isUnownedEnabledMember(endpoint)) return false;
        int io = spatializer.getOutput();
        if (io <= 0) return false;
        var status = readStatus(spatializer, io);
        return status.device == endpoint.getInternalType() && headphones.ownsWet(selectedKey, status.instance)
                && headphones.mode(status.instance) == SpatialHeadphones.TUNED
                && spatializer.getOutput() == io && stillRouted();
    }

    private boolean renderCanExit(String key, boolean requireDry) {
        int io = spatializer.getOutput();
        if (io <= 0) return !headphones.hasWetReceipt();
        var status = readStatus(spatializer, io);
        if (status.device != endpoint.getInternalType()) return false;
        int mode = headphones.mode(status.instance);
        return spatializer.getOutput() == io && BoseSpatialExit.canReleaseRender(mode,
                headphones.ownsWet(key, status.instance), requireDry);
    }

    boolean prepareBoseExit(String key) {
        route();
        // Keep the enrollment until DRY is acknowledged on the still-routed output.
        return key.equals(boseExitEndpoint()) && headphones.clearWet() && stillRouted()
                && renderCanExit(key, true);
    }

    boolean headphoneCleanupPending() { return headphones.hasWork(); }

    private void publishBoseSample() {
        boseOffers.sample(selected ? new BoseOfferRefresh.Sample(requestKey,
                endpoint != null && headphones.ownsMember(endpoint), summary,
                sampledRenderer == null ? 0 : sampledRenderer.io,
                sampledRenderer == null ? 0 : sampledRenderer.instance, sampledMode) : null);
    }

    void select() {
        if (selected && selectedKey != null && selectedKey.equals(requestKey)) return;
        if (selected) stop();
        selected = true;
        selectedKey = requestKey;
        observe();
    }

    void stop() {
        selected = false;
        selectedKey = null;
        worker.removeCallbacks(poll);
        release();
        summary = "";
        publishBoseSample();
    }

    private void release() {
        previous = appliedOutput = null;
        lastObservation = null;
        nextTuningAttempt = 0;
        cleanupHeadphones();
        try { enrollment.release(); }
        catch (RuntimeException error) { Log.w("ShengDolby", "Spatial speaker cleanup", error); }
    }

    private void cleanupHeadphones() {
        worker.removeCallbacks(cleanup);
        try { headphones.clearWet(); }
        catch (RuntimeException e) { Log.w("ShengDolby", "Pending spatial DRY", e); }
        try { headphones.releaseMember(); }
        catch (RuntimeException e) { Log.w("ShengDolby", "Pending spatial membership cleanup", e); }
        if (headphones.hasWork()) worker.postDelayed(cleanup, 3000);
    }

    private void retryCleanup() {
        if (!selected && appliedOutput == null) {
            // One delayed retry covers asynchronous inventory persistence. Route/playback events
            // and the next selection also reconcile the receipt when there is no output now.
            cleanupHeadphones();
            worker.removeCallbacks(cleanup);
        }
    }

    static OppoSpatialStatus readStatus(Spatializer spatializer, int io) {
        byte[] data = new byte[OppoSpatialStatus.SIZE];
        spatializer.getEffectParameter(STATUS, data);
        return new OppoSpatialStatus(data, io);
    }

    void refresh() {
        if (selected) observe();
        else if (headphones.hasWork()) cleanupHeadphones();
    }

    private int playbackState() {
        boolean active = false, possible = false;
        for (var player : audio.getActivePlaybackConfigurations()) {
            if (!player.isActive() || player.getAudioAttributes().getUsage() != AudioAttributes.USAGE_MEDIA) continue;
            var sinks = player.getAudioDeviceInfos();
            if (!sinks.isEmpty() && (sinks.size() != 1 || !SpatialHeadphones.sameEndpoint(
                    endpoint.getInternalType(), endpoint.getAddress(), sinks.get(0).getInternalType(),
                    sinks.get(0).getAddress()))) continue;
            active = true;
            int mask = player.getChannelMask();
            if (mask == 0 || player.getSampleRate() <= 0) { possible = true; continue; }
            // Unknown player encoding. A rejection even for linear PCM excludes this layout/usage.
            var format = new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(player.getSampleRate()).setChannelMask(mask).build();
            possible |= spatializer.canBeSpatialized(player.getAudioAttributes(), format);
        }
        return !active ? R.string.spatial_wait_play : possible ? R.string.spatial_no_frames : R.string.spatial_format;
    }

    private String sample() {
        if (awaitingMemberSave()) {
            previous = null;
            return context.getString(R.string.spatial_no_frames);
        }
        route();
        if (hint != 0 || selectedKey == null || !selectedKey.equals(requestKey)) {
            release();
            return context.getString(hint == 0 ? R.string.spatial_attach : hint, context.getString(R.string.spatial_title));
        }
        int status = playbackState();
        if (status == R.string.spatial_format || status == R.string.spatial_wait_play) {
            // AudioPolicy recreates player tracks when it attaches the spatial output.
            // Keep this selected endpoint enrolled across the temporary playback gap.
            previous = null;
            return context.getString(status);
        }
        return sampleHeadphones();
    }

    private String sampleHeadphones() {
        enrollment.release(); // Reconcile a previous speaker enrollment, including after process restart.
        worker.removeCallbacks(cleanup);
        if (!headphones.acquire(endpoint)) {
            previous = null;
            return context.getString(awaitingMemberSave() ? R.string.spatial_no_frames : R.string.spatial_busy);
        }
        int io = spatializer.isEnabled() ? spatializer.getOutput() : 0;
        if (io <= 0) {
            // Output assignment is asynchronous. Tearing down membership here restarts A2DP.
            previous = null;
            return context.getString(R.string.spatial_attach);
        }
        int device = endpoint.getInternalType();
        var s = readStatus(spatializer, io);
        if (s.device != device || !stillRouted() || spatializer.getOutput() != io) {
            previous = null;
            return context.getString(R.string.spatial_attach);
        }
        int mode = headphones.mode(s.instance);
        sampledRenderer = s;
        sampledMode = mode;
        if (mode == SpatialHeadphones.UNKNOWN || !headphones.binaural() || s.unsupportedCap()) {
            release();
            return context.getString(R.string.effect_picker_unavailable, context.getString(R.string.spatial_title));
        }
        if (!headphones.ownsWet(selectedKey, s.instance)) {
            if (!headphones.clearWet() || headphones.mode(s.instance) != SpatialHeadphones.DRY) {
                previous = null;
                return context.getString(R.string.spatial_busy);
            }
        }
        boolean applied = s.sameOutput(appliedOutput) && SpatialHeadphones.applied(s, device, mode);
        long now = SystemClock.elapsedRealtime();
        if (!applied && (!s.sameOutput(appliedOutput) || now >= nextTuningAttempt)) {
            if (!stillRouted() || spatializer.getOutput() != io || !headphones.reserveWet(selectedKey, s.instance)) {
                previous = null;
                return context.getString(R.string.spatial_busy);
            }
            spatializer.setEffectParameter(TUNING, SpatialHeadphones.tuning());
            appliedOutput = s;
            nextTuningAttempt = now + 3000;
            previous = null;
        }
        boolean wet = applied && s.advancing(previous, device) && stillRouted() && spatializer.getOutput() == io;
        // The baseline must itself be a confirmed sample after this endpoint's own tuning.
        previous = applied ? s : null;
        if (audio.isStreamMute(AudioManager.STREAM_MUSIC)) return context.getString(R.string.spatial_muted);
        return context.getString(wet ? R.string.spatial_wet : R.string.spatial_no_frames);
    }

    private void observe() {
        worker.removeCallbacks(poll);
        if (!selected) return;
        sampledRenderer = null;
        sampledMode = SpatialHeadphones.UNKNOWN;
        String message;
        try { message = sample(); }
        catch (RuntimeException error) {
            Log.w("ShengDolby", "Spatial output verification", error);
            release();
            message = context.getString(R.string.spatial_unverified);
        }
        if (!message.equals(lastObservation)) {
            Log.i("ShengDolby", "Spatial playback state: " + message);
            lastObservation = message;
        }
        summary = message;
        publishBoseSample();
        worker.postDelayed(poll, appliedOutput == null ? 2000 : 750);
    }
}
