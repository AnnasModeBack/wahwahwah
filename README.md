# WA Bot Studio v1.0 — Android APK + Node.js Baileys Server (`http://192.168.1.5:3000`)

Paket lengkap **WA Bot Studio v1.0** yang terdiri dari:
1. **Aplikasi Android (`app/`)** — Desain bersih *Unslop Ivory & Emerald* (`#F7F9F8` + `#059669`), ikon SVG vektor tajam, animasi `p.gif` pada halaman Login & Registrasi, isolasi ruang kerja per akun (`usr_...`), editor skrip JS, manajemen sesi (`Restart`, `Stop`, `Hapus Sesi`), dan koneksi otomatis ke **`http://192.168.1.5:3000`**.
2. **Server Backend WhatsApp Baileys (`bot-server/`)** — Server Node.js multi-akun siap pakai di port `3000` dengan pairing code 8 digit nyata dan fitur *Strict Prefix Mode* (`.sc` konversi audio ke stiker WebP 512×512 & `.addsender` tambah pengirim).

## Cara Menjalankan Server Backend (`http://192.168.1.5:3000`)
```bash
cd bot-server
npm install
npm start
```

## Cara Build APK Android v1.0
1. Buka folder root proyek di **Android Studio** atau jalankan GitHub Actions workflow `.github/workflows/build-apk.yml`.
2. Pastikan HP Android terhubung ke jaringan Wi-Fi yang sama dengan server `192.168.1.5:3000` (atau ubah alamat server langsung di kartu **Server Backend Node.js** pada aplikasi).
