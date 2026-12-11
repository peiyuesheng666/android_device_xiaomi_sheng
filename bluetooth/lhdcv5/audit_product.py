#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Read-only gate for the sheng LHDC vendor ABI in a staged product."""
import argparse, hashlib, json, subprocess
from pathlib import Path
p=argparse.ArgumentParser()
p.add_argument("product",type=Path)
p.add_argument("--readelf",required=True,type=Path)
p.add_argument("--candidate-manifest",type=Path,help="Check staged files against the reviewed ABI candidate hashes")
a=p.parse_args()
lib=a.product/"vendor/lib64/libsheng_qti_btaudio_v1.so"
checks=[]
def check(name,ok,detail):
 checks.append(dict(name=name,ok=bool(ok),detail=detail))
def readelf(path,*args):
 return subprocess.check_output([str(a.readelf),*args,str(path)],text=True)
check("device_private_abi_installed",lib.is_file(),str(lib))
if lib.is_file():
 symbols=readelf(lib,"--dyn-syms","--wide")
 for token in ("LhdcCapabilities","LhdcConfiguration"):
  check("full_"+token,token in symbols,"Required full stock LHDC wire ABI")
 check("private_soname","[libsheng_qti_btaudio_v1.so]" in readelf(lib,"-d"),"Private name avoids platform interface interposition")
for relative in ("btaudio_offload_if.so","hw/android.hardware.bluetooth.audio-impl-qti.so",
                 "hw/audio.bluetooth_qti.default.so","libbluetooth_audio_session_aidl_qti.so"):
 f=a.product/"vendor/lib64"/relative
 if not f.is_file():
  check(relative,False,"Missing vendor consumer"); continue
 dynamic=readelf(f,"-d")
 check(relative,"[libsheng_qti_btaudio_v1.so]" in dynamic and
       "[vendor.qti.hardware.bluetooth.audio-V1-ndk.so]" not in dynamic,
       {"sha256":hashlib.sha256(f.read_bytes()).hexdigest(),"dynamic":dynamic})
if a.candidate_manifest:
 manifest=json.loads(a.candidate_manifest.read_text())
 for record in manifest["files"]:
  relative=Path(record["output"])
  if relative.is_absolute() or ".." in relative.parts:
   raise ValueError("Candidate output must be product-relative")
  f=a.product/relative
  actual=hashlib.sha256(f.read_bytes()).hexdigest() if f.is_file() else None
  check("candidate_hash:"+str(relative),actual==record["output_sha256"],actual)
result={"scope":"Vendor ABI only; does not prove Bluetooth stack integration, DSP start or audible playback",
        "checks":checks,"ok":all(c["ok"] for c in checks)}
print(json.dumps(result,ensure_ascii=False,indent=2))
raise SystemExit(0 if result["ok"] else 1)
