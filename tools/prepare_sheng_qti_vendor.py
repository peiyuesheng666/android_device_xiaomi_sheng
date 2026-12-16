#!/usr/bin/python3
"""Prepare only the bluetooth_qti vendor filesystem and its A-parent AVB proof."""
import os
from pathlib import Path
import re
import shlex
import shutil
import sys
import xml.etree.ElementTree as ET
import zipfile

from package_sheng_spatial_native import A_DIGEST, PARENT, full, j, sha, check, require, command

FILE = '/etc/bluetooth_qti_audio_policy_configuration.xml'
OLD_XML = 'b32c201568fbfd204fa74512f76bf9df98ed97e3f9f1f3c898a2072ce26e84ed'
NEW_XML = 'c3f65f42443fbe9e73644226760307109dbf9c1d8c6e872917236e58a93bcee4'
PREFIX = '7e833eb48934f2025efaad9ca9423e0049045505c1d590febb590ee00ad9e2d2'


def repack(work, parent, xml, expected):
    # The historical builder's input adapter and predecessor checks are specific
    # to an older vendor policy. Bind the same audited EROFS builder to A's XML.
    recipe=check(full.D/'b-audio-erofs.rlrmrZ/assemble.py','0d5f741e52207e787b6a872c08a3ea62a22c4e3d5dfc85370427c67088158eee')
    text=recipe.read_text().replace('from inputs import paths,J,D,I','')
    begin=text.index("        for item in I['parent']['installed_policy'],:")
    end=text.index('        with raw.open',begin)
    text=text[:begin]+"        require(old_hashes == old_xml, 'parent XML identity')\n"+text[end:]
    env={'__file__':str(recipe),'__name__':'erofs_recipe'}
    exec(compile(text,str(recipe),'exec'),env)
    env.update(HERE=work,old_xml={FILE:OLD_XML},paths=lambda _:({FILE:(xml.read_bytes(),str(xml),NEW_XML,0o644,None)},{}),
               J={'merge':{'vendor':{'merge':PREFIX,'signed_image':str(parent)}},'target':{'vendor':{'raw_sha256':expected}}})
    env['main']('vendor')
    return env['mounted']


def main(out):
    t=Path('/tmp/qti-vendor'); t.mkdir(); (t/'tmp').mkdir()
    full.configure(t); os.chdir(t)
    require(os.readlink('/proc/self/ns/mnt')!=os.readlink('/proc/1/ns/mnt') and command('stat','-f','-c','%T',t).strip()=='tmpfs','private tmpfs')
    xml=check(full.ROOT/'device/xiaomi/sheng/configs/audio'/Path(FILE).name,NEW_XML)
    rec=j.load(check(PARENT/'result.json','b36aca1423f3a6179600136b009892ca16e563d406bfd8b98a4836f814c1f628'))
    require(rec['vbmeta_digest']==A_DIGEST and rec['status']=='PASS','parent receipt')
    imgs={n:check(Path(v['path']),v['sha256']) for n,v in rec['target'].items()}
    require(set(imgs)==full.NAMES,'parent partition set')
    with zipfile.ZipFile(check(full.TF,rec['target_files_sha256'])) as tf:
        misc=j.info(tf,'META/misc_info.txt')
    parent=imgs['vendor']; pre=j.av('info_image','--image',parent)
    n=int(re.search(r'Original image size:\s+(\d+)',pre)[1]); salt=re.search(r'Salt:\s+(\w+)',pre)[1]
    pub=t/'child.pub'; j.av('extract_public_key','--key',misc['avb_vbmeta_system_key_path'],'--output',pub)
    require(j.check_chain(imgs,misc,pub,t/'old')==A_DIGEST,'parent chain')
    with parent.open('rb') as source, (t/'vendor.b-prefix').open('xb') as dst:
        for pos in range(0,n,4<<20): dst.write(source.read(min(n-pos,4<<20)))
    mounted=repack(t,parent,xml,rec['target']['vendor']['sha256'])
    candidate=t/'vendor.img'; (t/'vendor.erofs').rename(candidate)
    j.av('add_hashtree_footer','--image',candidate,'--partition_name','vendor','--partition_size',parent.stat().st_size,'--salt',salt,*shlex.split(misc['avb_vendor_add_hashtree_footer_args']))
    require(candidate.stat().st_size==parent.stat().st_size,'vendor partition size')
    j.av('verify_image','--image',candidate)
    with mounted(candidate) as view:
        data=(view/FILE.lstrip('/')).read_bytes(); require(data==xml.read_bytes(),'signed readback')
        module=ET.fromstring(data); require(module.get('name')=='bluetooth_qti','module')
        spatial='a2dp spatial output'; port=module.find(f"mixPorts/mixPort[@name='{spatial}']")
        require(port is not None and port.get('flags')=='AUDIO_OUTPUT_FLAG_SPATIALIZER','spatial mix port')
        sinks=[r.get('sink') for r in module.findall('routes/route') if spatial in r.get('sources','').split(',')]
        require(set(sinks)=={'BT A2DP Out','BT A2DP Headphones'},'A2DP spatial routes')
    imgs['vendor']=candidate; signed=j.sign(imgs,misc,t/'signed',pub)
    require(sha(signed['vbmeta_system'])==rec['target']['vbmeta_system']['sha256'],'parent product delegation')
    dg=j.check_chain(signed,misc,pub,t/'new'); require(dg!=A_DIGEST,'vendor-only AVB change')
    root_info=lambda f:j.av('info_image','--image',f)
    # Only the vendor descriptor in the signed root may change.
    def without_vendor(text):
        parts=re.split(r'(?=^    (?:Hashtree|Hash|Chain Partition) descriptor:)',text,flags=re.M)
        return [p for p in parts if not re.search(r'^\s*Partition Name:\s*vendor\s*$',p,re.M)]
    require(without_vendor(root_info(signed['vbmeta']))==without_vendor(root_info(imgs['vbmeta'])),'root descriptor scope')
    fs=j.load(t/'vendor-filesystem-verification.json'); require(fs['changed_files']=={FILE:NEW_XML},'single XML')
    dest=out/'vendor.img'; require(not dest.exists(),'existing vendor')
    command('cp','--sparse=always',candidate,dest); check(dest,sha(candidate))
    shutil.copyfile(signed['vbmeta'],out/'vbmeta-vendor-only.img')
    check(out/'vbmeta-vendor-only.img',sha(signed['vbmeta']))
    full.record(out/'vendor-filesystem-verification.json',fs)
    full.record(out/'vendor.json',dict(status='PASS',source_avb=A_DIGEST,base_vendor=rec['target']['vendor'],xml_sha256=NEW_XML,vendor=str(dest),vendor_bytes=dest.stat().st_size,vendor_sha256=sha(dest),vendor_only_vbmeta_sha256=sha(signed['vbmeta']),vendor_only_avb=dg,spatial_sinks=sinks,filesystem=fs,production_product='await unified APK'))
    print('VERIFIED',dest,dg,flush=True)

if __name__=='__main__':
    main(Path(sys.argv[1]).resolve(strict=True))
