package com.jefz.manager

import android.content.Context
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.VideoFrameDecoder
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object Img {
    private var l: ImageLoader? = null
    fun loader(c: Context): ImageLoader =
        l ?: ImageLoader.Builder(c.applicationContext).components { add(VideoFrameDecoder.Factory()) }.build().also { l = it }
}

data class ApkMeta(val label: String, val ver: String, val pkg: String, val installed: Boolean, val icon: ImageBitmap?)

object Apk {
    private val cache = LruCache<String, ApkMeta>(300)
    fun meta(c: Context, path: String): ApkMeta? {
        cache.get(path)?.let { return it }
        return try {
            val pm = c.packageManager
            val pi = pm.getPackageArchiveInfo(path, 0) ?: return null
            val ai = pi.applicationInfo ?: return null
            ai.sourceDir = path
            ai.publicSourceDir = path
            val icon = try { ai.loadIcon(pm).toBitmap(96, 96).asImageBitmap() } catch (e: Throwable) { null }
            val inst = try { pm.getPackageInfo(pi.packageName, 0); true } catch (e: Exception) { false }
            ApkMeta(ai.loadLabel(pm).toString(), pi.versionName ?: "?", pi.packageName, inst, icon).also { cache.put(path, it) }
        } catch (e: Throwable) { null }
    }
}

private fun extColor(e: String): Color = when (e) {
    "pdf" -> Color(0xFFD32F2F)
    "doc", "docx", "rtf", "odt" -> Color(0xFF1976D2)
    "xls", "xlsx", "csv" -> Color(0xFF388E3C)
    "ppt", "pptx" -> Color(0xFFE64A19)
    "txt", "html" -> Color(0xFF607D8B)
    "zip", "rar", "7z", "tar", "gz", "bz2" -> Color(0xFF8D6E63)
    else -> Color(0xFF78909C)
}

@Composable
private fun Badge(t: String, c: Color, size: Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(8.dp)).background(c), contentAlignment = Alignment.Center) {
        Text(t, color = Color.White, fontSize = if (t.length > 2) 11.sp else 22.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** Ikon: folder, thumbnail foto/video, ikon asli APK, badge warna untuk dokumen/arsip/audio. */
@Composable
fun FileIcon(path: String, dir: Boolean, size: Dp = 44.dp) {
    val ctx = LocalContext.current
    val cat = if (dir) null else Cat.ofName(path.substringAfterLast('/'))
    when (cat) {
        null -> Badge("📁", Color(0xFFF5B301), size)
        Cat.PHOTO, Cat.VIDEO -> Box(Modifier.size(size).clip(RoundedCornerShape(8.dp)).background(Color(0xFF222222))) {
            AsyncImage(
                model = ImageRequest.Builder(ctx).data(File(path)).size(160).build(),
                contentDescription = null, imageLoader = Img.loader(ctx),
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
            )
            if (cat == Cat.VIDEO) Text("▶", color = Color.White, fontSize = 16.sp, modifier = Modifier.align(Alignment.Center))
        }
        Cat.APK -> {
            val m by produceState<ApkMeta?>(null, path) { value = withContext(Dispatchers.IO) { Apk.meta(ctx, path) } }
            val ic = m?.icon
            if (ic != null) Image(bitmap = ic, contentDescription = null, modifier = Modifier.size(size).clip(RoundedCornerShape(8.dp)))
            else Badge("APK", Color(0xFF3DDC84), size)
        }
        Cat.AUDIO -> Badge("🎵", Color(0xFF7B1FA2), size)
        else -> {
            val ext = path.substringAfterLast('.', "").lowercase()
            Badge(ext.take(4).uppercase().ifEmpty { "FILE" }, extColor(ext), size)
        }
    }
}

object CrashLog {
    private fun file(c: Context) = File(c.getExternalFilesDir(null) ?: c.filesDir, "crash.txt")
    fun install(c: Context) {
        val app = c.applicationContext
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { file(app).writeText(android.util.Log.getStackTraceString(e).take(6000)) } catch (_: Throwable) {}
            old?.uncaughtException(t, e)
        }
    }
    fun take(c: Context): String? {
        val f = file(c)
        if (!f.exists()) return null
        val s = f.readText()
        f.delete()
        return s
    }
}

/** Ikon berdasarkan nama saja (untuk isi arsip ZIP yang belum berupa file nyata). */
@Composable
fun NameIcon(name: String, dir: Boolean, size: Dp = 40.dp) {
    if (dir) { Badge("📁", Color(0xFFF5B301), size); return }
    val ext = name.substringAfterLast('.', "").lowercase()
    when (Cat.ofName(name)) {
        Cat.AUDIO -> Badge("🎵", Color(0xFF7B1FA2), size)
        Cat.PHOTO -> Badge("🖼", Color(0xFF26A69A), size)
        Cat.VIDEO -> Badge("🎬", Color(0xFF5C6BC0), size)
        Cat.APK -> Badge("APK", Color(0xFF3DDC84), size)
        else -> Badge(ext.take(4).uppercase().ifEmpty { "FILE" }, extColor(ext), size)
    }
}
