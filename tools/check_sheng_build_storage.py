#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Verify sheng WSL staging and explicitly authorized external ext4 output."""
import argparse
import json
import subprocess
import os
from pathlib import Path
import shutil

from prepare_sheng_stylus_swap import host_paths, windows_c_path

GIB = 1024**3


def external_out_receipt(filename):
    receipt = Path(filename)
    info = receipt.stat()
    if info.st_uid != 0 or info.st_mode & 0o022:
        raise RuntimeError('External OUT receipt must be root-owned and not writable by others')
    data = json.loads(receipt.read_text())
    out = Path(data['out']).resolve()
    if not out.is_mount() or out.stat().st_dev != data['device']:
        raise RuntimeError('External OUT is not mounted on the verified device')
    filesystem = subprocess.check_output(
        ['findmnt', '-n', '-o', 'FSTYPE', '-T', str(out)], text=True).strip()
    if filesystem != 'ext4':
        raise RuntimeError('External OUT must use ext4, never direct NTFS')
    block = Path('/sys/dev/block') / f'{os.major(data["device"])}:{os.minor(data["device"])}'
    if data.get('kind') == 'wsl-native-vhd':
        if (block / 'loop').exists():
            raise RuntimeError('Native VHD OUT unexpectedly uses a loop device')
        uuid = subprocess.check_output(
            ['findmnt', '-n', '-o', 'UUID', '-T', str(out)], text=True).strip()
        if not uuid or uuid != data['filesystem_uuid']:
            raise RuntimeError('Native VHD filesystem identity changed')
        mount = Path(data['storage_mount'])
        if not mount.is_mount() or mount.stat().st_dev != data['device']:
            raise RuntimeError('Native VHD storage mount changed')
    else:
        backing = (block / 'loop/backing_file').read_text().strip()
        if backing != data['backing_image']:
            raise RuntimeError('External OUT loop backing image changed')
        image = Path(backing).stat()
        if image.st_dev != data['image_device'] or image.st_ino != data['image_inode']:
            raise RuntimeError('External OUT image identity changed')
    if shutil.disk_usage(out).free < 20 * GIB:
        raise RuntimeError('External OUT has less than 20 GiB free')
    return out


def check_path(value, root_dev, c_dev, external_out=None):
    path = Path(os.path.abspath(value))
    if external_out is not None and path.resolve().is_relative_to(external_out):
        existing = path
        while not existing.exists():
            existing = existing.parent
        if existing.stat().st_dev != external_out.stat().st_dev:
            raise RuntimeError(f'Unexpected nested mount in external OUT: {path}')
        return
    if path.is_relative_to('/mnt') and not path.is_relative_to('/mnt/c'):
        raise RuntimeError(f'Non-C build path: {path}')
    path = path.resolve()
    if path.is_relative_to('/mnt') and not path.is_relative_to('/mnt/c'):
        raise RuntimeError(f'Non-C resolved build path: {path}')
    existing = path
    while not existing.exists():
        existing = existing.parent
    intended_device = c_dev if path.is_relative_to('/mnt/c') else root_dev
    if existing.stat().st_dev != intended_device:
        raise RuntimeError(f'Build path is on an unverified mount: {path}')


def check_memory(meminfo='/proc/meminfo', minimum_gib=16):
    # Product-wide Soong analysis alone exceeded 10 GiB RSS on this branch.
    # Shmem is not reclaimable without swap; do not count it as available RAM.
    fields = {}
    for line in Path(meminfo).read_text().splitlines():
        key, _, value = line.partition(':')
        if key in ('MemAvailable', 'SwapFree'):
            fields[key] = int(value.split()[0]) * 1024
    if set(fields) != {'MemAvailable', 'SwapFree'}:
        raise RuntimeError('Cannot verify MemAvailable and SwapFree')
    available = fields['MemAvailable'] + fields['SwapFree']
    if available < minimum_gib * GIB:
        raise RuntimeError(f'Memory headroom {available / GIB:.2f} GiB '
                           f'(available RAM + free swap); need {minimum_gib} GiB '
                           'before product-wide graph analysis. No memory was cleared.')
    return available


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--external-out-receipt', help='Explicitly authorized ext4 output mount identity')
    p.add_argument('--full', action='store_true')
    p.add_argument('--memory', action='store_true', help='Check product-wide Soong memory headroom')
    p.add_argument('paths', nargs='+')
    args = p.parse_args()
    try:
        if args.memory:
            check_memory()
        windows_c_path(host_paths()['base_path'])
        c = Path('/mnt/c')
        root_dev, c_dev = Path('/').stat().st_dev, c.stat().st_dev
        if root_dev == c_dev or not c.is_mount():
            raise RuntimeError('C: mount is not separate from the native WSL filesystem')
        external_out = external_out_receipt(args.external_out_receipt) if args.external_out_receipt else None
        for path in args.paths:
            check_path(path, root_dev, c_dev, external_out)
        free = shutil.disk_usage(c).free
        floor = 20 if args.full else 2
        if free < floor * GIB:
            raise RuntimeError(f'C: has {free / GIB:.2f} GiB free; need at least {floor} GiB '
                               'before staging (not a guarantee of sufficient build space)')
    except (RuntimeError, OSError, ValueError, KeyError, subprocess.CalledProcessError) as exc:
        p.exit(1, f'Sheng build storage preflight: {exc}\n')
    print(f'Sheng build storage preflight: C: has {free / GIB:.2f} GiB free')
    if external_out is not None:
        print(f'Verified external ext4 OUT: {external_out}')


if __name__ == '__main__':
    main()
