#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Extract or audit pinned sheng ARM32 Adreno files without changing their bytes."""

import argparse
import hashlib
import json
from pathlib import Path
import struct
import sys


def digest(path):
    result = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            result.update(chunk)
    return result.hexdigest()


def audit(path, record):
    with path.open("rb") as stream:
        header = stream.read(52)
    if header[:6] != b"\x7fELF\x01\x01" or len(header) < 52:
        raise ValueError(f"Not little-endian ELF32: {path}")
    if struct.unpack_from("<H", header, 18)[0] != 40:
        raise ValueError(f"Not an ARM ELF: {path}")
    if path.stat().st_size != record["size"] or digest(path) != record["sha256"]:
        raise ValueError(f"Stock identity mismatch: {path}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source-root", type=Path,
                        help="Read-only dump root, vendor root, or vendor/lib directory")
    parser.add_argument("--vendor-image", type=Path,
                        help="Optionally verify the exact vendor.img source identity")
    parser.add_argument("--verify", action="store_true",
                        help="Audit checked-in stock inputs instead of extracting")
    args = parser.parse_args()
    base = Path(__file__).resolve().parent
    manifest = json.loads((base / "manifest.json").read_text())
    if args.vendor_image and digest(args.vendor_image) != manifest["source_partition_sha256"]:
        raise ValueError("vendor.img does not match the pinned stock source")
    if args.verify:
        if args.source_root:
            parser.error("--verify and --source-root are mutually exclusive")
        for record in manifest["files"]:
            audit(base / record["path"], record)
        print(json.dumps({"verified": len(manifest["files"]), "bytes_unchanged": True}))
        return
    if not args.source_root:
        parser.error("choose --verify or --source-root")
    # Validate every input and existing destination before performing any writes.
    plans = []
    for record in manifest["files"]:
        source = args.source_root / record["source_path"].lstrip("/")
        if not source.is_file():
            source = args.source_root / record["source_path"].removeprefix("/vendor/")
        if not source.is_file():
            source = args.source_root / record["source_path"].removeprefix("/vendor/lib/")
        audit(source, record)
        target = base / record["path"]
        if target.exists():
            audit(target, record)
        plans.append((source, target))
    for source, target in plans:
        if not target.exists():
            target.parent.mkdir(parents=True, exist_ok=True)
            # Exclusive creation protects unknown local files and concurrent edits.
            with target.open("xb") as output:
                output.write(source.read_bytes())
    print(json.dumps({"extracted_or_verified": len(plans), "bytes_unchanged": True}))


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError) as error:
        print(f"error: {error}", file=sys.stderr)
        sys.exit(1)
