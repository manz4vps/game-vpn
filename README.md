# LocalVPN
1 APK: mode Server (SOCKS5 port 1080) atau Client (VpnService -> IP hp server).

## Cara build di GitHub
1. Buat repo baru, upload semua isi folder ini (termasuk folder .github).
2. Tab Actions -> "Build APK" -> tunggu hijau (atau Run workflow manual).
3. Buka run-nya -> Artifacts -> LocalVPN-apk -> download, extract, install app-debug.apk.

## Pakai
- Hp 1: pilih Server -> Start. Catat IP yang tampil.
- Hp 2: pilih Client -> isi IP hp 1 -> Start -> izinkan VPN.
Port tetap 1080. Tanpa enkripsi/auth, cuma buat WiFi lokal sendiri.
Matikan battery optimization untuk app ini di hp 1.
