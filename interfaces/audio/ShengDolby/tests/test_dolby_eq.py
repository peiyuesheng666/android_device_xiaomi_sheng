#!/usr/bin/env python3
"""Exercise playback routing and the production EQ controller with host Android doubles."""
from pathlib import Path
import subprocess
import tempfile


PACKAGE = "org.lineageos.sheng.dolby"
SOURCE = Path(__file__).resolve().parents[1] / "src" / PACKAGE.replace(".", "/")
STUBS = {
    "android.media.AudioDeviceInfo": """
        public record AudioDeviceInfo(int getId, int getType, boolean isSink) {
            public static final int TYPE_BUILTIN_SPEAKER = 2;
        }""",
    "android.media.AudioAttributes": """
        public record AudioAttributes(int getUsage) { public static final int USAGE_MEDIA = 1; }""",
    "android.media.AudioPlaybackConfiguration": """
        public record AudioPlaybackConfiguration(boolean isActive, AudioAttributes getAudioAttributes,
                java.util.List<AudioDeviceInfo> getAudioDeviceInfos, int getSessionId) {}""",
    "android.os.Handler": "public class Handler { public void post(Runnable r) { r.run(); } }",
    "android.util.Log": """public class Log {
        public static void w(String tag, String msg, Throwable... exception) {}
    }""",
    "android.content.SharedPreferences": """public class SharedPreferences {
        java.util.Map<String,Object> values = new java.util.HashMap<>();
        public int getInt(String k,int d) { return (int) values.getOrDefault(k,d); }
        public String getString(String k,String d) { return (String) values.getOrDefault(k,d); }
        public boolean contains(String k) { return values.containsKey(k); }
        public Editor edit() { return new Editor(); }
        public class Editor {
            public Editor putInt(String k,int v) { values.put(k,v); return this; }
            public Editor putString(String k,String v) { values.put(k,v); return this; }
            public void apply() {}
        }
    }""",
    "android.media.audiofx.AudioEffect": "public class AudioEffect { public static final int SUCCESS = 0; }",
    "android.media.audiofx.Equalizer": """public class Equalizer {
        public static Equalizer last;
        public final int session;
        public boolean released, ignore, enabled, control = true;
        short level, preset;
        public Equalizer(int priority, int session) { this.session = session; last = this; }
        public interface Listener { void changed(Equalizer effect, boolean value); }
        public void setControlStatusListener(Listener l) {}
        public void setEnableStatusListener(Listener l) {}
        public boolean hasControl() { return control; }
        public boolean getEnabled() { return enabled; }
        public int setEnabled(boolean v) { enabled = v; return 0; }
        public void release() { released = true; }
        public short getNumberOfBands() { return 1; }
        public short getNumberOfPresets() { return 1; }
        public String getPresetName(short p) { return "Flat"; }
        public void usePreset(short p) { preset = p; level = 0; }
        public short getCurrentPreset() { return preset; }
        public int getCenterFreq(short band) { return 100000; }
        public short[] getBandLevelRange() { return new short[]{-600, 600}; }
        public void setBandLevel(short band, short v) { if (!ignore) level = v; }
        public short getBandLevel(short band) { return level; }
    }""",
    PACKAGE + ".AtmosApplication": """class AtmosApplication {
        static final int EFFECT_UNKNOWN = -1, EFFECT_DOLBY = 3;
        static boolean supportsTone(int effect) { return effect > 0; }
    }""",
    PACKAGE + ".MiSoundAudition": "class MiSoundAudition { static final int XIAOMI = 1; }",
}


def main():
    with tempfile.TemporaryDirectory(prefix="sheng-eq-test-") as directory:
        work = Path(directory)
        inputs = [SOURCE / "DolbyEqRoute.java", SOURCE / "ShengTone.java",
                  Path(__file__).parent / "host/DolbyEqTest.java"]
        for name, body in STUBS.items():
            file = work / (name.replace(".", "/") + ".java")
            file.parent.mkdir(parents=True, exist_ok=True)
            file.write_text("package " + name.rsplit(".", 1)[0] + ";\n" + body)
            inputs.append(file)
        subprocess.run(["javac", "--release", "17", "-d", work, *inputs], check=True)
        subprocess.run(["java", "-ea", "-cp", work, PACKAGE + ".DolbyEqTest"], check=True)


if __name__ == "__main__":
    main()
