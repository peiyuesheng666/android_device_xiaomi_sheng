# SPDX-License-Identifier: Apache-2.0
import os,subprocess as sp,sys,tempfile,shutil,hashlib,zipfile,io,csv,re,statistics
from pathlib import Path
D=Path(__file__).resolve().parent
root=D.parents[1]; product=root.parents[2]/'out-sheng-abi32-sched-n34vm25g/target/product/sheng'
config=root/'configs/touch/n81a_nova_thp_config.ini'; old=config.read_bytes(); new=old.replace(b'stylus_up_threshold=175',b'stylus_up_threshold=155'); assert old.count(b'stylus_up_threshold=175')==1
assert (product/'odm/firmware'/config.name).read_bytes()==old
assert (product/'vendor/bin/sheng-touch-report').read_bytes()==(root/'configs/touch/sheng-touch-report').read_bytes()
assert (product/'vendor_ramdisk/lib/modules/nt36532_touch.ko').read_bytes()==(product/'vendor_dlkm/lib/modules/nt36532_touch.ko').read_bytes()
assert hashlib.sha256(new).hexdigest() in (D/'module/guard.sh').read_text()
print('THP binary, ini and both kernel module copies verified. Single key 175 -> 155')
for file in sys.argv[2:]:
 with zipfile.ZipFile(file) as z:
  origin=int(re.search(r'origin_uptime_ms=(\d+)',z.read('summary.txt').decode())[1]); assert b'drops=0' in z.read('nvt.txt');assert b'NODE 1 NVTCapacitivePenM80p' in z.read('nvt.txt')
  app=[a for a in csv.DictReader(io.TextIOWrapper(z.open('events.csv'))) if a['tool']=='2'];frames={};edges=[]
  for line in z.read('nvt.csv').decode().splitlines()[1:]:
   t,n,k,c,v=map(int,line.split(','));assert n!=2
   if n!=1:continue
   frames.setdefault(t,{})[k,c]=v
   if (k,c)==(1,330):edges.append((t,v))
  direct=[(origin+int(a['event_ms']),origin+int(b['event_ms'])) for a,b in zip(app,app[1:]) if (a['action'],b['action'])==('UP','DOWN')]
  rapid=[(a,b) for (a,x),(b,y) in zip(edges,edges[1:]) if x==0 and y==1 and 0<b-a<=20000];assert direct==[(a//1000,b//1000) for a,b in rapid]
  assert all(frames[a][1,320]==0 and frames[a][3,24]==0 and frames[b][1,320]==1 for a,b in rapid)
  print(Path(file).name,'input baseline only, matched rapid releases:',len(rapid),'median us:',statistics.median(b-a for a,b in rapid) if rapid else '-')
shell=os.environ.get('M80_SH','/bin/dash')
print('shell',shell)
assert os.environ['M80_TEST_PRIVATE']=='1'
for mode in ['timeout','manual','switch','pro','mixed','absent','bad_config','no_access','restart_fail','fail_mount','service_exit','busy','label_fail','safe','broken']:
 with tempfile.TemporaryDirectory() as td:
  p=Path(td); z=zipfile.ZipFile(sys.argv[1]);assert z.testzip()==None;z.extractall(p);sp.run(['sha256sum','-c','SHA256SUMS'],cwd=p,check=True,stdout=sp.DEVNULL)
  for f in p.glob('*.sh'):sp.run([shell,'-n',f],check=True)
  ini=p/'test.ini';ini.write_bytes(old if mode!='bad_config' else b'other'); orig=ini.read_bytes();(p/'model').write_text(dict(pro='256',mixed='264',absent='0').get(mode,'8'));(p/'ms').write_text('16');(p/'id').write_text('100')
  # Only emulate Android-specific services, SELinux, sysfs and inotifyd. Real private bind mount.
  guard=(p/'guard.sh').read_text().replace('/odm/firmware/n81a_nova_thp_config.ini',str(ini)).replace('/vendor/bin/sheng-touch-report',str(root/'configs/touch/sheng-touch-report')).replace('/sys/module/nt36532_touch/parameters/sheng_pen_model_mask','model').replace('/sys/module/nt36532_touch/parameters/sheng_m80p_contact_hold_ms','ms')
  (p/'guard.sh').write_text(guard+'''
uname(){ echo 6.18.39-peiyuesheng-sheng-kernel; }
getprop(){ case "$1" in sys.boot_completed) echo 1;; ro.sys.safemode) if [ "$MODE" = safe ]; then echo 1; else echo 0; fi;; ro.product.product.device) echo sheng;; ro.product.product.name) echo custom_sheng;; *) echo running;; esac; }
pidof(){ cat id; }
readlink(){ echo "$exe"; }
chcon(){ [ "$MODE" != label_fail ]; }
setprop(){
 echo "$(m80_digest "$ini")" >> loads
 if [ "$MODE" = restart_fail ] && [ "$(cat id)" = 100 ]; then echo 101 >id;return 1;fi
 echo $(( $(cat id) + 1 )) >id
 if [ "$MODE" != no_access ]; then printf 'r\\na\\n' >reads.log;fi
}
mount(){ [ "$MODE" != fail_mount ] && command mount "$@"; }
inotifyd(){ exec sleep 15; }
sleep(){
 if [ "$1" = 1 ]; then
   case "$MODE" in manual) touch stop;; switch) echo 256 >model;; esac
 else command sleep 0.015; fi
}
''')
  f=p/'trial.sh';s=f.read_text().replace('/data/adb/modules/sheng_m80p_trial',td).replace('/proc/$pid/root$ini','$ini').replace('label(){ ls -Zd "$1" | awk \'{print $1}\'; }','label(){ echo u:object_r:vendor_file:s0; }').replace('[ -d "/proc/$pid" ]','[ "$MODE" != service_exit ]');f.write_text(s)
  action=p/'action.sh';action.write_text(action.read_text().replace('/system/bin:/system/xbin','/usr/bin:/bin').replace('/system/bin/sh',shell).replace('/data/adb/modules/sheng_m80p_trial',td))
  (p/'SHA256SUMS').write_bytes(sp.check_output(['sha256sum','guard.sh','trial.sh','action.sh'],cwd=p))
  if mode=='busy':(p/('trial.'+Path('/proc/sys/kernel/random/boot_id').read_text().strip()+'.lock')).mkdir()
  if mode=='broken':f.write_text('exit 0')
  out=sp.run([shell,action],cwd=p,env=dict(os.environ,MODE=mode),capture_output=True,timeout=10)
  if mode in ['busy','broken']:
   assert out.returncode and b'FAILED' in out.stdout and not (p/'loads').exists(),out
   print('PASS',mode,'refused');continue
  status=(p/'status').read_text().strip();loads=(p/'loads').read_text().splitlines() if (p/'loads').exists() else []
  assert ini.read_bytes()==orig and not os.path.ismount(ini) and not (p/'active').exists(),(mode,status,out)
  if mode in ['timeout','manual','switch','service_exit']:assert status=='RESTORED 175' and b'ACTIVE 155' in out.stdout,(mode,status,out)
  else:assert status.startswith('FAILED') and b'ACTIVE 155' not in out.stdout,(mode,status,out)
  if mode in ['mixed','absent','pro','bad_config','fail_mount','label_fail','safe']:assert not loads
  else:assert loads==[hashlib.sha256(b).hexdigest() for b in [new,old]],(mode,loads)
  print('PASS',mode,status.split()[0])
