package com.leroux.wabatcher

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.*
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

object UpdateHelper {

    private const val API_LATEST = "https://api.github.com/repos/Leroux-siip/whatsapp-sticker-batcher/releases/latest"
    private const val PREF = "app_update_prefs"
    private const val KEY_LANG = "patch_lang"
    private const val KEY_LAST_VER = "last_seen_version"
    private const val KEY_LAST_CHECK = "last_update_check"
    private const val CHECK_COOLDOWN_MS = 30_000L

    private const val NOTES_ID =
        "• Foto/Meme + Suara: gabungkan foto/meme dengan MP3/M4A/video MP4 jadi klip 512x512 (<=9.5d) siap buat Sound Sticker WA.\n" +
        "• Update langsung di dalam aplikasi lewat GitHub Releases (download progress bar + installer Android).\n" +
        "• Patch notes bilingual (Bahasa Indonesia & Inggris), tampil 1x setelah update dan lewat tombol Patch.\n" +
        "• Upload bebas dulu! Nama Paket baru wajib saat kirim ke WA, Deskripsi opsional.\n" +
        "• Tambah stiker tidak menimpa isi lama + tombol Lihat / X/30 untuk hapus satuan.\n" +
        "• Tombol terpisah: Foto Stiker & GIF / Bersuara (tombol Klip digabung: GIF Bersuara MP4 <=9.5d ke WA, GIF Bisu .gif, atau ganti audio M4A/AAC).\n" +
        "• Support gambar Pinterest/AVIF (otomatis konversi PNG) & dialog link sosmed lebih pintar.\n" +
        "• Tombol Lapor Bug + deteksi crash otomatis ke GitHub Issues."

    private const val NOTES_EN =
        "• Photo/Meme + Sound: combine any photo/meme with MP3/M4A/MP4 audio into a 512x512 clip (<=9.5s) ready for WhatsApp Sound Stickers.\n" +
        "• Direct in-app updates via GitHub Releases (download progress bar + Android installer).\n" +
        "• Bilingual patch notes (Indonesian & English), shown once after updating and via the Patch button.\n" +
        "• Upload-first workflow: Pack Name is only required on WhatsApp export; Description is optional.\n" +
        "• Append-safe packs + pack viewer (Lihat / X/30) to inspect and delete individual stickers.\n" +
        "• Direct buttons: Foto Stiker & GIF / Bersuara (Clip button merged: GIF with Sound MP4 <=9.5s to WA, silent .gif, or swap audio with M4A/AAC).\n" +
        "• Pinterest/AVIF normalization to PNG & improved social link dialog.\n" +
        "• Built-in Bug Report button + automatic crash capture to GitHub Issues."

    data class ReleaseInfo(val tag: String, val body: String, val apkUrl: String?, val pageUrl: String)

    @Suppress("DEPRECATION")
    fun currentVersionName(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "2.2.0"
    } catch (_: Exception) { "2.2.0" }

    private fun parseParts(v: String): List<Int> =
        v.trim().removePrefix("v").removePrefix("V")
            .substringBefore("-").substringBefore(" ")
            .split(".")
            .map { it.takeWhile { ch -> ch.isDigit() }.toIntOrNull() ?: 0 }

    private fun isNewerVersion(remote: String, local: String): Boolean {
        val r = parseParts(remote)
        val l = parseParts(local)
        for (i in 0 until maxOf(r.size, l.size)) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv > lv
        }
        return false
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private fun alive(activity: Activity): Boolean = !activity.isFinishing && !activity.isDestroyed

    fun showWhatsNewIfUpdated(activity: Activity): Boolean {
        val cur = currentVersionName(activity)
        val last = prefs(activity).getString(KEY_LAST_VER, "") ?: ""
        if (cur == last) return false
        prefs(activity).edit().putString(KEY_LAST_VER, cur).apply()
        showPatchNotesDialog(activity, release = null, titlePrefix = "Yang Baru / What's New")
        return true
    }

