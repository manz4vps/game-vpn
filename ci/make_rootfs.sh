#!/bin/bash
# Bikin rootfs Alpine yang sudah berisi dropbear, simpan sebagai asset APK
set -euxo pipefail
ASSETS="$GITHUB_WORKSPACE/app/src/main/assets"
mkdir -p "$ASSETS"

make_rootfs() {
  local arch=$1 qemu=$2 abi=$3
  local dir=/tmp/rootfs-$arch
  sudo rm -rf "$dir"; sudo mkdir -p "$dir"
  local base="https://dl-cdn.alpinelinux.org/alpine/latest-stable/releases/$arch"
  local name
  name=$(curl -fsSL "$base/latest-releases.yaml" | grep -m1 -oE "alpine-minirootfs-[0-9.]+-${arch}\.tar\.gz")
  curl -fsSL "$base/$name" -o "/tmp/$name"
  sudo tar -xzf "/tmp/$name" -C "$dir"
  sudo cp "/usr/bin/$qemu" "$dir/usr/bin/" || true
  sudo cp /etc/resolv.conf "$dir/etc/resolv.conf"
  sudo chroot "$dir" /sbin/apk add --no-cache dropbear
  sudo rm -f "$dir/usr/bin/$qemu"
  sudo rm -rf "$dir"/var/cache/apk/*
  echo "nameserver 8.8.8.8" | sudo tee "$dir/etc/resolv.conf" >/dev/null
  test -x "$dir/usr/sbin/dropbear"
  sudo tar -C "$dir" -czf "$ASSETS/rootfs-$abi.tar.gz" .
  sudo chown "$(id -u):$(id -g)" "$ASSETS/rootfs-$abi.tar.gz"
  ls -lh "$ASSETS"
}

make_rootfs aarch64 qemu-aarch64-static arm64-v8a
make_rootfs armv7 qemu-arm-static armeabi-v7a
