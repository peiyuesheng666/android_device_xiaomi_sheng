#!/bin/bash
# Usage: replay.sh STOCK_OS3_PAL R2_PAL R2_PRIMARY
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
trap 'rm -f -- "$work"/{stock-pal.so,pal.elf,primary.elf,host.o,probe}; rmdir -- "$work"' EXIT
ln -s "$(realpath "$1")" "$work/stock-pal.so"
ln -s "$(realpath "$2")" "$work/pal.elf"
ln -s "$(realpath "$3")" "$work/primary.elf"
cd "$work"
sha256sum -c <<'INPUTS'
01aa46fc8b3099e1a52730ec7ac3de13e9037f54af8bd371d5ab7db7b3048718  stock-pal.so
7bb2bb3ad88c37ac1b74ce930747f313dd363dcb26cdee9053d626fff44171d7  pal.elf
4a07c2a3a56c002145bcf04dff8485efd39423e5e605bedb47f073281402db5d  primary.elf
INPUTS
# Reuse just the one-pair vector allocator, disabled log mask and no-op import.
cc=(aarch64-linux-gnu-gcc -O2 -Wall -Wextra -Werror -ffunction-sections -fdata-sections)
"${cc[@]}" -Dmain=scene_main -Dmixer_write=scene_mixer_write -c "$here/../scene-command/host.c" -o host.o
"${cc[@]}" -static -Wl,--gc-sections "$here/probe.c" "$here/stock.S" "$here/../scene-command/pal.S" host.o -o probe
qemu-aarch64 ./probe
