package com.leroux.wabatcher

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.drawable.AnimatedImageDrawable
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.*
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {

    private val packIds = arrayOf("paket_1", "paket_2", "paket_3")
    private var currentPackIndex = 0
    private var isFirstSpinnerEvent = true

    private lateinit var editPackName: EditText
    private lateinit var editPackDesc: EditText
    private lateinit var editTopText: EditText
    private lateinit var editBottomText: EditText
    private lateinit var txtStatus: TextView
    private lateinit var chkCrop: CheckBox

    private enum class MediaKind { GIF, ANIM_WEBP, MP4, IMAGE }

    private class SlotHolder(
        val wrapper: FrameLayout,
        val imageView: ImageView,
        val textureView: TextureView,
        var player: MediaPlayer? = null,
        var surface: Surface? = null,
        var loadedKey: String = "",
        var isMuted: Boolean = true,
        var videoW: Int = 0,
        var videoH: Int = 0
    )

    private val slots = mutableListOf<SlotHolder>()

    private val pickMedia = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(30)
    ) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        val imageUris = mutableListOf<Uri>()
        val videoUris = mutableListOf<Uri>()
        for (uri in uris.take(30)) {
            val mime = contentResolver.getType(uri)?.lowercase() ?: ""
            if (mime.startsWith("video/")) videoUris.add(uri) else imageUris.add(uri)
        }
        if (imageUris.isNotEmpty()) {
            if (!requirePackMeta()) return@registerForActivityResult
            savePackMeta()
            val packId = packIds[currentPackIndex]
            val tempDir = File(cacheDir, "temp_in").apply { mkdirs() }
            val outDir = File(filesDir, "packs/$packId").apply { deleteRecursively(); mkdirs() }
            val paths = imageUris.mapIndexedNotNull { idx, uri ->
                val tmp = File(tempDir, "in_$idx.img")
                if (copyUriToFile(uri, tmp)) tmp.absolutePath else null
            }
            if (paths.isNotEmpty()) runRustBatch(paths, outDir, 0)
        }
        if (videoUris.isNotEmpty()) {
            val tmpVid = File(File(cacheDir, "temp_vid").apply { mkdirs() }, "picked_${System.currentTimeMillis()}.mp4")
            if (copyUriToFile(videoUris.first(), tmpVid)) {
                showVideoActionDialog(tmpVid, null)
            } else {
                Toast.makeText(this, "Gagal membaca video dari galeri.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun copyUriToFile(uri: Uri, target: File): Boolean = try {
        contentResolver.openInputStream(uri)?.use { inp -> FileOutputStream(target).use { out -> inp.copyTo(out) } }
        target.exists() && target.length() > 0L
    } catch (_: Exception) { false }

    private fun requirePackMeta(): Boolean {
        val name = editPackName.text.toString().trim()
        val desc = editPackDesc.text.toString().trim()
        var valid = true
        if (name.isEmpty()) { editPackName.error = "Wajib diisi!"; editPackName.requestFocus(); valid = false }
        if (desc.isEmpty()) { editPackDesc.error = "Wajib diisi!"; if (valid) editPackDesc.requestFocus(); valid = false }
        if (!valid) Toast.makeText(this, "Isi Nama Paket dan Deskripsi dulu ya!", Toast.LENGTH_LONG).show()
        return valid
    }

    private fun runRustBatch(paths: List<String>, outDir: File, startIndex: Int) {
        if (!requirePackMeta()) return
        savePackMeta()
        val doCrop = chkCrop.isChecked
        val packName = editPackName.text.toString().trim()
        txtStatus.text = "Memproses ${paths.size} stiker dengan Rust..."
        Thread {
            val count = RustBridge.processBatch(
                paths.toTypedArray(), outDir.absolutePath,
                editTopText.text.toString(), editBottomText.text.toString(),
                doCrop, startIndex
            )
            val total = outDir.listFiles()?.count { it.extension == "webp" } ?: count
            runOnUiThread { txtStatus.text = "Selesai! Total $total stiker di$packName (min. 3 untuk WA)." }
        }.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
                Toast.makeText(this, "Izinkan akses semua file untuk /imagememe!", Toast.LENGTH_LONG).show()
            } catch (_: Exception) {}
        }
        val spinner: Spinner = findViewById(R.id.spinnerPack)
        editPackName = findViewById(R.id.editPackName)
        editPackDesc = findViewById(R.id.editPackDesc)
        editTopText = findViewById(R.id.editTopText)
        editBottomText = findViewById(R.id.editBottomText)
        txtStatus = findViewById(R.id.txtStatus)
        chkCrop = findViewById(R.id.chkCropSquare)
        editPackName.hint = "Wajib: Nama paket stiker"
        editPackDesc.hint = "Wajib: Deskripsi / pembuat"

        migrateOldDefaultsOnce()
        initFloatingSlots()
        loadPackMeta()

        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, arrayOf("Paket 1", "Paket 2", "Paket 3"))
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                if (isFirstSpinnerEvent) { isFirstSpinnerEvent = false; currentPackIndex = pos; loadPackMeta(); return }
                savePackMetaIfFilled(); currentPackIndex = pos
                editPackName.error = null; editPackDesc.error = null
                loadPackMeta()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        findViewById<Button>(R.id.btnSelectBatch).setOnClickListener {
            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
        }
        findViewById<Button>(R.id.btnAddToWa).setOnClickListener {
            if (!requirePackMeta()) return@setOnClickListener
            savePackMeta()
            val packId = packIds[currentPackIndex]
            val total = File(filesDir, "packs/$packId").listFiles()?.count { it.extension == "webp" } ?: 0
            if (total < 3) { Toast.makeText(this, "Minimal 3 stiker (sekarang $total).", Toast.LENGTH_LONG).show(); return@setOnClickListener }
            val intent = Intent("com.whatsapp.intent.action.ENABLE_STICKER_PACK").apply {
                putExtra("sticker_pack_id", packId)
                putExtra("sticker_pack_authority", "com.leroux.wabatcher.stickerprovider")
                putExtra("sticker_pack_name", editPackName.text.toString().trim())
            }
            try { startActivityForResult(intent, 200) } catch (_: Exception) {
                Toast.makeText(this, "WhatsApp tidak ditemukan.", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onResume() { super.onResume(); setupFloatingFromFolder(false) }
    override fun onPause() { super.onPause(); slots.forEach { releasePlayer(it); it.loadedKey = "" } }
    override fun onDestroy() { slots.forEach { releasePlayer(it) }; super.onDestroy() }

    private fun initFloatingSlots() {
        val ids = listOf(R.id.floatMeme1, R.id.floatMeme2, R.id.floatMeme3)
        ids.forEachIndexed { idx, resId ->
            val iv = findViewById<ImageView>(resId)
            val parent = iv.parent as? ViewGroup ?: return@forEachIndexed
            val pos = parent.indexOfChild(iv)
            val lp = iv.layoutParams
            val wrapper = FrameLayout(this).apply { id = resId; layoutParams = lp; isClickable = true; isFocusable = true }
            parent.removeViewAt(pos)
            iv.id = View.NO_ID
            iv.layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            iv.isClickable = false
            wrapper.addView(iv)
            val tv = TextureView(this).apply {
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
                visibility = View.GONE; isClickable = false
            }
            wrapper.addView(tv)
            parent.addView(wrapper, pos)
            val my = PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, -10f, 10f)
            val rot = PropertyValuesHolder.ofFloat(View.ROTATION, if (idx % 2 == 0) -7f else 7f, if (idx % 2 == 0) 7f else -7f)
            ObjectAnimator.ofPropertyValuesHolder(wrapper, my, rot).apply {
                duration = (1900 + idx * 450).toLong()
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
            slots.add(SlotHolder(wrapper, iv, tv))
        }
    }

    private fun detectMediaKind(file: File): MediaKind {
        val buf = ByteArray(minOf(file.length(), 64L).toInt())
        if (buf.isNotEmpty()) try { FileInputStream(file).use { it.read(buf) } } catch (_: Exception) {}
        if (asciiMatch(buf, 0, "GIF8")) return MediaKind.GIF
        if (asciiMatch(buf, 4, "ftyp")) return MediaKind.MP4
        if (asciiMatch(buf, 0, "RIFF") && asciiMatch(buf, 8, "WEBP")) {
            for (i in 12..buf.size - 4) if (asciiMatch(buf, i, "ANIM")) return MediaKind.ANIM_WEBP
            return MediaKind.IMAGE
        }
        return when (file.extension.lowercase()) {
            "gif" -> MediaKind.GIF
            "mp4", "mov", "webm", "3gp" -> MediaKind.MP4
            else -> MediaKind.IMAGE
        }
    }

    private fun asciiMatch(b: ByteArray, off: Int, t: String): Boolean {
        if (off < 0 || off + t.length > b.size) return false
        for (i in t.indices) if (b[off + i] != t[i].code.toByte()) return false
        return true
    }

    private fun setupFloatingFromFolder(forceReload: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            txtStatus.text = "Aktifkan izin 'Akses semua file' untuk /storage/emulated/0/imagememe."; return
        }
        val folder = File(Environment.getExternalStorageDirectory(), "imagememe").apply { mkdirs() }
        val allowed = setOf("jpg", "jpeg", "png", "webp", "gif", "mp4", "mov", "webm", "3gp")
        val files = folder.listFiles()?.filter { it.isFile && it.extension.lowercase() in allowed }?.sortedByDescending { it.lastModified() } ?: emptyList()
        val info = mutableListOf<String>()
        slots.forEachIndexed { idx, slot ->
            if (idx < files.size) {
                val f = files[idx]; val kind = detectMediaKind(f)
                val key = "${f.absolutePath}_${f.lastModified()}_$kind"
                info.add("${idx + 1}.${f.name}[${kind.name}]")
                if (forceReload || slot.loadedKey != key) {
                    slot.loadedKey = key; releasePlayer(slot)
                    if (kind == MediaKind.MP4) {
                        slot.imageView.visibility = View.GONE; slot.textureView.visibility = View.VISIBLE
                        startLoopingVideo(slot, f)
                    } else {
                        slot.textureView.visibility = View.GONE; slot.imageView.visibility = View.VISIBLE
                        loadAnimatedOrStaticImage(f, kind, slot.imageView)
                    }
                }
                slot.wrapper.setOnClickListener {
                    when (kind) {
                        MediaKind.MP4 -> showVideoActionDialog(f, slot)
                        MediaKind.GIF, MediaKind.ANIM_WEBP -> showGifActionDialog(f, kind)
                        MediaKind.IMAGE -> addSingleFileAsSticker(f)
                    }
                }
            } else {
                releasePlayer(slot); slot.loadedKey = "empty"
                slot.textureView.visibility = View.GONE; slot.imageView.visibility = View.VISIBLE
                slot.imageView.setImageResource(android.R.drawable.ic_menu_gallery)
                slot.wrapper.setOnClickListener { Toast.makeText(this, "Taruh file ke /storage/emulated/0/imagememe", Toast.LENGTH_LONG).show() }
            }
        }
        txtStatus.text = if (files.isEmpty()) "Folder /storage/emulated/0/imagememe masih kosong." else "Floating: ${info.joinToString(", ")}"
    }

    private fun loadAnimatedOrStaticImage(file: File, kind: MediaKind, iv: ImageView) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && (kind == MediaKind.GIF || kind == MediaKind.ANIM_WEBP)) {
            try {
                val d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file))
                iv.setImageDrawable(d)
                if (d is AnimatedImageDrawable) { d.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE; d.start(); iv.post { d.start() } }
                return
            } catch (_: Exception) {}
        }
        if (kind == MediaKind.GIF) Glide.with(this).asGif().load(file).diskCacheStrategy(DiskCacheStrategy.NONE).skipMemoryCache(true).into(iv)
        else Glide.with(this).load(file).diskCacheStrategy(DiskCacheStrategy.NONE).skipMemoryCache(true).into(iv)
    }

    private fun startLoopingVideo(slot: SlotHolder, file: File) {
        val tv = slot.textureView
        tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { attachAndPlay(slot, file, st) }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { if (slot.videoW > 0 && slot.videoH > 0) applyCenterCrop(tv, slot.videoW, slot.videoH) }
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { releasePlayer(slot); return true }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
        if (tv.isAvailable && tv.surfaceTexture != null) attachAndPlay(slot, file, tv.surfaceTexture!!)
    }

    private fun attachAndPlay(slot: SlotHolder, file: File, st: SurfaceTexture) {
        releasePlayer(slot)
        try {
            val s = Surface(st); slot.surface = s
            slot.player = MediaPlayer().apply {
                setDataSource(file.absolutePath); setSurface(s); isLooping = true
                val v = if (slot.isMuted) 0f else 1f; setVolume(v, v)
                setOnVideoSizeChangedListener { _, vw, vh -> slot.videoW = vw; slot.videoH = vh; applyCenterCrop(slot.textureView, vw, vh) }
                setOnPreparedListener { it.start() }
                setOnErrorListener { _, _, _ ->
                    runOnUiThread { slot.textureView.visibility = View.GONE; slot.imageView.visibility = View.VISIBLE; Glide.with(this@MainActivity).load(file).into(slot.imageView) }
                    true
                }
                prepareAsync()
            }
        } catch (_: Exception) {
            slot.textureView.visibility = View.GONE; slot.imageView.visibility = View.VISIBLE
            Glide.with(this).load(file).into(slot.imageView)
        }
    }

    private fun applyCenterCrop(tv: TextureView, vw: Int, vh: Int) {
        val w = tv.width.toFloat(); val h = tv.height.toFloat()
        if (w <= 0f || h <= 0f || vw <= 0 || vh <= 0) return
        val vr = vw.toFloat() / vh.toFloat(); val sr = w / h
        val m = Matrix(); m.setScale(if (vr > sr) vr / sr else 1f, if (vr > sr) 1f else sr / vr, w / 2f, h / 2f)
        tv.setTransform(m)
    }

    private fun releasePlayer(slot: SlotHolder) {
        try { slot.player?.stop() } catch (_: Exception) {}
        try { slot.player?.release() } catch (_: Exception) {}
        slot.player = null
        try { slot.surface?.release() } catch (_: Exception) {}
        slot.surface = null
    }

    private fun showGifActionDialog(file: File, kind: MediaKind) {
        val label = if (kind == MediaKind.GIF) "GIF Animasi" else "WebP Animasi"
        AlertDialog.Builder(this).setTitle("${file.name} ($label)")
            .setItems(arrayOf("Jadikan Stiker Paket Aktif", "Kirim ke WhatsApp")) { _, which ->
                if (which == 0) addSingleFileAsSticker(file)
                else shareFileToWhatsApp(file, if (kind == MediaKind.GIF) "image/gif" else "image/webp")
            }.show()
    }

    private fun showVideoActionDialog(file: File, slot: SlotHolder?) {
        val opts = arrayOf(
            if (slot != null) (if (slot.isMuted) "Nyalakan Suara Preview" else "Bisukan Suara Preview") else "Taruh di Floating (/imagememe)",
            "Ubah jadi GIF Animasi (ke /imagememe)",
            "Ambil Frame Awal jadi Stiker",
            "Kirim Video ke WhatsApp"
        )
        AlertDialog.Builder(this).setTitle("${file.name} (MP4)").setItems(opts) { _, which ->
            when (which) {
                0 -> if (slot != null) {
                    val m = !slot.isMuted
                    if (!m) slots.forEach { it.isMuted = true; try { it.player?.setVolume(0f, 0f) } catch (_: Exception) {} }
                    slot.isMuted = m; val v = if (m) 0f else 1f
                    try { slot.player?.setVolume(v, v) } catch (_: Exception) {}
                } else copyVideoToMemeFolder(file)
                1 -> convertVideoToGif(file)
                2 -> extractVideoFrameAsSticker(file)
                3 -> shareFileToWhatsApp(file, "video/mp4")
            }
        }.show()
    }

    private fun addSingleFileAsSticker(file: File) {
        if (!requirePackMeta()) return
        val outDir = File(filesDir, "packs/${packIds[currentPackIndex]}").apply { mkdirs() }
        val ex = outDir.listFiles()?.count { it.extension == "webp" } ?: 0
        if (ex >= 30) { Toast.makeText(this, "Paket penuh (maks 30).", Toast.LENGTH_LONG).show(); return }
        runRustBatch(listOf(file.absolutePath), outDir, ex)
    }

    private fun copyVideoToMemeFolder(src: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) { Toast.makeText(this, "Izinkan akses semua file dulu!", Toast.LENGTH_LONG).show(); return }
        try {
            val dest = File(File(Environment.getExternalStorageDirectory(), "imagememe").apply { mkdirs() }, "vid_${System.currentTimeMillis()}.mp4")
            src.copyTo(dest, overwrite = true)
            Toast.makeText(this, "Video masuk ke floating!", Toast.LENGTH_SHORT).show()
            setupFloatingFromFolder(true)
        } catch (e: Exception) { Toast.makeText(this, "Gagal salin: ${e.message}", Toast.LENGTH_LONG).show() }
    }

    private fun extractVideoFrameAsSticker(file: File) {
        if (!requirePackMeta()) return
        val ret = MediaMetadataRetriever()
        try {
            ret.setDataSource(file.absolutePath)
            val bmp = ret.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return
            val tmp = File(cacheDir, "frame_${System.currentTimeMillis()}.png")
            FileOutputStream(tmp).use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }; bmp.recycle()
            addSingleFileAsSticker(tmp)
        } catch (e: Exception) { Toast.makeText(this, "Error video: ${e.message}", Toast.LENGTH_LONG).show() }
        finally { try { ret.release() } catch (_: Exception) {} }
    }

    private fun convertVideoToGif(file: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) { Toast.makeText(this, "Izinkan akses semua file dulu!", Toast.LENGTH_LONG).show(); return }
        txtStatus.text = "Mengubah video ke GIF..."
        Thread {
            val ret = MediaMetadataRetriever()
            var outFile: File? = null
            try {
                ret.setDataSource(file.absolutePath)
                val dur = (ret.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 3000L).coerceIn(200L, 4500L)
                val step = (dur / 30).coerceAtLeast(120L)
                val count = (dur / step).toInt().coerceIn(2, 30)
                val f0 = ret.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: throw IllegalStateException("Frame kosong")
                val r = minOf(320f / f0.width, 320f / f0.height, 1f)
                val ow = ((f0.width * r).toInt() / 2 * 2).coerceAtLeast(2)
                val oh = ((f0.height * r).toInt() / 2 * 2).coerceAtLeast(2)
                f0.recycle()
                outFile = File(File(Environment.getExternalStorageDirectory(), "imagememe").apply { mkdirs() }, "gif_${System.currentTimeMillis()}.gif")
                val enc = SimpleGifEncoder(outFile, ow, oh, (step / 10L).toInt().coerceIn(8, 20))
                for (i in 0 until count) {
                    val t = i * step * 1000L
                    val bmp = ret.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST) ?: ret.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
                    enc.addFrame(bmp); bmp.recycle()
                    runOnUiThread { txtStatus.text = "Merakit GIF... ${((i + 1) * 100) / count}%" }
                }
                enc.finish()
                val done = outFile
                runOnUiThread { txtStatus.text = "GIF selesai: ${done.name} (${done.length() / 1024} KB)"; setupFloatingFromFolder(true) }
            } catch (e: Exception) {
                runCatching { outFile?.delete() }
                runOnUiThread { txtStatus.text = "Gagal GIF: ${e.message}" }
            } finally { try { ret.release() } catch (_: Exception) {} }
        }.start()
    }

    private fun shareFileToWhatsApp(file: File, mime: String) {
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val i = Intent(Intent.ACTION_SEND).apply {
            type = mime; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); setPackage("com.whatsapp")
        }
        try { startActivity(i) } catch (_: Exception) { i.setPackage(null); startActivity(Intent.createChooser(i, "Kirim ke WhatsApp")) }
    }

    private fun migrateOldDefaultsOnce() {
        val p = getSharedPreferences("packs_meta", Context.MODE_PRIVATE)
        if (p.getBoolean("empty_default_migrated_v1", false)) return
        val ed = p.edit()
        packIds.forEachIndexed { idx, id ->
            if (p.getString("${id}_name", "") == "Paket ${idx + 1}") ed.remove("${id}_name")
            if (p.getString("${id}_desc", "") == "Leroux Batcher") ed.remove("${id}_desc")
        }
        ed.putBoolean("empty_default_migrated_v1", true).apply()
    }

    private fun savePackMetaIfFilled() {
        if (editPackName.text.toString().trim().isEmpty() || editPackDesc.text.toString().trim().isEmpty()) return
        savePackMeta()
    }

    private fun savePackMeta() {
        val id = packIds[currentPackIndex]
        getSharedPreferences("packs_meta", Context.MODE_PRIVATE).edit()
            .putString("${id}_name", editPackName.text.toString().trim())
            .putString("${id}_desc", editPackDesc.text.toString().trim()).apply()
    }

    private fun loadPackMeta() {
        val p = getSharedPreferences("packs_meta", Context.MODE_PRIVATE)
        val id = packIds[currentPackIndex]
        editPackName.setText(p.getString("${id}_name", ""))
        editPackDesc.setText(p.getString("${id}_desc", ""))
    }
}
