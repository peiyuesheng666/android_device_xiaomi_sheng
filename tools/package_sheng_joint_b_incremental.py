#!/usr/bin/env python3
"""Build a sheng incremental OTA from an explicitly attested installed-B parent.

Thin adapter over the audited tools-next backend; uses authenticated R2 and replayed B
images. See --help. It creates a signed OTA only after parent and candidate hashes,
AVB chain, target-files metadata and replay have been checked.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile

BACKEND_DIR = Path('/root/sheng-pixelos/diagnostics/sheng-ota-c-only.L3rMRq/tools-next')
BACKEND_SHA256 = {
    'joint.py': '63d0765781859a5486561e03f2bd326cfdb30e9ea0ed1567a7c3d0a73a9a1021',
    'settings.py': '71f74e12322ba429dc7eec6f87235849826a0fc124c20851e4b8588aa3c2153b',
    'payload_manifest.py': 'fa4d993bf9ef4443485dd399b1b777ebfe2fa043fc077091f1370db05476ca00',
}
RESULT = BACKEND_DIR.parent / 'joint-r2.0P3Gwj/result-03'
AUDIT_SHA = '0df1b4828c1a4288ca2eb6c8433c85706b26bc2fb8f4a4cf9842225fa42012a8'
R2_SHA = 'fd317a228441a44abc0bb434c4ffc01a5694717cd552859d73a1e9494c788826'
LAYERS = ('vbmeta', 'vbmeta_system')


def require(condition, message):
    if not condition:
        raise ValueError(message)


def check(path, expected):
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        for block in iter(lambda: stream.read(4 << 20), b''):
            digest.update(block)
    require(digest.hexdigest() == expected, f'SHA-256 mismatch: {path} (wanted {expected})')
    return path


def backend():
    for name, expected in BACKEND_SHA256.items():
        check(BACKEND_DIR / name, expected)
    sys.dont_write_bytecode = True
    sys.path.insert(0, str(BACKEND_DIR))
    import joint
    return joint


def unzip(archive, entry, path):
    with archive.open(entry) as source, path.open('xb') as dest:
        shutil.copyfileobj(source, dest, 4 << 20)
    return path


def groups(rows):
    require(len(rows) % 4 == 0, 'invalid care map text')
    result = {rows[i]: rows[i:i + 4] for i in range(0, len(rows), 4)}
    require(len(result) * 4 == len(rows), 'duplicate care map partition')
    return result


def parent_metadata(b, tf, ota, receipt, t):
    """Reconstruct only the META entries changed by the historical target recipe."""
    tool = b.HOST / 'care_map_generator'
    tables = []
    for archive, entry in ((tf, 'META/care_map.pb'), (ota, 'care_map.pb')):
        pb = unzip(archive, entry, t / f'care-{len(tables)}.pb')
        text = t / 'care.txt'
        b.cmd(tool, '--parse_proto', pb, text)
        tables.append(groups(text.read_text().splitlines()))
    full, partial = tables
    require(partial == groups(receipt['partial_care_map']), 'joint OTA care map differs from replay receipt')
    require(partial.keys() <= full.keys(), 'unexpected partition in historical care map')
    full.update(partial)  # Existing keys retain the order of the full R2 protobuf.
    rows = [field for row in full.values() for field in row]
    text.write_text('\n'.join(rows) + '\n')
    merged = t / 'b-care.pb'
    b.cmd(tool, text, merged)
    b.cmd(tool, '--parse_proto', merged, text)
    require(text.read_text().splitlines() == rows, 'reconstructed full B care map differs')
    require(tf.read('META/vbmeta_digest.txt').decode().strip() == receipt['parent_digest'], 'R2 AVB digest')
    kernel = receipt['kernel_meta']
    require(kernel['target'] == {'kernel_configs.txt': None, 'kernel_version.txt': None}, 'unknown B kernel META policy')
    for name, expected in kernel['parent'].items():
        require(hashlib.sha256(tf.read('META/' + name)).hexdigest() == expected, 'R2 kernel META ' + name)
    # Independently reproduced by joint.care on the five archived B image footers.
    check(merged, '38f066420a438388fc6f52f1a3ce6eb9ff0eab2f14029fcbb3a0d7c88c00ee21')
    return merged, list(full)


def source_raw(b, tf, receipt, n, t):
    """Get an old raw R2 image for replay, checking raw (not sparse transport) bytes."""
    rec = receipt['source'][n]
    cached = Path(rec['source'])
    raw = t / 'r2-raw' / (n + '.img')
    if cached.is_file() and rec['file_sha256'] == rec['raw_sha256']:
        raw.symlink_to(cached)
    else:
        packed = unzip(tf, 'IMAGES/' + n + '.img', t / ('r2-' + n + '.img'))
        b.raw_image(packed, raw)
    return check(raw, rec['raw_sha256'])


def replay_parent(b, tf, receipt, n, payload, t):
    source_raw(b, tf, receipt, n, t)
    b.cmd(b.HOST / 'ota_extractor', '--payload=' + str(payload), '--partitions=' + n,
          '--input_dir=' + str(t / 'r2-raw'), '--output_dir=' + str(t / 'replayed-b'), '--single_thread')
    return check(t / 'replayed-b' / (n + '.img'), receipt['target'][n]['raw_sha256'])


def b_image(b, tf, receipt, n, payload, t, cached_dir):
    if cached_dir and (cached_dir / (n + '.img')).is_file():
        return cached_dir / (n + '.img')
    if n not in receipt['target']:
        return source_raw(b, tf, receipt, n, t)
    if n in receipt['merge']:
        cached = Path(receipt['merge'][n]['signed_image'])
    elif n == 'product':
        cached = b.AUDIO / 'IMAGES/product.img'
    else:
        cached = b.PEN / 'images' / (n + '.img') if n in b.KERNEL else None
    if cached and cached.is_file():
        return cached
    return replay_parent(b, tf, receipt, n, payload, t)


def stage_raw(path, dest, expected):
    path = path.resolve(strict=True)
    # Loop mount and AVB/payload tools use native WSL paths. Read DrvFS inputs once.
    if path.is_relative_to('/mnt'):
        shutil.copyfile(path, dest)
    else:
        dest.symlink_to(path)
    return check(dest, expected)


def make_view(b, name, tf, images, receipt, care, chain_digest, t, out):
    view = t / name
    b.view(view, images, tf)
    meta = view / 'META'
    shutil.copyfile(care, meta / 'care_map.pb')
    (meta / 'vbmeta_digest.txt').write_text(chain_digest + '\n')
    for filename in receipt['kernel_meta']['target']:
        (meta / filename).unlink()
    b.actual_vintf(name, view, images, False, t, out)
    return view


def avb_policy(b, image):
    # Permit derived hashtree content/offsets only. Compare keys, salt, properties,
    # block sizes, algorithm, FEC policy, rollback, flags and descriptor identities.
    derived = {'Image size', 'Image Size', 'Original image size', 'VBMeta offset', 'Tree Offset',
               'Tree Size', 'FEC offset', 'FEC size', 'Root Digest'}
    lines = b.av('info_image', '--image', image).splitlines()
    require(any(line.strip() == 'Hashtree descriptor:' for line in lines), 'missing AVB hashtree ' + str(image))
    return [line for line in lines if line.strip().partition(':')[0] not in derived]


def prepare_parent(b, args, tf, receipt, payload, care, t, report):
    srcdir = t / 'source-raw'  # joint.package's ota_extractor opens these exact filenames.
    srcdir.mkdir()
    parents = {}
    old = report['parent_sha256']
    for n, expected in old.items():
        path = b_image(b, tf, receipt, n, payload, t, args.parent_dir)
        parents[n] = stage_raw(path, srcdir / (n + '.img'), expected)
    misc = b.info(tf, 'META/misc_info.txt')
    pub = t / 'child.avbpubkey'
    b.av('extract_public_key', '--key', misc['avb_vbmeta_system_key_path'], '--output', pub)
    parent_digest = b.check_chain(parents, misc, pub, t / 'b-chain')
    require(parent_digest == receipt['joint_digest'], 'B AVB digest')
    rebuilt = b.sign(parents, misc, t / 'parent-roundtrip', pub)
    for n in LAYERS:
        check(rebuilt[n], old[n])
    prior = make_view(b, 'source', tf, parents, receipt, care, parent_digest, t, args.out or t)
    return parents, misc, pub, prior


def verify_parent_view(b, tf, receipt, parents, prior, t):
    # Repeat the historical target recipe from these B image footers, starting at R2.
    reference = t / 'reference'
    (reference / 'META').mkdir(parents=True)
    unzip(tf, 'META/care_map.pb', reference / 'META/care_map.pb')
    rows = b.care(reference, parents, set(b.DYNAMIC), t)
    require(rows == receipt['partial_care_map'], 'actual B care ranges differ from joint audit')
    meta = prior / 'META'
    check(meta / 'care_map.pb', b.sha(reference / 'META/care_map.pb'))
    require((meta / 'vbmeta_digest.txt').read_text().strip() == receipt['joint_digest'], 'generated B META digest')
    files = {m.filename[5:] for m in tf.infolist() if m.filename.startswith('META/') and not m.is_dir()}
    expected = files - receipt['kernel_meta']['target'].keys()
    require({str(p.relative_to(meta)) for p in meta.rglob('*') if p.is_file()} == expected, 'B META file set')
    inherited = expected - {'care_map.pb', 'vbmeta_digest.txt'}
    for n in inherited:
        require((meta / n).read_bytes() == tf.read('META/' + n), 'inherited META differs: ' + n)
    return {'images_verified': len(parents), 'inherited_meta_files': len(inherited),
            'vbmeta_roundtrip': list(LAYERS), 'actual_vintf': 'compatible',
            'care_map_sha256_from_footers': b.sha(reference / 'META/care_map.pb')}


def package(b, args, tf, receipt, payload, care, cert, ota_pub, changes, t, report):
    parents, misc, pub, prior = prepare_parent(b, args, tf, receipt, payload, care, t, report)
    old = report['parent_sha256']
    targets = dict(parents)
    new = dict(old)
    for n, (path, sha) in changes.items():
        require(sha != old[n], 'candidate is unchanged: ' + n)
        targets[n] = stage_raw(path, t / ('candidate-' + n + '.img'), sha)
        require(avb_policy(b, targets[n]) == avb_policy(b, parents[n]), 'candidate AVB policy differs: ' + n)
        new[n] = sha
    dyn = b.info(tf, 'META/dynamic_partitions_info.txt')
    total = sum(targets[n].stat().st_size for n in dyn['dynamic_partition_list'].split())
    require(total <= int(dyn['super_qti_dynamic_partitions_group_size']), 'dynamic group capacity')
    signed = b.sign(targets, misc, t / 'signed', pub)
    target_digest = b.check_chain(signed, misc, pub, t / 'target-chain')
    for n in LAYERS:
        new[n] = b.sha(signed[n])
    target = make_view(b, 'target', tf, signed, receipt, care, target_digest, t, args.out)
    b.PARTS = sorted(n for n in old if old[n] != new[n])
    b.DYNAMIC = set(changes)
    ranges = b.care(target, signed, set(changes), t)
    ota, manifest = b.package(t, prior, target, old, new, ranges, cert, ota_pub)
    report.update(target_digest=target_digest, target_sha256=new, manifest=manifest,
                  replayed=b.PARTS, ota_sha256=b.sha(ota))
    pending = args.out / 'incremental.zip.pending'
    shutil.copyfile(ota, pending)
    check(pending, report['ota_sha256']).rename(args.out / 'incremental.zip')


def run(b, args, changes, t, report):
    java = b.ROOT / 'prebuilts/jdk/jdk21/linux-x86'
    os.environ.update(TMPDIR=str(t), TMP=str(t), TEMP=str(t), OUT_DIR=str(t / 'out'),
                      ANDROID_HOST_OUT=str(b.HOST.parent), ANDROID_BUILD_TOP=str(b.ROOT),
                      JAVA_HOME=str(java), JAVA_TOOL_OPTIONS=f'-Djava.io.tmpdir={t} -XX:-UsePerfData',
                      PATH=f'{b.HOST}:{java}/bin:' + os.environ['PATH'])
    tempfile.tempdir = str(t)
    os.chdir(t)
    receipt = json.loads(check(RESULT / 'audit.json', AUDIT_SHA).read_text())
    require(receipt['passed'] and receipt['parent'] == 'r2' and set(receipt['replayed']) == set(receipt['target']),
            'historical R2-to-B replay receipt')
    r2 = {n: v['raw_sha256'] for n, v in receipt['source'].items()}
    changed = {n: v['raw_sha256'] for n, v in receipt['target'].items()}
    report.update(parent_sha256=r2 | changed, parent_digest=receipt['joint_digest'],
                  r2_target_files=str(args.r2), historical_ota_sha256=receipt['ota_sha256'])
    (t / 'r2-raw').mkdir()
    (t / 'replayed-b').mkdir()
    with zipfile.ZipFile(check(args.r2, R2_SHA)) as tf, zipfile.ZipFile(check(RESULT / 'joint.zip', receipt['ota_sha256'])) as ota:
        if args.action == 'build':
            cert, ota_pub, cert_sha = b.cert_checks(tf, t)
        else:
            # The pinned receipt authenticates the historical signer for read-only replay.
            cert = unzip(ota, 'META-INF/com/android/otacert', t / 'joint-cert.pem')
            der = subprocess.check_output(['openssl', 'x509', '-in', cert, '-outform', 'DER'])
            cert_sha = hashlib.sha256(der).hexdigest()
            ota_pub = t / 'joint-public.pem'
            ota_pub.write_text(b.cmd('openssl', 'x509', '-in', cert, '-pubkey', '-noout'))
        require(cert_sha == receipt['ota_cert_der_sha256'], 'joint signer')
        b.cmd(b.HOST / 'check_ota_package_signature', cert, RESULT / 'joint.zip')
        payload = unzip(ota, 'payload.bin', t / 'joint-payload.bin')
        b.cmd(b.HOST / 'delta_generator', '--in_file=' + str(payload), '--public_key=' + str(ota_pub))
        manifest = b.inspect(ota, sorted(changed), r2, changed, t)
        require(json.loads(json.dumps(manifest)) == receipt['manifest'], 'historical payload manifest differs from replay receipt')
        care, names = parent_metadata(b, tf, ota, receipt, t)
        report.update(full_care_partitions=names, full_care_sha256=b.sha(care))
        if args.action == 'probe':
            for n in LAYERS:
                replay_parent(b, tf, receipt, n, payload, t)
            chain = b.av('calculate_vbmeta_digest', '--image', t / 'replayed-b/vbmeta.img', '--hash_algorithm', 'sha256').strip()
            require(chain == receipt['joint_digest'], 'replayed B digest')
            report['replayed'] = list(LAYERS)
            if args.parent_dir:
                require(all((args.parent_dir / (n + '.img')).is_file() for n in r2), 'probe requires a complete parent view')
                parents, _, _, prior = prepare_parent(b, args, tf, receipt, payload, care, t, report)
                for n in LAYERS:
                    require(parents[n].read_bytes() == (t / 'replayed-b' / (n + '.img')).read_bytes(), 'B readback differs: ' + n)
                report['parent_view'] = dict(verify_parent_view(b, tf, receipt, parents, prior, t), path=str(args.parent_dir))
        else:
            package(b, args, tf, receipt, payload, care, cert, ota_pub, changes, t, report)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('action', choices=('probe', 'build'), nargs='?', default='build',
                     help='probe verifies the historical OTA, merges care maps and replays only the two vbmeta images')
    cli.add_argument('--r2', type=Path, help='original R2 target_files.zip, auto-located by default')
    cli.add_argument('--parent-dir', type=Path, help='build: optional B image cache; probe: verify a complete B image view, including AVB and mounted VINTF')
    cli.add_argument('--change', action='append', default=[], metavar='PART=IMAGE@SHA256',
                     help='changed signed raw vendor/odm/product image, repeatable')
    cli.add_argument('--scratch', type=Path, default=Path('/tmp'), help='native WSL scratch directory')
    cli.add_argument('--out', type=Path, help='fresh native directory for build results')
    args = cli.parse_args()
    changes = {}
    for item in args.change:
        name, _, value = item.partition('=')
        path, _, sha = value.rpartition('@')
        require(name in ('vendor', 'odm', 'product') and name not in changes and path and re.fullmatch('[a-fA-F0-9]{64}', sha),
                'invalid or duplicate --change: ' + item)
        changes[name] = (Path(path).resolve(strict=True), sha.lower())
    require((args.action == 'build') == bool(changes), 'build requires --change and probe takes no changes')
    b = backend()
    native = b.ROOT / 'out-sheng-pixel-final-20261205-r2/target/product/sheng/obj/PACKAGING/target_files_intermediates' / b.TF.name
    args.r2 = (args.r2 or (native if native.is_file() else b.TF)).resolve(strict=True)
    if args.parent_dir:
        args.parent_dir = args.parent_dir.resolve(strict=True)
    args.scratch = args.scratch.resolve(strict=True)
    def native_dir(directory):
        require(directory.is_dir() and b.cmd('findmnt', '-n', '-T', directory, '-o', 'FSTYPE').strip() in ('ext4', 'tmpfs'),
                'need native WSL ext4/tmpfs directory: ' + str(directory))
    native_dir(args.scratch)
    if args.action == 'build' or args.parent_dir:
        if os.readlink('/proc/self/ns/mnt') == os.readlink('/proc/1/ns/mnt'):
            os.execvp('unshare', ['unshare', '--mount', '--propagation', 'private', sys.executable, '-B', *sys.argv])
    if args.action == 'build':
        require(args.out is not None, 'build requires --out')
        args.out = args.out.resolve()
        native_dir(args.out.parent)
        args.out.mkdir()
    else:
        require(args.out is None, 'probe writes its report to stdout')
    report = {'action': args.action, 'changes': {n: {'image': str(p), 'sha256': h} for n, (p, h) in changes.items()}}
    try:
        with tempfile.TemporaryDirectory(prefix='sheng-b-', dir=args.scratch) as tmp:
            run(b, args, changes, Path(tmp), report)
        report['passed'] = True
    except Exception as exc:
        report.update(passed=False, error=str(exc))
        raise
    finally:
        text = json.dumps(report, indent=2) + '\n'
        if args.out:
            (args.out / 'audit.json').write_text(text)
        print(text, end='')


if __name__ == '__main__':
    try:
        main()
    except Exception as error:
        sys.exit(str(error))
