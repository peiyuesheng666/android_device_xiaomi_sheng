#!/usr/bin/env python3
"""Exercise the production selector and codec observer with controllable framework doubles."""
from pathlib import Path
from subprocess import run
from tempfile import TemporaryDirectory

TESTS = Path(__file__).resolve().parent
PKG = 'org.lineageos.sheng.dolby'
STUBS = {
    'android.content.SharedPreferences': '''public class SharedPreferences {
        Integer value;
        public int getInt(String key, int fallback) { return value == null ? fallback : value; }
        public boolean contains(String key) { return value != null; }
        public Editor edit() { return new Editor(); }
        public class Editor {
            Integer next;
            public Editor putInt(String k, int v) { next = v; return this; }
            public Editor remove(String k) { next = null; return this; }
            public boolean commit() { value = next; return true; }
        }
    }''',
    'android.media.audiofx.AudioEffect': '''public class AudioEffect {
        public static final int SUCCESS = 0;
        public int scene, writes;
        public boolean control = true;
        public boolean hasControl() { return control; }
        public int getParameter(int p, int[] v) { assert p == 15; v[0] = scene; return 1; }
        public int setParameter(int p, int v) { assert p == 15; scene = v; writes++; return 0; }
    }''',
    'android.os.SystemClock': 'public class SystemClock { public static void sleep(long ms) {} }',
    'android.os.Handler': 'public class Handler { public void post(Runnable r) { r.run(); } }',
    'android.util.Log': 'public class Log { public static void w(String tag, String msg, Throwable e) {} }',
    PKG + '.AtmosApplication': '''class AtmosApplication {
        static boolean validScene(int v) { return v == 1 || v == 2 || v == 4; }
    }''',
    'android.content.Context': '''public class Context {
        public static final int RECEIVER_EXPORTED = 2;
        public BroadcastReceiver receiver;
        public void registerReceiver(BroadcastReceiver r, IntentFilter f, String p, android.os.Handler h, int flags) {
            assert receiver == null; receiver = r;
        }
        public void unregisterReceiver(BroadcastReceiver r) { assert receiver == r; receiver = null; }
    }''',
    'android.content.BroadcastReceiver': '''public abstract class BroadcastReceiver {
        public abstract void onReceive(Context c, Intent i);
    }''',
    'android.content.IntentFilter': 'public class IntentFilter { public IntentFilter(String a) {} public void addAction(String a) {} }',
    'android.content.Intent': 'public class Intent {}',
    'android.bluetooth.BluetoothProfile': '''public interface BluetoothProfile {
        int A2DP = 2;
        interface ServiceListener { void onServiceConnected(int p, BluetoothProfile s); void onServiceDisconnected(int p); }
    }''',
    'android.bluetooth.BluetoothDevice': 'public record BluetoothDevice(String getAddress) {}',
    'android.bluetooth.BluetoothCodecConfig': '''public record BluetoothCodecConfig(int getCodecType) {
        public static final int SOURCE_CODEC_TYPE_SBC = 0, SOURCE_CODEC_TYPE_AAC = 1;
    }''',
    'android.bluetooth.BluetoothA2dp': '''public class BluetoothA2dp implements BluetoothProfile {
        public static final String ACTION_CODEC_CONFIG_CHANGED="codec", ACTION_ACTIVE_DEVICE_CHANGED="active";
        public record Status(BluetoothCodecConfig getCodecConfig) {}
        public Status status;
        public Status getCodecStatus(BluetoothDevice d) { return status; }
    }''',
    'android.bluetooth.BluetoothAdapter': '''public class BluetoothAdapter {
        private static final BluetoothAdapter INSTANCE = new BluetoothAdapter();
        public static BluetoothAdapter getDefaultAdapter() { return INSTANCE; }
        public static boolean checkBluetoothAddress(String a) { return a != null && a.length() == 17; }
        public java.util.List<BluetoothDevice> devices = java.util.List.of();
        public java.util.List<BluetoothDevice> getActiveDevices(int p) { return devices; }
        public BluetoothProfile.ServiceListener listener;
        public int binds, closes;
        public boolean getProfileProxy(android.content.Context c, BluetoothProfile.ServiceListener l, int p) {
            listener = l; binds++; return true;
        }
        public void closeProfileProxy(int p, BluetoothProfile service) { closes++; }
    }''',
}

if __name__ == '__main__':
    source = TESTS.parent / 'src' / PKG.replace('.', '/')
    with TemporaryDirectory(prefix='sheng-harman-test-') as temp:
        work = Path(temp)
        inputs = [source / 'HarmanMusic.java', source / 'HarmanCodec.java', TESTS / 'host/HarmanTest.java']
        for name, body in STUBS.items():
            file = work / (name.replace('.', '/') + '.java')
            file.parent.mkdir(parents=True, exist_ok=True)
            file.write_text(f'package {name.rpartition(".")[0]};\n{body}\n')
            inputs.append(file)
        run(['javac', '--release', '17', '-d', work, *inputs], check=True)
        run(['java', '-ea', '-cp', work, PKG + '.HarmanTest'], check=True)
