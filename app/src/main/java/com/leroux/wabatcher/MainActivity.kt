package com.leroux.wabatcher

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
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

    private val pickImages = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris: List<Uri> ->
        if (uris.isEmpty()) return@registerForActivityResult
        savePackMeta()
        val packId = packIds[currentPackIndex]
        val tempDir = File(cacheDir, "temp_in").apply { mkdirs() }
        val outDir = File(filesDir, "packs/$packId").apply {
            deleteRecursively()
            mkdirs()
        }

        val limited = uris.take(30)
        val paths = mutableListOf<String>()
        limited.forEachIndexed { idx, uri ->
            val tmpFile = File(tempDir, "in_$idx.img")
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmpFile).use { output -> input.copyTo(output) }
            }
            paths.add(tmpFile.absolutePath)
        }

        txtStatus.text = "Memproses ${paths.size} stiker dengan Rust..."
        Thread {
            val count = RustBridge.processBatch(
                paths.toTypedArray(),
                outDir.absolutePath,
                editTopText.text.toString(),
                editBottomText.text.toString()
            )
            runOnUiThread {
                txtStatus.text = "Selesai! $count stiker tersimpan di ${editPackName.text}. Klik tombol 2 untuk kirim ke WA."
            }
        }.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val spinner = findViewById<Spinner>(R.id.spinnerPack)
        editPackName = findViewById(R.id.editPackName)
        editPackDesc = findViewById(R.id.editPackDesc)
        editTopText = findViewById(R.id.editTopText)
        editBottomText = findViewById(R.id.editBottomText)
        txtStatus = findViewById(R.id.txtStatus)

        val labels = arrayOf("Paket 1", "Paket 2", "Paket 3")
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)

        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                currentPackIndex = pos
                loadPackMeta()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        findViewById<Button>(R.id.btnSelectBatch).setOnClickListener {
            pickImages.launch("image/*")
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
            } catch (e: Exception) {
                Toast.makeText(this, "WhatsApp tidak ditemukan atau minimal harus ada 3 stiker!", Toast.LENGTH_LONG).show()
            }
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
