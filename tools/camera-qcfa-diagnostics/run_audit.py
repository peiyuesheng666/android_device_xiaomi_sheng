#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Compile and run a bounded sheng camera diagnostic without changing camera configuration."""
from pathlib import Path
import argparse,os,subprocess,zipfile,json,hashlib,datetime
ap=argparse.ArgumentParser();ap.add_argument('main',choices=['CameraContractAudit','CameraReprocessAudit','CameraReprocessCapture']);ap.add_argument('--report',type=Path,required=True);ap.add_argument('args',nargs='*');a=ap.parse_intermixed_args()
root=Path('/root/sheng-pixelos/android');source=Path(__file__).resolve().parent/(a.main+'.java');build=Path('/tmp/sheng-camera-root-audit')/a.main
for n in ['classes','dex']:(build/n).mkdir(parents=True,exist_ok=True)
a.report.mkdir(parents=True,exist_ok=True)
jdk=root/'prebuilts/jdk/jdk21/linux-x86/bin';sdk=root/'prebuilts/sdk/current/public/android.jar';env=dict(os.environ,PATH=str(jdk)+':/usr/bin:/bin',LANG='C.UTF-8',LC_ALL='C.UTF-8');trace=[]
def run(cmd,timeout=30):
 p=subprocess.run([str(x) for x in cmd],capture_output=True,timeout=timeout,env=env);trace.append({'command':[str(x) for x in cmd],'returncode':p.returncode,'stdout':p.stdout.decode(errors='replace'),'stderr':p.stderr.decode(errors='replace')});return p
try:
 p=run([jdk/'javac','-cp',sdk,'-d',build/'classes',source]);assert p.returncode==0,p.stderr.decode(errors='replace')
 class_files=sorted((build/'classes').glob('*.class'));assert class_files,'javac produced no class files'
 dex=build/'dex/classes.dex'
 if dex.exists():dex.unlink()
 p=run([root/'out-sheng-abi32-sched-n34vm25g/host/linux-x86/bin/d8','--lib',sdk,'--output',build/'dex',*class_files]);assert p.returncode==0,p.stderr.decode(errors='replace')
 assert dex.is_file(),'d8 produced no classes.dex'
 with zipfile.ZipFile(build/'audit.jar','w') as z:z.write(build/'dex/classes.dex','classes.dex')
 adb=os.environ['SHENG_ADB_EXE'];remote='/data/local/tmp/sheng-'+a.main
 win=subprocess.check_output(['wslpath','-w',str(build/'audit.jar')],text=True).strip();p=run([adb,'-s',os.environ['ANDROID_SERIAL'],'push',win,remote+'.jar']);assert p.returncode==0
 assert all(x.isdecimal() for x in a.args),'numeric camera id/dimensions only'
 p=run([adb,'-s',os.environ['ANDROID_SERIAL'],'shell','su','-c','CLASSPATH='+remote+'.jar app_process /system/bin '+a.main+' '+' '.join(a.args)],timeout=22)
 (a.report/(a.main+'.txt')).write_bytes(p.stdout+p.stderr);print((p.stdout+p.stderr).decode(errors='replace'));print('returncode',p.returncode)
finally:
 (a.report/(a.main+'-commands.json')).write_text(json.dumps({'time':datetime.datetime.now(datetime.timezone.utc).isoformat(),'source_sha256':hashlib.sha256(source.read_bytes()).hexdigest(),'trace':trace},ensure_ascii=False,indent=2))
