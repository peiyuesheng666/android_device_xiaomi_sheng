#!/usr/bin/env python3
"""Generate the offline importer input. Never install this XML on the device."""
import hashlib
import sys
import xml.etree.ElementTree as ET
from copy import deepcopy
from pathlib import Path

PORTS = ('headphone', 'bluetooth', 'usb')

def digest(raw): return hashlib.sha256(raw).hexdigest()

def xml(node): return ET.tostring(node,encoding='utf-8')

def make(target_path, donor_path):
    target=target_path.read_bytes(); donor=donor_path.read_bytes()
    assert digest(target)=='d799ae1bf1020ad9c710b30e6af36e401c4abffae7b46df5b04bae88f3392a43'
    assert digest(donor)=='50bc867a689e651809b14672cc13c882f478a54665a61697a4f796fbe3b63cf0'
    sh, k=ET.fromstring(target),ET.fromstring(donor)
    def get(doc,tag,name):return doc.find(f'./{tag}[@name="{name}"]')
    base=get(k,'tuning','super_default').find('data'); additions=[]
    for name,program,new_id in [('super_bass','Bass',9),('super_loudness','Loudness',10)]:
        tune=deepcopy(get(sh,'tuning','headphone')); tune.set('name',name)
        for alias in tune.findall('device_id'):tune.remove(alias)
        for i,port in enumerate(PORTS):tune.insert(i,ET.Element('device_id',id=name,endpoint_port=port))
        dst=tune.find('data'); mode=get(k,'tuning',name).find('data')
        assert [n.tag for n in base]==[n.tag for n in mode]
        for a,b in zip(base,mode):
            if xml(a)==xml(b):continue
            t=dst.find(a.tag); assert t is not None
            if a.tag=='virtual-bass-harmgains':
                old=a.get('value').split(','); new=b.get('value').split(','); short=t.get('value').split(','); size=len(short)
                assert short==old[:size] and old[size:]==new[size:] and size==4
                t.set('value',','.join(new[:size]))
            else:
                assert xml(t).strip()==xml(a).strip(), a.tag
                i=list(dst).index(t);dst.remove(t);dst.insert(i,deepcopy(b))
        profile=deepcopy(get(sh,'profile','Music'));profile.set('id',str(new_id));profile.set('name','Bose_'+program)
        data=profile.find('data'); src=get(k,'profile',program).find('data')
        hp=data.find('endpoint_type[@id="headphone"]'); other=src.find('endpoint_type[@id="headphone"]')
        # Dedicated profiles keep the target's other endpoints. Preserve target-only fields.
        for node in list(hp):
            match=other.find(node.tag);assert match is not None,node.tag
            node.attrib=dict(match.attrib)
        assert {n.tag for n in hp}=={n.tag for n in other}
        for node in data:
            if node.tag=='endpoint_type':continue
            match=src.find(node.tag)
            if match is not None and match.attrib!=node.attrib:
                node.attrib=dict(match.attrib)
        assert {n.tag for n in data}=={n.tag for n in src}
        geq=deepcopy(k.find(f'./preset[@type="geq"][@id="{get(k,"profile",program).get("id")}"]'))
        assert len(geq.findall('.//band_geq'))==20
        geq.set('id',str(new_id))
        additions.extend([geq,profile,tune])
    # Insert profiles and tunings in their original schema sections, preserving every source byte.
    candidate=target
    for tag,marker in [('preset',b'  <profile '),('profile',b'  <tuning ' ),('tuning',b'  <authorized_technologies')]:
        block=b''.join(b'  '+xml(e).strip()+b'\n' for e in additions if e.tag==tag)
        assert marker in candidate;candidate=candidate.replace(marker,block+marker,1)
    result=ET.fromstring(candidate)
    for elem in sh:
        assert any(xml(elem).strip()==xml(e).strip() for e in result if e.tag==elem.tag)
    return candidate


if __name__ == '__main__':
    target, donor, output = map(Path, sys.argv[1:])
    output.write_bytes(make(target, donor))