    fun showPatchNotesDialog(activity: Activity, release: ReleaseInfo? = null, titlePrefix: String? = null) {
        if (!alive(activity)) return
        val p = prefs(activity)
        var isEn = p.getString(KEY_LANG, "id") == "en"
        val curVer = currentVersionName(activity)
        val pad = UiStyle.dp(activity, 14)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, UiStyle.dp(activity, 8), pad, UiStyle.dp(activity, 8))
        }

        val langRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val btnId = Button(activity).apply {
            text = "Indonesia"
            isAllCaps = false
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, UiStyle.dp(activity, 36), 1f).apply { marginEnd = UiStyle.dp(activity, 4) }
        }
        val btnEn = Button(activity).apply {
            text = "English"
            isAllCaps = false
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, UiStyle.dp(activity, 36), 1f).apply { marginStart = UiStyle.dp(activity, 4) }
        }
        langRow.addView(btnId); langRow.addView(btnEn)

        val meta = TextView(activity).apply {
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 11f
            setPadding(0, UiStyle.dp(activity, 8), 0, UiStyle.dp(activity, 6))
        }
        val bodyText = TextView(activity).apply {
            setTextColor(Color.parseColor(UiStyle.TEXT_MAIN))
            textSize = 13f
            setLineSpacing(UiStyle.dp(activity, 3).toFloat(), 1f)
        }
        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyle.dp(activity, 250))
            addView(bodyText)
        }
        root.addView(langRow); root.addView(meta); root.addView(scroll)

        fun render() {
            UiStyle.styleBtn(btnId, if (!isEn) UiStyle.INDIGO else UiStyle.MUTED, radiusDp = 10)
            UiStyle.styleBtn(btnEn, if (isEn) UiStyle.INDIGO else UiStyle.MUTED, radiusDp = 10)
            meta.text = if (release != null) {
                if (isEn) "Installed: v$curVer  ->  Latest: ${release.tag}" else "Terpasang: v$curVer  ->  Terbaru: ${release.tag}"
            } else {
                if (isEn) "Installed version: v$curVer" else "Versi terpasang: v$curVer"
            }
            bodyText.text = if (release != null) extractLangSection(release.body, isEn) else if (isEn) NOTES_EN else NOTES_ID
        }

        btnId.setOnClickListener { isEn = false; p.edit().putString(KEY_LANG, "id").apply(); render() }
        btnEn.setOnClickListener { isEn = true; p.edit().putString(KEY_LANG, "en").apply(); render() }
        render()

        val title = when {
            release != null -> "Update Tersedia: ${release.tag}"
            titlePrefix != null -> "$titlePrefix (v$curVer)"
            else -> "Patch Notes (v$curVer)"
        }
        val builder = AlertDialog.Builder(activity).setTitle(title).setView(root)
        if (release != null) {
            builder.setPositiveButton("Update Sekarang") { _, _ ->
                if (!release.apkUrl.isNullOrBlank()) startDownloadAndInstall(activity, release)
                else openBrowser(activity, release.pageUrl)
            }
            builder.setNeutralButton("Buka GitHub") { _, _ -> openBrowser(activity, release.pageUrl) }
            builder.setNegativeButton("Nanti", null)
        } else {
            builder.setPositiveButton("Cek Update") { _, _ -> checkForUpdate(activity, silent = false) }
            builder.setNegativeButton("Tutup", null)
        }
        builder.show()
    }

    private fun extractLangSection(raw: String, isEn: Boolean): String {
        val text = raw.trim()
        if (text.isEmpty()) return if (isEn) NOTES_EN else NOTES_ID
        val idx = text.indexOf("## English", ignoreCase = true)
        if (idx == -1) return text
        val section = if (isEn) {
            text.substring(idx).replaceFirst(Regex("(?i)##\\s*English\\s*"), "").trim()
        } else {
            text.substring(0, idx).replace(Regex("(?m)^---+\\s*$"), "").replaceFirst(Regex("(?i)##\\s*Bahasa Indonesia\\s*"), "").trim()
        }
        return section.ifEmpty { if (isEn) NOTES_EN else NOTES_ID }
    }

    fun checkForUpdate(activity: Activity, silent: Boolean, showWhatsNewIfLatest: Boolean = false) {
        val now = System.currentTimeMillis()
        if (silent && now - prefs(activity).getLong(KEY_LAST_CHECK, 0L) < CHECK_COOLDOWN_MS) { if (showWhatsNewIfLatest) showWhatsNewIfUpdated(activity); return }
        if (!silent) Toast.makeText(activity, "Mengecek update terbaru...", Toast.LENGTH_SHORT).show()

        Thread {
            val info = fetchLatestRelease()
            prefs(activity).edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
            activity.runOnUiThread {
                if (!alive(activity)) return@runOnUiThread
                if (info == null) {
                    if (!silent) Toast.makeText(activity, "Gagal cek update. Pastikan internet aktif.", Toast.LENGTH_LONG).show()
                    else if (showWhatsNewIfLatest) showWhatsNewIfUpdated(activity)
                    return@runOnUiThread
                }
                val cur = currentVersionName(activity)
                if (isNewerVersion(info.tag, cur)) {
                    showPatchNotesDialog(activity, release = info)
                } else if (showWhatsNewIfLatest) {
                    showWhatsNewIfUpdated(activity)
                } else if (!silent) {
                    Toast.makeText(activity, "Sudah versi terbaru (v$cur)!", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun openConnectionFollow(startUrl: String): HttpURLConnection {
        var url = startUrl
        repeat(6) {
            val c = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000
                readTimeout = 15000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "WA-Sticker-Batcher")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            val code = c.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = c.getHeaderField("Location") ?: return c
                url = URL(URL(url), loc).toString()
                c.disconnect()
            } else {
                return c
            }
        }
        return (URL(url).openConnection() as HttpURLConnection)
    }

    private fun fetchLatestRelease(): ReleaseInfo? {
        var conn: HttpURLConnection? = null
        return try {
            conn = openConnectionFollow(API_LATEST)
            if (conn.responseCode != 200) return null
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val tag = json.optString("tag_name", "").trim()
            if (tag.isEmpty()) return null
            val body = json.optString("body", "")
            val pageUrl = json.optString("html_url", "https://github.com/Leroux-siip/whatsapp-sticker-batcher/releases")
            val assets = json.optJSONArray("assets")
            var apkUrl: String? = null
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    val name = a.optString("name", "")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = a.optString("browser_download_url", "").ifEmpty { null }
                        break
                    }
                }
            }
            ReleaseInfo(tag, body, apkUrl, pageUrl)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun startDownloadAndInstall(activity: Activity, info: ReleaseInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(activity)
                .setTitle("Izin Install Diperlukan")
                .setMessage("Aktifkan izin \"Install aplikasi tidak dikenal\" untuk WhatsApp Sticker Batcher agar bisa update langsung dari app.")
                .setPositiveButton("Buka Pengaturan") { _, _ ->
                    val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
                    runCatching { activity.startActivity(i) }
                }
                .setNegativeButton("Batal", null)
                .show()
            return
        }

        val apkUrl = info.apkUrl ?: return openBrowser(activity, info.pageUrl)
        val pad = UiStyle.dp(activity, 16)
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        val status = TextView(activity).apply { text = "Menghubungkan ke GitHub..."; textSize = 13f }
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = UiStyle.dp(activity, 10)
            }
        }
        box.addView(status); box.addView(bar)
        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)

        val dlg = AlertDialog.Builder(activity)
            .setTitle("Mengunduh ${info.tag}")
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("Batal") { _, _ -> cancelled.set(true) }
            .create()
        dlg.show()

        Thread {
            var conn: HttpURLConnection? = null
            val dir = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) File(activity.cacheDir, "updates") else File(activity.externalCacheDir ?: activity.cacheDir, "updates")
            dir.mkdirs()
            val apkFile = File(dir, "wa_sticker_update.apk")
            var ok = false
            var errMsg = ""
            try {
                conn = openConnectionFollow(apkUrl)
                if (conn.responseCode != 200) throw IllegalStateException("HTTP ${conn.responseCode}")
                val total = conn.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
                conn.inputStream.use { inp ->
                    FileOutputStream(apkFile).use { out ->
                        val buf = ByteArray(8192)
                        var done = 0L
                        var lastUi = 0L
                        while (true) {
                            val r = inp.read(buf)
                            if (r == -1 || cancelled.get()) break
                            out.write(buf, 0, r)
                            done += r
                            val now = System.currentTimeMillis()
                            if (now - lastUi > 150L) {
                                lastUi = now
                                val pct = if (total > 0L) ((done * 100L) / total).toInt().coerceIn(0, 100) else 0
                                val mb = done / 1048576.0
                                val totMb = if (total > 0L) total / 1048576.0 else 0.0
                                activity.runOnUiThread {
                                    if (!alive(activity)) return@runOnUiThread
                                    bar.isIndeterminate = total <= 0L
                                    if (total > 0L) bar.progress = pct
                                    status.text = if (total > 0L) String.format("%.1f / %.1f MB (%d%%)", mb, totMb, pct) else String.format("%.1f MB terunduh...", mb)
                                }
                            }
                        }
                    }
                }
                ok = !cancelled.get() && apkFile.exists() && apkFile.length() > 0L
                if (!ok && apkFile.exists()) apkFile.delete()
            } catch (e: Exception) {
                errMsg = e.message ?: "Error download"
                runCatching { apkFile.delete() }
            } finally {
                conn?.disconnect()
            }

            activity.runOnUiThread {
                if (!alive(activity)) return@runOnUiThread
                runCatching { dlg.dismiss() }
                if (cancelled.get()) {
                    Toast.makeText(activity, "Download dibatalkan.", Toast.LENGTH_SHORT).show()
                } else if (!ok) {
                    AlertDialog.Builder(activity)
                        .setTitle("Gagal Unduh Update")
                        .setMessage("$errMsg\n\nMau buka halaman GitHub Releases di browser saja?")
                        .setPositiveButton("Buka Browser") { _, _ -> openBrowser(activity, info.pageUrl) }
                        .setNegativeButton("Tutup", null)
                        .show()
                } else {
                    launchInstaller(activity, apkFile)
                }
            }
        }.start()
    }

    private fun launchInstaller(activity: Activity, apkFile: File) {
        try {
            val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apkFile)
            } else {
                apkFile.setReadable(true, false)
                Uri.fromFile(apkFile)
            }
            val i = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(i)
        } catch (e: Exception) {
            Toast.makeText(activity, "Gagal membuka installer: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun openBrowser(activity: Activity, url: String) {
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { Toast.makeText(activity, "Browser tidak ditemukan.", Toast.LENGTH_SHORT).show() }
    }
}
