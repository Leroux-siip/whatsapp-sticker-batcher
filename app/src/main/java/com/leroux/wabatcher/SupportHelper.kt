package com.leroux.wabatcher

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.widget.*
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

object SupportHelper {

    private const val REPO_URL = "https://github.com/Leroux-siip/whatsapp-sticker-batcher"
    private const val CRASH_FILE = "crash_last.txt"

    fun installCrashHandler(ctx: Context) {
        val appCtx = ctx.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val trace = sw.toString().take(2200)
                val msg = "Thread: ${thread.name}\n${throwable.javaClass.simpleName}: ${throwable.message}\n\n$trace"
                File(appCtx.filesDir, CRASH_FILE).writeText(msg)
            } catch (_: Exception) {}
            prev?.uncaughtException(thread, throwable)
        }
    }

    fun getPendingCrash(ctx: Context): String? {
        val f = File(ctx.filesDir, CRASH_FILE)
        return if (f.exists() && f.length() > 0L) runCatching { f.readText() }.getOrNull() else null
    }

    fun clearPendingCrash(ctx: Context) {
        runCatching { File(ctx.filesDir, CRASH_FILE).delete() }
    }

    fun cleanTempCache(ctx: Context) {
        val cutoff = System.currentTimeMillis() - 6L * 3600L * 1000L
        ctx.cacheDir.listFiles()?.forEach { f ->
            if (f.name.startsWith("def_")) return@forEach
            if (f.isDirectory && (f.name == "temp_in" || f.name == "temp_vid" || f.name.startsWith("temp_out_"))) {
                f.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
            } else if (f.isFile && f.lastModified() < cutoff) {
                runCatching { f.delete() }
            }
        }
    }

    fun extractFirstUrl(text: String): String? {
        val m = Regex("""https?://\S+""").find(text) ?: return null
        return m.value.trimEnd('.', ',', ';', '!', '?', ')', ']', '>')
    }

    @Suppress("DEPRECATION")
    private fun appVersionInfo(ctx: Context): String = try {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
        "${pi.versionName ?: "dev"} ($code)"
    } catch (_: Exception) { "unknown" }

    fun copyToClipboard(ctx: Context, label: String, text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    fun openBugReportDialog(activity: Activity, statusInfo: String, packSummary: String, crashLog: String? = null) {
        val pad = UiStyle.dp(activity, 14)
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, pad / 2) }
        val spCat = Spinner(activity).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, arrayOf("Bug / Error", "Crash / Force Close", "Fitur Gagal", "Saran Fitur"))
            if (crashLog != null) setSelection(1)
        }
        val etTitle = EditText(activity).apply {
            hint = "Judul singkat keluhan"
            singleLine(this)
            if (crashLog != null) setText("App force close otomatis")
        }
        val etDesc = EditText(activity).apply {
            hint = "Ceritakan apa yang terjadi atau saranmu..."
            minLines = 3
        }
        val chkSys = CheckBox(activity).apply {
            text = "Sertakan info HP & log crash otomatis"
            isChecked = true
        }
        box.addView(spCat); box.addView(etTitle); box.addView(etDesc); box.addView(chkSys)
        val scroll = ScrollView(activity).apply { addView(box) }

        AlertDialog.Builder(activity)
            .setTitle("Lapor Bug / Saran ke GitHub")
            .setView(scroll)
            .setPositiveButton("Buka GitHub Issues") { _, _ ->
                val catIdx = spCat.selectedItemPosition
                val catName = spCat.selectedItem?.toString() ?: "Bug"
                val labels = when (catIdx) { 1 -> "bug,crash"; 3 -> "enhancement"; else -> "bug" }
                val rawTitle = etTitle.text.toString().trim().ifEmpty { "[$catName] Laporan Pengguna" }
                val detail = etDesc.text.toString().trim().ifEmpty { "(Tidak ada deskripsi tambahan)" }
                val sb = StringBuilder()
                sb.append("### Kategori\n").append(catName).append("\n\n")
                sb.append("### Detail\n").append(detail).append("\n")
                if (chkSys.isChecked) {
                    val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "-"
                    sb.append("\n### Info Perangkat (Otomatis)\n")
                    sb.append("- App: ").append(appVersionInfo(activity)).append("\n")
                    sb.append("- HP: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append("\n")
                    sb.append("- Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
                    sb.append("- ABI: ").append(abi).append("\n")
                    sb.append("- Paket: ").append(packSummary).append("\n")
                    sb.append("- Status: ").append(statusInfo.take(120)).append("\n")
                    if (!crashLog.isNullOrBlank()) sb.append("\n### Crash Log\n```\n").append(crashLog.take(1600)).append("\n```\n")
                }
                val body = sb.toString().take(3200)
                copyToClipboard(activity, "BugReport", "$rawTitle\n\n$body")
                if (crashLog != null) clearPendingCrash(activity)
                val url = "$REPO_URL/issues/new?labels=${Uri.encode(labels, ",")}&title=${Uri.encode(rawTitle)}&body=${Uri.encode(body)}"
                runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    .onFailure { Toast.makeText(activity, "Browser tidak ditemukan. Laporan sudah disalin ke clipboard!", Toast.LENGTH_LONG).show() }
            }
            .setNeutralButton("Salin Saja") { _, _ ->
                val txt = "${etTitle.text}\n${etDesc.text}\n${crashLog.orEmpty().take(1200)}"
                copyToClipboard(activity, "BugReport", txt)
                Toast.makeText(activity, "Laporan disalin ke clipboard.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun singleLine(et: EditText) { et.maxLines = 1; et.setSingleLine(true) }

    fun showPackViewerDialog(activity: Activity, packDir: File, packTitle: String, onChanged: () -> Unit) {
        val files = packDir.listFiles()?.filter { it.extension == "webp" }?.sortedBy { it.name } ?: emptyList()
        if (files.isEmpty()) {
            Toast.makeText(activity, "$packTitle masih kosong.", Toast.LENGTH_SHORT).show()
            return
        }
        val sizePx = UiStyle.dp(activity, 88)
        val marginPx = UiStyle.dp(activity, 4)
        val grid = GridLayout(activity).apply { columnCount = 3; setPadding(marginPx * 2, marginPx * 2, marginPx * 2, marginPx * 2) }
        val scroll = ScrollView(activity).apply { addView(grid) }
        val note = TextView(activity).apply {
            text = "${files.size}/30 stiker  -  Tap stiker untuk hapus satuan"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, marginPx * 2, 0, marginPx)
        }
        val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; addView(note); addView(scroll) }
        val dlg = AlertDialog.Builder(activity).setTitle(packTitle).setView(root).setNeutralButton("Backup .zip") { _, _ -> val zip = WaHooks.exportPackAsZip(activity, packDir, packTitle); if (zip != null) WaHooks.shareFileSmart(activity, zip, "application/zip") else Toast.makeText(activity, "Gagal membuat arsip ZIP.", Toast.LENGTH_SHORT).show() }.setNegativeButton("Tutup", null).create()

        files.forEach { file ->
            val iv = ImageView(activity).apply {
                layoutParams = GridLayout.LayoutParams().apply { width = sizePx; height = sizePx; setMargins(marginPx, marginPx, marginPx, marginPx) }
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = UiStyle.box(activity, UiStyle.INPUT, 10, UiStyle.CARD_STROKE)
                val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                setImageBitmap(BitmapFactory.decodeFile(file.absolutePath, opts))
                setOnClickListener {
                    AlertDialog.Builder(activity)
                        .setTitle("Hapus stiker ini?")
                        .setMessage(file.name)
                        .setPositiveButton("Hapus") { _, _ ->
                            file.delete()
                            onChanged()
                            dlg.dismiss()
                            if ((packDir.listFiles()?.count { it.extension == "webp" } ?: 0) > 0) {
                                showPackViewerDialog(activity, packDir, packTitle, onChanged)
                            }
                        }.setNegativeButton("Batal", null).show()
                }
            }
            grid.addView(iv)
        }
        dlg.show()
    }
}
