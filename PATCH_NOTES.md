## Bahasa Indonesia

### Rilis Final & Optimisasi Lintas-Versi
- **Perbaikan Build & Stabilitas:** Memperbaiki ambiguitas tipe Kotlin pada `StickerContentProvider.kt` serta merapikan seluruh hook dan optimisasi aplikasi.
- **Optimisasi Android 16 & Kesiapan Android 17+:** Menambahkan *16 KB memory page alignment* pada library native Rust (`librust_core.so`), `useLegacyPackaging false`, *Edge-to-Edge* aman (`WindowInsets` untuk status bar, gesture bar, display cutout, & keyboard), dukungan *Predictive Back*, izin storage lama terbatas `maxSdkVersion`, serta bebas kunci orientasi layar untuk split-screen/tablet/foldable.
- **Semua Fitur Utama Aktif:**
  - **Stiker & GIF:** `Foto Stiker` batch, `Video ke GIF` otomatis 1 klik (auto-skip intro gelap), serta `Foto + Suara` (MP3/M4A/AAC/OGG/MP4 → klip `512x512` ≤9,5 detik untuk bahan Sound Sticker WhatsApp).
  - **Meme Studio:** Editor meme bawaan (Simpan PNG, Jadi Stiker, **`+ Suara`**, Share WA).
  - **Hook Ekosistem (`WaHooks.kt`):** Mendukung WhatsApp biasa, WhatsApp Business, share multi-app (Telegram/Discord/Drive), App Shortcuts (tahan lama ikon app), intent *Edit dengan...*, **Backup `.zip`** di dialog **Lihat**, serta hook siap pakai jika WhatsApp kelak membuka API resmi Sound Sticker pihak ketiga.
  - **Updater & Keamanan:** Menggunakan keystore tetap (`DEBUG_KEYSTORE_B64`) agar update langsung menimpa tanpa uninstall ulang, cek update + patch notes otomatis saat buka app (ID/EN), pelaporan bug GitHub, pembersihan memori `onTrimMemory` / `onLowMemory` + Glide, serta proteksi *path traversal* di `StickerContentProvider`.

### Catatan
- Format `.gif` asli tidak mendukung audio; gunakan **Foto + Suara** untuk menyiapkan bahan Sound Sticker bawaan WhatsApp.

---

## English

### Final Release & Forward-Compatibility Optimization
- **Build & Stability Fix:** Resolved Kotlin overload ambiguity in `StickerContentProvider.kt` and finalized all hooks and optimizations.
- **Android 16 Optimization & Android 17+ Readiness:** Added *16 KB memory page alignment* to the native Rust library (`librust_core.so`), `useLegacyPackaging false`, safe *Edge-to-Edge* `WindowInsets` (system bars, display cutout, and IME keyboard), *Predictive Back*, `maxSdkVersion` guards on legacy storage permissions, and no portrait orientation lock for split-screen/tablets/foldables.
- **All Core Features Finalized:**
  - **Stickers & GIFs:** Batch `Foto Stiker`, 1-tap automatic `Video ke GIF` (auto-skips dark intros), and `Foto + Suara` (MP3/M4A/AAC/OGG/MP4 → `512x512` clip ≤9.5s ready for WhatsApp Sound Stickers).
  - **Meme Studio:** Built-in meme editor (Save PNG, Sticker, **`+ Suara`**, Share WA).
  - **Ecosystem Hooks (`WaHooks.kt`):** WhatsApp & WhatsApp Business support, multi-app share (Telegram/Discord/Drive), App Shortcuts (long-press icon), *Edit with...* intent, **Backup `.zip`** in the pack viewer, plus future-ready hooks for official third-party Sound Sticker APIs.
  - **Updater & Hardening:** Fixed signing keystore (`DEBUG_KEYSTORE_B64`) so updates overwrite seamlessly, instant launch update & bilingual patch notes check, GitHub bug reporting, `onTrimMemory` / `onLowMemory` + Glide cleanup, and canonical path validation in `StickerContentProvider`.

### Notes
- Native `.gif` files cannot store audio; use **Foto + Suara** to prepare WhatsApp Sound Sticker clips.
