#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Stage existing header/desktop fixes only inside full-build private overlays."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--rom", required=True, type=Path)
    ap.add_argument("--output", required=True, type=Path)
    args = ap.parse_args()
    root = args.rom.resolve()
    device = Path(__file__).resolve().parents[1]
    if os.readlink("/proc/self/ns/mnt") == os.readlink("/proc/1/ns/mnt"):
        ap.error("Private mount namespace required")
    for relative in ("bionic", "vendor/lineage", "frameworks/base", "packages/apps/Settings"):
        kind = subprocess.check_output(["findmnt", "-n", "-o", "FSTYPE", "--mountpoint", str(root / relative)], text=True).strip()
        if kind != "overlay":
            ap.error("Private overlay required for " + relative)
    records = []
    for item in json.loads((device / "tools/patches/series.json").read_text()):
        repo = root / item["project"]
        def matches(key):
            return all(sha(repo / row["path"]) in
                       (row[key], row.get("desktop_home_sha256") if key == "after_sha256" else None)
                       for row in item["files"])
        if matches("after_sha256"):
            records.append({"patch": item["patch"], "state": "already_present"})
            continue
        patch = device / "tools/patches" / item["patch"]
        previous = item.get("upgrade_from")
        if previous and all(sha(repo / row["path"]) == previous["hashes"].get(row["path"], row["after_sha256"])
                            for row in item["files"]):
            patch = device / "tools/patches" / previous["patch"]
        elif not matches("before_sha256"):
            raise ValueError("Unreviewed patch baseline in " + item["project"])
        subprocess.run(["git", "apply", "--check", str(patch)], cwd=repo, check=True)
        subprocess.run(["git", "apply", str(patch)], cwd=repo, check=True)
        if not matches("after_sha256"):
            raise ValueError("Unexpected staged patch output: " + str(patch))
        records.append({"patch": patch.name, "state": "staged"})
    for name in ("desktop_shell", "desktop_settings"):
        subprocess.run([sys.executable, str(device / ("tools/prepare_sheng_" + name + ".py")),
                        "--rom", str(root), "--output", str(args.output.parent / (name + ".json"))], check=True)
    # Accepted HFP volume routing is a framework patch, not a device module.
    data = (device / "interfaces/audio/sheng-sco-volume-driver.patch").read_bytes().replace(bytes([13, 10]), bytes([10]))
    command = ["patch", "--batch", "--fuzz=0", "--no-backup-if-mismatch", "-p1"]
    forward = subprocess.run(command + ["--dry-run", "--forward"], cwd=root,
                             input=data, capture_output=True)
    if forward.returncode == 0:
        subprocess.run(command + ["--forward"], cwd=root, input=data, check=True)
        state = "staged"
    else:
        subprocess.run(command + ["--dry-run", "--reverse"], cwd=root, input=data, check=True)
        state = "already_present"
    records.append({"patch": "sheng-sco-volume-driver.patch", "state": state})
    args.output.write_text(json.dumps({"scope": "Private source staging, not build or runtime validation",
                                      "base_patches": records}, indent=2))


if __name__ == "__main__":
    main()
