from pathlib import Path
import os,subprocess as sp,sys,tempfile,zipfile
assert os.environ['CAST_PRIVATE']=='yes'
product=Path(sys.argv[2]).resolve()
for mode in ['success','conflict','mount_fail','bad_payload','disable']:
 with tempfile.TemporaryDirectory() as d:
  root=Path(d);m=root/'mod';zipfile.ZipFile(sys.argv[1]).extractall(m)
  targets=[]
  for line in (m/'stock.sha256').read_text().splitlines():
   dest=line.split()[1];t=root/dest[1:];t.parent.mkdir(parents=True,exist_ok=True);t.write_bytes((product/dest[1:]).read_bytes());targets.append(t)
  for name in ['stock.sha256','live.sha256']:
   f=m/name;f.write_text(f.read_text().replace('  /','  '+d+'/'))
  f=m/'post-fs-data.sh';s=f.read_text().replace('payload$dest','payload${dest#'+d+'}').replace('ctx=$(ls -Zd "$dest" | awk \'{print $1}\')','ctx=u:object_r:test:s0').replace('chcon "$ctx"',': "$ctx"')
  if mode=='mount_fail':s=s.replace('    mount -o','    [ -z "$mounted" ] || exit 1\n    mount -o')
  if mode=='disable':(m/'disable').touch()
  if mode=='conflict':targets[-1].write_bytes(b'other')
  if mode=='bad_payload':(m/'payload/product/priv-app/ShengDolby/ShengDolby.apk').write_bytes(b'bad')
  f.write_text(s);before=[p.read_bytes() for p in targets];ret=sp.run([sys.argv[3],f]);log=(m/'mount.log').read_text() if (m/'mount.log').exists() else ''
  assert (ret.returncode==0)==(mode=='success'),(mode,log)
  if mode=='success':
   assert 'MOUNT OK' in log and all(p.read_bytes()!=v for p,v in zip(targets,before))
   for t in targets:sp.run(['umount',t],check=True)
  assert before==[p.read_bytes() for p in targets],(mode,log)
  print('PASS mount',mode)
