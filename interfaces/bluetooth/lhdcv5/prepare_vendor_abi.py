#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Restore reviewed sheng QTI ABI fixups in a private vendor overlay only."""
import argparse
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile

OLD = "vendor.qti.hardware.bluetooth.audio-V1-ndk"
NEW = "libsheng_qti_btaudio_v1"
MODULES = ("btaudio_offload_if", "android.hardware.bluetooth.audio-impl-qti",
           "audio.bluetooth_qti.default", "libbluetooth_audio_session_aidl_qti")
FILES = ("btaudio_offload_if.so", "hw/android.hardware.bluetooth.audio-impl-qti.so",
         "hw/audio.bluetooth_qti.default.so", "libbluetooth_audio_session_aidl_qti.so")


def adapt_declarations(text):
    for name in MODULES:
        pattern = r'cc_prebuilt_library_shared \{\n    name: "' + re.escape(name) + r'",.*?\n\}'
        matches = list(re.finditer(pattern, text, re.S))
        if len(matches) != 1:
            raise ValueError("Expected one vendor consumer module: " + name)
        match = matches[0]
        block = match.group()
        old, new = block.count('"' + OLD + '"'), block.count('"' + NEW + '"')
        if (old, new) not in ((1, 0), (0, 1)):
            raise ValueError("Unexpected QTI dependency declarations: " + name)
        text = text[:match.start()] + block.replace('"' + OLD + '"', '"' + NEW + '"') + text[match.end():]
    private = list(re.finditer(r'(?m)^    name: "' + NEW + r'",$', text))
    if len(private) > 1:
        raise ValueError("Duplicate private QTI ABI module")
    if not private:
        text += '''
cc_prebuilt_library_shared {
    name: "libsheng_qti_btaudio_v1",
    owner: "xiaomi",
    srcs: ["proprietary/vendor/lib64/libsheng_qti_btaudio_v1.so"],
    compile_multilib: "64",
    strip: { none: true },
    shared_libs: ["libbinder_ndk", "libc++", "libc", "libm", "libdl"],
    prefer: true,
    soc_specific: true,
}
'''
    return text


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("vendor", type=Path)
    parser.add_argument("--readelf", required=True, type=Path)
    parser.add_argument("--stock-abi", type=Path, default=os.getenv("SHENG_STOCK_QTI_AUDIO_ABI"))
    args = parser.parse_args()
    vendor = args.vendor.resolve()
    if os.readlink("/proc/self/ns/mnt") == os.readlink("/proc/1/ns/mnt"):
        parser.error("A private mount namespace is required")
    mount_type = subprocess.check_output(["findmnt", "-n", "-o", "FSTYPE", "--mountpoint", str(vendor)], text=True).strip()
    if mount_type != "overlay":
        parser.error("Refusing to modify anything except an isolated vendor overlay")
    here = Path(__file__).resolve().parent
    bp = vendor / "Android.bp"
    declarations = adapt_declarations(bp.read_text())
    product = vendor / "proprietary"
    libdir = product / "vendor/lib64"
    if not (libdir / (NEW + ".so")).is_file():
        if args.stock_abi is None:
            parser.error("Old vendor extraction: set SHENG_STOCK_QTI_AUDIO_ABI to the reviewed sheng OS3 stock ABI, or re-extract vendor inputs")
        with tempfile.TemporaryDirectory(prefix="sheng-private-abi.") as work:
            candidate = Path(work) / "candidate"
            subprocess.run([sys.executable, str(here / "stage_private_abi.py"),
                            "--product", str(product), "--stock-abi", str(args.stock_abi),
                            "--output", str(candidate), "--readelf", str(args.readelf)], check=True)
            for relative in (NEW + ".so",) + FILES:
                shutil.copy2(candidate / "vendor/lib64" / relative, libdir / relative)
    subprocess.run([sys.executable, str(here / "audit_product.py"), str(product),
                    "--readelf", str(args.readelf)], check=True)
    bp.write_text(declarations)


if __name__ == "__main__":
    main()
