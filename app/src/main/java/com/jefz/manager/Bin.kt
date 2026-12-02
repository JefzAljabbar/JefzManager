package com.jefz.manager

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class BinItem(val id: String, val file: String, val orig: String, val name: String, val size: Long, val time: Long)

/** Recycle Bin: file dipindah ke folder app + indeks JSON, bisa di-restore ke lokasi asal. */
object Bin {
    private val lock = Any()

    fun dir(ctx: Context): File {
        val d = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "bin")
        d.mkdirs()
        File(d, ".nomedia").let { if (!it.exists()) it.createNewFile() }
        return d
    }

    fun file(ctx: Context, b: BinItem) = File(dir(ctx), b.file)
    private fun idx(ctx: Context) = File(dir(ctx), "index.json")

    fun list(ctx: Context): List<BinItem> = synchronized(lock) { read(ctx).sortedByDescending { it.time } }

    private fun read(ctx: Context): MutableList<BinItem> {
        val f = idx(ctx)
        if (!f.exists()) return mutableListOf()
        return try {
            val a = JSONArray(f.readText())
            MutableList(a.length()) { i ->
                val o = a.getJSONObject(i)
                BinItem(o.getString("id"), o.getString("file"), o.getString("orig"), o.getString("name"), o.getLong("size"), o.getLong("time"))
            }
        } catch (e: Exception) { mutableListOf() }
    }

    private fun write(ctx: Context, l: List<BinItem>) {
        val a = JSONArray()
        l.forEach {
            a.put(JSONObject().put("id", it.id).put("file", it.file).put("orig", it.orig)
                .put("name", it.name).put("size", it.size).put("time", it.time))
        }
        idx(ctx).writeText(a.toString())
    }

    private fun remove(ctx: Context, b: BinItem) = synchronized(lock) {
        write(ctx, read(ctx).filter { it.id != b.id })
    }

    fun trash(ctx: Context, f: File): BinItem? {
        if (!f.exists()) return null
        val id = UUID.randomUUID().toString()
        val ext = if (f.isFile && f.extension.isNotEmpty()) "." + f.extension else ""
        val size = Idx.sizeOf(f.absolutePath) ?: FileOps.sizeOf(f)
        val dst = File(dir(ctx), id + ext)
        if (!FileOps.move(f, dst)) return null
        val b = BinItem(id, id + ext, f.absolutePath, f.name, size, System.currentTimeMillis())
        synchronized(lock) { val l = read(ctx); l.add(b); write(ctx, l) }
        FileOps.scan(ctx, listOf(f.absolutePath))
        Idx.refresh(f.absolutePath)
        return b
    }

    fun restore(ctx: Context, b: BinItem): Boolean {
        val src = file(ctx, b)
        if (!src.exists()) { remove(ctx, b); return false }
        var dst = File(b.orig)
        if (dst.exists()) dst = FileOps.uniqueDest(dst.parentFile ?: dir(ctx), dst.name)
        if (!FileOps.move(src, dst)) return false
        remove(ctx, b)
        FileOps.scan(ctx, listOf(dst.absolutePath))
        Idx.refresh(dst.absolutePath)
        return true
    }

    fun purge(ctx: Context, b: BinItem) {
        file(ctx, b).deleteRecursively()
        remove(ctx, b)
    }

    fun empty(ctx: Context) = list(ctx).forEach { purge(ctx, it) }
}
