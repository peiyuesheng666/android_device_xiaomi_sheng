"""Prepare an audio-only overlay for an unpacked sheng R2 Android target-files build."""
import argparse
import hashlib
import json
from pathlib import Path

import tempfile
from zipfile import ZipFile


def sha(data):
    return hashlib.sha256(data).hexdigest()


def prepare(package, parent, output):
    if output.exists():
        raise ValueError('Choose a new output directory')
    with parent.open('rb') as f:
        digest = hashlib.sha256()
        for block in iter(lambda: f.read(4 << 20), b''):
            digest.update(block)
    with ZipFile(package) as kit, ZipFile(parent) as base:
        spec = json.loads(kit.read('manifest.json'))
        if digest.hexdigest() != spec['parent_sha256']:
            raise ValueError('Requires the original sheng PixelOS Android 17 R2 target-files ZIP')
        members = set(base.namelist())
        with tempfile.TemporaryDirectory(dir=output.parent) as tmp:
            root = Path(tmp) / 'overlay'
            root.mkdir()
            for name, row in spec['payload'].items():
                p = Path(name)
                if p.is_absolute() or '..' in p.parts or p.parts[0] not in ('PRODUCT','ODM','VENDOR','META'):
                    raise ValueError(f'Invalid target path {name}')
                prior = sha(base.read(name)) if name in members else None
                if prior != row['old']:
                    raise ValueError(f'Unexpected parent entry {name}')
                data = kit.read('target-files/' + name)
                if sha(data) != row['new']:
                    raise ValueError(f'Payload checksum mismatch: {name}')
                target = root / p
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(data)
            for name, old in spec['omit_from_parent'].items():
                if name not in members or (old and sha(base.read(name)) != old):
                    raise ValueError(f'Unexpected parent build output {name}')
            (root / 'omit-from-parent.txt').write_text('\n'.join(spec['omit_from_parent']) + '\n', encoding='utf-8')
            root.rename(output)


if __name__ == '__main__':
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('audio_zip', type=Path)
    ap.add_argument('r2_target_files', type=Path)
    ap.add_argument('new_overlay_folder', type=Path)
    args = ap.parse_args()
    prepare(args.audio_zip, args.r2_target_files, args.new_overlay_folder)
