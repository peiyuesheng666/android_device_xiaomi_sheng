# sheng sensor and cover configuration

2026-11-07 follow-up: r15 DWB histories contained repeated front-CCT 0 K
samples during the transient-yellow regression. The device bridge now rejects
nonpositive/nonfinite data only for the exact non-wakeup front-CCT sensor and
matching private event type. Flush/additional-info events, back CCT, ALS and
all other sensor types are preserved. Positive Kelvin samples are not clamped
to the incorrect 131.6 maxRange. Host sanitizer coverage checks these cases;
Android build and hardware acceptance are recorded separately when completed.

`interfaces/sensors` builds the device-owned sensor multihal. The 2026-11-22
pass-through candidate has a reported fixed clockwise 90-degree rotation error
after a clean PixelOS installation; the user reports stock firmware rotates
correctly. On 2026-11-23, seven selected live persist orientation/calibration
files matched the user's original backup byte-for-byte (not a complete persist
comparison). The new candidate maps only valid DEVICE_ORIENTATION events with
`(orientation + 3) % 4`; metadata, physical vectors and calibration are untouched.
Its host orientation tests and scoped compile/link passed. On 2026-11-23 the
rebuilt vendor image was flashed and the user accepted all four rotation
directions. No persist or calibration writes were performed.
The public `hardware/xiaomi` source remains unchanged.

The module's RC is the single definition of `vendor.sensors-hal-multihal`.
It declares the AIDL interface and preserves the stock audio ultrasound socket,
system UID, groups and scheduling options. The obsolete rootdir override was
removed after r2 boot logs showed init trying to execute the deleted Xiaomi
binary. Starting the sheng HAL temporarily unblocked sensorservice and allowed
system_server to complete boot. The r4 reboot verified the canonical service
started by init with system UID and hal_sensors_default domain, without a
temporary process. Boot completed with SELinux Enforcing.

The built-in display configuration selects the measured front ALS and CCT
sensor names and initializes Android 17 auto-brightness debounce: 4 seconds
for brightening and 8 seconds for darkening, with a 2 lux minimum change. The
manual brightness curve and panel calibration are retained. ALS responded to
the user's flashlight test; the temporary configuration made auto-brightness
stable and responsive to light. CCT binding does not claim white-balance or
panel-color calibration is complete.

The framework RRO enables `config_lidControlsSleep`. The user's cover test
confirmed close-to-sleep and open-to-wake after enabling lid behavior. The
device-owned sensor module, permanent DDC and RRO passed the r4 rebuilt-image
retest: touch/rotation remained correct, two cover close/open cycles worked,
and auto-brightness was stable and responded to a flashlight after reboot.
