package com.jefz.manager

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipInputStream

fun toast(c: Context, s: String) = Toast.makeText(c, s, Toast.LENGTH_LONG).show()

object Fmt {
    fun size(b: Long): String {
        if (b < 1024) return "$b B"
        val u = arrayOf("KB", "MB", "GB", "TB")
        var v = b / 1024.0
        var i = 0
        while (v >= 1024 && i < u.size - 1) { v /= 1024; i++ }
        return String.format(Locale.US, "%.1f %s", v, u[i])
    }
}

enum class Cat(val label: String, val emoji: String, val exts: Set<String>) {
    DOC("Dokumen", "📄", setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "rtf", "odt", "epub", "html")),
    APK("APK", "📦", setOf("apk", "apks", "xapk", "apkm")),
    PHOTO("Foto", "🖼️", setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif")),
    VIDEO("Video", "🎬", setOf("mp4", "mkv", "avi", "mov", "3gp", "webm", "flv", "m4v")),
    AUDIO("Audio", "🎵", setOf("mp3", "m4a", "wav", "flac", "ogg", "aac", "opus", "amr")),
    ARCHIVE("Arsip", "🗜️", setOf("zip", "rar", "7z", "tar", "gz", "bz2")),
    OTHER("File lainnya", "📁", emptySet());

    companion object {
        fun of(f: File): Cat = ofName(f.name)
        fun ofName(name: String): Cat {
            val e = name.substringAfterLast('.', "").lowercase()
            return values().firstOrNull { e in it.exts } ?: OTHER
        }
    }
}

enum class Vol(val label: String) { INTERNAL("Internal"), EXTERNAL("SD Card"), ALL("Semua") }

object Roots {
    fun internal(): File = Environment.getExternalStorageDirectory()
    fun external(ctx: Context): List<File> {
        val main = internal().absolutePath
        return ctx.getExternalFilesDirs(null).filterNotNull()
            .map { File(it.absolutePath.substringBefore("/Android/")) }
            .filter { it.absolutePath != main }.distinctBy { it.absolutePath }
    }
    fun all(ctx: Context): List<File> = listOf(internal()) + external(ctx)
    fun of(ctx: Context, v: Vol): List<File> = when (v) {
        Vol.INTERNAL -> listOf(internal())
        Vol.EXTERNAL -> external(ctx)
        Vol.ALL -> all(ctx)
    }
}

object Perm {
    fun has(c: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
}

class Prefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("jefz", Context.MODE_PRIVATE)
    fun str(k: String, d: String): String = sp.getString(k, d) ?: d
    fun put(k: String, v: String) = sp.edit().putString(k, v).apply()
    fun bool(k: String, d: Boolean): Boolean = sp.getBoolean(k, d)
    fun put(k: String, v: Boolean) = sp.edit().putBoolean(k, v).apply()
    fun strs(k: String): Set<String> = sp.getStringSet(k, emptySet())!!.toSet()
    fun put(k: String, v: Set<String>) = sp.edit().putStringSet(k, HashSet(v)).apply()
}

object FileOps {
    fun sizeOf(f: File): Long {
        if (f.isFile) return f.length()
        var s = 0L
        val k = f.listFiles() ?: return 0L
        for (c in k) s += if (c.isDirectory) sizeOf(c) else c.length()
        return s
    }

    fun copy(src: File, dst: File) {
        if (src.isDirectory) src.copyRecursively(dst, true)
        else { dst.parentFile?.mkdirs(); src.copyTo(dst, true) }
    }

    fun move(src: File, dst: File): Boolean {
        dst.parentFile?.mkdirs()
        if (src.renameTo(dst)) return true
        return try { copy(src, dst); src.deleteRecursively() } catch (e: Exception) { false }
    }

    fun uniqueDest(dir: File, name: String): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (f.exists()) { f = File(dir, "$base ($i)$ext"); i++ }
        return f
    }

    fun scan(ctx: Context, paths: List<String>) {
        if (paths.isNotEmpty()) MediaScannerConnection.scanFile(ctx, paths.toTypedArray(), null, null)
    }

    /** Hapus daftar file/folder. toBin=true -> masuk Recycle Bin. Return total byte dibebaskan. */
    suspend fun delete(ctx: Context, files: List<File>, toBin: Boolean): Long = withContext(Dispatchers.IO) {
        var freed = 0L
        val paths = ArrayList<String>()
        for (f in files) {
            val s = Idx.sizeOf(f.absolutePath) ?: sizeOf(f)
            val ok = if (toBin) Bin.trash(ctx, f) != null else f.deleteRecursively()
            if (ok) {
                freed += s; paths.add(f.absolutePath)
                if (!toBin) Idx.refresh(f.absolutePath)
            }
        }
        scan(ctx, paths)
        freed
    }
}

