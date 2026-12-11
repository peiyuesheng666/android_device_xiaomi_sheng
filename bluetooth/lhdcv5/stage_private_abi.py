#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Stage the existing sheng private-QTI fixups without changing any input."""
import argparse,hashlib,json,shutil,subprocess
from pathlib import Path
p=argparse.ArgumentParser()
p.add_argument("--product",required=True,type=Path)
p.add_argument("--stock-abi",required=True,type=Path)
p.add_argument("--output",required=True,type=Path)
p.add_argument("--readelf",required=True,type=Path)
p.add_argument("--patchelf",default="patchelf")
a=p.parse_args()
old="vendor.qti.hardware.bluetooth.audio-V1-ndk.so"; new="libsheng_qti_btaudio_v1.so"
expected="cb763c8d709d4d885916a158e2b18cac3e63776604757daa95c5e8b0f4901bdf"
consumers=("btaudio_offload_if.so","hw/android.hardware.bluetooth.audio-impl-qti.so",
           "hw/audio.bluetooth_qti.default.so","libbluetooth_audio_session_aidl_qti.so")
def sha(f): return hashlib.sha256(f.read_bytes()).hexdigest()
def cmd(*v): return subprocess.check_output(list(map(str,v)),text=True)
assert sha(a.stock_abi)==expected,"Stock sheng ABI identity mismatch"
inputs=[a.stock_abi]+[a.product/"vendor/lib64"/r for r in consumers]
for f in inputs:
 assert f.is_file(),str(f)
for f in inputs[1:]:
 assert old in cmd(a.patchelf,"--print-needed",f).splitlines(),str(f)+" missing expected dependency"
assert not a.output.exists(),"Refuse to overwrite a candidate"
a.output.mkdir(parents=True)
records=[]
for i,f in enumerate(inputs):
 rel=Path("vendor/lib64")/(new if i==0 else consumers[i-1])
 dst=a.output/rel
 dst.parent.mkdir(parents=True,exist_ok=True)
 shutil.copy2(f,dst)
 if i==0: cmd(a.patchelf,"--set-soname",new,dst)
 else: cmd(a.patchelf,"--replace-needed",old,new,dst)
 records.append({"input":str(f),"input_sha256":sha(f),"output":str(rel),"output_sha256":sha(dst)})
audit=Path(__file__).with_name("audit_product.py")
result=subprocess.run(["python3",str(audit),str(a.output),"--readelf",str(a.readelf)],capture_output=True,text=True)
(a.output/"abi-audit.json").write_text(result.stdout)
(a.output/"candidate.json").write_text(json.dumps({"purpose":"Private ABI candidate only; not a playback fix or releasable package","files":records,"audit_exit":result.returncode},indent=2))
assert result.returncode==0,result.stdout+result.stderr
print(a.output)
