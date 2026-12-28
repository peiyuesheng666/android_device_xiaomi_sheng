#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Unified sheng Pixel full build; SHENG_BUILD_RESUME=1 resumes its own isolated output.
set -euo pipefail
here=$(dirname "$(realpath "$0")")
[[ $# -ge 1 && $# -le 2 ]] || { echo 'Usage: build_full.sh NEW_ABSOLUTE_OUT [--preflight|--graph-only]' >&2; exit 2; }
mode=full
if [[ $# == 2 ]]; then
    case $2 in
        --preflight) mode=preflight ;;
        --graph-only) mode=graph ;;
        *) exit 2 ;;
    esac
fi
exec bash "$here/../interfaces/bluetooth/lhdcv5/build.sh" "$1" "$mode"
