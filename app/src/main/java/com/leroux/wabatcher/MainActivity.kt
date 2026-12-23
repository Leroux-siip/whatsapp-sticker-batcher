package com.leroux.wabatcher

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.AnimatedImageDrawable
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.*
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

    private val packIds = Array(10) { "paket_${it + 1}" }
    private var currentPackIndex = 0
    private var isFirstSpinner = true
    private var updatingSpinner = false

    private lateinit var btnTabSticker: Button
    private lateinit var btnTabMeme: Button
    private lateinit var tabSticker: View
    private lateinit var tabMeme: View
    private lateinit var spinnerPack: Spinner
    private lateinit var txtPackCount: TextView
    private lateinit var editPackName: EditText
    private lateinit var editPackDesc: EditText
    private lateinit var txtStatus: TextView
    private lateinit var chkCrop: CheckBox
    private lateinit var memeCanvas: MemeCanvasView
    private lateinit var btnToolBrush: Button

    private enum class MediaKind { GIF, ANIM_WEBP, MP4, IMAGE }

    private class SlotHolder(
        val wrapper: FrameLayout, val imageView: ImageView, val textureView: TextureView, val badge: TextView,
        var player: MediaPlayer? = null, var surface: Surface? = null,
        var loadedKey: String = "", var isMuted: Boolean = true, var videoW: Int = 0, var videoH: Int = 0
    )

    private val slots = mutableListOf<SlotHolder>()

    private val pickMedia = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(30)) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        val imgs = mutableListOf<Uri>(); val vids = mutableListOf<Uri>()
        uris.take(30).forEach { u ->
            if ((contentResolver.getType(u)?.lowercase() ?: "").startsWith("video/")) vids.add(u) else imgs.add(u)
        }
        if (imgs.isNotEmpty()) {
            if (!requirePackMeta()) return@registerForActivityResult
            savePackMeta()
            val packId = packIds[currentPackIndex]
            val tmpDir = File(cacheDir, "temp_in").apply { mkdirs() }
            val outDir = File(filesDir, "packs/$packId").apply { deleteRecursively(); mkdirs() }
            val paths = imgs.mapIndexedNotNull { idx, u ->
                val f = File(tmpDir, "in_$idx.img")
                if (copyUriToFile(u, f)) f.absolutePath else null
            }
            if (paths.isNotEmpty()) runRustBatch(paths, outDir, 0)
        }
        if (vids.isNotEmpty()) {
            val f = File(File(cacheDir, "temp_vid").apply { mkdirs() }, "vid_${System.currentTimeMillis()}.mp4")
            if (copyUriToFile(vids.first(), f)) showVideoActionDialog(f, null)
            else Toast.makeText(this, "Gagal baca video.", Toast.LENGTH_LONG).show()
        }
    }

    private val pickVideoOnly = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@registerForActivityResult
        val f = File(File(cacheDir, "temp_vid").apply { mkdirs() }, "gifsrc_${System.currentTimeMillis()}.mp4")
        if (copyUriToFile(uri, f)) convertVideoToGif(f)
    }

    private val pickMemeBase = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { u -> decodeSampled(u, 1024)?.let { memeCanvas.setBaseBitmap(it) } }
    }

    private val pickMemeOverlay = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { u -> decodeSampled(u, 640)?.let { memeCanvas.addImageLayer(it) } }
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
        bindAndStyleViews()
        migrateOldDefaultsOnce()
        initFloatingSlots()
        setupTabs()
        setupPackControls()
        setupMemeStudio()
        refreshPackLabels()
        loadPackMeta()
    }

    private fun bindAndStyleViews() {
        btnTabSticker = findViewById(R.id.btnTabSticker)
        btnTabMeme = findViewById(R.id.btnTabMeme)
        tabSticker = findViewById(R.id.tabSticker)
        tabMeme = findViewById(R.id.tabMeme)
        spinnerPack = findViewById(R.id.spinnerPack)
        txtPackCount = findViewById(R.id.txtPackCount)
        editPackName = findViewById(R.id.editPackName)
        editPackDesc = findViewById(R.id.editPackDesc)
        txtStatus = findViewById(R.id.txtStatus)
        chkCrop = findViewById(R.id.chkCropSquare)
        memeCanvas = findViewById(R.id.memeCanvas)
        btnToolBrush = findViewById(R.id.btnToolBrush)

        findViewById<View>(R.id.tabBar).background = UiStyle.box(this, UiStyle.CARD, 14, UiStyle.CARD_STROKE)
        UiStyle.styleCard(findViewById(R.id.cardShowcase))
        UiStyle.styleCard(findViewById(R.id.cardPack))
        UiStyle.styleCard(findViewById(R.id.cardMemeCanvas))
        UiStyle.styleInput(editPackName)
        UiStyle.styleInput(editPackDesc)
        txtStatus.background = UiStyle.box(this, UiStyle.INPUT, 12, UiStyle.CARD_STROKE)
        spinnerPack.background = UiStyle.box(this, UiStyle.INPUT, 12, UiStyle.CARD_STROKE)

        UiStyle.styleBtn(findViewById(R.id.btnRefreshFloating), UiStyle.MUTED)
        UiStyle.styleBtn(findViewById(R.id.btnSelectBatch), UiStyle.INDIGO)
        UiStyle.styleBtn(findViewById(R.id.btnVideoToGif), UiStyle.MUTED)
        UiStyle.styleBtn(findViewById(R.id.btnAddToWa), UiStyle.WA_GREEN, "#062A13")
        UiStyle.styleBtn(findViewById(R.id.btnClearPack), UiStyle.INPUT, "#FCA5A5", 10, UiStyle.DANGER)

        listOf(R.id.btnMemeUndo, R.id.btnMemeFront, R.id.btnMemeReset).forEach { UiStyle.styleBtn(findViewById(it), UiStyle.MUTED, radiusDp = 10) }
        UiStyle.styleBtn(findViewById(R.id.btnMemeDelete), "#451A1A", "#FCA5A5", 10, UiStyle.DANGER)
        listOf(R.id.btnToolBase, R.id.btnToolBg, R.id.btnToolAddImg, R.id.btnToolText, R.id.btnToolCircle, R.id.btnToolArrow, R.id.btnToolBrush, R.id.btnToolColor, R.id.btnToolSize)
            .forEach { UiStyle.styleBtn(findViewById(it), UiStyle.MUTED, radiusDp = 10) }
        UiStyle.styleBtn(findViewById(R.id.btnMemeSave), UiStyle.MUTED)
        UiStyle.styleBtn(findViewById(R.id.btnMemeToSticker), UiStyle.INDIGO)
        UiStyle.styleBtn(findViewById(R.id.btnMemeShare), UiStyle.WA_GREEN, "#062A13")
    }

    private fun setupTabs() {
        switchTab(false)
        btnTabSticker.setOnClickListener { switchTab(false) }
        btnTabMeme.setOnClickListener { switchTab(true) }
    }

    private fun switchTab(memeMode: Boolean) {
        tabSticker.visibility = if (memeMode) View.GONE else View.VISIBLE
        tabMeme.visibility = if (memeMode) View.VISIBLE else View.GONE
        UiStyle.styleBtn(btnTabSticker, if (!memeMode) UiStyle.INDIGO else UiStyle.CARD, radiusDp = 10)
        UiStyle.styleBtn(btnTabMeme, if (memeMode) UiStyle.INDIGO else UiStyle.CARD, radiusDp = 10)
        if (memeMode) {
            slots.forEach { releasePlayer(it); it.loadedKey = "" }
        } else {
            refreshPackLabels()
            setupFloatingFromFolder(false)
        }
    }

    private fun setupPackControls() {
        spinnerPack.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (updatingSpinner) return
                if (isFirstSpinner) { isFirstSpinner = false; currentPackIndex = pos; loadPackMeta(); return }
                savePackMetaIfFilled(); currentPackIndex = pos
                editPackName.error = null; editPackDesc.error = null; loadPackMeta()
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        findViewById<Button>(R.id.btnRefreshFloating).setOnClickListener { setupFloatingFromFolder(true) }
        findViewById<Button>(R.id.btnSelectBatch).setOnClickListener {
            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
        }
        findViewById<Button>(R.id.btnVideoToGif).setOnClickListener {
            pickVideoOnly.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }
        findViewById<Button>(R.id.btnAddToWa).setOnClickListener {
            if (!requirePackMeta()) return@setOnClickListener
            savePackMeta()
            val packId = packIds[currentPackIndex]
            val total = packStickerCount(packId)
            if (total < 3) { Toast.makeText(this, "Minimal 3 stiker (sekarang $total).", Toast.LENGTH_LONG).show(); return@setOnClickListener }
            val i = Intent("com.whatsapp.intent.action.ENABLE_STICKER_PACK").apply {
                putExtra("sticker_pack_id", packId)
                putExtra("sticker_pack_authority", "com.leroux.wabatcher.stickerprovider")
                putExtra("sticker_pack_name", editPackName.text.toString().trim())
            }
            try { startActivityForResult(i, 200) } catch (_: Exception) {
                Toast.makeText(this, "WhatsApp tidak ditemukan.", Toast.LENGTH_LONG).show()
            }
        }
        findViewById<Button>(R.id.btnClearPack).setOnClickListener {
            AlertDialog.Builder(this).setTitle("Kosongkan Paket ${currentPackIndex + 1}?")
                .setMessage("Semua file stiker di slot ini akan dihapus.")
                .setPositiveButton("Hapus") { _, _ ->
                    File(filesDir, "packs/${packIds[currentPackIndex]}").deleteRecursively()
                    refreshPackLabels(); txtStatus.text = "Paket ${currentPackIndex + 1} dikosongkan."
                }.setNegativeButton("Batal", null).show()
        }
    }

    private fun setupMemeStudio() {
        memeCanvas.onEditTextRequest = { layer -> promptTextDialog(layer) }
        memeCanvas.onBrushStateChanged = { on -> UiStyle.styleBtn(btnToolBrush, if (on) UiStyle.DANGER else UiStyle.MUTED, radiusDp = 10) }

        findViewById<Button>(R.id.btnMemeUndo).setOnClickListener { memeCanvas.undo() }
        findViewById<Button>(R.id.btnMemeFront).setOnClickListener { memeCanvas.bringSelectedToFront() }
        findViewById<Button>(R.id.btnMemeDelete).setOnClickListener { memeCanvas.deleteSelected() }
        findViewById<Button>(R.id.btnMemeReset).setOnClickListener { memeCanvas.clearAll() }

        findViewById<Button>(R.id.btnToolBase).setOnClickListener { pickMemeBase.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        findViewById<Button>(R.id.btnToolAddImg).setOnClickListener { pickMemeOverlay.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        findViewById<Button>(R.id.btnToolText).setOnClickListener { promptTextDialog(null) }
        findViewById<Button>(R.id.btnToolCircle).setOnClickListener { memeCanvas.addRedCircle() }
        findViewById<Button>(R.id.btnToolArrow).setOnClickListener { memeCanvas.addArrow() }
        btnToolBrush.setOnClickListener {
            val next = !memeCanvas.brushMode; memeCanvas.brushMode = next
            UiStyle.styleBtn(btnToolBrush, if (next) UiStyle.DANGER else UiStyle.MUTED, radiusDp = 10)
            Toast.makeText(this, if (next) "Mode Kuas AKTIF" else "Mode Geser Layer", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.btnToolBg).setOnClickListener {
            val names = arrayOf("Abu Gelap", "Hitam", "Putih", "Hijau Chroma", "Hapus Foto Base")
            val cols = intArrayOf(Color.parseColor("#1E293B"), Color.BLACK, Color.WHITE, Color.parseColor("#00B140"), 0)
            AlertDialog.Builder(this).setTitle("Background Kanvas").setItems(names) { _, w ->
                if (w == 4) memeCanvas.setBaseBitmap(null) else memeCanvas.setBgColor(cols[w])
            }.show()
        }
        findViewById<Button>(R.id.btnToolColor).setOnClickListener {
            val names = arrayOf("Merah", "Putih", "Kuning", "Hijau WA", "Biru Cyan", "Pink", "Hitam")
            val hexes = arrayOf("#EF4444", "#FFFFFF", "#FACC15", "#25D366", "#38BDF8", "#F43F5E", "#000000")
            AlertDialog.Builder(this).setTitle("Pilih Warna").setItems(names) { _, w -> memeCanvas.updateActiveColor(Color.parseColor(hexes[w])) }.show()
        }
        findViewById<Button>(R.id.btnToolSize).setOnClickListener {
            val names = arrayOf("Kecil", "Sedang", "Besar", "Ekstra Besar")
            val st = floatArrayOf(8f, 14f, 22f, 34f); val tf = floatArrayOf(0.08f, 0.11f, 0.15f, 0.20f)
            AlertDialog.Builder(this).setTitle("Ukuran / Tebal").setItems(names) { _, w -> memeCanvas.updateActiveSize(st[w], tf[w]) }.show()
        }
        findViewById<Button>(R.id.btnMemeSave).setOnClickListener {
            if (!hasAllFilesAccess()) { Toast.makeText(this, "Izinkan akses semua file dulu!", Toast.LENGTH_LONG).show(); return@setOnClickListener }
            val out = File(memeDir(), "meme_${System.currentTimeMillis()}.png")
            saveBitmapPng(memeCanvas.renderBitmap(1024), out)
            Toast.makeText(this, "Disimpan: ${out.name}", Toast.LENGTH_LONG).show()
        }
        findViewById<Button>(R.id.btnMemeToSticker).setOnClickListener {
            if (!requirePackMeta()) { switchTab(false); return@setOnClickListener }
            val tmp = File(cacheDir, "canvas_${System.currentTimeMillis()}.png")
            saveBitmapPng(memeCanvas.renderBitmap(1024), tmp)
            addSingleFileAsSticker(tmp); switchTab(false)
        }
        findViewById<Button>(R.id.btnMemeShare).setOnClickListener {
            val tmp = File(cacheDir, "share_meme_${System.currentTimeMillis()}.png")
            saveBitmapPng(memeCanvas.renderBitmap(1024), tmp)
            shareFileToWhatsApp(tmp, "image/png")
        }
    }

    private fun promptTextDialog(existing: MemeCanvasView.TextLayer?) {
        val et = EditText(this).apply { hint = "Tulis teks meme (bisa Enter)"; setText(existing?.text ?: ""); minLines = 2 }
        AlertDialog.Builder(this).setTitle(if (existing == null) "Tambah Teks Bebas" else "Edit Teks")
            .setView(et).setPositiveButton("OK") { _, _ ->
                val t = et.text.toString().trim()
                if (t.isNotEmpty()) {
                    if (existing != null) { existing.text = t; memeCanvas.invalidate() } else memeCanvas.addTextLayer(t)
                }
            }.setNegativeButton("Batal", null).show()
    }

    override fun onResume() { super.onResume(); if (tabSticker.visibility == View.VISIBLE) setupFloatingFromFolder(false) }
    override fun onPause() { super.onPause(); slots.forEach { releasePlayer(it); it.loadedKey = "" } }
    override fun onDestroy() { slots.forEach { releasePlayer(it) }; super.onDestroy() }

    private fun initFloatingSlots() {
        val ids = listOf(R.id.floatMeme1, R.id.floatMeme2, R.id.floatMeme3)
        val badges = listOf(R.id.badgeMeme1, R.id.badgeMeme2, R.id.badgeMeme3)
        ids.forEachIndexed { idx, resId ->
            val iv = findViewById<ImageView>(resId)
            val bd = findViewById<TextView>(badges[idx]).apply { background = UiStyle.box(this@MainActivity, "#B30B1120", 6) }
            val parent = iv.parent as? FrameLayout ?: return@forEachIndexed
            parent.background = UiStyle.box(this, UiStyle.INPUT, 12, UiStyle.CARD_STROKE)
            val tv = TextureView(this).apply {
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
                visibility = View.GONE; isClickable = false
            }
            parent.addView(tv, 1)
            val my = PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, -6f, 6f)
            val rot = PropertyValuesHolder.ofFloat(View.ROTATION, if (idx % 2 == 0) -4f else 4f, if (idx % 2 == 0) 4f else -4f)
            ObjectAnimator.ofPropertyValuesHolder(parent, my, rot).apply {
                duration = (2000 + idx * 450).toLong(); repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE; interpolator = AccelerateDecelerateInterpolator(); start()
            }
            slots.add(SlotHolder(parent, iv, tv, bd))
        }
    }

    private fun hasAllFilesAccess() = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
    private fun memeDir() = File(Environment.getExternalStorageDirectory(), "imagememe").apply { mkdirs() }
    private fun packStickerCount(id: String) = File(filesDir, "packs/$id").listFiles()?.count { it.extension == "webp" } ?: 0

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
            "gif" -> MediaKind.GIF; "mp4", "mov", "webm", "3gp" -> MediaKind.MP4; else -> MediaKind.IMAGE
        }
    }

    private fun asciiMatch(b: ByteArray, off: Int, t: String): Boolean {
        if (off < 0 || off + t.length > b.size) return false
        for (i in t.indices) if (b[off + i] != t[i].code.toByte()) return false
        return true
    }

    private fun setupFloatingFromFolder(force: Boolean) {
        if (!hasAllFilesAccess()) { txtStatus.text = "Aktifkan izin Akses semua file untuk /imagememe."; return }
        val allowed = setOf("jpg", "jpeg", "png", "webp", "gif", "mp4", "mov", "webm", "3gp")
        val files = memeDir().listFiles()?.filter { it.isFile && it.extension.lowercase() in allowed }?.sortedByDescending { it.lastModified() } ?: emptyList()
        val info = mutableListOf<String>()
        slots.forEachIndexed { idx, slot ->
            if (idx < files.size) {
                val f = files[idx]; val kind = detectMediaKind(f)
                val key = "${f.absolutePath}_${f.lastModified()}_$kind"
                slot.badge.text = if (kind == MediaKind.ANIM_WEBP) "WEBP" else kind.name
                slot.badge.visibility = View.VISIBLE; info.add("${idx + 1}.${f.name}[${slot.badge.text}]")
                if (force || slot.loadedKey != key) {
                    slot.loadedKey = key; releasePlayer(slot)
                    if (kind == MediaKind.MP4) { slot.imageView.visibility = View.GONE; slot.textureView.visibility = View.VISIBLE; startLoopingVideo(slot, f) }
                    else { slot.textureView.visibility = View.GONE; slot.imageView.visibility = View.VISIBLE; loadAnimImg(f, kind, slot.imageView) }
                }
                slot.wrapper.setOnClickListener {
                    if (kind == MediaKind.MP4) showVideoActionDialog(f, slot) else showImageActionDialog(f, kind)
                }
            } else {
                releasePlayer(slot); slot.loadedKey = "empty"; slot.badge.visibility = View.GONE
                slot.textureView.visibility = View.GONE; slot.imageView.visibility = View.VISIBLE
                slot.imageView.setImageResource(android.R.drawable.ic_menu_gallery)
                slot.wrapper.setOnClickListener { Toast.makeText(this, "Taruh file di /storage/emulated/0/imagememe", Toast.LENGTH_LONG).show() }
            }
        }
        txtStatus.text = if (files.isEmpty()) "Folder /imagememe kosong." else "Floating: ${info.joinToString(", ")}"
    }

    private fun loadAnimImg(file: File, kind: MediaKind, iv: ImageView) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && (kind == MediaKind.GIF || kind == MediaKind.ANIM_WEBP)) {
            try {
                val d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)); iv.setImageDrawable(d)
                if (d is AnimatedImageDrawable) { d.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE; d.start(); iv.post { d.start() } }
                return
            } catch (_: Exception) {}
        }
        if (kind == MediaKind.GIF) {
            Glide.with(this).asGif().load(file).diskCacheStrategy(DiskCacheStrategy.NONE).skipMemoryCache(true).into(iv)
        } else {
            Glide.with(this).load(file).diskCacheStrategy(DiskCacheStrategy.NONE).skipMemoryCache(true).into(iv)
        }
    }

    private fun startLoopingVideo(slot: SlotHolder, file: File) {
        val tv = slot.textureView
        tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) = attachAndPlay(slot, file, st)
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { if (slot.videoW > 0 && slot.videoH > 0) applyCrop(tv, slot.videoW, slot.videoH) }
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
                setOnVideoSizeChangedListener { _, vw, vh -> slot.videoW = vw; slot.videoH = vh; applyCrop(slot.textureView, vw, vh) }
                setOnPreparedListener { it.start() }
                setOnErrorListener { _, _, _ -> runOnUiThread { slot.textureView.visibility = View.GONE; slot.imageView.visibility = View.VISIBLE; Glide.with(this@MainActivity).load(file).into(slot.imageView) }; true }
                prepareAsync()
            }
        } catch (_: Exception) { slot.textureView.visibility = View.GONE; slot.imageView.visibility = View.VISIBLE; Glide.with(this).load(file).into(slot.imageView) }
    }

    private fun applyCrop(tv: TextureView, vw: Int, vh: Int) {
        val w = tv.width.toFloat(); val h = tv.height.toFloat()
        if (w <= 0f || h <= 0f || vw <= 0 || vh <= 0) return
        val vr = vw.toFloat() / vh.toFloat(); val sr = w / h
        tv.setTransform(Matrix().apply { setScale(if (vr > sr) vr / sr else 1f, if (vr > sr) 1f else sr / vr, w / 2f, h / 2f) })
    }

    private fun releasePlayer(slot: SlotHolder) {
        try { slot.player?.stop() } catch (_: Exception) {}; try { slot.player?.release() } catch (_: Exception) {}
        slot.player = null; try { slot.surface?.release() } catch (_: Exception) {}; slot.surface = null
    }

    private fun showImageActionDialog(file: File, kind: MediaKind) {
        AlertDialog.Builder(this).setTitle(file.name).setItems(arrayOf("Edit di Meme Studio", "Jadikan Stiker Paket Aktif", "Kirim ke WhatsApp")) { _, w ->
            when (w) {
                0 -> { decodeFileSampled(file, 1024)?.let { memeCanvas.setBaseBitmap(it) }; switchTab(true) }
                1 -> addSingleFileAsSticker(file)
                2 -> shareFileToWhatsApp(file, if (kind == MediaKind.GIF) "image/gif" else if (kind == MediaKind.ANIM_WEBP) "image/webp" else "image/*")
            }
        }.show()
    }

    private fun showVideoActionDialog(file: File, slot: SlotHolder?) {
        val opts = arrayOf(
            if (slot != null) (if (slot.isMuted) "Nyalakan Suara" else "Bisukan Suara") else "Taruh di Floating",
            "Ubah jadi GIF (/imagememe)", "Edit Frame di Meme Studio", "Ambil Frame jadi Stiker", "Kirim Video ke WA"
        )
        AlertDialog.Builder(this).setTitle("${file.name} (MP4)").setItems(opts) { _, w ->
            when (w) {
                0 -> if (slot != null) {
                    val m = !slot.isMuted; if (!m) slots.forEach { it.isMuted = true; try { it.player?.setVolume(0f, 0f) } catch (_: Exception) {} }
                    slot.isMuted = m; val v = if (m) 0f else 1f; try { slot.player?.setVolume(v, v) } catch (_: Exception) {}
                } else if (hasAllFilesAccess()) { file.copyTo(File(memeDir(), "vid_${System.currentTimeMillis()}.mp4"), true); setupFloatingFromFolder(true) }
                1 -> convertVideoToGif(file)
                2 -> extractFrameFile(file)?.let { f -> decodeFileSampled(f, 1024)?.let { memeCanvas.setBaseBitmap(it) }; switchTab(true) }
                3 -> extractFrameFile(file)?.let { addSingleFileAsSticker(it) }
                4 -> shareFileToWhatsApp(file, "video/mp4")
            }
        }.show()
    }

    private fun extractFrameFile(file: File): File? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(file.absolutePath)
            val b = r.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
            val out = File(cacheDir, "fr_${System.currentTimeMillis()}.png")
            saveBitmapPng(b, out); b.recycle(); out
        } catch (_: Exception) { null } finally { try { r.release() } catch (_: Exception) {} }
    }

    private fun addSingleFileAsSticker(file: File) {
        if (!requirePackMeta()) return
        val outDir = File(filesDir, "packs/${packIds[currentPackIndex]}").apply { mkdirs() }
        val ex = packStickerCount(packIds[currentPackIndex])
        if (ex >= 30) { Toast.makeText(this, "Paket penuh (maks 30).", Toast.LENGTH_LONG).show(); return }
        runRustBatch(listOf(file.absolutePath), outDir, ex)
    }

    private fun runRustBatch(paths: List<String>, outDir: File, startIndex: Int) {
        if (!requirePackMeta()) return
        savePackMeta(); val doCrop = chkCrop.isChecked; val pName = editPackName.text.toString().trim()
        txtStatus.text = "Memproses ${paths.size} stiker dengan Rust..."
        Thread {
            val c = RustBridge.processBatch(paths.toTypedArray(), outDir.absolutePath, "", "", doCrop, startIndex)
            val total = outDir.listFiles()?.count { it.extension == "webp" } ?: c
            runOnUiThread { refreshPackLabels(); txtStatus.text = "Selesai! $total stiker di $pName (min. 3 untuk WA)." }
        }.start()
    }

    private fun convertVideoToGif(file: File) {
        if (!hasAllFilesAccess()) { Toast.makeText(this, "Izinkan akses semua file dulu!", Toast.LENGTH_LONG).show(); return }
        txtStatus.text = "Merakit GIF offline..."
        Thread {
            val ret = MediaMetadataRetriever(); var out: File? = null
            try {
                ret.setDataSource(file.absolutePath)
                val dur = (ret.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 3000L).coerceIn(200L, 4500L)
                val step = (dur / 30).coerceAtLeast(120L); val count = (dur / step).toInt().coerceIn(2, 30)
                val f0 = ret.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: throw IllegalStateException("Frame kosong")
                val r = minOf(320f / f0.width, 320f / f0.height, 1f)
                val ow = ((f0.width * r).toInt() / 2 * 2).coerceAtLeast(2); val oh = ((f0.height * r).toInt() / 2 * 2).coerceAtLeast(2); f0.recycle()
                val outFile = File(memeDir(), "gif_${System.currentTimeMillis()}.gif")
                out = outFile
                val enc = SimpleGifEncoder(outFile, ow, oh, (step / 10L).toInt().coerceIn(8, 20))
                for (i in 0 until count) {
                    val t = i * step * 1000L
                    val b = ret.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST) ?: ret.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
                    enc.addFrame(b); b.recycle()
                    runOnUiThread { txtStatus.text = "Merakit GIF... ${((i + 1) * 100) / count}%" }
                }
                enc.finish(); val done = outFile
                runOnUiThread { txtStatus.text = "GIF selesai: ${done.name} (${done.length() / 1024} KB)"; setupFloatingFromFolder(true) }
            } catch (e: Exception) {
                runCatching { out?.delete() }; runOnUiThread { txtStatus.text = "Gagal GIF: ${e.message}" }
            } finally { try { ret.release() } catch (_: Exception) {} }
        }.start()
    }

    private fun shareFileToWhatsApp(file: File, mime: String) {
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val i = Intent(Intent.ACTION_SEND).apply { type = mime; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); setPackage("com.whatsapp") }
        try { startActivity(i) } catch (_: Exception) { i.setPackage(null); startActivity(Intent.createChooser(i, "Kirim")) }
    }

    private fun copyUriToFile(uri: Uri, target: File): Boolean = try {
        contentResolver.openInputStream(uri)?.use { inp -> FileOutputStream(target).use { out -> inp.copyTo(out) } }
        target.exists() && target.length() > 0L
    } catch (_: Exception) { false }

    private fun saveBitmapPng(bmp: Bitmap, target: File) = FileOutputStream(target).use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }

    private fun decodeSampled(uri: Uri, maxDim: Int): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { dec, info, _ ->
                dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val m = maxOf(info.size.width, info.size.height)
                if (m > maxDim) { val s = maxDim.toFloat() / m; dec.setTargetSize((info.size.width * s).toInt().coerceAtLeast(1), (info.size.height * s).toInt().coerceAtLeast(1)) }
            }
        } else {
            val f = File(cacheDir, "tmp_dec.img"); if (copyUriToFile(uri, f)) decodeFileSampled(f, maxDim) else null
        }
    } catch (_: Exception) { null }

    private fun decodeFileSampled(file: File, maxDim: Int): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { dec, info, _ ->
                dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val m = maxOf(info.size.width, info.size.height)
                if (m > maxDim) { val s = maxDim.toFloat() / m; dec.setTargetSize((info.size.width * s).toInt().coerceAtLeast(1), (info.size.height * s).toInt().coerceAtLeast(1)) }
            }
        } else BitmapFactory.decodeFile(file.absolutePath)
    } catch (_: Exception) { null }

    private fun requirePackMeta(): Boolean {
        val n = editPackName.text.toString().trim(); val d = editPackDesc.text.toString().trim()
        var ok = true
        if (n.isEmpty()) { editPackName.error = "Wajib diisi!"; editPackName.requestFocus(); ok = false }
        if (d.isEmpty()) { editPackDesc.error = "Wajib diisi!"; if (ok) editPackDesc.requestFocus(); ok = false }
        if (!ok) Toast.makeText(this, "Isi Nama Paket & Deskripsi dulu!", Toast.LENGTH_LONG).show()
        return ok
    }

    private fun refreshPackLabels() {
        updatingSpinner = true
        val labels = packIds.mapIndexed { idx, id -> "Paket ${idx + 1} (${packStickerCount(id)}/30)" }
        spinnerPack.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        spinnerPack.setSelection(currentPackIndex)
        txtPackCount.text = "${packStickerCount(packIds[currentPackIndex])}/30"
        updatingSpinner = false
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
        txtPackCount.text = "${packStickerCount(id)}/30"
    }
}
