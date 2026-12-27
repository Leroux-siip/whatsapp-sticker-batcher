package com.leroux.wabatcher

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.UriMatcher
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File

class StickerContentProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "com.leroux.wabatcher.stickerprovider"
        private val MATCHER = UriMatcher(UriMatcher.NO_MATCH).apply {
            addURI(AUTHORITY, "metadata", 1)
            addURI(AUTHORITY, "metadata/*", 2)
            addURI(AUTHORITY, "stickers/*", 3)
            addURI(AUTHORITY, "stickers_asset/*/*", 4)
        }
    }

    override fun onCreate(): Boolean = true

    override fun query(uri: Uri, p: Array<out String>?, s: String?, sa: Array<out String>?, so: String?): Cursor? {
        val ctx = context ?: return null
        return when (MATCHER.match(uri)) {
            1, 2 -> buildMetadataCursor(ctx, uri.lastPathSegment)
            3 -> buildStickersCursor(ctx, uri.lastPathSegment ?: "paket_1")
            else -> null
        }
    }

    private fun buildMetadataCursor(ctx: Context, targetId: String?): Cursor {
        val cols = mutableListOf(
            "sticker_pack_identifier", "sticker_pack_name", "sticker_pack_publisher",
            "sticker_pack_icon", "android_play_store_link", "ios_app_download_link",
            "sticker_pack_publisher_email", "sticker_pack_publisher_website",
            "sticker_pack_privacy_policy_website", "sticker_pack_license_agreement_website",
            "image_data_version", "avoid_cache", "animated_sticker_pack"
        ).apply { addAll(WaHooks.extraMetadataColumns()) }.toTypedArray()
        val cursor = MatrixCursor(cols)
        val prefs = ctx.getSharedPreferences("packs_meta", Context.MODE_PRIVATE)
        val ids = if (targetId != null && targetId != "metadata") listOf(targetId)
        else (1..10).map { "paket_$it" }

        for (id in ids) {
            if (!id.matches(Regex("""^paket_(?:[1-9]|10)$"""))) continue
            val dir = File(ctx.filesDir, "packs/$id")
            val files = dir.listFiles()?.filter { it.extension == "webp" }?.sortedBy { it.name } ?: emptyList()
            if (files.size >= 3) {
                val name = prefs.getString("${id}_name", "")?.trim().orEmpty().ifEmpty { id }
                val desc = prefs.getString("${id}_desc", "")?.trim().orEmpty().ifEmpty { "WA Sticker Batcher" }
                val ver = prefs.getInt("${id}_ver", 1).toString()
                val anim = if (WaHooks.isAnimatedPack(ctx, id)) 1 else 0
                val row = mutableListOf<Any>(
                    id, name, desc, files.first().name, "", "", "", "", "", "", ver, 0, anim
                ).apply { addAll(WaHooks.extraMetadataValues()) }.toTypedArray()
                cursor.addRow(row)
            }
        }
        return cursor
    }

    private fun buildStickersCursor(ctx: Context, packId: String): Cursor {
        val cursor = MatrixCursor(arrayOf("sticker_file_name", "sticker_emoji"))
        if (!packId.matches(Regex("""^paket_(?:[1-9]|10)$"""))) return cursor
        val dir = File(ctx.filesDir, "packs/$packId")
        val files = dir.listFiles()?.filter { it.extension == "webp" }?.sortedBy { it.name } ?: emptyList()
        for (f in files) cursor.addRow(arrayOf(f.name, "\uD83D\uDE02"))
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val ctx = context ?: return null
        val segs = uri.pathSegments
        if (segs.size >= 3 && segs[0] == "stickers_asset") {
            val file = WaHooks.safeResolvePackFile(ctx, segs[1], segs[2]) ?: return null
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        return null
    }

    override fun getType(uri: Uri): String? = "vnd.android.cursor.item/vnd.$AUTHORITY.metadata"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
