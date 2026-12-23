package com.leroux.wabatcher

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer

object MediaClipHelper {

    fun copyAssetToCache(ctx: Context, assetPath: String, cacheName: String): File? {
        return try {
            val out = File(ctx.cacheDir, cacheName)
            ctx.assets.open(assetPath).use { inp ->
                FileOutputStream(out).use { os -> inp.copyTo(os) }
            }
            if (out.exists() && out.length() > 0L) out else null
        } catch (_: Exception) { null }
    }

    fun trimMp4(src: File, dst: File, maxDurationUs: Long = 9_500_000L): Boolean {
        return muxTracks(src, null, dst, maxDurationUs)
    }

    fun replaceAudioMp4(videoSrc: File, audioSrc: File, dst: File, maxDurationUs: Long = 9_500_000L): String? {
        val checkEx = MediaExtractor()
        return try {
            checkEx.setDataSource(audioSrc.absolutePath)
            var hasAac = false
            for (i in 0 until checkEx.trackCount) {
                val mime = checkEx.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
                if (mime == "audio/mp4a-latm") { hasAac = true; break }
            }
            if (!hasAac) return "File audio harus format AAC/M4A (atau MP4) agar kompatibel di Android 5-16."
            if (muxTracks(videoSrc, audioSrc, dst, maxDurationUs)) null else "Gagal menggabungkan audio ke video."
        } catch (e: Exception) {
            "Audio error: ${e.message}"
        } finally {
            try { checkEx.release() } catch (_: Exception) {}
        }
    }

    private fun muxTracks(videoSrc: File, audioOverride: File?, dst: File, maxUs: Long): Boolean {
        val vEx = MediaExtractor()
        val aEx = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            vEx.setDataSource(videoSrc.absolutePath)
            val audioSrc = audioOverride ?: videoSrc
            aEx.setDataSource(audioSrc.absolutePath)

            var vTrack = -1
            var vRot = 0
            for (i in 0 until vEx.trackCount) {
                val f = vEx.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME) ?: ""
                if (m.startsWith("video/") && vTrack == -1) {
                    vTrack = i
                    if (f.containsKey(MediaFormat.KEY_ROTATION)) vRot = f.getInteger(MediaFormat.KEY_ROTATION)
                }
            }
            var aTrack = -1
            for (i in 0 until aEx.trackCount) {
                val m = aEx.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
                if (m == "audio/mp4a-latm" && aTrack == -1) aTrack = i
            }
            if (vTrack == -1) return false

            muxer = MediaMuxer(dst.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            if (vRot != 0) muxer.setOrientationHint(vRot)
            val outV = muxer.addTrack(vEx.getTrackFormat(vTrack))
            val outA = if (aTrack != -1) muxer.addTrack(aEx.getTrackFormat(aTrack)) else -1
            muxer.start()

            copyTrack(vEx, vTrack, muxer, outV, maxUs)
            if (aTrack != -1 && outA != -1) copyTrack(aEx, aTrack, muxer, outA, maxUs)

            muxer.stop()
            dst.exists() && dst.length() > 0L
        } catch (_: Exception) {
            runCatching { dst.delete() }
            false
        } finally {
            try { muxer?.release() } catch (_: Exception) {}
            try { vEx.release() } catch (_: Exception) {}
            try { aEx.release() } catch (_: Exception) {}
        }
    }

    private fun copyTrack(ex: MediaExtractor, trackIdx: Int, mux: MediaMuxer, outTrack: Int, maxUs: Long) {
        ex.selectTrack(trackIdx)
        val fmt = ex.getTrackFormat(trackIdx)
        val maxBuf = if (fmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
            fmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(256 * 1024)
        } else 1024 * 1024
        val buf = ByteBuffer.allocate(maxBuf)
        val info = MediaCodec.BufferInfo()
        var firstPts = -1L
        var lastPts = 0L
        while (true) {
            val sz = ex.readSampleData(buf, 0)
            if (sz < 0) break
            val pts = ex.sampleTime
            if (firstPts < 0L) firstPts = pts
            val relPts = (pts - firstPts).coerceAtLeast(lastPts)
            if (relPts > maxUs) break
            info.offset = 0
            info.size = sz
            info.presentationTimeUs = relPts
            info.flags = if ((ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            mux.writeSampleData(outTrack, buf, info)
            lastPts = relPts + 1L
            ex.advance()
        }
        ex.unselectTrack(trackIdx)
    }

    fun saveToGallery(ctx: Context, src: File, mime: String, fileName: String, isVideo: Boolean): String? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val col = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val dir = if (isVideo) "${Environment.DIRECTORY_MOVIES}/WAStickerBatcher" else "${Environment.DIRECTORY_PICTURES}/WAStickerBatcher"
                val cv = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, dir)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = ctx.contentResolver.insert(col, cv) ?: return null
                ctx.contentResolver.openOutputStream(uri)?.use { os -> src.inputStream().use { it.copyTo(os) } }
                cv.clear(); cv.put(MediaStore.MediaColumns.IS_PENDING, 0)
                ctx.contentResolver.update(uri, cv, null, null)
                "$dir/$fileName"
            } else {
                val base = Environment.getExternalStoragePublicDirectory(
                    if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
                )
                val folder = File(base, "WAStickerBatcher").apply { mkdirs() }
                val dest = File(folder, fileName)
                src.copyTo(dest, overwrite = true)
                @Suppress("DEPRECATION")
                ctx.sendBroadcast(Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, Uri.fromFile(dest)))
                dest.absolutePath
            }
        } catch (_: Exception) { null }
    }
}
