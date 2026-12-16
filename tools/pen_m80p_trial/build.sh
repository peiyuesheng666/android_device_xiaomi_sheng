#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
export OUT_DIR=$(mktemp -d ~/sheng-pixelos/m80p-test.XXXXXXXX)
echo "$OUT_DIR"
cp -r module "$OUT_DIR/module"
zip=$OUT_DIR/Sheng-M80p-THP155-Trial-v4.zip
(cd "$OUT_DIR/module"; chmod 755 action.sh META-INF/com/google/android/update-binary; sha256sum guard.sh trial.sh action.sh >SHA256SUMS; zip -qr "$zip" *)
M80_TEST_PRIVATE=1 unshare -m --propagation private python3 -u verify.py "$zip" "${1:?first capture}" "${2:?second capture}"
sha256sum "$zip"
