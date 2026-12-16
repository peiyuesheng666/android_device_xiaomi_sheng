#!/usr/bin/env python3
"""Attach the installed sheng B slot's AVB hashtree configuration to an EROFS candidate."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shlex
import shutil
import subprocess
import sys
import tempfile
import zipfile

PARENT = {
    'odm': '0df930dccf1f8192ea02b897c2015d143caa6c8224a95c1bf8c6dfda2ea8762d',
    'vendor': '064f56354b633218f1db229d2100276b12523d6850d18475ae8af8142dd85c90',
}


def digest(path, count=None):
    h = hashlib.sha256()
    with path.open('rb') as reader:
        while count is None or count:
            block = reader.read(min(count, 4 << 20) if count is not None else 4 << 20)
            if not block:
                if count:
                    raise ValueError(f'Truncated input: {path}')
                break
            h.update(block)
            if count is not None:
                count -= len(block)
    return h.hexdigest()


def field(text, key):
    values = re.findall(r'^\s*' + re.escape(key) + r':\s*([^\n]+)$', text, re.M)
    if len(values) != 1:
        raise ValueError(f'Ambiguous or missing {key}')
    return values[0].strip()


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('partition', choices=PARENT)
    ap.add_argument('parent', type=Path)
    ap.add_argument('erofs', type=Path)
    ap.add_argument('erofs_sha256')
    ap.add_argument('target_files', type=Path, help='R2 build configuration used for the installed parent')
    ap.add_argument('output', type=Path, help='New WSL-native path for the signed image')
    args = ap.parse_args()
    part = args.partition
    dest = args.output.resolve()
    if dest.exists() or dest.is_relative_to('/mnt') or not dest.parent.is_dir():
        ap.error('Choose a new file inside an existing native output directory')
    if digest(args.parent) != PARENT[part] or digest(args.erofs) != args.erofs_sha256:
        raise ValueError('Input partition hash mismatch')
    with args.erofs.open('rb') as f:
        f.seek(1024)
        if f.read(4) != bytes.fromhex('e2e1f5e0'):
            raise ValueError('Expected raw EROFS')
    with zipfile.ZipFile(args.target_files) as tf:
        misc = dict(l.split('=', 1) for l in tf.read('META/misc_info.txt').decode().splitlines() if '=' in l)
    top = Path(__file__).resolve().parents[4]
    host = top / 'out-sheng-pixel-final-20261205-r2/host/linux-x86/bin'
    env = dict(os.environ, PATH=f'{host}:' + os.environ['PATH'])
    def av(*command):
        return subprocess.check_output([sys.executable, top/'external/avb/avbtool.py', *map(str, command)],
                                       text=True, cwd=top, env=env)
    old = av('info_image', '--image', args.parent.resolve())
    recipe = shlex.split(misc[f'avb_{part}_add_hashtree_footer_args'])
    size = args.parent.stat().st_size
    fs_bytes = args.erofs.stat().st_size
    while True:
        limit = int(av('add_hashtree_footer', '--partition_size', size, '--calc_max_image_size', *recipe))
        if fs_bytes <= limit:
            break
        size += (fs_bytes - limit + (1 << 20) - 1) // (1 << 20) * (1 << 20)
    with tempfile.TemporaryDirectory(prefix=part+'-avb-', dir=dest.parent) as tmp:
        image = Path(tmp)/f'{part}.img'
        shutil.copyfile(args.erofs, image)
        av('add_hashtree_footer', '--image', image, '--partition_name', part, '--partition_size', size,
           '--salt', field(old, 'Salt'), *recipe)
        new = av('info_image', '--image', image)
        for item in ('Algorithm', 'Rollback Index', 'Flags', 'Partition Name', 'Hash Algorithm',
                     'FEC num roots', 'Data Block Size', 'Hash Block Size', 'Salt'):
            # The AVB image header and descriptor both have separate Flags fields.
            if item == 'Flags':
                if re.findall(r'^\s*Flags:\s*(\d+)$',old,re.M) != re.findall(r'^\s*Flags:\s*(\d+)$',new,re.M):
                    raise ValueError('Parent AVB flags changed')
            elif field(old,item) != field(new,item):
                raise ValueError('Parent AVB field changed: '+item)
        if [l.strip() for l in old.splitlines() if l.strip().startswith('Prop:')] != [l.strip() for l in new.splitlines() if l.strip().startswith('Prop:')]:
            raise ValueError('Parent AVB properties changed')
        if field(new,'Original image size') != f'{fs_bytes} bytes' or digest(image, fs_bytes) != args.erofs_sha256:
            raise ValueError('Signed filesystem mismatch')
        av('verify_image', '--image', image)
        checksum = digest(image)
        os.link(image, dest)
        print(json.dumps(dict(partition=part, image=str(dest), sha256=checksum, bytes=size, parent=PARENT[part],
                              erofs_sha256=args.erofs_sha256, verified=True)), flush=True)


if __name__ == '__main__':
    main()
