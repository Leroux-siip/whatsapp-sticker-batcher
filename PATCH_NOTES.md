## Bahasa Indonesia
### Yang Baru di Rilis Ini
- **Hook WA Business, App Shortcuts & Backup ZIP:** Export/share kini mendukung WhatsApp Business & app lain (Telegram/Discord/Drive). Tambah App Shortcuts (tahan lama ikon app), terima menu *Edit dengan...*, dan tombol **Backup .zip** di dialog **Lihat**. Optimisasi memori (`onTrimMemory`) & binary Rust lebih ramping.
- **Keystore Tetap & Update Langsung:** Semua build berikutnya memakai tanda tangan tetap agar update bisa langsung menimpa tanpa uninstall (*khusus pindah dari APK lama, uninstall 1x dulu*). Cek update + patch notes kini langsung muncul tiap buka app.
- **Foto/Meme + Suara (Bahan Sound Sticker):** Gabungkan foto statis atau hasil Meme Studio dengan audio MP3/M4A/AAC/OGG atau suara dari video MP4 menjadi klip `512x512` (<=9.5 detik), otomatis tersimpan di Galeri & langsung share ke WhatsApp.
- **Update Langsung di Aplikasi (In-App Updater):** Cek versi terbaru dari GitHub Releases, unduh APK dengan progress bar, lalu langsung update tanpa buka browser.
- **Patch Notes Bilingual (ID / EN):** Info pembaruan tersedia dalam Bahasa Indonesia & Inggris (otomatis tampil sekali setelah update & bisa dibuka lewat tombol **Patch**).
- **Alur Bebas & Lebih Praktis:** Bisa langsung upload foto/video dulu; Nama Paket baru wajib saat kirim ke WhatsApp, dan Deskripsi sekarang opsional.
- **Append-Safe & Lihat Paket:** Tambah stiker tidak menimpa stiker lama. Ketuk **Lihat** atau angka `X/30` untuk cek & hapus stiker satuan.
- **Tombol Langsung Tanpa Menu Berulang:** `Foto Stiker` dan `GIF / Bersuara` (tombol Klip dihapus; pilih GIF Bersuara MP4 <=9.5d ke WA, GIF Bisu `.gif`, atau ganti audio M4A/AAC).
- **Dukungan Link Sosmed & Pinterest:** Format gambar dari Pinterest/AVIF dinormalisasi otomatis ke PNG. Link teks dari IG/TikTok/Pinterest/FB menyediakan tombol **Buka Link** & **Salin Link**.
- **Lapor Bug ke GitHub:** Tombol **Lapor** di header + deteksi crash otomatis untuk mengirim laporan langsung ke GitHub Issues.

---

## English
### What's New in This Release
- **WA Business Hooks, App Shortcuts & ZIP Backup:** Export/share now supports WhatsApp Business and other apps (Telegram/Discord/Drive). Added App Shortcuts (long-press icon), *Edit with...* intent handling, and **Backup .zip** in the pack viewer. Added `onTrimMemory` cleanup & leaner Rust release builds.
- **Consistent Signing & Instant Update Notes:** All future builds share a fixed keystore so updates overwrite smoothly without uninstalling (*one-time reinstall required from older randomly-signed builds*). Update & patch notes now appear right on app launch.
- **Photo/Meme + Sound (Sound Sticker Clip):** Combine any static photo or Meme Studio canvas with MP3/M4A/AAC/OGG audio or sound extracted from an MP4 video into a `512x512` clip (<=9.5s), auto-saved to Gallery and shared directly to WhatsApp.
- **In-App Updater:** Check the latest version from GitHub Releases, download the APK with a progress bar, and launch the Android installer directly.
- **Bilingual Patch Notes (ID / EN):** Release notes are available in Indonesian and English (shown once after updating and anytime via the **Patch** button).
- **Upload-First Workflow:** Pick photos or videos first; Pack Name is only required when exporting to WhatsApp, and Description is now optional.
- **Append-Safe Packs & Viewer:** Adding new stickers keeps existing ones. Tap **Lihat** or the `X/30` counter to preview and delete individual stickers.
- **Direct Action Buttons:** Separate shortcuts for `Foto Stiker`, `Video ke GIF`, and `Klip Bersuara` (auto-trim <=9.5s & share to WA; long-press to replace audio with M4A/AAC).
- **Better Social & Pinterest Support:** Incoming images (including Pinterest/AVIF) are normalized to PNG. Shared social links provide **Open Link** & **Copy Link** actions.
- **GitHub Bug Reporting:** Built-in **Lapor** button plus automatic crash capture that opens a pre-filled GitHub Issue.
