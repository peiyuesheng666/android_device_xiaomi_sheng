#!/bin/bash
# Sheng HDR v6 incremental framework build. Never edit the platform checkout.
set -eu
src=frameworks/base/core/java/android/view
here=$(dirname "$(realpath "$0")")
out=$(mktemp -d "${HOME}/sheng-pixelos/hdr-test.XXXXXX")
echo "$out"
echo "370faf87adf88102928352381a970d215f50e46fb6326d0f7a009cb2ff956c6e  $src/HdrRenderState.java" | sha256sum -c -
echo "4a9e48f073d24b948e0500a0756d4af0aa4b8e5995052aead7176876d51751ac  $src/ViewRootImpl.java" | sha256sum -c -
for name in HdrRenderState.java ViewRootImpl.java; do
    patch -F0 -o "$out/$name" "$src/$name" < "$here/$name.patch"
done
cp "$here/ShengHdrRelease.java" "$out/"
export OUT_DIR="$out"
python3 - "$1" "$out" <<'PY'
import pathlib, subprocess, sys
graph, out = map(pathlib.Path, sys.argv[1:])
rule, = (b for b in graph.read_text().split('\n\n')
         if 'framework-minus-apex/android_common/javac/framework.jar20' in b
         and 'javac20${' in b)
args = dict(x.lstrip().split(' = ',1) for x in rule.replace('$\n','').splitlines() if ' = ' in x)
subprocess.run(['prebuilts/jdk/jdk21/linux-x86/bin/javac', '-proc:none',
                '-XDskipDuplicateBridges=true', '-XDstringConcat=inline',
                '-XDturbine.noMethodParameters', '-g:source,lines', '-sourcepath', '',
                *args['bootClasspath'].split(), *args['classpath'].split(),
                '-d', str(out/'classes'), *map(str,out.glob('*.java'))], check=True)
PY
sha256sum "$src/HdrRenderState.java" "$src/ViewRootImpl.java"
