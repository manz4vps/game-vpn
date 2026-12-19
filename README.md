# LocalVPN (semua di dalam 1 APK)
- Server (hp 1): proot + Alpine + Dropbear SSH (port 25542) + udpgw (127.0.0.1:7300). Semua dibundel di APK oleh GitHub Actions.
- Client (hp 2): login SSH ke hp 1, VpnService + hev-socks5-tunnel, TCP & UDP lewat tunnel.
- Notif di hp 2: ping + kecepatan download/upload.

## Pakai
1. Hp 1: pilih Server, isi password (bebas, jadi password root SSH), Start. Tunggu log "SSH SIAP".
   Start pertama agak lama (ekstrak rootfs sekali).
2. Hp 2: pilih Client, isi IP hp 1 + password yang sama, Start, izinkan VPN.

## Build
Push ke GitHub -> Actions -> Build APK (pertama sekitar 5-10 menit) -> Artifacts -> LocalVPN-apk.