object Zip {
    /** Ekstrak ZIP/APK/JAR dari stream ke folder dest. Return jumlah file, -1 jika gagal. */
    fun extract(input: InputStream, dest: File): Int {
        dest.mkdirs()
        val base = dest.canonicalPath
        var n = 0
        return try {
            ZipInputStream(BufferedInputStream(input)).use { z ->
                var e = z.nextEntry
                while (e != null) {
                    val out = File(dest, e.name)
                    if (out.canonicalPath.startsWith(base + File.separator)) {
                        if (e.isDirectory) out.mkdirs()
                        else {
                            out.parentFile?.mkdirs()
                            FileOutputStream(out).use { z.copyTo(it) }
                            n++
                        }
                    }
                    z.closeEntry()
                    e = z.nextEntry
                }
            }
            n
        } catch (e: Exception) { -1 }
    }
}

data class AppInfo(val pkg: String, val label: String, val system: Boolean)

object Apps {
    fun launchable(ctx: Context): List<AppInfo> {
        val pm = ctx.packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(i, 0).map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .map {
                val sys = (it.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                    (it.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                AppInfo(it.packageName, it.loadLabel(pm).toString(), sys)
            }
            .sortedBy { it.label.lowercase() }
    }

    fun targets(ctx: Context, apps: List<AppInfo>, mode: String, inc: Set<String>, exc: Set<String>, sys: Boolean): List<String> {
        val pm = ctx.packageManager
        val launcher = pm.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY
        )?.activityInfo?.packageName ?: ""
        val never = setOf(ctx.packageName, "com.android.systemui", "com.android.settings", "android", launcher)
        val base = if (sys) apps else apps.filter { !it.system }
        val sel = when (mode) {
            "INCLUDE" -> apps.filter { it.pkg in inc }
            "EXCLUDE" -> base.filter { it.pkg !in exc }
            else -> base
        }
        return sel.map { it.pkg }.filter { it !in never }
    }

    fun extractApk(ctx: Context, pkg: String): List<File> {
        val pm = ctx.packageManager
        val ai = pm.getApplicationInfo(pkg, 0)
        val ver = pm.getPackageInfo(pkg, 0).versionName ?: "x"
        val label = ai.loadLabel(pm).toString().replace(Regex("[^A-Za-z0-9._-]"), "_")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "JefzManager/APK")
        dir.mkdirs()
        val srcs = listOf(ai.sourceDir) + (ai.splitSourceDirs?.toList() ?: emptyList())
        val out = ArrayList<File>()
        srcs.forEachIndexed { i, s ->
            val d = FileOps.uniqueDest(dir, if (i == 0) "$label-$ver.apk" else "$label-$ver-split$i.apk")
            File(s).copyTo(d, true)
            out.add(d)
        }
        FileOps.scan(ctx, out.map { it.absolutePath })
        out.forEach { Idx.refresh(it.absolutePath) }
        return out
    }
}

fun openFile(c: Context, f: File) {
    try {
        val uri = FileProvider.getUriForFile(c, c.packageName + ".fp", f)
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        c.startActivity(i)
    } catch (e: Exception) {
        toast(c, "Tidak bisa membuka: ${e.message}")
    }
}

object Kinds {
    val text = setOf(
        "txt", "md", "json", "xml", "html", "htm", "css", "js", "ts", "kt", "kts", "java", "py", "c", "h", "cpp", "hpp", "cs",
        "go", "rs", "rb", "php", "sh", "bat", "yml", "yaml", "toml", "ini", "cfg", "conf", "properties", "gradle", "sql", "log",
        "csv", "tsv", "srt", "lrc", "lua", "swift", "dart", "mq4", "mq5", "mqh", "vcf", "gitignore"
    )
    val zip = setOf("zip", "jar", "xapk", "apks", "apkm", "aar")
    private fun ext(n: String) = n.substringAfterLast('.', "").lowercase()
    fun isText(n: String) = ext(n) in text
    fun isZip(n: String) = ext(n) in zip
}

fun prettyPath(p: String): String {
    val i = Roots.internal().absolutePath
    return if (p == i || p.startsWith("$i/")) "Internal" + p.removePrefix(i)
    else p.replaceFirst(Regex("^/storage/[^/]+"), "SD card")
}
