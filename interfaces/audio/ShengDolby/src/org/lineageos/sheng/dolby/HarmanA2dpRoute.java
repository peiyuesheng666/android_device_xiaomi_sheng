// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.media.AudioDeviceInfo;
import android.media.AudioDevicePort;
import android.media.AudioManager;
import android.media.AudioMixPort;
import android.media.AudioPatch;
import android.media.AudioPort;
import android.os.Handler;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

/** Observe sheng's primary PAL output patch for the negotiated headset. */
final class HarmanA2dpRoute implements AudioManager.OnAudioPortUpdateListener {
    private final Handler worker;
    private final Runnable changed;
    private Set<String> addresses = Set.of();

    HarmanA2dpRoute(Handler worker, Runnable changed) {
        this.worker = worker;
        this.changed = changed;
    }

    boolean contains(String address) { return addresses.contains(address); }

    private void refresh() {
        Set<String> primary = new HashSet<>(), other = new HashSet<>();
        var patches = new ArrayList<AudioPatch>();
        if (AudioManager.listAudioPatches(patches) == AudioManager.SUCCESS) {
            for (AudioPatch patch : patches) {
                if (patch.sources().length != 1 || !(patch.sources()[0].port() instanceof AudioMixPort mix)) continue;
                // These names come from sheng's primary HAL A2DP routes. bluetooth_qti
                // has separate "a2dp output" and "a2dp spatial output" software ports.
                boolean hardware = switch (mix.name()) {
                    case "primary output", "deep_buffer", "direct_pcm", "compressed_offload",
                         "spatial output", "voip_rx" -> true;
                    default -> false;
                };
                for (var sink : patch.sinks()) {
                    if (sink.port() instanceof AudioDevicePort port &&
                            AudioDeviceInfo.convertInternalDeviceToDeviceType(port.type()) == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
                        (hardware ? primary : other).add(port.address());
                }
            }
        }
        primary.removeAll(other);
        update(primary);
    }

    private void update(Set<String> current) {
        if (addresses.equals(current)) return;
        addresses = current;
        changed.run();
    }

    @Override public void onAudioPatchListUpdate(AudioPatch[] patches) { worker.post(this::refresh); }
    @Override public void onAudioPortListUpdate(AudioPort[] ports) { worker.post(this::refresh); }
    @Override public void onServiceDied() { worker.post(() -> update(Set.of())); }
}
