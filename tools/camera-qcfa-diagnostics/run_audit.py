#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Compile and run a bounded sheng camera diagnostic without changing camera configuration."""
from pathlib import Path
from pixel_runtime import require_pixel_sheng
import argparse,os,subprocess,zipfile,json,hashlib,datetime,tempfile,shutil
ap=argparse.ArgumentParser();ap.add_argument('main',choices=['NativeQcfaCapture','CameraContractAudit','CameraReprocessAudit','CameraReprocessCapture']);ap.add_argument('--report',type=Path,required=True);ap.add_argument('--d8-jar',type=Path,required=True);ap.add_argument('args',nargs='*');a=ap.parse_intermixed_args()
root=Path('/root/sheng-pixelos/android');source=Path(__file__).resolve().parent/(a.main+'.java');build=Path(tempfile.mkdtemp(prefix='sheng-camera-audit-'))
for n in ['classes','dex']:(build/n).mkdir(parents=True,exist_ok=True)
a.report.mkdir(parents=True,exist_ok=True)
jdk=root/'prebuilts/jdk/jdk21/linux-x86/bin';sdk=root/'prebuilts/sdk/current/public/android.jar';env=dict(os.environ,PATH=str(jdk)+':/usr/bin:/bin',LANG='C.UTF-8',LC_ALL='C.UTF-8');trace=[];remote=None;adb=None;serial=os.environ.get('ANDROID_SERIAL','');failed=None
def run(cmd,timeout=30):
 p=subprocess.run([str(x) for x in cmd],capture_output=True,timeout=timeout,env=env,cwd=root);trace.append({'command':[str(x) for x in cmd],'returncode':p.returncode,'stdout':p.stdout.decode(errors='replace'),'stderr':p.stderr.decode(errors='replace')});return p
try:
 assert serial=='ca10ede3','only authorized sheng serial ca10ede3 is permitted'
 assert all(x.isdecimal() for x in a.args),'numeric camera id/dimensions only'
 assert a.d8_jar.is_file(),'provide existing SDK build-tools/lib/d8.jar'
 adb=os.environ['SHENG_ADB_EXE']
 p=run([adb,'-s',serial,'shell','getprop'])
 assert p.returncode==0,'could not read device identity'
 properties=p.stdout.decode(errors='replace')
 p=run([adb,'-s',serial,'shell','printenv','BOOTCLASSPATH'])
 assert p.returncode==0,'could not read runtime framework identity'
 require_pixel_sheng(serial,properties,p.stdout.decode(errors='replace'))
 p=run([jdk/'javac','-cp',sdk,'-d',build/'classes',source]);assert p.returncode==0,p.stderr.decode(errors='replace')
 class_files=sorted((build/'classes').glob('*.class'));assert class_files,'javac produced no class files'
 dex=build/'dex/classes.dex'
 if dex.exists():dex.unlink()
 p=run([jdk/'java','-cp',a.d8_jar,'com.android.tools.r8.D8','--min-api','30','--lib',sdk,'--output',build/'dex',*class_files]);assert p.returncode==0,p.stderr.decode(errors='replace')
 assert dex.is_file(),'d8 produced no classes.dex'
 with zipfile.ZipFile(build/'audit.jar','w') as z:z.write(build/'dex/classes.dex','classes.dex')
 remote='/data/local/tmp/'+build.name+'.jar'
 win=subprocess.check_output(['wslpath','-w',str(build/'audit.jar')],text=True).strip();p=run([adb,'-s',os.environ['ANDROID_SERIAL'],'push',win,remote]);assert p.returncode==0
 assert all(x.isdecimal() for x in a.args),'numeric camera id/dimensions only'
 p=run([adb,'-s',serial,'shell','su','0','env','CLASSPATH='+remote,'app_process','/system/bin',a.main,*a.args],timeout=22)
 (a.report/(a.main+'.txt')).write_bytes(p.stdout+p.stderr);print((p.stdout+p.stderr).decode(errors='replace'));print('returncode',p.returncode)
 assert p.returncode==0,'device audit failed'
 assert b'AUDIT_DONE' in p.stdout and b'AUDIT_TIMEOUT' not in p.stdout+p.stderr,'audit incomplete'
 assert b'CAMERA_ERROR' not in p.stdout,'one or more camera contracts failed'
except BaseException as exc:
 failed=repr(exc)
 raise
finally:
 if remote is not None:
  try:
   cleanup=run([adb,'-s',serial,'shell','rm','-f',remote])
   if cleanup.returncode: print('WARNING: remote cleanup failed',remote)
  except Exception as exc: trace.append({'cleanup_error':repr(exc),'remote':remote})
 shutil.rmtree(build)
 (a.report/(a.main+'-commands.json')).write_text(json.dumps({'time':datetime.datetime.now(datetime.timezone.utc).isoformat(),'source_sha256':hashlib.sha256(source.read_bytes()).hexdigest(),'error':failed,'trace':trace},ensure_ascii=False,indent=2))
