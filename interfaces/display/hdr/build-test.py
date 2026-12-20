"""Build only a sheng test jar from the verified Soong inputs, outside the checkout."""
import os, pathlib, shlex, subprocess, sys, zipfile
P = pathlib.Path
out = P(sys.argv[1]).resolve()
assert out.parent == P.home()/'sheng-pixelos' and out.name.startswith('hdr-test.')
assert (out/'classes/android/view/ShengHdrRelease.class').is_file()
build = P(sys.argv[2])
host = build/'host/linux-x86'
src = build/'soong/.intermediates/frameworks/base/framework-minus-apex/android_common'
graph = build/'soong/build.custom_sheng.4.ninja'
jdk = P('prebuilts/jdk/jdk21/linux-x86').resolve()
os.environ.update(OUT_DIR=str(out), JAVA_HOME=str(jdk), PATH=str(jdk/'bin')+':'+os.environ['PATH'])
def run(*cmd):
    subprocess.run(cmd, check=True)

raw = out/'raw.jar'
run('jar', 'cf', raw, '-C', out/'classes', '.')
for rules, dest in [(src/'repackaged-jarjar/repackaging.txt', 'repacked.jar'),
                    ('frameworks/base/framework-jarjar-rules.txt','patched.jar')]:
    run('java', '-DremoveAndroidCompatAnnotations=true', '-jar', host/'framework/jarjar.jar',
        'process', rules, raw, out/dest, '1', '0')
    raw = out/dest
names = {'android/view/'+s+'.class' for s in ('HdrRenderState','ViewRootImpl','ShengHdrRelease')}
with zipfile.ZipFile(src/'jarjar/framework.jar') as orig, zipfile.ZipFile(raw) as patch, \
     zipfile.ZipFile(out/'input.jar','x',zipfile.ZIP_DEFLATED) as merged:
    assert names.issubset(patch.namelist())
    for n in patch.namelist():
        if n.endswith('.class') and n not in names:
            assert patch.read(n) == orig.read(n), n
    for n in orig.namelist():
        if n.endswith('.class') and n not in names:
            merged.writestr(n,orig.read(n))
    for n in sorted(names): merged.writestr(n,patch.read(n))
print('Verified unchanged nested classes',flush=True)
rule, = (b for b in graph.read_text().split('\n\n') if 'framework-minus-apex/android_common/dex/framework.jar:' in b[:240])
args, = (l.split(' = ',1)[1] for l in rule.replace('$\n','').splitlines() if 'd8Flags = ' in l)
dex = out/'dex'
dex.mkdir()
run(host/'bin/d8','-JXmx4096M','-JXX:TieredStopAtLevel=1','-JDcom.android.tools.r8.emitRecordAnnotationsInDex',
    '-JDcom.android.tools.r8.emitPermittedSubclassesAnnotationsInDex', *shlex.split(args),
    '--output',dex,'--no-dex-input-jar',out/'input.jar')
flags = out/'flags.csv'
with flags.open('x') as f:
    f.write((build/'soong/hiddenapi/hiddenapi-flags.csv').read_text())
    f.write('Landroid/view/HdrRenderState;->release:Landroid/view/ShengHdrRelease;,blocked\n')
    for member in ('root:Landroid/view/ViewRootImpl;', 'renderer:Landroid/view/ThreadedRenderer;',
                   'ratio:F','wasHdr:Z','owner:Landroid/view/HdrRenderState;',
                   '<init>(Landroid/view/ViewRootImpl;Landroid/view/HdrRenderState;)V',
                   'defer(IF)Z','active()Z','sample()F','cancel()V','finish()V','run()V',
                   'execute(Ljava/lang/Runnable;)V','syncFrame()Z'):
        f.write('Landroid/view/ShengHdrRelease;->'+member+',blocked\n')
files = sorted(dex.glob('classes*.dex'))
assert files
run(host/'bin/hiddenapi','encode','--api-flags='+str(flags),
    *[a for p in files for a in ('--input-dex='+str(p),'--output-dex='+str(out/p.name))])
with zipfile.ZipFile(src/'hiddenapi/framework.jar') as orig, zipfile.ZipFile(out/'pre.jar','x') as jar:
    for n in orig.namelist():
        if not n.endswith('.dex'): jar.writestr(n,orig.read(n))
    for p in files: jar.write(out/p.name,p.name)
run(host/'bin/zipalign','4',out/'pre.jar',out/'framework.jar')
run(host/'bin/zipalign','-c','4',out/'framework.jar')
run('sha256sum',out/'framework.jar')
