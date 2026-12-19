#!/bin/bash
# Ambil binary proot (+ loader + libtalloc) dari repo paket Termux, taruh di jniLibs sebagai lib*.so
set -euo pipefail
BASE=https://packages.termux.dev/apt/termux-main
OUT="$GITHUB_WORKSPACE/app/src/main/jniLibs"

fetch() {
  local arch=$1 abi=$2
  local W=/tmp/termux/$arch
  mkdir -p "$W" "$OUT/$abi"
  curl -fsSL "$BASE/dists/stable/main/binary-$arch/Packages" -o "$W/Packages"
  for pkg in proot libtalloc; do
    local file
    file=$(python3 - "$pkg" "$W/Packages" <<'PY'
import sys
pkg, path = sys.argv[1], sys.argv[2]
for block in open(path, encoding="utf-8").read().split("\n\n"):
    f = {}
    for l in block.splitlines():
        if ": " in l and not l.startswith(" "):
            k, v = l.split(": ", 1); f[k] = v
    if f.get("Package") == pkg:
        print(f["Filename"]); break
PY
)
    echo "[$arch] $pkg -> $file"
    curl -fsSL "$BASE/$file" -o "$W/$pkg.deb"
    mkdir -p "$W/$pkg"
    ( cd "$W/$pkg" && ar x "../$pkg.deb" && tar -xf data.tar.* )
  done

  local P L L32 T
  P=$(find "$W/proot" -path '*/bin/proot' -type f | head -n1)
  L=$(find "$W/proot" -path '*/libexec/proot/loader' -type f | head -n1)
  L32=$(find "$W/proot" -path '*/libexec/proot/loader32' -type f | head -n1 || true)
  T=$(find "$W/libtalloc" -name 'libtalloc.so*' -type f | head -n1)
  [ -n "$P" ] && [ -n "$L" ] && [ -n "$T" ]

  cp "$P" "$OUT/$abi/libproot.so"
  cp "$L" "$OUT/$abi/libproot-loader.so"
  if [ -n "$L32" ]; then cp "$L32" "$OUT/$abi/libproot-loader32.so"; fi
  cp "$T" "$OUT/$abi/libtalloc.so"

  patchelf --set-soname libtalloc.so "$OUT/$abi/libtalloc.so"
  patchelf --replace-needed libtalloc.so.2 libtalloc.so "$OUT/$abi/libproot.so"
  patchelf --set-rpath '$ORIGIN' "$OUT/$abi/libproot.so"
  echo "== NEEDED libproot.so ($abi) =="
  readelf -d "$OUT/$abi/libproot.so" | grep -E 'NEEDED|RUNPATH|RPATH' || true
  ls -l "$OUT/$abi"
}

fetch aarch64 arm64-v8a
fetch arm armeabi-v7a
