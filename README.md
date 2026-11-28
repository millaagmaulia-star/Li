# rspLive tiktok — Real-Time Audio Mixer & DSP Processor

Aplikasi Android native (Non-Root) **rspLive tiktok** dirancang khusus untuk kebutuhan **Live Karaoke TikTok** menggunakan HP yang sama dengan Soundcard eksternal (**F999 / USB Audio Class**) melalui kabel **USB OTG**.

Mesin audio ditulis dalam **C++17 + Google Oboe** dengan pemrosesan internal **32-bit Floating Point @ 48000 Hz Stereo** untuk menghasilkan kualitas vokal jernih, lebar, bebas clipping, dan berlatensi sangat rendah.

---

## Fitur Utama

- **Dual Audio Input Routing (48kHz 32-bit Float):**
  - **Vokal (USB OTG Input):** Menangkap input dari Soundcard F999 (`TYPE_USB_DEVICE`) dalam mode `LowLatency`.
  - **Musik Karaoke (Internal Capture):** Menangkap audio pemutar musik / YouTube secara internal via `AudioPlaybackCaptureConfiguration` (Android 10+) tanpa menangkap ulang suara aplikasi sendiri (`excludeUid`), lalu dikirim lewat **Lock-Free SPSC Ring Buffer** ke C++.
  - **Master Output Stereo:** Dikirim ke Soundcard F999 menggunakan `USAGE_MEDIA` agar karakter stereo tetap utuh (tidak dipotong sistem menjadi mono).
- **Rantai Efek DSP Real-Time C++:**
  - **Noise Gate:** Memotong desis kipas angin / noise ruangan (Threshold & Release + Hysteresis).
  - **Parametric EQ:** High-Pass Filter (80Hz–110Hz), Mid Presence (3.2kHz), dan High Shelf (8.5kHz).
  - **Compressor & Hard Limiter:** Attack 10ms, Release 80ms, Soft-Knee, dan Hard Limiter Ceiling `-0.5 dB`.
  - **Stereo Widener:** Mid-Side Processing + Haas Effect (delay kanal kanan 14–22ms) agar vokal terdengar lebar.
  - **Reverb:** Algoritma Schroeder/Freeverb ringan untuk ruang vokal.
  - **Sidechain Auto-Ducking:** Menurunkan volume musik otomatis sebesar `-2.5 dB` saat vokal masuk dan kembali normal mulus dalam `250ms`.
- **4 Preset DSP Siap Pakai:**
  1. **Live Pop & Ballad** (Gate -48dB, HPF 90Hz, Comp -18dB 3.5:1, Stereo 135% 14ms, Reverb 18%)
  2. **Power & Rock/Dangdut** (Gate -42dB, HPF 110Hz, Presence +3.5dB, Comp -22dB 5.0:1, Stereo 150% 18ms, Reverb 12%)
  3. **Podcast / Ngobrol** (Gate -45dB, HPF 80Hz, Comp -16dB 3.0:1, Stereo 100% Mono Center, Reverb 0%)
  4. **Karaoke Hall** (Gate -46dB, HPF 100Hz, Comp -20dB 4.0:1, Stereo 175% 22ms, Reverb 28%)
- **Foreground Service Stabil:** Tetap berjalan di latar belakang dengan notifikasi `"rspLive tiktok - Audio Engine Aktif"` saat Anda berpindah ke aplikasi TikTok Live.

---

## Panduan Push ke GitHub & Download APK Otomatis

Repositori ini sudah dilengkapi workflow **GitHub Actions** (`.github/workflows/build-apk.yml`) yang otomatis mem-build APK menggunakan NDK `26.1.10909125` dan CMake `3.22.1`.

### Langkah 1: Buat Repositori Baru di GitHub
1. Login ke akun GitHub Anda (`https://github.com`).
2. Klik tombol **+** di kanan atas → **New repository**.
3. Beri nama repositori (misalnya `rspLive-tiktok`), lalu klik **Create repository** (jangan centang README/gitignore karena file sudah tersedia).

### Langkah 2: Push Proyek dari Komputer / Terminal
Buka terminal di dalam folder root proyek ini, lalu jalankan perintah berikut secara berurutan:

