package com.leroux.wabatcher

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object WaHooks {

    // === 1. Future Hook: Official WhatsApp Sound Sticker & Animated WebP ===
    // Saat WhatsApp membuka API resmi Sound Sticker pihak ketiga,
    // ubah flag ini & sesuaikan nama kolom pada fungsi hook di bawah.
    const val OFFICIAL_SOUND_STICKER_API_OPEN = false
    const val COL_AUDIO_FILE_HOOK = "sticker_audio_file"
    const val COL_AUDIO_DURATION_HOOK = "sticker_audio_ms"

    const val PKG_WA = "com.whatsapp"
    const val PKG_WA_BUSINESS = "com.whatsapp.w4b"
    const val ACTION_QUICK_STICKER = "com.leroux.wabatcher.ACTION_QUICK_STICKER"
    const val ACTION_QUICK_GIF = "com.leroux.wabatcher.ACTION_QUICK_GIF"
    const val ACTION_QUICK_MEME = "com.leroux.wabatcher.ACTION_QUICK_MEME"

    fun extraMetadataColumns(): Array<String> =
        if (OFFICIAL_SOUND_STICKER_API_OPEN) arrayOf("sound_sticker_pack") else emptyArray()

    fun extraMetadataValues(): Array<Any> =
        if (OFFICIAL_SOUND_STICKER_API_OPEN) arrayOf(1) else emptyArray()

    fun isAnimatedPack(ctx: Context, packId: String): Boolean =
        ctx.getSharedPreferences("packs_meta", Context.MODE_PRIVATE)
            .getBoolean("${packId}_animated", false)

    fun setAnimatedPack(ctx: Context, packId: String, animated: Boolean) {
        ctx.getSharedPreferences("packs_meta", Context.MODE_PRIVATE)
            .edit().putBoolean("${packId}_animated", animated).apply()
    }

    // === 2. Hook Multi-Target: WA Biasa, WA Business & App Lain ===
    fun isPackageInstalled(ctx: Context, pkg: String): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ctx.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            ctx.packageManager.getPackageInfo(pkg, 0)
        }
        true
    } catch (_: Exception) {
        false
    }

    fun installedWaTargets(ctx: Context): List<Pair<String, String>> {
        val list = mutableListOf<Pair<String, String>>()
        if (isPackageInstalled(ctx, PKG_WA)) list.add("WhatsApp" to PKG_WA)
        if (isPackageInstalled(ctx, PKG_WA_BUSINESS)) list.add("WhatsApp Business" to PKG_WA_BUSINESS)
        return list
    }

    fun launchPackExport(activity: Activity, packId: String, packName: String) {
        val targets = installedWaTargets(activity)
        fun sendTo(pkg: String?) {
            val i = Intent("com.whatsapp.intent.action.ENABLE_STICKER_PACK").apply {
                putExtra("sticker_pack_id", packId)
                putExtra("sticker_pack_authority", StickerContentProvider.AUTHORITY)
                putExtra("sticker_pack_name", packName)
                if (pkg != null) setPackage(pkg)
            }
            try {
                activity.startActivityForResult(i, 200)
            } catch (_: Exception) {
                Toast.makeText(activity, "WhatsApp tidak dapat membuka paket ini.", Toast.LENGTH_LONG).show()
            }
        }
        when (targets.size) {
            0 -> Toast.makeText(activity, "WhatsApp / WA Business tidak ditemukan.", Toast.LENGTH_LONG).show()
            1 -> sendTo(targets[0].second)
            else -> {
                val names = targets.map { it.first }.toTypedArray()
                AlertDialog.Builder(activity)
                    .setTitle("Kirim Paket ke Mana?")
                    .setItems(names) { _, idx -> sendTo(targets[idx].second) }
                    .show()
            }
        }
    }

    fun shareFileSmart(activity: Activity, file: File, mime: String) {
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
        val targets = installedWaTargets(activity)
        val options = mutableListOf<Pair<String, String?>>()
        targets.forEach { options.add(it.first to it.second) }
        options.add("App Lain (Telegram / Discord / Drive)" to null)

        fun dispatch(pkg: String?) {
            val i = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (pkg != null) setPackage(pkg)
            }
            try {
                if (pkg != null) activity.startActivity(i)
                else activity.startActivity(Intent.createChooser(i, "Kirim file ke..."))
            } catch (_: Exception) {
                i.setPackage(null)
                activity.startActivity(Intent.createChooser(i, "Kirim file ke..."))
            }
        }

        when {
            targets.isEmpty() -> dispatch(null)
            targets.size == 1 && mime != "application/zip" -> dispatch(targets[0].second)
            else -> {
                val labels = options.map { it.first }.toTypedArray()
                AlertDialog.Builder(activity)
                    .setTitle("Bagikan File")
                    .setItems(labels) { _, idx -> dispatch(options[idx].second) }
                    .show()
            }
        }
    }

    // === 3. Hook Backup Paket ke .ZIP (offline sharing / arsip) ===
    fun exportPackAsZip(ctx: Context, packDir: File, packName: String): File? {
        val files = packDir.listFiles()?.filter { it.extension.equals("webp", true) }?.sortedBy { it.name } ?: emptyList()
        if (files.isEmpty()) return null
        val safeName = packName.replace(Regex("""[^a-zA-Z0-9_-]+"""), "_").trim('_').ifEmpty { "sticker_pack" }
        val out = File(ctx.cacheDir, "${safeName}_backup.zip")
        return try {
            ZipOutputStream(FileOutputStream(out)).use { zos ->
                files.forEach { f ->
                    zos.putNextEntry(ZipEntry(f.name))
                    f.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            if (out.exists() && out.length() > 0L) out else null
        } catch (_: Exception) {
            runCatching { out.delete() }
            null
        }
    }

    // === 4. Hook Deteksi Platform Tautan ===
    fun detectSocialPlatform(url: String?): String {
        val u = url?.lowercase() ?: return "Sosmed"
        return when {
            "instagram.com" in u || "instagr.am" in u -> "Instagram"
            "tiktok.com" in u -> "TikTok"
            "pinterest." in u || "pin.it" in u -> "Pinterest"
            "facebook.com" in u || "fb.watch" in u || "fb.com" in u -> "Facebook"
            "x.com" in u || "twitter.com" in u -> "X / Twitter"
            "youtube.com" in u || "youtu.be" in u -> "YouTube"
            "threads.net" in u -> "Threads"
            "reddit.com" in u -> "Reddit"
            else -> "Sosmed / Web"
        }
    }

    // === 5. Hook Keamanan Path ContentProvider ===
    fun safeResolvePackFile(ctx: Context, packId: String, fileName: String): File? {
        if (!packId.matches(Regex("""^paket_(?:[1-9]|10)$"""))) return null
        if (fileName.isBlank() || fileName.contains("..") || fileName.contains("/") || fileName.contains("\\")) return null
        val baseDir = File(ctx.filesDir, "packs/$packId")
        val target = File(baseDir, fileName)
        return try {
            val baseCanon = baseDir.canonicalPath
            val targetCanon = target.canonicalPath
            if (targetCanon.startsWith(baseCanon + File.separator) && target.exists() && target.isFile) target else null
        } catch (_: Exception) {
            null
        }
    }
}
