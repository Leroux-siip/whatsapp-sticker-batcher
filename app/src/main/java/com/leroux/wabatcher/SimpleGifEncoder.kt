package com.leroux.wabatcher

import android.graphics.Bitmap
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream

class SimpleGifEncoder(file: File, private val width: Int, private val height: Int, private val delayCs: Int = 12) {
    private val out = BufferedOutputStream(FileOutputStream(file), 32 * 1024)
    private val pixels = IntArray(width * height)
    private val indices = ByteArray(width * height)
    private val htKeys = IntArray(5003)
    private val htVals = IntArray(5003)

    init {
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        writeShort(width); writeShort(height)
        out.write(0xF7); out.write(0); out.write(0)
        for (r in 0..5) for (g in 0..5) for (b in 0..5) { out.write(r * 51); out.write(g * 51); out.write(b * 51) }
        for (k in 0..39) { val v = (k * 255) / 39; out.write(v); out.write(v); out.write(v) }
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 0x0B))
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(byteArrayOf(0x03, 0x01, 0, 0, 0))
    }

    fun addFrame(bitmap: Bitmap) {
        val scaled = if (bitmap.width != width || bitmap.height != height) Bitmap.createScaledBitmap(bitmap, width, height, true) else bitmap
        val argb = if (scaled.config == Bitmap.Config.HARDWARE) scaled.copy(Bitmap.Config.ARGB_8888, false) else scaled
        argb.getPixels(pixels, 0, width, 0, 0, width, height)
        for (i in pixels.indices) {
            val c = pixels[i]; val r = (c ushr 16) and 0xFF; val g = (c ushr 8) and 0xFF; val b = c and 0xFF
            indices[i] = if (maxOf(r, g, b) - minOf(r, g, b) < 12) {
                (216 + ((((r + g + b) / 3) * 39 + 127) / 255).coerceIn(0, 39)).toByte()
            } else {
                (((r * 5 + 127) / 255).coerceIn(0, 5) * 36 + ((g * 5 + 127) / 255).coerceIn(0, 5) * 6 + ((b * 5 + 127) / 255).coerceIn(0, 5)).toByte()
            }
        }
        if (argb !== scaled) argb.recycle()
        if (scaled !== bitmap) scaled.recycle()
        out.write(byteArrayOf(0x21, 0xF9.toByte(), 0x04, 0x04))
        writeShort(delayCs.coerceIn(4, 100)); out.write(0); out.write(0)
        out.write(0x2C); writeShort(0); writeShort(0); writeShort(width); writeShort(height); out.write(0)
        writeLzw()
    }

    private fun writeLzw() {
        out.write(8)
        if (indices.isEmpty()) { out.write(0); return }
        var nextCode = 258; var codeSize = 9
        htKeys.fill(-1)
        val w = SubBlockWriter(out)
        w.writeBits(256, codeSize)
        var prefix = indices[0].toInt() and 0xFF
        for (i in 1 until indices.size) {
            val k = indices[i].toInt() and 0xFF
            val key = (prefix shl 8) or k
            var slot = ((k shl 4) xor prefix) % 5003
            if (slot < 0) slot += 5003
            var found = -1
            while (htKeys[slot] != -1) {
                if (htKeys[slot] == key) { found = htVals[slot]; break }
                slot++; if (slot == 5003) slot = 0
            }
            if (found != -1) prefix = found else {
                w.writeBits(prefix, codeSize)
                if (nextCode < 4096) {
                    htKeys[slot] = key; htVals[slot] = nextCode++
                    if (nextCode > (1 shl codeSize) && codeSize < 12) codeSize++
                } else {
                    w.writeBits(256, codeSize); htKeys.fill(-1); nextCode = 258; codeSize = 9
                }
                prefix = k
            }
        }
        w.writeBits(prefix, codeSize); w.writeBits(257, codeSize); w.finish()
    }

    fun finish() { out.write(0x3B); out.flush(); out.close() }
    private fun writeShort(v: Int) { out.write(v and 0xFF); out.write((v ushr 8) and 0xFF) }

    private class SubBlockWriter(private val out: BufferedOutputStream) {
        private val block = ByteArray(255)
        private var len = 0; private var bits = 0; private var count = 0
        fun writeBits(code: Int, size: Int) {
            bits = bits or (code shl count); count += size
            while (count >= 8) {
                block[len++] = (bits and 0xFF).toByte()
                if (len == 255) { out.write(255); out.write(block, 0, 255); len = 0 }
                bits = bits ushr 8; count -= 8
            }
        }
        fun finish() {
            if (count > 0) { block[len++] = (bits and 0xFF).toByte(); bits = 0; count = 0 }
            if (len > 0) { out.write(len); out.write(block, 0, len); len = 0 }
            out.write(0)
        }
    }
}
