package com.leroux.wabatcher

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.AnimatedImageDrawable
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.*
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.*
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {

    private val packIds = Array(10) { "paket_${it + 1}" }
    private val defaultAssets = arrayOf("floating_memes/1_kiri.mp4", "floating_memes/2_tengah.jpg", "floating_memes/3_kanan.jpg")
    private val slotAccents = arrayOf("#6366F1", "#25D366", "#F59E0B")
    private var currentPackIndex = 0
    private var isFirstSpinner = true
    private var updatingSpinner = false
    private var pendingSlotIndex = -1
    private var pendingVideoForAudio: File? = null
    private var pendingPhotoForSound: Bitmap? = null
    private var videoPickMode = 0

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
        handlePickedUris(uris)
    }

    private val pickVideoOnly = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val mode = videoPickMode; videoPickMode = 0
        uri?.let { u ->
            val f = File(File(cacheDir, "temp_vid").apply { mkdirs() }, "src_${System.currentTimeMillis()}.mp4")
            if (!copyUriToFile(u, f)) { Toast.makeText(this, "Gagal baca video.", Toast.LENGTH_LONG).show(); return@let }
            when (mode) {
                1 -> convertVideoToGif(f)
                4 -> showGifOrSoundDialog(f)
                2 -> createSoundClip(f, null, true)
                3 -> { pendingVideoForAudio = f; pickAudioForClip.launch(arrayOf("audio/mp4", "audio/aac", "video/mp4")) }
                else -> showVideoActionDialog(f, null)
            }
        }
    }

    private val pickSlotReplace = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val idx = pendingSlotIndex; pendingSlotIndex = -1
        if (uri == null || idx !in 0..2) return@registerForActivityResult
        val mime = contentResolver.getType(uri)?.lowercase() ?: ""
        val ext = if (mime.startsWith("video/")) "mp4" else if (mime.contains("gif")) "gif" else "img"
        val customDir = File(filesDir, "floating_custom").apply { mkdirs() }
        val target = File(customDir, "slot_${idx + 1}.$ext")
        customDir.listFiles()?.filter { it.name.startsWith("slot_${idx + 1}.") }?.forEach { it.delete() }
        if (copyUriToFile(uri, target)) setupFloatingShowcase(true)
    }

    private val pickAudioForClip = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val vFile = pendingVideoForAudio; pendingVideoForAudio = null
        if (uri == null || vFile == null) return@registerForActivityResult
        val aFile = File(cacheDir, "aud_${System.currentTimeMillis()}.m4a")
        if (!copyUriToFile(uri, aFile)) { Toast.makeText(this, "Gagal baca audio.", Toast.LENGTH_LONG).show(); return@registerForActivityResult }
        createSoundClip(vFile, aFile, true)
    }

    private val pickPhotoForSound = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val u = uri ?: return@registerForActivityResult
        val bmp = decodeSampled(u, 1024)
        if (bmp == null) { Toast.makeText(this, "Gagal baca foto.", Toast.LENGTH_LONG).show(); return@registerForActivityResult }
        pendingPhotoForSound = bmp
        Toast.makeText(this, "Pilih suara (MP3 / M4A / AAC / video MP4)", Toast.LENGTH_SHORT).show()
        pickAudioForPhotoClip.launch(arrayOf("audio/*", "video/mp4"))
    }

    private val pickAudioForPhotoClip = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val bmp = pendingPhotoForSound; pendingPhotoForSound = null
        if (uri == null || bmp == null) { bmp?.recycle(); return@registerForActivityResult }
        val mime = (contentResolver.getType(uri) ?: "").lowercase()
        val ext = when { mime.contains("mp3") || mime.contains("mpeg") -> "mp3"; mime.contains("video") -> "mp4"; else -> "aud" }
        val aFile = File(cacheDir, "psnd_${System.currentTimeMillis()}.$ext")
        if (!copyUriToFile(uri, aFile)) { bmp.recycle(); Toast.makeText(this, "Gagal baca suara.", Toast.LENGTH_LONG).show(); return@registerForActivityResult }
        createPhotoSoundClip(bmp, aFile)
    }

    private val pickMemeBase = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { u -> decodeSampled(u, 1024)?.let { memeCanvas.setBaseBitmap(it) } }
    }

    private val pickMemeOverlay = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { u -> decodeSampled(u, 640)?.let { memeCanvas.addImageLayer(it) } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SupportHelper.installCrashHandler(this)
        setContentView(R.layout.activity_main)
        applySystemBarInsets()
        applyInsetsAndLegacyPerm()
        bindAndStyleViews()
        migrateOldDefaultsOnce()
        initFloatingSlots()
        setupTabs()
        setupPackControls()
        setupMemeStudio()
        refreshPackLabels()
        loadPackMeta()
        handleIncomingIntent(intent)
        Thread { SupportHelper.cleanTempCache(this) }.start()
        checkPendingCrashPrompt()
        if (SupportHelper.getPendingCrash(this) == null) {
            UpdateHelper.checkForUpdate(this, silent = true, showWhatsNewIfLatest = true)
        }
    }

    private fun checkPendingCrashPrompt() {
        val crash = SupportHelper.getPendingCrash(this) ?: return
        AlertDialog.Builder(this)
            .setTitle("App Sempat Tertutup")
            .setMessage("Terdeteksi crash di sesi sebelumnya. Mau kirim laporan otomatis ke GitHub biar cepat diperbaiki?")
            .setPositiveButton("Kirim Laporan") { _, _ -> openBugReport(crash) }
            .setNegativeButton("Abaikan") { _, _ -> SupportHelper.clearPendingCrash(this) }
            .show()
    }

    private fun openBugReport(crash: String? = null) {
        val summary = "Paket ${currentPackIndex + 1} (${packStickerCount(packIds[currentPackIndex])}/30)"
        SupportHelper.openBugReportDialog(this, txtStatus.text?.toString().orEmpty(), summary, crash)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun applyInsetsAndLegacyPerm() {
        val root = findViewById<View>(R.id.rootContainer)
        val p = UiStyle.dp(this, 12)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(p + sys.left, p + sys.top, p + sys.right, p + sys.bottom)
            insets
        }
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.M..Build.VERSION_CODES.P) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE), 101)
            }
        }
    }

    private fun handleIncomingIntent(i: Intent?) {
        if (i == null) return
        val action = i.action ?: return
        when (action) {
            WaHooks.ACTION_QUICK_STICKER -> {
                switchTab(false)
                pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                i.action = Intent.ACTION_MAIN
                return
            }
            WaHooks.ACTION_QUICK_GIF -> {
                switchTab(false)
                videoPickMode = 1
                pickVideoOnly.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                i.action = Intent.ACTION_MAIN
                return
            }
            WaHooks.ACTION_QUICK_MEME -> {
                switchTab(true)
                i.action = Intent.ACTION_MAIN
                return
            }
        }
        if (action == Intent.ACTION_EDIT) {
            val uri = i.data ?: getStreamUri(i)
            if (uri != null) { switchTab(false); handlePickedUris(listOf(uri)) }
            i.action = Intent.ACTION_MAIN
            return
        }
        if (action == Intent.ACTION_SEND) {
            val type = i.type?.lowercase() ?: ""
            if (type == "text/plain") {
                val txt = i.getStringExtra(Intent.EXTRA_TEXT) ?: return
                val cleanUrl = SupportHelper.extractFirstUrl(txt)
                val platform = WaHooks.detectSocialPlatform(cleanUrl)
                txtStatus.text = "Link $platform diterima: ${(cleanUrl ?: txt).take(55)}"
                val builder = AlertDialog.Builder(this)
                    .setTitle("Link $platform Diterima")
                    .setMessage("Aplikasi 100% offline belum bisa download langsung dari link IG / TikTok / Pinterest / FB:\n\n$txt\n\nUnduh dulu foto/videonya lewat browser atau app aslinya, lalu pilih/share filenya ke sini.")
                    .setPositiveButton("Pilih Galeri") { _, _ ->
                        pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                if (cleanUrl != null) {
                    builder.setNeutralButton("Buka Link") { _, _ ->
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(cleanUrl))) }
                    }
                    builder.setNegativeButton("Salin Link") { _, _ ->
                        SupportHelper.copyToClipboard(this, "SosmedLink", cleanUrl)
                        Toast.makeText(this, "Link disalin!", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    builder.setNegativeButton("Tutup", null)
                }
                builder.show()
            } else {
                val uri = getStreamUri(i) ?: return
                switchTab(false)
                handlePickedUris(listOf(uri))
            }
        } else if (action == Intent.ACTION_SEND_MULTIPLE) {
            val list = getStreamUriList(i)
            if (list.isNotEmpty()) { switchTab(false); handlePickedUris(list) }
        }
        i.action = Intent.ACTION_MAIN
    }

    @Suppress("DEPRECATION")
    private fun getStreamUri(i: Intent): Uri? = if (Build.VERSION.SDK_INT >= 33) {
        i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
    } else i.getParcelableExtra(Intent.EXTRA_STREAM)

    @Suppress("DEPRECATION")
    private fun getStreamUriList(i: Intent): List<Uri> = if (Build.VERSION.SDK_INT >= 33) {
        i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) ?: emptyList()
    } else i.getParcelableArrayListExtra(Intent.EXTRA_STREAM) ?: emptyList()

    private fun handlePickedUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        savePackMeta()
        val imgs = mutableListOf<Uri>(); val vids = mutableListOf<Uri>()
        uris.take(30).forEach { u ->
            if ((contentResolver.getType(u)?.lowercase() ?: "").startsWith("video/")) vids.add(u) else imgs.add(u)
        }
        if (imgs.isNotEmpty()) {
            val packId = packIds[currentPackIndex]
            val outDir = File(filesDir, "packs/$packId").apply { mkdirs() }
            val existing = packStickerCount(packId)
            val remaining = 30 - existing
            if (remaining <= 0) {
                Toast.makeText(this, "Paket sudah penuh (30/30). Pilih slot lain atau hapus sebagian stiker.", Toast.LENGTH_LONG).show()
                return
            }
            val targetImgs = imgs.take(remaining)
            val tmpDir = File(cacheDir, "temp_in").apply { deleteRecursively(); mkdirs() }
            txtStatus.text = "Menyiapkan ${targetImgs.size} gambar..."
            Thread {
                val paths = targetImgs.mapIndexedNotNull { idx, u ->
                    val png = File(tmpDir, "in_$idx.png")
                    val bmp = decodeSampled(u, 1024)
                    if (bmp != null) { saveBitmapPng(bmp, png); bmp.recycle(); png.absolutePath }
                    else { val raw = File(tmpDir, "in_$idx.img"); if (copyUriToFile(u, raw)) raw.absolutePath else null }
                }
                runOnUiThread {
                    if (paths.isNotEmpty()) runRustBatch(paths, outDir)
                    else txtStatus.text = "Format gambar tidak didukung."
                }
            }.start()
        }
        if (vids.isNotEmpty()) {
            val f = File(File(cacheDir, "temp_vid").apply { mkdirs() }, "shared_${System.currentTimeMillis()}.mp4")
            if (copyUriToFile(vids.first(), f)) showVideoActionDialog(f, null)
            else Toast.makeText(this, "Gagal membaca video.", Toast.LENGTH_LONG).show()
        }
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

        UiStyle.styleBtn(findViewById(R.id.btnPatchNotes), "#1E293B", "#93C5FD", 10, "#3B82F6")
        UiStyle.styleBtn(findViewById(R.id.btnReportBug), "#3B1D2A", "#FBCFE8", 10, "#EC4899")
        UiStyle.styleBtn(findViewById(R.id.btnViewPack), UiStyle.MUTED, radiusDp = 8)
        UiStyle.styleBtn(findViewById(R.id.btnRefreshFloating), UiStyle.MUTED)
        UiStyle.styleBtn(findViewById(R.id.btnSelectBatch), UiStyle.INDIGO)
        UiStyle.styleBtn(findViewById(R.id.btnVideoToGif), UiStyle.AMBER, "#1E1400")
        UiStyle.styleBtn(findViewById(R.id.btnPhotoSound), "#1E293B", "#FDE68A", 12, UiStyle.AMBER)
        UiStyle.styleBtn(findViewById(R.id.btnAddToWa), UiStyle.WA_GREEN, "#062A13")
        UiStyle.styleBtn(findViewById(R.id.btnClearPack), UiStyle.INPUT, "#FCA5A5", 10, UiStyle.DANGER)

        listOf(R.id.btnMemeUndo, R.id.btnMemeFront, R.id.btnMemeReset).forEach { UiStyle.styleBtn(findViewById(it), UiStyle.MUTED, radiusDp = 10) }
        UiStyle.styleBtn(findViewById(R.id.btnMemeDelete), "#451A1A", "#FCA5A5", 10, UiStyle.DANGER)
        listOf(R.id.btnToolBase, R.id.btnToolBg, R.id.btnToolAddImg, R.id.btnToolText, R.id.btnToolCircle, R.id.btnToolArrow, R.id.btnToolBrush, R.id.btnToolColor, R.id.btnToolSize)
            .forEach { UiStyle.styleBtn(findViewById(it), UiStyle.MUTED, radiusDp = 10) }
        UiStyle.styleBtn(findViewById(R.id.btnMemeSave), UiStyle.MUTED)
        UiStyle.styleBtn(findViewById(R.id.btnMemeToSticker), UiStyle.INDIGO)
        UiStyle.styleBtn(findViewById(R.id.btnMemeSound), UiStyle.AMBER, "#1E1400")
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
        if (memeMode) { slots.forEach { releasePlayer(it); it.loadedKey = "" } }
        else { refreshPackLabels(); setupFloatingShowcase(false) }
    }

    private fun setupPackControls() {
        findViewById<Button>(R.id.btnPatchNotes).setOnClickListener { UpdateHelper.showPatchNotesDialog(this) }
        findViewById<Button>(R.id.btnReportBug).setOnClickListener { openBugReport(null) }
        val openViewer = {
            val id = packIds[currentPackIndex]
            val title = editPackName.text.toString().trim().ifEmpty { "Paket ${currentPackIndex + 1}" }
            SupportHelper.showPackViewerDialog(this, File(filesDir, "packs/$id"), title) {
                bumpPackVersion(id); refreshPackLabels()
            }
        }
        findViewById<Button>(R.id.btnViewPack).setOnClickListener { openViewer() }
        txtPackCount.setOnClickListener { openViewer() }

        spinnerPack.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (updatingSpinner) return
                if (isFirstSpinner) { isFirstSpinner = false; currentPackIndex = pos; loadPackMeta(); return }
                savePackMeta(); currentPackIndex = pos
                editPackName.error = null; loadPackMeta()
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        findViewById<Button>(R.id.btnRefreshFloating).setOnClickListener {
            File(filesDir, "floating_custom").deleteRecursively()
            setupFloatingShowcase(true)
            Toast.makeText(this, "Kembali ke 3 aset default!", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.btnSelectBatch).setOnClickListener {
            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        findViewById<Button>(R.id.btnVideoToGif).setOnClickListener {
            videoPickMode = 4
            pickVideoOnly.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }
findViewById<Button>(R.id.btnPhotoSound).setOnClickListener {
            pickPhotoForSound.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        findViewById<Button>(R.id.btnAddToWa).setOnClickListener {
            savePackMeta()
            val packId = packIds[currentPackIndex]
            val total = packStickerCount(packId)
            if (total < 3) {
                Toast.makeText(this, "Minimal 3 stiker di paket ini (sekarang $total).", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            val name = editPackName.text.toString().trim()
            if (name.isEmpty()) promptNameAndExport(packId) else launchWaStickerIntent(packId, name)
        }
        findViewById<Button>(R.id.btnClearPack).setOnClickListener {
            AlertDialog.Builder(this).setTitle("Kosongkan Paket ${currentPackIndex + 1}?")
                .setMessage("Semua stiker di slot ini akan dihapus.")
                .setPositiveButton("Hapus") { _, _ ->
                    val id = packIds[currentPackIndex]
                    File(filesDir, "packs/$id").deleteRecursively()
                    bumpPackVersion(id); refreshPackLabels()
                    txtStatus.text = "Paket ${currentPackIndex + 1} dikosongkan."
                }.setNegativeButton("Batal", null).show()
        }
    }

    private fun promptNameAndExport(packId: String) {
        val pad = UiStyle.dp(this, 14)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        val etN = EditText(this).apply { hint = "Wajib: Nama Paket Stiker"; setSingleLine(true) }
        val etD = EditText(this).apply { hint = "Opsional: Deskripsi / Pembuat"; setText(editPackDesc.text.toString()) }
        box.addView(etN); box.addView(etD)
        val dlg = AlertDialog.Builder(this)
            .setTitle("Beri Nama Paket Dulu")
            .setView(box)
            .setPositiveButton("Kirim ke WA", null)
            .setNegativeButton("Batal", null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val n = etN.text.toString().trim()
                if (n.isEmpty()) { etN.error = "Nama paket wajib diisi!"; return@setOnClickListener }
                editPackName.setText(n)
                editPackDesc.setText(etD.text.toString().trim())
                savePackMeta(); dlg.dismiss()
                launchWaStickerIntent(packId, n)
            }
        }
        dlg.show()
    }

    private fun launchWaStickerIntent(packId: String, name: String) {
        WaHooks.launchPackExport(this, packId, name)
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
        }
        findViewById<Button>(R.id.btnToolBg).setOnClickListener {
            val cols = intArrayOf(Color.parseColor("#1E293B"), Color.BLACK, Color.WHITE, Color.parseColor("#00B140"), 0)
            AlertDialog.Builder(this).setTitle("Background Kanvas").setItems(arrayOf("Abu Gelap", "Hitam", "Putih", "Hijau Chroma", "Hapus Foto Base")) { _, w ->
                if (w == 4) memeCanvas.setBaseBitmap(null) else memeCanvas.setBgColor(cols[w])
            }.show()
        }
        findViewById<Button>(R.id.btnToolColor).setOnClickListener {
            val hexes = arrayOf("#EF4444", "#FFFFFF", "#FACC15", "#25D366", "#38BDF8", "#F43F5E", "#000000")
            AlertDialog.Builder(this).setTitle("Pilih Warna").setItems(arrayOf("Merah", "Putih", "Kuning", "Hijau WA", "Biru Cyan", "Pink", "Hitam")) { _, w -> memeCanvas.updateActiveColor(Color.parseColor(hexes[w])) }.show()
        }
        findViewById<Button>(R.id.btnToolSize).setOnClickListener {
            val st = floatArrayOf(8f, 14f, 22f, 34f); val tf = floatArrayOf(0.08f, 0.11f, 0.15f, 0.20f)
            AlertDialog.Builder(this).setTitle("Ukuran / Tebal").setItems(arrayOf("Kecil", "Sedang", "Besar", "Ekstra Besar")) { _, w -> memeCanvas.updateActiveSize(st[w], tf[w]) }.show()
        }
        findViewById<Button>(R.id.btnMemeSave).setOnClickListener {
            val tmp = File(cacheDir, "meme_${System.currentTimeMillis()}.png")
            saveBitmapPng(memeCanvas.renderBitmap(1024), tmp)
            val saved = MediaClipHelper.saveToGallery(this, tmp, "image/png", tmp.name, false)
            Toast.makeText(this, if (saved != null) "Tersimpan: $saved" else "Gagal simpan galeri.", Toast.LENGTH_LONG).show()
        }
        findViewById<Button>(R.id.btnMemeToSticker).setOnClickListener {
            val tmp = File(cacheDir, "canvas_${System.currentTimeMillis()}.png")
            saveBitmapPng(memeCanvas.renderBitmap(1024), tmp)
            addSingleFileAsSticker(tmp); switchTab(false)
        }
        findViewById<Button>(R.id.btnMemeSound).setOnClickListener {
            pendingPhotoForSound = memeCanvas.renderBitmap(512)
            Toast.makeText(this, "Pilih suara (MP3 / M4A / AAC / video MP4)", Toast.LENGTH_SHORT).show()
            pickAudioForPhotoClip.launch(arrayOf("audio/*", "video/mp4"))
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
                if (t.isNotEmpty()) { if (existing != null) { existing.text = t; memeCanvas.invalidate() } else memeCanvas.addTextLayer(t) }
            }.setNegativeButton("Batal", null).show()
    }

    override fun onResume() { super.onResume(); if (tabSticker.visibility == View.VISIBLE) setupFloatingShowcase(false) }
    override fun onPause() { super.onPause(); savePackMeta(); slots.forEach { releasePlayer(it); it.loadedKey = "" } }
    private fun applySystemBarInsets() {
        val root = findViewById<android.view.View?>(android.R.id.content) ?: return
        val baseLeft = root.paddingLeft
        val baseTop = root.paddingTop
        val baseRight = root.paddingRight
        val baseBottom = root.paddingBottom
        window.decorView.setBackgroundColor(android.graphics.Color.parseColor("#0B1120"))
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            val mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(0, mask)
        }
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                val bars = insets.getInsets(
                    android.view.WindowInsets.Type.systemBars() or
                        android.view.WindowInsets.Type.displayCutout() or
                        android.view.WindowInsets.Type.ime()
                )
                v.setPadding(
                    baseLeft + bars.left,
                    baseTop + bars.top,
                    baseRight + bars.right,
                    baseBottom + bars.bottom
                )
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(
                    baseLeft + insets.systemWindowInsetLeft,
                    baseTop + insets.systemWindowInsetTop,
                    baseRight + insets.systemWindowInsetRight,
                    baseBottom + insets.systemWindowInsetBottom
                )
            }
            insets
        }
        root.requestApplyInsets()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            slots.forEach { releasePlayer(it); it.loadedKey = "" }
            runCatching { Glide.get(this).clearMemory() }
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        slots.forEach { releasePlayer(it); it.loadedKey = "" }
        runCatching { Glide.get(this).clearMemory() }
    }

    override fun onDestroy() { slots.forEach { releasePlayer(it) }; super.onDestroy() }

    private fun initFloatingSlots() {
        val ids = listOf(R.id.floatMeme1, R.id.floatMeme2, R.id.floatMeme3)
        val badges = listOf(R.id.badgeMeme1, R.id.badgeMeme2, R.id.badgeMeme3)
        ids.forEachIndexed { idx, resId ->
            val iv = findViewById<ImageView>(resId)
            val bd = findViewById<TextView>(badges[idx]).apply { background = UiStyle.box(this@MainActivity, "#CC0B1120", 6, slotAccents[idx], 1) }
            val parent = iv.parent as? FrameLayout ?: return@forEachIndexed
            parent.background = UiStyle.box(this, UiStyle.INPUT, 14, slotAccents[idx], 2)
            UiStyle.roundClip(parent, 14)
            val tv = TextureView(this).apply {
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
                visibility = View.GONE; isClickable = false
            }
            parent.addView(tv, 1)
            val sx = PropertyValuesHolder.ofFloat(View.SCALE_X, 0.76f, 1.08f)
            val sy = PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.76f, 1.08f)
            val my = PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, 10f, -10f)
            val rot = PropertyValuesHolder.ofFloat(View.ROTATION, if (idx % 2 == 0) -6f else 6f, if (idx % 2 == 0) 6f else -6f)
            val alp = PropertyValuesHolder.ofFloat(View.ALPHA, 0.85f, 1.0f)
            ObjectAnimator.ofPropertyValuesHolder(parent, sx, sy, my, rot, alp).apply {
                duration = 1650L; startDelay = idx * 550L; repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE; interpolator = AccelerateDecelerateInterpolator(); start()
            }
            slots.add(SlotHolder(parent, iv, tv, bd))
        }
    }

    private fun packStickerCount(id: String) = File(filesDir, "packs/$id").listFiles()?.count { it.extension == "webp" } ?: 0

    private fun resolveSlotFile(idx: Int): Pair<File, Boolean>? {
        val custom = File(filesDir, "floating_custom").listFiles()?.firstOrNull { it.name.startsWith("slot_${idx + 1}.") }
        if (custom != null && custom.exists()) return custom to false
        val ap = defaultAssets[idx]
        val cached = File(cacheDir, "def_${ap.substringAfterLast('/')}")
        val ready = if (cached.exists() && cached.length() > 0L) cached else MediaClipHelper.copyAssetToCache(this, ap, cached.name)
        return ready?.let { it to true }
    }

    private fun setupFloatingShowcase(force: Boolean) {
        val labels = mutableListOf<String>()
        slots.forEachIndexed { idx, slot ->
            val resolved = resolveSlotFile(idx)
            if (resolved == null) {
                releasePlayer(slot); slot.loadedKey = "miss"; slot.badge.visibility = View.GONE
                slot.textureView.visibility = View.GONE; slot.imageView.visibility = View.VISIBLE
                slot.imageView.setImageResource(android.R.drawable.ic_menu_gallery)
                slot.wrapper.setOnLongClickListener { pendingSlotIndex = idx; pickSlotReplace.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)); true }
                return@forEachIndexed
            }
            val (file, isDefault) = resolved
            val kind = detectMediaKind(file)
            val key = "${file.absolutePath}_${file.lastModified()}_$kind"
            val tag = when (kind) { MediaKind.MP4 -> "MP4"; MediaKind.GIF -> "GIF"; MediaKind.ANIM_WEBP -> "WEBP"; else -> "FOTO" }
            slot.badge.text = tag; slot.badge.visibility = View.VISIBLE
            labels.add("${idx + 1}:${tag}${if (isDefault) "*" else ""}")
            if (force || slot.loadedKey != key) {
                slot.loadedKey = key; releasePlayer(slot)
                if (kind == MediaKind.MP4) { slot.imageView.visibility = View.GONE; slot.textureView.visibility = View.VISIBLE; startLoopingVideo(slot, file) }
                else { slot.textureView.visibility = View.GONE; slot.imageView.visibility = View.VISIBLE; loadAnimImg(file, kind, slot.imageView) }
            }
            slot.wrapper.setOnClickListener { if (kind == MediaKind.MP4) showVideoActionDialog(file, slot) else showImageActionDialog(file, kind) }
            slot.wrapper.setOnLongClickListener { pendingSlotIndex = idx; pickSlotReplace.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)); true }
        }
        txtStatus.text = "Showcase: ${labels.joinToString("  -  ")} (tap = aksi, tahan = ganti)"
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
        return when (file.extension.lowercase()) { "gif" -> MediaKind.GIF; "mp4", "mov", "webm", "3gp" -> MediaKind.MP4; else -> MediaKind.IMAGE }
    }

    private fun asciiMatch(b: ByteArray, off: Int, t: String): Boolean {
        if (off < 0 || off + t.length > b.size) return false
        for (i in t.indices) if (b[off + i] != t[i].code.toByte()) return false
        return true
    }

    private fun loadAnimImg(file: File, kind: MediaKind, iv: ImageView) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && (kind == MediaKind.GIF || kind == MediaKind.ANIM_WEBP)) {
            try {
                val d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)); iv.setImageDrawable(d)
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
        AlertDialog.Builder(this).setTitle(file.name).setItems(arrayOf("Edit di Meme Studio", "Jadikan Stiker Paket Aktif", "Kirim ke WhatsApp", "Foto + Suara (Klip MP4)")) { _, w ->
            when (w) {
                0 -> { decodeFileSampled(file, 1024)?.let { memeCanvas.setBaseBitmap(it) }; switchTab(true) }
                1 -> addSingleFileAsSticker(file)
                2 -> shareFileToWhatsApp(file, if (kind == MediaKind.GIF) "image/gif" else if (kind == MediaKind.ANIM_WEBP) "image/webp" else "image/*")
                3 -> {
                    val bmp = decodeFileSampled(file, 1024)
                    if (bmp != null) {
                        pendingPhotoForSound = bmp
                        Toast.makeText(this, "Pilih suara (MP3 / M4A / AAC / video MP4)", Toast.LENGTH_SHORT).show()
                        pickAudioForPhotoClip.launch(arrayOf("audio/*", "video/mp4"))
                    }
                }
            }
        }.show()
    }

    private fun showGifOrSoundDialog(file: File) {
        val opts = arrayOf(
            "GIF Bersuara (MP4 <=9.5d ke WA)",
            "GIF Bisu (.gif ke Galeri)",
            "GIF Bersuara + Ganti Audio (M4A/AAC)"
        )
        AlertDialog.Builder(this)
            .setTitle("Pilih Output GIF")
            .setItems(opts) { _, w ->
                when (w) {
                    0 -> createSoundClip(file, null, true)
                    1 -> convertVideoToGif(file)
                    2 -> {
                        pendingVideoForAudio = file
                        pickAudioForClip.launch(arrayOf("audio/mp4", "audio/aac", "video/mp4"))
                    }
                }
            }.show()
    }

    private fun showVideoActionDialog(file: File, slot: SlotHolder?) {
        val opts = arrayOf(
            if (slot != null) (if (slot.isMuted) "Nyalakan Suara Preview" else "Bisukan Suara Preview") else "GIF Bersuara (MP4 <=9.5d)",
            "GIF Bersuara + Ganti Audio (M4A/AAC)", "Ubah jadi GIF (Simpan Galeri)",
            "Edit Frame di Meme Studio", "Ambil Frame jadi Stiker", "Kirim Video Bersuara ke WA"
        )
        AlertDialog.Builder(this).setTitle("${file.name} (MP4)").setItems(opts) { _, w ->
            when (w) {
                0 -> if (slot != null) {
                    val m = !slot.isMuted; if (!m) slots.forEach { it.isMuted = true; try { it.player?.setVolume(0f, 0f) } catch (_: Exception) {} }
                    slot.isMuted = m; val v = if (m) 0f else 1f; try { slot.player?.setVolume(v, v) } catch (_: Exception) {}
                } else createSoundClip(file, null, true)
                1 -> { pendingVideoForAudio = file; pickAudioForClip.launch(arrayOf("audio/mp4", "audio/aac", "video/mp4")) }
                2 -> convertVideoToGif(file)
                3 -> extractFrameFile(file)?.let { f -> decodeFileSampled(f, 1024)?.let { memeCanvas.setBaseBitmap(it) }; switchTab(true) }
                4 -> extractFrameFile(file)?.let { addSingleFileAsSticker(it) }
                5 -> shareFileToWhatsApp(file, "video/mp4")
            }
        }.show()
    }

    private fun createSoundClip(videoFile: File, audioOverride: File?, autoShare: Boolean = true) {
        txtStatus.text = "Memotong & menyiapkan klip bersuara..."
        Thread {
            val out = File(cacheDir, "sound_clip_${System.currentTimeMillis()}.mp4")
            val err = if (audioOverride != null) MediaClipHelper.replaceAudioMp4(videoFile, audioOverride, out)
            else if (MediaClipHelper.trimMp4(videoFile, out)) null else "Gagal potong MP4."
            runOnUiThread {
                if (err != null) {
                    if (audioOverride == null) {
                        txtStatus.text = "Codec tidak bisa dipotong, mengirim video asli ke WA..."
                        shareFileToWhatsApp(videoFile, "video/mp4")
                    } else { txtStatus.text = err; Toast.makeText(this, err, Toast.LENGTH_LONG).show() }
                    return@runOnUiThread
                }
                val saved = MediaClipHelper.saveToGallery(this, out, "video/mp4", out.name, true)
                txtStatus.text = "Klip siap & disimpan: ${saved ?: out.name}"
                if (autoShare) shareFileToWhatsApp(out, "video/mp4")
            }
        }.start()
    }

    private fun createPhotoSoundClip(photo: Bitmap, audioFile: File) {
        txtStatus.text = "Merakit Foto + Suara (<=9.5 detik)..."
        Thread {
            val out = File(cacheDir, "photo_sound_${System.currentTimeMillis()}.mp4")
            val err = try {
                PhotoAudioClipHelper.buildPhotoSoundMp4(photo, audioFile, out, cacheDir) { pct ->
                    runOnUiThread { txtStatus.text = "Merakit Foto + Suara... $pct%" }
                }
            } finally {
                photo.recycle()
                runCatching { audioFile.delete() }
            }
            runOnUiThread {
                if (err != null) {
                    txtStatus.text = err
                    Toast.makeText(this, err, Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val saved = MediaClipHelper.saveToGallery(this, out, "video/mp4", out.name, true)
                txtStatus.text = "Siap! Tersimpan di ${saved ?: out.name}. Pilih di Buat Stiker WA!"
                shareFileToWhatsApp(out, "video/mp4")
            }
        }.start()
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
        val packId = packIds[currentPackIndex]
        val outDir = File(filesDir, "packs/$packId").apply { mkdirs() }
        if (packStickerCount(packId) >= 30) { Toast.makeText(this, "Paket penuh (30/30).", Toast.LENGTH_LONG).show(); return }
        val png = File(cacheDir, "one_${System.currentTimeMillis()}.png")
        val bmp = decodeFileSampled(file, 1024)
        val path = if (bmp != null) { saveBitmapPng(bmp, png); bmp.recycle(); png.absolutePath } else file.absolutePath
        runRustBatch(listOf(path), outDir)
    }

    private fun runRustBatch(paths: List<String>, outDir: File) {
        val packId = packIds[currentPackIndex]
        val doCrop = chkCrop.isChecked
        val pLabel = editPackName.text.toString().trim().ifEmpty { "Paket ${currentPackIndex + 1}" }
        txtStatus.text = "Memproses ${paths.size} stiker dengan Rust..."
        Thread {
            val ts = System.currentTimeMillis()
            val tmpOut = File(cacheDir, "temp_out_$ts").apply { mkdirs() }
            RustBridge.processBatch(paths.toTypedArray(), tmpOut.absolutePath, "", "", doCrop, 0)
            val existing = packStickerCount(packId)
            val remain = (30 - existing).coerceAtLeast(0)
            val created = tmpOut.listFiles()?.filter { it.extension == "webp" }?.sortedBy { it.name } ?: emptyList()
            var added = 0
            created.take(remain).forEachIndexed { idx, f ->
                val dest = File(outDir, "s_${ts}_${String.format("%02d", idx)}.webp")
                if (runCatching { f.copyTo(dest, overwrite = true) }.isSuccess) added++
            }
            tmpOut.deleteRecursively()
            if (added > 0) bumpPackVersion(packId)
            val total = packStickerCount(packId)
            runOnUiThread {
                refreshPackLabels()
                txtStatus.text = "Ditambah $added stiker! Total $total/30 di $pLabel (min. 3 untuk WA)."
            }
        }.start()
    }

    private fun convertVideoToGif(file: File) {
        txtStatus.text = "Merakit GIF offline..."
        Thread {
            val ret = MediaMetadataRetriever(); var outFile: File? = null
            try {
                ret.setDataSource(file.absolutePath)
                val dur = (ret.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 3000L).coerceIn(200L, 4500L)
                val step = (dur / 30).coerceAtLeast(120L); val count = (dur / step).toInt().coerceIn(2, 30)
                val f0 = ret.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: throw IllegalStateException("Frame kosong")
                val r = minOf(320f / f0.width, 320f / f0.height, 1f)
                val ow = ((f0.width * r).toInt() / 2 * 2).coerceAtLeast(2); val oh = ((f0.height * r).toInt() / 2 * 2).coerceAtLeast(2); f0.recycle()
                val target = File(cacheDir, "gif_${System.currentTimeMillis()}.gif"); outFile = target
                val enc = SimpleGifEncoder(target, ow, oh, (step / 10L).toInt().coerceIn(8, 20))
                for (i in 0 until count) {
                    val t = i * step * 1000L
                    val b = ret.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST) ?: ret.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
                    enc.addFrame(b); b.recycle()
                    runOnUiThread { txtStatus.text = "Merakit GIF... ${((i + 1) * 100) / count}%" }
                }
                enc.finish()
                val saved = MediaClipHelper.saveToGallery(this, target, "image/gif", target.name, false)
                runOnUiThread { txtStatus.text = "GIF selesai (${target.length() / 1024} KB): ${saved ?: target.name}" }
            } catch (e: Exception) {
                runCatching { outFile?.delete() }; runOnUiThread { txtStatus.text = "Gagal GIF: ${e.message}" }
            } finally { try { ret.release() } catch (_: Exception) {} }
        }.start()
    }

    private fun shareFileToWhatsApp(file: File, mime: String) {
        WaHooks.shareFileSmart(this, file, mime)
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
        } else {
            val bo = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bo)
            var sample = 1
            while (maxOf(bo.outWidth, bo.outHeight) / sample > maxDim * 2) sample *= 2
            BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    } catch (_: Exception) { null }

    private fun bumpPackVersion(id: String) {
        val p = getSharedPreferences("packs_meta", Context.MODE_PRIVATE)
        p.edit().putInt("${id}_ver", p.getInt("${id}_ver", 1) + 1).apply()
    }

    private fun refreshPackLabels() {
        updatingSpinner = true
        spinnerPack.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, packIds.mapIndexed { idx, id -> "Paket ${idx + 1} (${packStickerCount(id)}/30)" })
        spinnerPack.setSelection(currentPackIndex)
        val cnt = packStickerCount(packIds[currentPackIndex])
        txtPackCount.text = "$cnt/30"
        txtPackCount.setTextColor(Color.parseColor(if (cnt >= 3) UiStyle.WA_GREEN else UiStyle.AMBER))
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
        val cnt = packStickerCount(id)
        txtPackCount.text = "$cnt/30"
        txtPackCount.setTextColor(Color.parseColor(if (cnt >= 3) UiStyle.WA_GREEN else UiStyle.AMBER))
    }
}
