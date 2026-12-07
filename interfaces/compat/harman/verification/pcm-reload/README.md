# MiSound5 resource reload on speaker PCM playback

The OS3 primary HAL accepts `misound_res_update`. The stock PAL stores the request in one ResourceManager byte. This probe resolves what ordinary PCM playback does with that byte and checks the packet against the archived sheng r2 PAL session implementation. It runs offline with GNU AArch64 tools and QEMU user mode.

```sh
./replay.sh /path/to/os3/libar-pal.so /path/to/r2/libar-pal.so /path/to/r2/audio.primary.kalama.so
```

The original OS3 stream-type filter and iteration are visible at `0x403b4c–0x403c10`. A successful call advances to the next candidate. For parameter `0xff000005`, `StreamPCM::setParameters` dispatches via `0x9f320` to `0x2e6894`. It reads the shared byte at `0x2e68c8`, then calls `send_tkv_payload`. The probe executes both complete stock methods with a PCM object fixture. At the session boundary it verifies the 32-byte packet and passes the effect payload to the r2 `Session::setEffectParametersTKV`. The mixer recorder checks the 16-byte `setParamTag` write for tag `0xc0001018`, one key `0xfc000000`, and the observed selector. See the companion `reload_resource.py` for the factory speaker graph's mapping to `0x1000a127` and its CAPI behavior.

- When the first of two eligible handlers succeeds, `0x2e6fa8` clears the shared byte. Calling the second with the same event sends selector **0**. An event pointer containing 1 is insufficient to request a second reload.
- When both mixer directions return `-EIO`, the setter returns `-EIO` and keeps the pending byte. The original reload block in `StreamPCM::start` (`0x2e1a60`, type mask `0x4000c`) skips generic type 8, retries on deep-buffer type 2, and clears the byte at `0x2e23c4` only on success. The next deep-buffer start skips the send.

For a reversible speaker experiment, select the target speaker PCM stream and deliver one reload there on entry and one on restoration. Honor the send status and verify subsequent media-format delivery and the DSP path state. A mixer acknowledgement establishes tag delivery only. The device-tree rotation wrapper delegates this HAL key upstream. The stock command still needs a product-side caller and a traceable four-channel resource on the DSP-selected path.

The harness supplies two streams sharing one manager, the session boundary, memory allocation and mixer results. It exercises the PCM handler sequence directly and only the reload segment of `start`. Device discovery, HAL key dispatch and live graph reconfiguration are outside this test. The fixture adds no system image content.
