from pathlib import Path
import subprocess,os,signal,time,json,shutil,datetime
r=Path(os.environ['SHENG_REPORTS'])/Path('battery-vk-febc7ff')
scripts=Path(__file__).resolve().parent
root=Path('/root/sheng-pixelos/android')
log=r/'full-build-session.log'
assert not log.exists(), 'Preserve existing log'
assert not any(x.strip() in ('soong_build','soong_ui','ninja','ckati') for x in subprocess.check_output(['ps','-eo','comm='],text=True).splitlines())
record={'command':['unshare','--mount','--propagation','private','bash',str(scripts/'build.sh')], 'started':datetime.datetime.now(datetime.timezone.utc).isoformat()}
with log.open('w') as f:
 p=subprocess.Popen(record['command'],cwd=root,stdout=f,stderr=subprocess.STDOUT,start_new_session=True)
 record.update(pid=p.pid,pid_starttime=Path(f'/proc/{p.pid}/stat').read_text().split()[21])
 while p.poll() is None:
  free=shutil.disk_usage('/mnt/c').free
  record.update(c_free_bytes=free,updated=datetime.datetime.now(datetime.timezone.utc).isoformat())
  if free<10*1024**3:
   cg=Path('/sys/fs/cgroup/sheng-abi32-sched-n34vm25g')
   members=(cg/'cgroup.procs').read_text().split() if cg.exists() else []
   if str(p.pid) in members: (cg/'cgroup.freeze').write_text('1')
   else: os.killpg(p.pid,signal.SIGSTOP)
   extra=[]
   for group in Path('/sys/fs/cgroup').glob('sheng618-*'):
    if (group/'cgroup.freeze').read_text().strip()=='0' and (group/'cgroup.procs').read_text().strip():
     (group/'cgroup.freeze').write_text('1'); extra.append(group)
   record['low_space_frozen']=True
   (r/'full-build-session.json').write_text(json.dumps(record,indent=2))
   while shutil.disk_usage('/mnt/c').free<14*1024**3: time.sleep(5)
   if str(p.pid) in members: (cg/'cgroup.freeze').write_text('0')
   else: os.killpg(p.pid,signal.SIGCONT)
   for group in extra:
    if group.exists(): (group/'cgroup.freeze').write_text('0')
   record['low_space_frozen']=False
  (r/'full-build-session.json').write_text(json.dumps(record,indent=2))
  time.sleep(5)
 record.update(exit_code=p.returncode,finished=datetime.datetime.now(datetime.timezone.utc).isoformat())
 (r/'full-build-session.json').write_text(json.dumps(record,indent=2))
print(json.dumps(record),flush=True)