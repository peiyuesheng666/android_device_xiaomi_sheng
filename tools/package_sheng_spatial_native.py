#!/usr/bin/python3
"""Build the pinned sheng Dolby update inside a private C-backed WSL mount namespace."""
import hashlib
import json
import os
from pathlib import Path
import re
import shlex
import shutil
import struct
import subprocess
import sys
import tempfile
import zipfile

BASE = Path('/root/sheng-pixelos/diagnostics/usb3-kbuild.hVvpC4HQ/full-ota')
PARENT = BASE / 'build.mmJC2CyC'
APK = BASE.parent / 'spatial-final/ShengDolby.apk'
APK_SHA = 'ae228b2883808de5ba0fed1b79e4d01abfe9447b9868871f2487302d8e2c47a1'
A_DIGEST = 'c0b79dc2fc04d82e6746b55f7bd30a723c9520d3df885bf3a4ab26803b9f7264'
APP = '/priv-app/ShengDolby/ShengDolby.apk'
sys.path.insert(0, str(BASE))
import full
import verify
import sideload
from full import j, require, command, check, sha


def product(src, dst, misc, work, report):
    # Both signed APKs occupy exactly the same logical blocks in this revision.
    # Write the new bytes to those blocks on a private copy, leaving even the inode intact.
    host = j.HOST
    def debug(image, query):
        return subprocess.check_output([host/'debugfs', '-R', query, image])
    apk = check(APK, APK_SHA).read_bytes()
    original = debug(src, 'cat '+APP)
    require(hashlib.sha256(original).hexdigest() == 'cf5a53a62d1eeb301f32050a5bfa9600750c9046e72d6f78b8c60a0a3eecef8b' and len(original)==len(apk), 'parent APK and geometry')
    before = j.av('info_image','--image',src)
    n = int(re.search(r'Original image size:\s+(\d+)',before)[1])
    salt = re.search(r'Salt:\s+([0-9a-f]+)',before)[1]
    blocks = list(map(int,debug(src,'blocks '+APP).split()))
    require(len(blocks)==(len(apk)+4095)//4096==len(set(blocks)), 'APK extent inventory')
    replacements = dict(zip(blocks,range(0,len(apk),4096)))
    with src.open('rb') as a, dst.open('xb') as b:
        for pos in range(0,n,8<<20):
            data=bytearray(a.read(min(n-pos,8<<20)))
            require(len(data)==min(n-pos,8<<20), 'short parent filesystem')
            for block, offset in replacements.items():
                rel=block*4096-pos
                if 0<=rel<len(data):
                    new=apk[offset:offset+4096]
                    require(data[rel:rel+len(new)]==original[offset:offset+len(new)],'extent mapping')
                    data[rel:rel+len(new)]=new
            b.write(data)
    j.av('add_hashtree_footer','--image',dst,'--partition_size',src.stat().st_size,'--partition_name','product','--salt',salt,*shlex.split(misc['avb_product_add_hashtree_footer_args']))
    after=j.av('info_image','--image',dst)
    norm=lambda s: re.sub(r'Root Digest:\s+\w+', 'Root Digest: <computed>',s)
    require(norm(before)==norm(after) and before!=after, 'product footer parameters')
    j.av('verify_image','--image',dst)
    command(host/'e2fsck','-fn',dst)
    require(debug(dst,'stat '+APP)==debug(src,'stat '+APP), 'APK inode and SELinux metadata')
    readback=debug(dst,'cat '+APP)
    require(readback==apk, 'signed filesystem APK readback')
    # Independent whole-filesystem comparison, including block slack, directories and all metadata.
    changed=[]
    with src.open('rb') as a, dst.open('rb') as b:
        for pos in range(0,n,8<<20):
            x=a.read(min(n-pos,8<<20)); y=b.read(len(x))
            if x==y: continue
            for start in range(0,len(x),4096):
                old=x[start:start+4096]; new=y[start:start+4096]
                if old==new: continue
                block=(pos+start)//4096; offset=replacements[block]; expected=apk[offset:offset+4096]
                require(new==expected+old[len(expected):], 'non-APK filesystem change')
                changed.append(block)
    permissions=[]
    for label, data in [('old', original),('target', readback)]:
        p=work/(label+'.apk'); p.write_bytes(data)
        sig=command(host/'apksigner','verify','--verbose','--print-certs',p)
        require(re.findall(r'certificate SHA-256 digest: (\w+)',sig)==['c8a2e9bccf597c2fb6dc66bee293fc13f2fc47ec77bc6b2b0d52c11f51192ab8'],'APK certificate')
        command(host/'zipalign','-c','4',p)
        permissions.append(command(host/'aapt2','dump','permissions',p))
    require(permissions[0]==permissions[1] and 'org.lineageos.sheng.dolby' in permissions[1],'APK identity and permissions')
    report.update(apk_sha256=APK_SHA, apk_path='/product'+APP, old_apk_sha256=hashlib.sha256(original).hexdigest(), filesystem_bytes_compared=n, changed_ext4_blocks=changed)


def prepare(t,out,tf,rec,report,build_product,overrides):
    old={}
    for name,row in rec['target'].items():
        img=Path(row['path']); old[name]=check(img,row['sha256']); require(img.stat().st_size==row['size'], name+' parent size')
    require(set(old)==full.NAMES and set(tf.read('META/ab_partitions.txt').decode().split())==full.NAMES,'14 partition source')
    misc=j.info(tf,'META/misc_info.txt'); child=t/'child.pub'
    j.av('extract_public_key','--key',misc['avb_vbmeta_system_key_path'],'--output',child)
    require(j.check_chain(old,misc,child,t/'parent-chain')==A_DIGEST,'installed A digest')
    target=dict(old)
    changed=set(overrides or {})
    if overrides:
        require(changed <= {'product','vendor','system','system_ext'}, 'supported target partition')
        report['supplied_images']={}
        for n,(p,digest) in overrides.items():
            target[n]=check(p,digest)
            desc=j.av('info_image','--image',p)
            require(re.findall(r'^\s*Partition Name:\s*(\S+)',desc,re.M)==[n], 'AVB footer identity '+n)
            j.av('verify_image','--image',p)
            report['supplied_images'][n]={'path':str(p),'sha256':digest}
    if build_product is not None:
        require('product' not in changed,'duplicate product producer')
        changed.add('product'); target['product']=t/'product.img'
        build_product(old['product'],target['product'],misc,t,report)
    signed=j.sign(target,misc,t/'signed',child)
    digest=j.check_chain(signed,misc,child,t/'target-chain')
    expected={n:dict(sha256=sha(p),size=p.stat().st_size) if n in changed or n in j.LAYERS else dict(sha256=rec['target'][n]['sha256'],size=rec['target'][n]['size']) for n,p in signed.items()}
    layers={layer for layer,parts in j.LAYERS.items() if changed.intersection(parts)}
    require({n for n in old if expected[n]['sha256']!=rec['target'][n]['sha256']}==changed|layers and digest!=A_DIGEST,'scoped target image differences')
    group=j.info(tf,'META/dynamic_partitions_info.txt')['super_qti_dynamic_partitions_group_size']
    require(sum(expected[n]['size'] for n in full.DYNAMIC)<=int(group),'target super group capacity')
    report.update(parent_digest=A_DIGEST, target_digest=digest, parent=rec['target'],target=expected)
    for name,images,dg in [('source',old,A_DIGEST),('target',signed,digest)]:
        folder=t/name; j.view(folder,images,tf)
        for f in ('kernel_configs.txt','kernel_version.txt'):
            (folder/'META'/f).unlink(missing_ok=True)
        (folder/'META/vbmeta_digest.txt').write_text(dg+'\n')
        care=j.care(folder,images,full.DYNAMIC,t)
        if name=='source' or not overrides:
            require(care==rec['care_map'], name+' care ranges')
        else:
            report['target_care_map']=care
        j.actual_vintf(name,folder,images,False,t,out)
    return expected


def verify_delta(ota,t,tf,rec,expected,cert):
    log=command(j.HOST/'check_ota_package_signature',cert,ota)
    require('Whole package signature VERIFIED' in log and 'Payload signatures VERIFIED' in log,'official delta signatures')
    manifest=verify.schema('system/update_engine/update_metadata.proto','chromeos_update_engine.DeltaArchiveManifest')
    metadata=verify.schema('build/make/tools/releasetools/ota_metadata.proto','build.tools.releasetools.OtaMetadata')
    with zipfile.ZipFile(ota) as z:
        require(len(z.namelist())==len(set(z.namelist())) and z.testzip() is None,'delta ZIP inventory and CRC')
        plain=j.info(z,'META-INF/com/android/metadata'); meta=metadata.FromString(z.read('META-INF/com/android/metadata.pb'))
        parent=rec['verification']['metadata']; props=j.info(z,'payload_properties.txt')
        for k in ('post-build','post-build-incremental','post-security-patch-level','post-timestamp','post-sdk-level','pre-device','ota-type','ota-required-cache'):
            require(plain[k]==parent[k], 'OTA build identity '+k)
        require(plain['pre-build']==plain['post-build'] and plain['pre-build-incremental']==plain['post-build-incremental'],'installed source fingerprint')
        require(meta.type==1 and list(meta.precondition.device)==['sheng'] and not any((meta.wipe,meta.downgrade,meta.spl_downgrade,meta.required_cache)) and props.get('POWERWASH','0')=='0','data-preserving AB delta')
        require(z.read('care_map.pb')==(t/'target/META/care_map.pb').read_bytes(),'delta care map')
        offset,length=verify.location(z,'payload.bin')
        with z.open('payload.bin') as f:
            header=f.read(24); magic,major,mlen,slen=struct.unpack('>4sQQI',header); data=f.read(mlen)
            require(magic==b'CrAU' and major==2 and slen>0,'signed CrAU v2')
            import base64
            h=hashlib.sha256(header+data)
            require(h.digest()==base64.b64decode(props['METADATA_HASH']) and int(props['METADATA_SIZE'])==24+mlen,'metadata properties')
            for block in iter(lambda:f.read(4<<20),b''): h.update(block)
            require(h.digest()==base64.b64decode(props['FILE_HASH']) and int(props['FILE_SIZE'])==length,'payload properties')
        verify.check_offsets(z,meta,plain,24+mlen+slen)
        m=manifest.FromString(data); dp=m.dynamic_partition_metadata
        require(not m.partial_update and m.minor_version>0 and m.signatures_size and dp.snapshot_enabled,'complete virtual A/B incremental')
        require(len(dp.groups)==1 and dp.groups[0].name=='qti_dynamic_partitions' and set(dp.groups[0].partition_names)==full.DYNAMIC and dp.groups[0].size==int(j.info(tf,'META/dynamic_partitions_info.txt')['super_qti_dynamic_partitions_group_size']), 'dynamic group')
        require(len(m.partitions)==14 and {p.partition_name for p in m.partitions}==full.NAMES,'complete partition list')
        config=j.info(tf,'META/postinstall_config.txt')
        replay=t/'delta-replay'; replay.mkdir(); rows={}
        for p in m.partitions:
            n=p.partition_name
            for image,ref in [(p.old_partition_info,rec['target'][n]),(p.new_partition_info,expected[n])]:
                require((image.hash.hex(),image.size)==(ref['sha256'],ref['size']),n+' delta hash/size')
            require((p.run_postinstall,p.postinstall_path,p.filesystem_type,p.postinstall_optional)==(config.get('RUN_POSTINSTALL_'+n)=='true',config.get('POSTINSTALL_PATH_'+n,''),config.get('FILESYSTEM_TYPE_'+n,''),config.get('POSTINSTALL_OPTIONAL_'+n)=='true'), n+' postinstall')
            command(j.HOST/'ota_extractor','--payload='+str(ota),'--payload_offset='+str(offset),'--input_dir='+str(t/'source/IMAGES'),'--output_dir='+str(replay),'--partitions='+n,'--single_thread')
            img=replay/(n+'.img'); check(img,expected[n]['sha256']); require(img.stat().st_size==expected[n]['size'],n+' replay size'); img.unlink()
            rows[n]=len(p.operations)
    return dict(metadata=plain,partial_update=False,minor_version=m.minor_version,snapshot_enabled=True,replayed_operations=rows)


def main(out,t,build_product=product,kinds=('incremental','full'),prefix='sheng-spatial',overrides=None):
    require(subprocess.check_output(['stat','-f','-c','%T',t]).strip()==b'tmpfs' and os.readlink('/proc/self/ns/mnt')!=os.readlink('/proc/1/ns/mnt'),'private tmpfs')
    required_space=(4<<30) if 'full' in kinds else (256<<20)
    require(shutil.disk_usage('/mnt/c').free>required_space,'C space for output and reserve')
    (t/'tmp').mkdir(); full.configure(t); os.chdir(t); os.environ.update(TMPDIR=str(t/'tmp'),TMP=str(t/'tmp'),TEMP=str(t/'tmp')); tempfile.tempdir=str(t/'tmp')
    rec=j.load(check(PARENT/'result.json','b36aca1423f3a6179600136b009892ca16e563d406bfd8b98a4836f814c1f628'))
    require(rec['status']=='PASS' and rec['vbmeta_digest']==A_DIGEST,'pinned parent')
    check(Path(rec['ota']),rec['ota_sha256']); check(full.TF,rec['target_files_sha256']); report={'parent_ota_sha256':rec['ota_sha256']}
    with zipfile.ZipFile(full.TF) as tf:
        cert,pub,identity=j.cert_checks(tf,t); require(identity==rec['cert_der_sha256'],'OTA signer')
        expected=prepare(t,out,tf,rec,report,build_product,overrides)
        full.record(out/'images.json',report)
        ref=j.load(check(BASE/'r2-verification.json','e3240b025b8b61c5c4512de2df379e03f97501e93ef48215895cc48d244c9f1b'))
        for kind in kinds:
            dest=out/(prefix+'-'+kind+'.zip'); require(not dest.exists(), 'existing output '+str(dest))
            pending=out/(dest.name+'.pending'); require(not pending.exists(),'unfinished output '+str(pending))
            args=[j.HOST/'ota_from_target_files','-v','-p',j.HOST.parent,'-k',j.KEY,'--max_threads=1']
            if kind=='incremental': args+=['-i',t/'source']
            args += [t/'target',pending]; print('PACKAGER',list(map(str,args)),flush=True)
            with (out/(kind+'-packager.log')).open('wb') as log: subprocess.run(args,cwd=t,stdout=log,stderr=subprocess.STDOUT,check=True)
            stage=t/kind; stage.mkdir(); care=(t/'target/META/care_map.pb').read_bytes()
            checks=verify_delta(pending,t,tf,rec,expected,cert) if kind=='incremental' else verify.verify(pending,expected,care,cert,pub,ref,j.info(tf,'META/dynamic_partitions_info.txt'),tf,stage,out)
            cms=sideload.check(pending,stage,rec)
            row=dict(verification=checks,recovery_cms=cms,sha256=sha(pending),bytes=pending.stat().st_size,path=str(dest),target_digest=report['target_digest'])
            full.record(out/(kind+'.json'),row); pending.rename(dest)
            print('PUBLISHED',dest,row['sha256'],flush=True)

if __name__=='__main__':
    main(Path(sys.argv[1]).resolve(strict=True),Path(sys.argv[2]).resolve(strict=True))
