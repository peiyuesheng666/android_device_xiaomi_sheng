#!/usr/bin/env python3
"""Check sheng's scoped display profiles and optional staged installation."""
import argparse
import json
from pathlib import Path

NAMES = {"SFMainPolicy", "SFRenderEnginePolicy"}


def profiles(path):
    rows = json.loads(path.read_text())["Profiles"]
    names = [row["Name"] for row in rows]
    if len(names) != len(set(names)):
        raise ValueError(f"Duplicate profile names: {path}")
    return {row["Name"]: row for row in rows}


def cpuset(profile):
    return [
        action["Params"]["Path"]
        for action in profile["Actions"]
        if action["Name"] == "JoinCgroup"
        and action["Params"]["Controller"] == "cpuset"
    ]


def verify(rom, product):
    device = rom / "device/xiaomi/sheng"
    source = device / "rootdir/etc/task_profiles.json"
    local = profiles(source)
    if set(local) != NAMES:
        raise ValueError("Device override must contain only the two display profiles")
    base = profiles(rom / "system/core/libprocessgroup/profiles/task_profiles.json")
    if not NAMES <= base.keys():
        raise ValueError("ROM does not define the expected SurfaceFlinger profiles")
    for name in NAMES:
        if cpuset(local[name]) != ["foreground"]:
            raise ValueError(f"{name} must select the foreground cpuset")
        if len(local[name]["Actions"]) != 1:
            raise ValueError(f"Unexpected extra action in {name}")
    composer = device / "interfaces/display/composer/vendor.qti.hardware.display.composer-service-sheng.rc"
    declarations = [
        line.split()[1:]
        for line in composer.read_text().splitlines()
        if line.strip().startswith("task_profiles ")
    ]
    if declarations != [["ProcessCapacityHigh", "HighPerformance"]]:
        raise ValueError(f"Unexpected HWC task profiles: {declarations}")
    if cpuset(base["ProcessCapacityHigh"]) != ["foreground"]:
        raise ValueError("ROM ProcessCapacityHigh no longer selects foreground cpuset")
    cpu_actions = base["HighPerformance"]["Actions"]
    if not any(action["Name"] == "JoinCgroup"
               and action["Params"] == {"Controller": "cpu", "Path": "foreground"}
               for action in cpu_actions):
        raise ValueError("ROM HighPerformance no longer selects foreground CPU cgroup")
    result = {
        "scope": "source configuration; runtime thread membership not tested",
        "passed": True,
        "display_cpuset": {name: cpuset(local[name])[0] for name in sorted(NAMES)},
        "hwc_profiles": declarations[0],
    }
    if product is not None:
        installed = product / "vendor/etc/task_profiles.json"
        if installed.read_bytes() != source.read_bytes():
            raise ValueError("Installed vendor task_profiles differs from device source")
        later = product / "system_ext/etc/task_profiles.json"
        if later.is_file() and NAMES & profiles(later).keys():
            raise ValueError("system_ext overrides a device display profile after vendor")
        result["scope"] = "staged configuration; runtime thread membership not tested"
        result["installed_vendor"] = str(installed)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--rom", type=Path, required=True)
    parser.add_argument("--product", type=Path)
    args = parser.parse_args()
    try:
        result = verify(args.rom.resolve(), args.product.resolve() if args.product else None)
    except (ValueError, KeyError, OSError) as error:
        result = {"passed": False, "error": str(error)}
    print(json.dumps(result, indent=2))
    return 0 if result["passed"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
