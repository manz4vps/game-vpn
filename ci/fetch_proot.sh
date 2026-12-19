#!/bin/bash
# Ambil proot + SEMUA library pendukungnya (dependency lib*) dari repo Termux, taruh di jniLibs sebagai lib*.so
set -euo pipefail
BASE=https://packages.termux.dev/apt/termux-main
OUT="$GITHUB_WORKSPACE/app/src/main/jniLibs"
SYSLIBS=" libc.so libm.so libdl.so liblog.so libandroid.so libz.so libstdc++.so "

stripso() { echo "$1" | sed -E 's/\.so\..*/.so/'; }
needed()  { readelf -d "$1" | sed -n 's/.*(NEEDED).*\[\(.*\)\]/\1/p'; }

fetch() {
  local arch=$1 abi=$2
  local W=/tmp/termux/$arch
  rm -rf "$W"; mkdir -p "$W" "$OUT/$abi"
  curl -fsSL "$BASE/dists/stable/main/binary-$arch/Packages" -o "$W/Packages"

  # closure dependency: proot + paket lib* yang dibutuhkan
  python3 - "$W/Packages" proot > "$W/closure.txt" <<'PY'
import sys, re
path, root = sys.argv[1], sys.argv[2]
pk = {}
for block in open(path, encoding="utf-8").read().split("\n\n"):
    f = {}
    for l in block.splitlines():
        if ": " in l and not l.startswith(" "):
            k, v = l.split(": ", 1); f[k] = v
    if "Package" in f: pk[f["Package"]] = f
seen, todo = [], [root]
while todo:
    n = todo.pop()
    if n in seen or n not in pk: continue
    seen.append(n)
    for d in pk[n].get("Depends", "").split(","):
        d = d.split("|")[0].strip()
        d = re.sub(r"\s*\(.*\)", "", d)
        if d.startswith("lib"): todo.append(d)
for n in seen:
    print(n, pk[n]["Filename"])
PY
  echo "== paket untuk $arch =="; cat "$W/closure.txt"

  while read -r name file; do
    curl -fsSL "$BASE/$file" -o "$W/$name.deb"
    mkdir -p "$W/$name"
    ( cd "$W/$name" && ar x "../$name.deb" && tar -xf data.tar.* )
  done < "$W/closure.txt"

  local P L L32
  P=$(find "$W/proot" -path '*/bin/proot' -type f | head -n1)
  L=$(find "$W/proot" -path '*/libexec/proot/loader' -type f | head -n1)
  L32=$(find "$W/proot" -path '*/libexec/proot/loader32' -type f | head -n1 || true)
  [ -n "$P" ] && [ -n "$L" ]
  cp "$P" "$OUT/$abi/libproot.so"
  cp "$L" "$OUT/$abi/libproot-loader.so"
  if [ -n "$L32" ]; then cp "$L32" "$OUT/$abi/libproot-loader32.so"; fi

  # kumpulkan semua .so dari paket dependency
  local DEPS=() so base
  while read -r name file; do
    [ "$name" = proot ] && continue
    while read -r so; do
      base=$(stripso "$(basename "$so")")
      cp "$so" "$OUT/$abi/$base"
      DEPS+=("$base")
    done < <(find "$W/$name" -path '*/usr/lib/*' -name '*.so*' -type f)
  done < "$W/closure.txt"
  echo "== library dependency: ${DEPS[*]} =="

  # soname + rpath
  local f n s
  patchelf --set-rpath '$ORIGIN' "$OUT/$abi/libproot.so"
  for f in "${DEPS[@]}"; do
    patchelf --set-soname "$f" "$OUT/$abi/$f"
    patchelf --set-rpath '$ORIGIN' "$OUT/$abi/$f"
  done
  # NEEDED libX.so.N -> libX.so
  for f in libproot.so "${DEPS[@]}"; do
    for n in $(needed "$OUT/$abi/$f"); do
      s=$(stripso "$n")
      if [ "$s" != "$n" ] && [ -f "$OUT/$abi/$s" ]; then
        patchelf --replace-needed "$n" "$s" "$OUT/$abi/$f"
      fi
    done
  done

  # cek: semua NEEDED harus ada
  local MISSING=0
  for f in libproot.so "${DEPS[@]}"; do
    echo "-- NEEDED $f:"; needed "$OUT/$abi/$f"
    for n in $(needed "$OUT/$abi/$f"); do
      if [ ! -f "$OUT/$abi/$n" ] && [[ "$SYSLIBS" != *" $n "* ]]; then
        echo "MISSING: $f butuh $n"; MISSING=1
      fi
    done
  done
  ls -l "$OUT/$abi"
  [ "$MISSING" = 0 ] || { echo "ADA LIBRARY YANG KURANG, lihat baris MISSING di atas"; exit 1; }
}

fetch aarch64 arm64-v8a
fetch arm armeabi-v7a
