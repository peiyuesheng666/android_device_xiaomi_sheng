#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Adapt only the two software PCM imports of sheng's AIDL provider."""
from pathlib import Path
import subprocess
import sys

provider = Path(sys.argv[1])
lib = 'libsheng_bt_pcm.so'
needed = subprocess.check_output(['patchelf', '--print-needed', provider], text=True).splitlines()
if 'libbluetooth_audio_session_aidl_qti.so' not in needed or lib in needed:
    raise SystemExit('Unexpected or already adapted provider')
methods = (b'26GetSoftwarePcmCapabilitiesEv',
           b'31IsSoftwarePcmConfigurationValidERKNS3_16PcmConfigurationE')
imports = []
for method in methods:
    old = b'_ZN4aidl7android8hardware9bluetooth5audio20BluetoothAudioCodecs' + method + b'\0'
    new = old.replace(b'BluetoothAudioCodecs', b'ShengAudioPcmAdapter')
    if len(new) != len(old) or provider.read_bytes().count(old) != 1:
        raise SystemExit('Unexpected software PCM ABI')
    imports.append((old, new))
subprocess.run(['patchelf', '--add-needed', lib, provider], check=True)
data = provider.read_bytes()
for old, new in imports:
    if data.count(old) != 1:
        raise SystemExit('Unexpected PCM import layout')
    data = data.replace(old, new)
provider.write_bytes(data)
