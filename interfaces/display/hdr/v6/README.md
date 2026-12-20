# sheng HDR v6 (Android 17)

This is the device-side framework component paired with the composer and
panel configuration. A normal lunch alone does not install the framework patch.
From the Android root, with a matching custom_sheng-cp2a-userdebug Soong build:

```sh
h=device/xiaomi/sheng/interfaces/display/hdr
log=$(mktemp)
bash "$h/v6/stage.sh" "$OUT_DIR/soong/build.custom_sheng.4.ninja" > "$log" &&
python3 "$h/build-test.py" "$(head -1 "$log")" "$OUT_DIR"
```

The helper expects the sheng-pixelos workspace layout and the matching Soong
shard. It patches isolated Java copies, checks the source hashes and unchanged
nested classes, then builds framework.jar. Regenerate boot profiles and ARM/ARM64
boot and mainline ART images with the new jar before building system.img.
Do not mix precompiled images from a different framework build.
