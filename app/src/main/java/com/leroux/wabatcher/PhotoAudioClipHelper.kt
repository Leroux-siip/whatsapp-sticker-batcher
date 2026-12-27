package com.leroux.wabatcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

object PhotoAudioClipHelper {

    fun prepareSquareFrame(src: Bitmap, size: Int = 512, bgHex: String = "#0B1120"): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.parseColor(bgHex))
        if (src.width > 0 && src.height > 0) {
            val scale = minOf(size.toFloat() / src.width, size.toFloat() / src.height)
            val dw = src.width * scale
            val dh = src.height * scale
            val left = (size - dw) / 2f
            val top = (size - dh) / 2f
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            c.drawBitmap(src, null, RectF(left, top, left + dw, top + dh), paint)
        }
        return out
    }

    fun buildPhotoSoundMp4(
        photo: Bitmap,
        audioFile: File,
        dstMp4: File,
        cacheDir: File,
        onProgress: (Int) -> Unit
    ): String? {
        val info = inspectAudio(audioFile)
            ?: return "File tidak memiliki track suara yang bisa dibaca."
        val (mime, rawDurUs) = info
        var tempAac: File? = null
        val tempVid = File(cacheDir, "tmp_pvid_${System.currentTimeMillis()}.mp4")
        return try {
            onProgress(5)
            val aacReady: File
            val clipUs: Long
            if (mime == MediaFormat.MIMETYPE_AUDIO_AAC) {
                aacReady = audioFile
                clipUs = rawDurUs
            } else {
                tempAac = File(cacheDir, "tmp_paac_${System.currentTimeMillis()}.m4a")
                val outUs = transcodeToAacM4a(audioFile, tempAac!!, 9_500_000L)
                if (outUs <= 0L) {
                    return "Gagal konversi audio ($mime) ke AAC. Coba file MP3/M4A atau video MP4 lain."
                }
                aacReady = tempAac!!
                clipUs = outUs.coerceIn(1_000_000L, 9_500_000L)
            }
            onProgress(25)
            val frame = prepareSquareFrame(photo, 512)
            val vidOk = try {
                encodeStaticVideo(frame, tempVid, clipUs, 10) { p ->
                    onProgress(25 + (p * 65) / 100)
                }
            } finally {
                frame.recycle()
            }
            if (!vidOk) return "Gagal membuat video H.264 dari foto di perangkat ini."
            onProgress(92)
            val err = MediaClipHelper.replaceAudioMp4(tempVid, aacReady, dstMp4, clipUs)
            if (err == null) onProgress(100)
            err
        } catch (e: Exception) {
            runCatching { dstMp4.delete() }
            "Gagal merakit klip: ${e.message}"
        } finally {
            runCatching { tempVid.delete() }
            tempAac?.let { runCatching { it.delete() } }
        }
    }

    private fun inspectAudio(file: File): Pair<String, Long>? {
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(file.absolutePath)
            var foundMime: String? = null
            var durUs = -1L
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME) ?: ""
                if (m.startsWith("audio/")) {
                    foundMime = m
                    if (f.containsKey(MediaFormat.KEY_DURATION)) durUs = f.getLong(MediaFormat.KEY_DURATION)
                    break
                }
            }
            val mime = foundMime ?: return null
            if (durUs <= 0L) {
                val ret = MediaMetadataRetriever()
                try {
                    ret.setDataSource(file.absolutePath)
                    val ms = ret.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 5000L
                    durUs = ms * 1000L
                } catch (_: Exception) {
                    durUs = 5_000_000L
                } finally {
                    try { ret.release() } catch (_: Exception) {}
                }
            }
            mime to durUs.coerceIn(1_000_000L, 9_500_000L)
        } catch (_: Exception) {
            null
        } finally {
            try { ex.release() } catch (_: Exception) {}
        }
    }

    private fun encodeStaticVideo(
        frame: Bitmap,
        dst: File,
        durationUs: Long,
        fps: Int,
        onProgress: (Int) -> Unit
    ): Boolean {
        val size = 512
        val frameCount = ((durationUs / 1_000_000.0) * fps).toInt().coerceIn(10, 95)
        val intervalMs = 1000L / fps
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var surface: android.view.Surface? = null
        var muxStarted = false
        var vTrack = -1
        val info = MediaCodec.BufferInfo()

        fun drain(eos: Boolean) {
            val enc = encoder ?: return
            val mux = muxer ?: return
            var loops = 0
            while (loops < if (eos) 120 else 20) {
                val idx = enc.dequeueOutputBuffer(info, 10_000L)
                if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (!eos) break
                    loops++
                } else if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (!muxStarted) {
                        vTrack = mux.addTrack(enc.outputFormat)
                        mux.start()
                        muxStarted = true
                    }
                } else if (idx >= 0) {
                    val ob = enc.getOutputBuffer(idx)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0
                    if (info.size > 0 && muxStarted && ob != null) {
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        mux.writeSampleData(vTrack, ob, info)
                    }
                    enc.releaseOutputBuffer(idx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }
        }

        return try {
            val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, size, size).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 600_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder!!.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = encoder!!.createInputSurface()
            muxer = MediaMuxer(dst.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            encoder!!.start()

            for (i in 0 until frameCount) {
                val c = surface!!.lockCanvas(null)
                c.drawBitmap(frame, 0f, 0f, null)
                surface!!.unlockCanvasAndPost(c)
                drain(false)
                onProgress(((i + 1) * 100) / frameCount)
                if (i + 1 < frameCount) Thread.sleep(intervalMs)
            }
            encoder!!.signalEndOfInputStream()
            drain(true)
            muxStarted && dst.exists() && dst.length() > 0L
        } catch (_: Exception) {
            runCatching { dst.delete() }
            false
        } finally {
            try { surface?.release() } catch (_: Exception) {}
            try { encoder?.stop() } catch (_: Exception) {}
            try { encoder?.release() } catch (_: Exception) {}
            if (muxStarted) try { muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
        }
    }

    private fun transcodeToAacM4a(src: File, dstM4a: File, maxUs: Long): Long {
        val ex = MediaExtractor()
        var dec: MediaCodec? = null
        var enc: MediaCodec? = null
        var mux: MediaMuxer? = null
        var muxStarted = false
        var aTrack = -1
        var sr = 44100
        var ch = 2
        var totalPcmBytes = 0L
        var lastPts = 0L
        var pcmBuf = ByteArray(0)
        val dInfo = MediaCodec.BufferInfo()
        val eInfo = MediaCodec.BufferInfo()

        fun initEncoder(sampleRate: Int, channels: Int): Boolean {
            if (channels !in 1..2 || sampleRate <= 0) return false
            return try {
                sr = sampleRate
                ch = channels
                val encFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sr, ch).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, if (ch == 1) 64_000 else 128_000)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32768)
                }
                enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                enc!!.configure(encFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                enc!!.start()
                mux = MediaMuxer(dstM4a.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                true
            } catch (_: Exception) {
                false
            }
        }

        fun drainEnc(eos: Boolean) {
            val e = enc ?: return
            val m = mux ?: return
            var loops = 0
            while (loops < if (eos) 80 else 16) {
                val outIdx = e.dequeueOutputBuffer(eInfo, 10_000L)
                if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (!eos) break
                    loops++
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (!muxStarted) {
                        aTrack = m.addTrack(e.outputFormat)
                        m.start()
                        muxStarted = true
                    }
                } else if (outIdx >= 0) {
                    val ob = e.getOutputBuffer(outIdx)
                    if ((eInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) eInfo.size = 0
                    if (eInfo.size > 0 && muxStarted && ob != null) {
                        if (eInfo.presentationTimeUs < lastPts) eInfo.presentationTimeUs = lastPts
                        ob.position(eInfo.offset)
                        ob.limit(eInfo.offset + eInfo.size)
                        m.writeSampleData(aTrack, ob, eInfo)
                        lastPts = eInfo.presentationTimeUs + 1L
                    }
                    e.releaseOutputBuffer(outIdx, false)
                    if ((eInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }
        }

        fun feedEnc(bytes: ByteArray, len: Int) {
            val e = enc ?: return
            var off = 0
            var stuck = 0
            while (off < len && stuck < 100) {
                val inIdx = e.dequeueInputBuffer(10_000L)
                if (inIdx >= 0) {
                    stuck = 0
                    val ib = e.getInputBuffer(inIdx) ?: break
                    ib.clear()
                    val toCopy = minOf(ib.remaining(), len - off)
                    ib.put(bytes, off, toCopy)
                    val ptsUs = (totalPcmBytes * 1_000_000L) / (sr.toLong() * ch.toLong() * 2L)
                    totalPcmBytes += toCopy
                    e.queueInputBuffer(inIdx, 0, toCopy, ptsUs, 0)
                    off += toCopy
                } else {
                    stuck++
                }
                drainEnc(false)
            }
        }

        return try {
            ex.setDataSource(src.absolutePath)
            var tIdx = -1
            var inFmt: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME) ?: ""
                if (m.startsWith("audio/")) { tIdx = i; inFmt = f; break }
            }
            if (tIdx == -1 || inFmt == null) return -1L
            val mime = inFmt.getString(MediaFormat.KEY_MIME) ?: return -1L
            if (inFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sr = inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            if (inFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) ch = inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            if (ch !in 1..2) return -1L

            ex.selectTrack(tIdx)
            dec = MediaCodec.createDecoderByType(mime)
            dec!!.configure(inFmt, null, null, 0)
            dec!!.start()

            var exDone = false
            var decOutDone = false
            var firstPts = -1L
            var idle = 0

            while (!decOutDone && idle < 200) {
                if (!exDone) {
                    val inIdx = dec!!.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val ib = dec!!.getInputBuffer(inIdx)
                        val sz = if (ib != null) ex.readSampleData(ib, 0) else -1
                        val pts = ex.sampleTime
                        if (firstPts < 0L && pts >= 0L) firstPts = pts
                        val relPts = if (firstPts >= 0L) (pts - firstPts).coerceAtLeast(0L) else 0L
                        if (sz < 0 || relPts > maxUs) {
                            dec!!.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            exDone = true
                        } else {
                            dec!!.queueInputBuffer(inIdx, 0, sz, relPts, 0)
                            ex.advance()
                        }
                    }
                }
                val outIdx = dec!!.dequeueOutputBuffer(dInfo, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> idle++
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        idle = 0
                        val of = dec!!.outputFormat
                        val osr = if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) of.getInteger(MediaFormat.KEY_SAMPLE_RATE) else sr
                        val och = if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) of.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else ch
                        if (enc == null && !initEncoder(osr, och)) return -1L
                    }
                    outIdx >= 0 -> {
                        idle = 0
                        val ob = dec!!.getOutputBuffer(outIdx)
                        if (ob != null && dInfo.size > 0 && dInfo.offset >= 0 && dInfo.offset + dInfo.size <= ob.capacity()) {
                            if (pcmBuf.size < dInfo.size) pcmBuf = ByteArray(dInfo.size)
                            ob.position(dInfo.offset)
                            ob.limit(dInfo.offset + dInfo.size)
                            ob.get(pcmBuf, 0, dInfo.size)
                            if (enc == null && !initEncoder(sr, ch)) return -1L
                            feedEnc(pcmBuf, dInfo.size)
                        }
                        dec!!.releaseOutputBuffer(outIdx, false)
                        if ((dInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || lastPts >= maxUs) {
                            decOutDone = true
                        }
                    }
                }
            }

            if (enc != null) {
                var tries = 0
                while (tries < 40) {
                    val inIdx = enc!!.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val ptsUs = (totalPcmBytes * 1_000_000L) / (sr.toLong() * ch.toLong() * 2L)
                        enc!!.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        break
                    }
                    drainEnc(false)
                    tries++
                }
                drainEnc(true)
            }
            if (muxStarted && dstM4a.exists() && dstM4a.length() > 0L) lastPts else -1L
        } catch (_: Exception) {
            runCatching { dstM4a.delete() }
            -1L
        } finally {
            try { dec?.stop() } catch (_: Exception) {}
            try { dec?.release() } catch (_: Exception) {}
            try { enc?.stop() } catch (_: Exception) {}
            try { enc?.release() } catch (_: Exception) {}
            if (muxStarted) try { mux?.stop() } catch (_: Exception) {}
            try { mux?.release() } catch (_: Exception) {}
            try { ex.release() } catch (_: Exception) {}
        }
    }
}
