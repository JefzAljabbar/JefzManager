package com.jefz.manager

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.FaceDetector
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.concurrent.thread

/**
 * Deteksi isi foto (di perangkat, tanpa internet):
 *  - Screenshot: dari nama/folder.
 *  - Chart trading: screenshot/nama berbau trading + pola warna chart (latar gelap/terang + candle hijau/merah/biru).
 *  - Foto orang: FaceDetector bawaan Android (paling akurat untuk wajah menghadap depan).
 * Hasil disimpan di database, jadi tiap foto cuma dianalisis sekali.
 */
object Vision {
    private val hintRe = Regex("(xauusd|eurusd|gbpusd|usdjpy|btcusd|nas100|us30|mt4|mt5|metatrader|tradingview|candle|forex|chart)", RegexOption.IGNORE_CASE)
    private val shotRe = Regex("screen.*shot")

    fun isShot(path: String): Boolean {
        val low = path.lowercase()
        val n = low.substringAfterLast('/')
        return low.contains("/screenshot") || n.startsWith("screenshot") || shotRe.containsMatchIn(n)
    }

    /** return bit: 1 = chart trading, 2 = ada wajah */
    fun classify(path: String): Int {
        val shot = isShot(path)
        val hint = hintRe.containsMatchIn(path.substringAfterLast('/'))
        val b = decode(path) ?: return 0
        try {
            var tag = 0
            if (shot || hint) { if (looksLikeChart(b) || hint) tag = tag or 1 }
            else if (faces(b) > 0) tag = tag or 2
            return tag
        } finally { b.recycle() }
    }

    private fun decode(path: String): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var ss = 1
        while (maxOf(o.outWidth, o.outHeight) / ss > 640) ss *= 2
        var bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = ss }) ?: return null
        val rot = try {
            when (ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f }
        } catch (e: Exception) { 0f }
        if (rot != 0f) {
            val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rot) }, true)
            if (r !== bmp) { bmp.recycle(); bmp = r }
        }
        return bmp
    }

    private fun faces(b: Bitmap): Int {
        val w = b.width and 1.inv()
        if (w < 32 || b.height < 32) return 0
        val c = Bitmap.createBitmap(b, 0, 0, w, b.height).copy(Bitmap.Config.RGB_565, false) ?: return 0
        return try {
            val arr = arrayOfNulls<FaceDetector.Face>(3)
            val n = FaceDetector(c.width, c.height, 3).findFaces(c, arr)
            (0 until n).count { (arr[it]?.confidence() ?: 0f) > 0.45f }
        } finally { c.recycle() }
    }

    private fun looksLikeChart(b: Bitmap): Boolean {
        val sx = maxOf(1, b.width / 96)
        val sy = maxOf(1, b.height / 96)
        var n = 0; var dark = 0; var bright = 0; var g = 0; var r = 0; var bl = 0
        var y = 0
        while (y < b.height) {
            var x = 0
            while (x < b.width) {
                val c = b.getPixel(x, y)
                val R = (c shr 16) and 255; val G = (c shr 8) and 255; val B = c and 255
                n++
                val lum = (R * 299 + G * 587 + B * 114) / 1000
                if (lum < 45) dark++
                else {
                    if (lum > 215) bright++
                    if (G > 140 && R < 110 && B < 150) g++
                    if (R > 170 && G < 100 && B < 110) r++
                    if (B > 170 && R < 110) bl++
                }
                x += sx
            }
            y += sy
        }
        if (n == 0) return false
        val f = n.toFloat()
        val colored = listOf(g, r, bl).count { it / f > 0.004f }
        val darkChart = dark / f >= 0.55f && (1f - dark / f) <= 0.40f && (colored >= 2 || (colored >= 1 && bright / f > 0.004f))
        val lightChart = bright / f >= 0.55f && g / f > 0.004f && r / f > 0.004f
        return darkChart || lightChart
    }
}

object PhotoTag {
    var running by mutableStateOf(false)
    var done by mutableIntStateOf(0)
    var total by mutableIntStateOf(0)
    var version by mutableIntStateOf(0)

    fun start() {
        if (running) return
        running = true; done = 0
        thread(name = "photo-tag", isDaemon = true) {
            try {
                total = Idx.untaggedCount()
                while (true) {
                    val batch = Idx.untagged(400)
                    if (batch.isEmpty()) break
                    for (chunk in batch.chunked(40)) {
                        val out = chunk.map { r -> Triple(r.path, r.mtime, try { Vision.classify(r.path) } catch (t: Throwable) { 0 }) }
                        Idx.putTags(out)
                        done += out.size
                        version++
                    }
                }
            } catch (t: Throwable) { }
            running = false
            version++
        }
    }
}
