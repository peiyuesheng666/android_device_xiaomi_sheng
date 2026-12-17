#!/bin/bash
# SPDX-License-Identifier: Apache-2.0
# Only run in the private vendor overlay created by build.sh.
set -euo pipefail
vendor=${1:?isolated sheng vendor tree required}
[[ $(findmnt -n -o FSTYPE --mountpoint "$vendor") == overlay ]]
provider=$vendor/proprietary/vendor/lib64/hw/android.hardware.bluetooth.audio-impl-qti.so
python3 "$(dirname "$0")/adapt.py" "$provider"
python3 - "$vendor/Android.bp" <<'PY'
from pathlib import Path
import sys
p = Path(sys.argv[1])
s = p.read_text()
start = s.index('name: "android.hardware.bluetooth.audio-impl-qti",')
end = s.index('\n}', start)
entry = '                "libbluetooth_audio_session_aidl_qti",'
block = s[start:end]
if block.count(entry) != 1 or 'libsheng_bt_pcm' in block:
    raise SystemExit('Unexpected provider dependencies')
p.write_text(s[:start] + block.replace(entry, entry + '\n                "libsheng_bt_pcm",') + s[end:])
PY
