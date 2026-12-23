package com.leroux.wabatcher

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.*
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {

    private val packIds = arrayOf("paket_1", "paket_2", "paket_3")
    private var currentPackIndex = 0

    private lateinit var editPackName: EditText
    private lateinit var editPackDesc: EditText
    private lateinit var editTopText: EditText
    private lateinit var editBottomText: EditText
    private lateinit var txtStatus: TextView
    private lateinit var chkCrop: CheckBox

    private val pickImages = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(30)
    ) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        savePackMeta()
        val packId = packIds[currentPackIndex]
        val tempDir = File(cacheDir, "temp_in").apply { mkdirs() }
        val outDir = File(filesDir, "packs/$packId").apply {
            deleteRecursively()
            mkdirs()
        }
        val paths = uris.take(30).mapIndexed { idx, uri ->
            val tmpFile = File(tempDir, "in_$idx.img")
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmpFile).use { output -> input.copyTo(output) }
            }
            tmpFile.absolutePath
        }
        runRustBatch(paths, outDir, 0)
    }

    private fun runRustBatch(paths: List<String>, outDir: File, startIndex: Int) {
        val doCrop = chkCrop.isChecked
        txtStatus.text = "Memproses ${paths.size} stiker dengan Rust..."
        Thread {
            val count = RustBridge.processBatch(
                paths.toTypedArray(),
                outDir.absolutePath,
                editTopText.text.toString(),
                editBottomText.text.toString(),
                doCrop,
                startIndex
            )
            val total = outDir.listFiles()?.count { it.extension == "webp" } ?: count
            runOnUiThread {
                txtStatus.text = "Selesai! Total $total stiker di ${editPackName.text} (min. 3 untuk WA)."
            }
        }.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
                Toast.makeText(
                    this,
                    "Izinkan akses semua file agar folder /imagememe terbaca otomatis!",
                    Toast.LENGTH_LONG
                ).show()
            } catch (_: Exception) {
            }
        }

        val spinner: Spinner = findViewById(R.id.spinnerPack)
        editPackName = findViewById(R.id.editPackName)
        editPackDesc = findViewById(R.id.editPackDesc)
        editTopText = findViewById(R.id.editTopText)
        editBottomText = findViewById(R.id.editBottomText)
        txtStatus = findViewById(R.id.txtStatus)
        chkCrop = findViewById(R.id.chkCropSquare)

        setupFloatingFromFolder()

        spinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            arrayOf("Paket 1", "Paket 2", "Paket 3")
        )
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                currentPackIndex = pos
                loadPackMeta()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        findViewById<Button>(R.id.btnSelectBatch).setOnClickListener {
            pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }

        findViewById<Button>(R.id.btnAddToWa).setOnClickListener {
            savePackMeta()
            val packId = packIds[currentPackIndex]
            val intent = Intent("com.whatsapp.intent.action.ENABLE_STICKER_PACK").apply {
                putExtra("sticker_pack_id", packId)
                putExtra("sticker_pack_authority", "com.leroux.wabatcher.stickerprovider")
                putExtra("sticker_pack_name", editPackName.text.toString())
            }
            try {
                startActivityForResult(intent, 200)
            } catch (_: Exception) {
                Toast.makeText(this, "Minimal 3 stiker atau WA belum terinstal!", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        setupFloatingFromFolder()
    }

    private fun loadAnimatedMedia(file: File, iv: ImageView) {
        val ext = file.extension.lowercase()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && (ext == "gif" || ext == "webp")) {
            try {
                val source = ImageDecoder.createSource(file)
                val drawable = ImageDecoder.decodeDrawable(source)
                iv.setImageDrawable(drawable)
                if (drawable is AnimatedImageDrawable) {
                    drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                    drawable.start()
                }
                return
            } catch (_: Exception) {
                // fallback ke Glide di bawah
            }
        }

        if (ext == "gif") {
            Glide.with(this)
                .asGif()
                .load(file)
                .diskCacheStrategy(DiskCacheStrategy.NONE)
                .skipMemoryCache(true)
                .into(iv)
        } else {
            Glide.with(this)
                .load(file)
                .diskCacheStrategy(DiskCacheStrategy.NONE)
                .skipMemoryCache(true)
                .into(iv)
        }
    }

    private fun setupFloatingFromFolder() {
        val views = listOf<ImageView>(
            findViewById(R.id.floatMeme1),
            findViewById(R.id.floatMeme2),
            findViewById(R.id.floatMeme3)
        )
        val memeFolder = File(Environment.getExternalStorageDirectory(), "imagememe").apply { mkdirs() }
        val allowedExt = setOf("jpg", "jpeg", "png", "webp", "gif", "mp4")
        val mediaFiles = memeFolder.listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in allowedExt }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

        views.forEachIndexed { idx, iv ->
            if (iv.tag == null) {
                iv.tag = "anim"
                val my = PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, -10f, 10f)
                val rot = PropertyValuesHolder.ofFloat(
                    View.ROTATION,
                    if (idx % 2 == 0) -8f else 8f,
                    if (idx % 2 == 0) 8f else -8f
                )
                ObjectAnimator.ofPropertyValuesHolder(iv, my, rot).apply {
                    duration = (1800 + idx * 450).toLong()
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    interpolator = AccelerateDecelerateInterpolator()
                    start()
                }
            }

            if (idx < mediaFiles.size) {
                val file = mediaFiles[idx]
                loadAnimatedMedia(file, iv)
                iv.setOnClickListener {
                    if (file.extension.lowercase() == "mp4") {
                        shareMp4ToWhatsApp(file)
                    } else {
                        savePackMeta()
                        val outDir = File(filesDir, "packs/${packIds[currentPackIndex]}").apply { mkdirs() }
                        val ex = outDir.listFiles()?.count { it.extension == "webp" } ?: 0
                        if (ex < 30) runRustBatch(listOf(file.absolutePath), outDir, ex)
                    }
                }
            } else {
                iv.setImageResource(android.R.drawable.ic_menu_gallery)
                iv.setOnClickListener {
                    Toast.makeText(
                        this,
                        "Taruh foto/GIF/MP4 ke /storage/emulated/0/imagememe",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun shareMp4ToWhatsApp(file: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            setPackage("com.whatsapp")
        }
        try {
            startActivity(shareIntent)
        } catch (_: Exception) {
            shareIntent.setPackage(null)
            startActivity(Intent.createChooser(shareIntent, "Kirim Video/GIF Bersuara"))
        }
    }

    private fun savePackMeta() {
        val prefs = getSharedPreferences("packs_meta", Context.MODE_PRIVATE)
        val id = packIds[currentPackIndex]
        prefs.edit()
            .putString("${id}_name", editPackName.text.toString().ifBlank { "Paket ${currentPackIndex + 1}" })
            .putString("${id}_desc", editPackDesc.text.toString().ifBlank { "Leroux Batcher" })
            .apply()
    }

    private fun loadPackMeta() {
        val prefs = getSharedPreferences("packs_meta", Context.MODE_PRIVATE)
        val id = packIds[currentPackIndex]
        editPackName.setText(prefs.getString("${id}_name", "Paket ${currentPackIndex + 1}"))
        editPackDesc.setText(prefs.getString("${id}_desc", "Leroux Batcher"))
    }
}