```bash
git init
git add .
git commit -m "Initial commit: rspLive tiktok C++ Oboe DSP Mixer"
git branch -M main
git remote add origin https://github.com/USERNAME_ANDA/rspLive-tiktok.git
git push -u origin main
```

### Langkah 3: Mengunduh File APK dari Tab Actions
1. Buka halaman repositori Anda di GitHub.
2. Klik tab **Actions** di menu bagian atas.
3. Pilih workflow **Build rspLive tiktok APK** yang sedang berjalan atau sudah selesai (centang hijau).
   - *(Opsional)* Anda juga dapat memicu build manual kapan saja dengan menekan tombol **Run workflow**.
4. Scroll ke bawah ke bagian **Artifacts**.
5. Klik **`rspLive-tiktok-APK`** untuk mengunduh file ZIP berisi `app-debug.apk`.
6. Ekstrak file ZIP tersebut di HP atau komputer Anda, lalu install `app-debug.apk` ke HP Android Anda (Android 10 / API 29 ke atas).

---

## Urutan Mencolokkan Kabel OTG & Soundcard (F999 / Semua Soundcard USB)

Agar Android mengenali Soundcard dengan benar, audio tidak bocor (feedback), dan stereo tetap terjaga saat Live TikTok, ikuti urutan pemasangan berikut **secara berurutan**:

1. **Siapkan Soundcard F999 & Mikrofon:**
   - Pastikan baterai Soundcard F999 terisi penuh (atau sambungkan kabel charger ke port `5V/Charging` pada F999).
   - Colokkan **Mic Condenser / Dynamic** ke port `MIC 1` / `Dynamic Mic` pada Soundcard F999.
   - Colokkan **Headset / Earphone Monitoring** ke port `Headset` / `Earphone` pada Soundcard F999.
   - *(Penting)* Matikan efek Echo/Reverb bawaan F999 ke posisi **0 / Minimum** agar pemrosesan DSP sepenuhnya dikerjakan secara presisi oleh **rspLive tiktok** (mencegah suara double-echo).
2. **Hubungkan Kabel OTG ke HP:**
   - Gunakan kabel **USB OTG (Type-C / Lightning-to-OTG sesuai HP Android Anda)** yang mendukung transfer data audio (**bukan** kabel charger biasa).
   - Colokkan ujung OTG ke port USB HP Android, dan colokkan ujung lainnya ke port **`OTG / PC Live`** pada Soundcard F999.
   - Pastikan indikator di bagian atas aplikasi **rspLive tiktok** berubah menjadi hijau: **`USB Soundcard F999 • 48kHz Stereo`**.
3. **Jalankan Engine rspLive tiktok:**
   - Buka aplikasi **rspLive tiktok**.
   - Pilih Preset DSP sesuai karakter lagu (misalnya **Live Pop & Ballad** atau **Power & Rock/Dangdut**).
   - Tekan tombol **`START LIVE ENGINE (BACKGROUND)`**.
   - Izinkan akses **Mikrofon**, **Notifikasi**, dan ketuk **Mulai Sekarang / Start Now** pada popup izin tangkap audio sistem (`MediaProjection`) agar musik YouTube/Karaoke dapat masuk ke mixer.
   - Pastikan notifikasi **`rspLive tiktok - Audio Engine Aktif`** muncul di status bar.
4. **Putar Musik Karaoke & Mulai TikTok Live:**
   - Buka YouTube / aplikasi pemutar karaoke dan putar instrumen lagu (volume HP atur sekitar 70–85%).
   - Atur keseimbangan suara lewat slider `Vocal Gain`, `Karaoke Music`, dan `Master Out` di **rspLive tiktok** sambil memantau melalui earphone yang terpasang di Soundcard F999.
   - Buka aplikasi **TikTok**, masuk ke mode **LIVE**, dan mulai siaran. Audio vokal ber-DSP + musik karaoke akan tetap diproses stabil di latar belakang.

> **Tips Anti-Feedback:** Gunakan earphone/IEM tertutup (bukan speaker eksternal) saat monitoring agar musik tidak masuk kembali ke mikrofon condenser.
