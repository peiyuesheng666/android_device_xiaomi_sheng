#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Rebuild sheng's ODM policy from the final split inputs, never from cached hashes."""
import argparse
import hashlib
from pathlib import Path
import re
import subprocess
import tempfile


def verify(read, secilc):
    def get(part, filename):
        return read(f'{part}/etc/selinux/{filename}')

    def version(filename):
        value = get('vendor', filename).decode().strip()
        if not re.fullmatch(r'[0-9]{6}', value):
            raise ValueError(f'Invalid {filename}: {value}')
        return value

    mapping = version('plat_sepolicy_vers.txt')
    genfs = version('genfs_labels_version.txt')
    inputs, maps = [], []
    for part, prefix in [('system', 'plat'), ('system_ext', 'system_ext'), ('product', 'product')]:
        cil = get(part, prefix + '_sepolicy.cil')
        if part == 'system_ext' and not re.search(
                rb'\(typeattributeset\s+hal_lineage_touch_client\s+\([^)]*\bsheng_touch_app\b', cil):
            raise ValueError('Missing sheng_touch_app membership in touch HAL clients')
        compat = get(part, f'mapping/{mapping}.cil')
        digest = hashlib.sha256(cil + compat).hexdigest().encode()
        name = prefix + '_sepolicy_and_mapping.sha256'
        if get(part, name).strip() != digest or get('odm', 'precompiled_sepolicy.' + name).strip() != digest:
            raise ValueError(f'Stale {part} policy digest')
        inputs.append(cil)
        maps.append(compat)
    # Android 17 system/sepolicy/Android.bp: precompiled_sepolicy_srcs, in order.
    inputs.extend([get('system', f'plat_sepolicy_genfs_{genfs}.cil'),
                   get('vendor', 'plat_pub_versioned.cil'), get('vendor', 'vendor_sepolicy.cil'),
                   get('odm', 'odm_sepolicy.cil'), *maps])
    with tempfile.TemporaryDirectory(prefix='sheng-odm-check-') as tmp:
        files = []
        for index, data in enumerate(inputs):
            path = Path(tmp) / f'{index}.cil'
            path.write_bytes(data)
            files.append(path)
        binary = Path(tmp) / 'policy'
        subprocess.run([secilc, '-m', '-M', 'true', '-G', '-c', '30', *files,
                        '-o', binary, '-f', '/dev/null'], check=True)
        if binary.read_bytes() != get('odm', 'precompiled_sepolicy'):
            raise ValueError('Stale ODM precompiled_sepolicy: rebuild odmimage with the current split policy')
        return hashlib.sha256(binary.read_bytes()).hexdigest()


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('product', type=Path)
    parser.add_argument('secilc', type=Path)
    args = parser.parse_args()
    print(verify(lambda name: (args.product / name).read_bytes(), args.secilc))
