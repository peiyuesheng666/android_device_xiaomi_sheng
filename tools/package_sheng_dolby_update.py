#!/usr/bin/python3
"""Package an APK and its product privapp allowlist on the attested native sheng A base."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import shlex
import struct
import subprocess
import sys
import xml.etree.ElementTree as ET

import package_sheng_spatial_native as ota
from full import check, command, j, require

PACKAGE = 'org.lineageos.sheng.dolby'
XML = '/etc/permissions/privapp-permissions-' + PACKAGE + '.xml'
BLOCK = 4096
SIGNER = 'c8a2e9bccf597c2fb6dc66bee293fc13f2fc47ec77bc6b2b0d52c11f51192ab8'


def debug(image, query):
    return subprocess.check_output([j.HOST/'debugfs', '-R', query, image])


def digest(data):
    return hashlib.sha256(data).hexdigest()


def grants(data):
    root = ET.fromstring(data)
    require(root.tag == 'permissions' and len(root) == 1, 'allowlist root')
    node = root[0]
    require(node.tag == 'privapp-permissions' and node.attrib == {'package': PACKAGE}, 'allowlist package')
    require(all(p.tag == 'permission' and set(p.attrib) == {'name'} for p in node), 'allowlist entries')
    return {p.attrib['name'] for p in node}


def inspect_apk(file):
    sig = command(j.HOST/'apksigner', 'verify', '--verbose', '--print-certs', file)
    require(re.findall(r'certificate SHA-256 digest: (\w+)', sig) == [SIGNER], 'APK signer')
    command(j.HOST/'zipalign', '-c', '4', file)
    text = command(j.HOST/'aapt2', 'dump', 'permissions', file)
    require(re.search(r"^package: " + re.escape(PACKAGE) + r"$", text, re.M), 'APK package name')
    return set(re.findall(r"uses-permission[^:]*: name='([^']+)'", text))


def patch_product(src, dst, misc, work, report, args):
    inputs = {ota.APP: (args.apk, args.apk_sha256), XML: (args.xml, args.xml_sha256)}
    footer = j.av('info_image', '--image', src)
    size = int(re.search(r'Original image size:\s+(\d+)', footer)[1])
    stats = debug(src, 'stats').decode()
    require(re.search(r'Block size:\s+4096\b', stats) and 'metadata_csum' not in stats, 'supported ext4 geometry')
    edits = {}; files = {}; before = {}; after = {}
    for path, (source, expected) in inputs.items():
        new = check(source, expected).read_bytes(); old = debug(src, 'cat '+path)
        before[path], after[path] = old, new
        st = debug(src, 'stat '+path).decode()
        require('Links: 1 ' in st and 'Type: regular' in st and 'security.selinux' in st, path+' inode')
        blocks = list(map(int, debug(src, 'blocks '+path).split()))
        require(len(set(blocks)) == len(blocks) == (len(old)+BLOCK-1)//BLOCK == (len(new)+BLOCK-1)//BLOCK, path+' must fit existing extents')
        for i, block in enumerate(blocks):
            pos = block*BLOCK
            require(pos not in edits and pos+BLOCK<=size, 'data extent')
            start = i*BLOCK
            prior = old[start:start+BLOCK]; replacement = new[start:start+BLOCK]
            length = max(len(prior), len(replacement))
            edits[pos] = (prior, replacement.ljust(length,b'\0'))
        if len(old) != len(new):
            loc = re.search(rb'located at block (\d+), offset (0x\w+)', debug(src,'imap '+path))
            # ext4 i_size_lo, on this non-metadata_csum parent. No timestamp or allocation change.
            pos = int(loc[1])*BLOCK + int(loc[2],16) + 4
            edits[pos] = (struct.pack('<I',len(old)), struct.pack('<I',len(new)))
        files['/product'+path] = dict(before=digest(old), after=digest(new), bytes=len(new), source=str(source))
    require(all(before[p]!=after[p] for p in inputs), 'expected both submitted files to change')
    with src.open('rb') as parent, dst.open('xb') as target:
        for pos in range(0,size,8<<20):
            chunk = parent.read(min(size-pos,8<<20)); require(len(chunk)==min(size-pos,8<<20),'short product')
            target.write(chunk)
    with dst.open('r+b') as target:
        for pos,(old,new) in sorted(edits.items()):
            target.seek(pos); require(target.read(len(old))==old,'parent extent contents')
            target.seek(pos); target.write(new)
    salt = re.search(r'Salt:\s+([0-9a-f]+)',footer)[1]
    j.av('add_hashtree_footer','--image',dst,'--partition_name','product','--partition_size',src.stat().st_size,'--salt',salt,*shlex.split(misc['avb_product_add_hashtree_footer_args']))
    mask=lambda s: re.sub(r'Root Digest:\s+\w+', 'Root Digest: <computed>',s)
    require(mask(j.av('info_image','--image',dst))==mask(footer), 'retained AVB footer parameters')
    j.av('verify_image','--image',dst); command(j.HOST/'e2fsck','-fn',dst)
    changed=[]
    with src.open('rb') as parent, dst.open('rb') as target:
        for pos in range(0,size,8<<20):
            base=parent.read(min(size-pos,8<<20)); candidate=target.read(len(base)); expected=bytearray(base)
            for offset,(_,data) in edits.items():
                index=offset-pos
                if 0<=index<len(base): expected[index:index+len(data)]=data
            require(candidate==expected,'unexpected filesystem bytes at '+str(pos))
            if base!=candidate:
                changed.extend((pos+i)//BLOCK for i in range(0,len(base),BLOCK) if base[i:i+BLOCK]!=candidate[i:i+BLOCK])
    for path in inputs:
        require(debug(dst,'cat '+path)==after[path], 'signed product readback '+path)
        normalize=lambda s: re.sub(rb'( Size: )\d+',rb'\1<size>',s,count=1)
        require(normalize(debug(src,'stat '+path))==normalize(debug(dst,'stat '+path)),path+' metadata')
    permissions=[]; white=[]
    for tag, bundle in [('parent',before),('target',after)]:
        apk=work/(tag+'-readback.apk'); apk.write_bytes(bundle[ota.APP])
        permissions.append(inspect_apk(apk)); white.append(grants(bundle[XML]))
        if tag=='target' and args.version_code is not None:
            badging=command(j.HOST/'aapt2','dump','badging',apk)
            actual=re.search(r"^package: .*?versionCode='(\d+)'",badging,re.M)
            require(actual and int(actual[1])==args.version_code,'target versionCode')
            report['version_code']=args.version_code
        require(white[-1]<=permissions[-1], tag+' allowlist versus APK manifest')
    report.update(files=files, filesystem_bytes_compared=size, changed_ext4_blocks=changed,
                  added_permissions=sorted(permissions[1]-permissions[0]), removed_permissions=sorted(permissions[0]-permissions[1]),
                  grants_added=sorted(white[1]-white[0]), grants_removed=sorted(white[0]-white[1]), apk_signer=SIGNER)


def run():
    parser=argparse.ArgumentParser(description=__doc__)
    for name in ('apk','xml'):
        parser.add_argument('--'+name, type=Path)
        parser.add_argument('--'+name+'-sha256')
    parser.add_argument('--version-code',type=int,help='Expected Android versionCode in the submitted APK')
    parser.add_argument('--out',type=Path,required=True,help='New output directory under /mnt/c')
    parser.add_argument('--also-full',action='store_true',help='After the verified incremental OTA, generate and replay the complete OTA')
    parser.add_argument('--image', action='append', nargs=3, metavar=('PARTITION','RAW_AVB_IMAGE','SHA256'),
                        help='Use an already filesystem-audited target image. Repeat for each changed partition. All siblings come from attested A.')
    args=parser.parse_args(); out=args.out.resolve(); require(out.is_relative_to('/mnt/c'),'C output path')
    supplied=(args.apk,args.apk_sha256,args.xml,args.xml_sha256)
    if any(supplied) and not all(supplied) or not args.image and not all(supplied):
        parser.error('Provide both APK/XML inputs and digests, or fully prepared images')
    if args.version_code is not None and not all(supplied):
        parser.error('--version-code needs the APK input')
    overrides={}
    for name,path,digest in args.image or []:
        if name in overrides or name not in ('product','vendor','system','system_ext') or not re.fullmatch('[0-9a-f]{64}',digest):
            parser.error('Unsupported or duplicate target partition or invalid SHA-256: '+name)
        overrides[name]=(Path(path).resolve(strict=True),digest)
    if all(supplied) and 'product' in overrides:
        parser.error('Specify one product producer')
    if os.environ.get('SHENG_DOLBY_PRIVATE_RUN')!='1':
        import fcntl
        lock=open('/run/lock/sheng-native-ota.lock','a')
        try:
            fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        except BlockingIOError:
            parser.error('Another sheng package is running; reuse its result or wait until it exits')
        out.mkdir(mode=0o700, parents=False, exist_ok=False)
        script='set -eu; mount -t tmpfs -o size=19G,mode=1777 tmpfs /tmp; mkdir -m 700 /tmp/spatial; export SHENG_DOLBY_PRIVATE_RUN=1 LC_ALL=C.UTF-8; exec "$@"'
        with (out/'build.log').open('xb') as log:
            subprocess.run(['unshare','-m','--propagation','private','bash','-c',script,'--',sys.executable,'-Bu',str(Path(__file__).resolve()),*sys.argv[1:]],stdout=log,stderr=subprocess.STDOUT,check=True)
        return
    if all(supplied):
        args.apk=args.apk.resolve(strict=True); args.xml=args.xml.resolve(strict=True)
    kinds=('incremental','full') if args.also_full else ('incremental',)
    def build(src,dst,misc,work,report):
        patch_product(src,dst,misc,work,report,args)
    ota.main(out,Path('/tmp/spatial'),build if all(supplied) else None,kinds,'sheng-partitions' if overrides else 'sheng-dolby',overrides)

if __name__=='__main__':
    run()
