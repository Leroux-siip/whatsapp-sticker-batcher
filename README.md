# WhatsApp Sticker Batcher

Aplikasi Android utilitas stiker, GIF, dan meme yang berjalan lokal/offline (Android 5–16, dioptimalkan *forward-compatible* untuk Android 17+), dibangun dengan Kotlin + Rust (`librust_core.so`) dan GitHub Actions CI/CD.

## Fitur Utama
- **Stiker Batch & Floating Showcase:** Impor banyak gambar sekaligus ke paket stiker WhatsApp (`StickerContentProvider` resmi) dengan pratinjau melayang.
- **Video ke GIF Otomatis:** Konversi video ke `.gif` dalam 1 klik dengan deteksi & *auto-skip* intro gelap/hitam.
- **Foto/Meme + Suara:** Gabungkan foto statis atau hasil Meme Studio dengan audio storage (`MP3`, `M4A`, `AAC`, `OGG`) atau suara video `MP4` menjadi klip `512x512` (≤9,5 detik) siap dipilih di **Buat Stiker** WhatsApp.
- **Meme Studio:** Editor meme bawaan (Simpan PNG, Jadi Stiker, `+ Suara`, Share WA).
- **Hook Ekosistem (`WaHooks.kt`):**
  - Export/share otomatis ke **WhatsApp** & **WhatsApp Business** (+ fallback Telegram, Discord, Drive).
  - **App Shortcuts** (tahan lama ikon aplikasi: Stiker / Ke GIF / Meme).
  - Intent *Edit dengan...* (`ACTION_EDIT`) dan multi-share media dari sosmed.
  - **Backup `.zip`** langsung dari dialog **Lihat** paket.
  - Flag & kolom hook siap pakai apabila WhatsApp kelak membuka API resmi Sound Sticker pihak ketiga.
- **Auto-Update & Laporan Bug:** Cek rilis terbaru + Patch Notes dwibahasa (ID/EN) otomatis saat app dibuka lewat GitHub Releases, plus pelapor crash/bug.

## Kompatibilitas & Optimisasi
- **Target / Min SDK:** `minSdk 21` (Android 5.0) s/d `targetSdk 36` (Android 16) dengan kesiapan *forward-compatible* menuju Android 17+.
- **16 KB Memory Page Alignment:** `rust_core/.cargo/config.toml` menambahkan `-Wl,-z,max-page-size=16384` untuk `aarch64-linux-android` + `useLegacyPackaging false`.
- **Edge-to-Edge & System Bars:** `WindowInsets` otomatis (status bar, gesture bar, display cutout, IME keyboard) tanpa mengunci orientasi layar.
- **Keamanan & Memori:** Validasi *canonical path* di `StickerContentProvider`, pembatasan `maxSdkVersion` pada izin storage lama (`READ_EXTERNAL_STORAGE` 32, `WRITE_EXTERNAL_STORAGE` 28), *Predictive Back*, serta pembersihan memori `onTrimMemory` / `onLowMemory` + Glide.

## Build & Signing (GitHub Actions)
Workflow `.github/workflows/build_apk.yml` membangun APK bertanda tangan konsisten menggunakan GitHub Secret `DEBUG_KEYSTORE_B64`, sehingga pembaruan dapat menimpa instalasi sebelumnya secara mulus. Simpan salinan file `.keystore` di luar repositori publik.

## Catatan
- Format `.gif` asli tidak mendukung track audio; fitur *Sound Sticker* pihak ketiga masih menunggu pembukaan API resmi WhatsApp.
