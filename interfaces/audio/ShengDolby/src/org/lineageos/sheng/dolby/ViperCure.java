// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.media.AudioDeviceAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioSystem;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.UUID;
import java.util.regex.Pattern;

/** Contract of the sheng Cure output-mix insert. Port IDs identify a connection, not a saved preset. */
final class ViperCure {
  static final UUID UUID_HP = UUID.fromString("1cb8702a-68e8-4e11-9f0a-5d0c08f9a5b7");
  static final int ENABLE = 65581, STRENGTH = 65582, DEFAULT = 2;

  static final int EVIDENCE = 0x53484301, GENERATION = 0x53484302;
  private static final Pattern MAC = Pattern.compile("(?:[A-F0-9]{2}:){5}[A-F0-9]{2}");

  static boolean valid(int strength) { return strength >= 0 && strength <= 2; }

  static boolean supported(int type, String address) {
    if (address == null) return false;
    switch (type) {
      case AudioSystem.DEVICE_OUT_WIRED_HEADSET:
      case AudioSystem.DEVICE_OUT_WIRED_HEADPHONE: return true;
      case AudioSystem.DEVICE_OUT_USB_HEADSET: return !address.isEmpty();
      case AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP:
      case AudioSystem.DEVICE_OUT_BLE_HEADSET:
      case AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP_HEADPHONES:
        return MAC.matcher(address).matches() && !address.equals("00:00:00:00:00:00")
            && !address.equals("FF:FF:FF:FF:FF:FF") && !address.equals("02:00:00:00:00:00");
      default: return false;
    }
  }

  static UUID target(int output, boolean speakerRegistered, boolean cureRegistered, Endpoint endpoint) {
    if (output == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
        output == AudioDeviceInfo.TYPE_REMOTE_SUBMIX || output == AudioDeviceInfo.TYPE_HDMI) return speakerRegistered ? RoutedEffect.VIPER_SPEAKER : null;
    return cureRegistered && endpoint != null && OReality.HEADPHONES.equals(OReality.forOutput(output)) ? UUID_HP : null;
  }

  static final class Endpoint {
    final int type, port, category, deviceClass;
    final String address;
    Endpoint(int type, String address, int port, int category, int deviceClass) {
      this.category = category;
      this.deviceClass = deviceClass;
      this.type = type;
      this.address = address;
      this.port = port;
    }
    String preference() { return "viper.cure." + type + "." + address; }
    boolean matches(Endpoint other) {
      return other != null && port == other.port && type == other.type && address.equals(other.address);
    }
  }

  static boolean classification(int category, int deviceClass) {
    boolean headphones = OReality.isBluetoothHeadphoneClass(deviceClass);
    return (category == android.media.AudioManager.AUDIO_DEVICE_CATEGORY_HEADPHONES && (deviceClass == 0 || headphones))
        || (category == android.media.AudioManager.AUDIO_DEVICE_CATEGORY_UNKNOWN && headphones);
  }

  static byte[] evidence(Endpoint endpoint, int generation) {
    if (generation == 0 || endpoint.type != AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP
        || !supported(endpoint.type, endpoint.address) || !classification(endpoint.category, endpoint.deviceClass))
      throw new IllegalArgumentException("Incomplete generic A2DP evidence");
    long address = Long.parseLong(endpoint.address.replace(":", ""), 16);
    return ByteBuffer.allocate(32).order(ByteOrder.nativeOrder()).putInt(1).putInt(generation).putInt(1)
        .putInt(endpoint.type).putInt(endpoint.category).putInt(endpoint.deviceClass)
        .putInt((int)(address >>> 24)).putInt((int)(address & 0xffffff)).array();
  }

  static Endpoint connected(AudioDeviceAttributes route, AudioDeviceInfo[] outputs, int category, int deviceClass) {
    int type = route.getInternalType();
    String address = route.getAddress();
    if (route.getRole() != AudioDeviceAttributes.ROLE_OUTPUT || !supported(type, address)) return null;
    if (type == AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP && !classification(category, deviceClass)) return null;
    Endpoint found = null;
    for (AudioDeviceInfo output : outputs) {
      if (!output.isSink() || output.getInternalType() != type || !address.equals(output.getAddress())) continue;
      if (found != null || output.getId() <= 0) return null;
      found = new Endpoint(type, address, output.getId(), category, deviceClass);
    }
    return found;
  }

  static final class Selection {
    final Endpoint endpoint;
    final int strength;
    Selection(Endpoint endpoint, int strength) { this.endpoint = endpoint; this.strength = strength; }
  }

  interface Reader { int get(int key, int[] value); }
  interface Writer { int set(int key, int value); }

  static boolean matches(Reader reader, int key, int expected) {
    int[] value = {-1};
    return reader.get(key, value) == 1 && value[0] == expected;
  }

  static void configure(Reader reader, Writer writer, int strength) {
    if (!valid(strength)) throw new IllegalArgumentException("Invalid Cure strength");
    setVerified(reader, writer, STRENGTH, strength);
    setVerified(reader, writer, ENABLE, 1);
  }

  private static void setVerified(Reader reader, Writer writer, int key, int expected) {
    if (matches(reader, key, expected)) return;
    if (writer.set(key, expected) != 0 || !matches(reader, key, expected))
      throw new IllegalStateException("Cure parameter verification failed for " + key);
  }
}
