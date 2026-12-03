package com.jefz.manager

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteStatement
import android.system.Os
import android.system.OsConstants
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import kotlin.concurrent.thread

data class Rec(val parent: String, val name: String, val dir: Boolean, val size: Long, val mtime: Long, val n: Int) {
    val path: String get() = "$parent/$name"
}

private const val SCHEMA = "(parent TEXT NOT NULL, name TEXT NOT NULL, dir INTEGER NOT NULL, size INTEGER NOT NULL, mtime INTEGER NOT NULL, cat INTEGER NOT NULL, v INTEGER NOT NULL, n INTEGER NOT NULL)"
private fun insSql(t: String) = "INSERT INTO $t(parent,name,dir,size,mtime,cat,v,n) VALUES(?,?,?,?,?,?,?,?)"
private fun mkIdx(db: SQLiteDatabase) {
    db.execSQL("CREATE INDEX IF NOT EXISTS i_parent ON f(parent)")
    db.execSQL("CREATE INDEX IF NOT EXISTS i_cat ON f(cat,size)")
}

private fun mkTags(db: SQLiteDatabase) {
    db.execSQL("CREATE TABLE IF NOT EXISTS t(path TEXT PRIMARY KEY, mtime INTEGER NOT NULL, tag INTEGER NOT NULL)")
}

private const val SHOT = "(f.parent LIKE '%/screenshot%' OR f.name LIKE 'screenshot%' OR f.name LIKE 'screen%shot%')"
private const val CAM = "(f.parent LIKE '%/DCIM%' AND NOT $SHOT)"
private const val WA = "f.parent LIKE '%WhatsApp%'"
private const val TG = "f.parent LIKE '%Telegram%'"
private const val DL = "f.parent LIKE '%/Download%'"
private const val SOC = "(f.parent LIKE '%Instagram%' OR f.parent LIKE '%Facebook%' OR f.parent LIKE '%TikTok%' OR f.parent LIKE '%Snapchat%' OR f.parent LIKE '%Twitter%' OR f.parent LIKE '%Pinterest%')"
val PHOTO_SUBS = listOf(
    "ALL" to "Semua", "SHOT" to "📱 Screenshot", "CHART" to "📈 Chart Trading", "FACE" to "🙂 Foto Orang",
    "CAM" to "📷 Kamera", "WA" to "💬 WhatsApp", "TG" to "✈ Telegram", "SOC" to "🌐 Sosmed", "DL" to "⬇ Download", "OTHER" to "🗂 Lainnya"
)

private class IdxHelper(c: Context) : SQLiteOpenHelper(c, "index.db", null, 2) {
    override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging() }
    override fun onCreate(db: SQLiteDatabase) { db.execSQL("CREATE TABLE f$SCHEMA"); mkIdx(db); mkTags(db) }
    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) { mkTags(db) }
}

private class Fr(val path: String, val names: Array<String>, val mtime: Long) {
    var i = 0
    var size = 0L
    var n = 0
}

/**
 * Index penyimpanan (SQLite) -> discan SEKALI, disimpan permanen. Buka folder = query instan,
 * tidak menghitung ulang. Hanya diperbarui saat kamu tekan refresh atau saat ada operasi (hapus/pindah/dll).
 */
object Idx {
    private lateinit var db: SQLiteDatabase
    private lateinit var app: Context
    private val wlock = Any()
    private val attempted = HashSet<String>()
    @Volatile private var cancelFlag = false

    var running by mutableStateOf(false)
    var progress by mutableIntStateOf(0)
    var version by mutableIntStateOf(0)
    var error by mutableStateOf<String?>(null)
    var ready by mutableStateOf(false)

    fun init(ctx: Context) {
        if (this::db.isInitialized) return
        app = ctx.applicationContext
        db = IdxHelper(app).writableDatabase
        ready = Prefs(app).bool("idx_ok", false)
    }

    fun cancel() { cancelFlag = true }

    fun <T> rows(sql: String, args: Array<String> = emptyArray(), f: (Cursor) -> T): List<T> {
        val out = ArrayList<T>()
        try {
            db.rawQuery(sql, args).use { c -> while (c.moveToNext()) out.add(f(c)) }
        } catch (e: Throwable) { error = e.message }
        return out
    }

    private fun vl(v: Vol) = when (v) { Vol.INTERNAL -> "0"; Vol.EXTERNAL -> "1"; Vol.ALL -> "0,1" }
    private fun notBin() = "AND parent NOT LIKE '%/Android/data/${app.packageName}%'"

    fun children(parent: String): List<Rec> =
        rows("SELECT name,dir,size,mtime,n FROM f WHERE parent=?", arrayOf(parent)) {
            Rec(parent, it.getString(0), it.getInt(1) == 1, it.getLong(2), it.getLong(3), it.getInt(4))
        }.distinctBy { it.name }

    fun sizeOf(path: String): Long? {
        val f = File(path)
        val p = f.parent ?: return null
        return rows("SELECT size FROM f WHERE parent=? AND name=?", arrayOf(p, f.name)) { it.getLong(0) }.firstOrNull()
    }

    fun catStats(v: Vol): Map<Int, Pair<Int, Long>> =
        rows("SELECT cat,COUNT(*),SUM(size) FROM f WHERE dir=0 AND v IN (${vl(v)}) ${notBin()} GROUP BY cat") {
            it.getInt(0) to (it.getInt(1) to it.getLong(2))
        }.toMap()

    private fun order(o: String) = when (o) { "NEW" -> "mtime DESC"; "NAME" -> "name COLLATE NOCASE"; else -> "size DESC" }

    fun files(cat: Int, v: Vol, o: String, limit: Int): List<Rec> =
        rows("SELECT parent,name,size,mtime FROM f WHERE dir=0 AND cat=$cat AND v IN (${vl(v)}) ${notBin()} ORDER BY ${order(o)} LIMIT $limit") {
            Rec(it.getString(0), it.getString(1), false, it.getLong(2), it.getLong(3), 0)
        }.distinctBy { it.path }

    fun mediaFolders(v: Vol, kinds: String): List<Triple<String, Int, Long>> =
        rows("SELECT parent,COUNT(*),SUM(size) FROM f WHERE dir=0 AND cat IN ($kinds) AND v IN (${vl(v)}) ${notBin()} GROUP BY parent ORDER BY SUM(size) DESC LIMIT 600") {
            Triple(it.getString(0), it.getInt(1), it.getLong(2))
        }

    fun media(v: Vol, kinds: String, folder: String?, o: String): List<Rec> {
        val fw = if (folder != null) "AND parent=?" else ""
        val args: Array<String> = if (folder != null) arrayOf(folder) else emptyArray()
        return rows("SELECT parent,name,size,mtime FROM f WHERE dir=0 AND cat IN ($kinds) AND v IN (${vl(v)}) ${notBin()} $fw ORDER BY ${order(if (o == "BIG") "SIZE" else "NEW")}", args) {
            Rec(it.getString(0), it.getString(1), false, it.getLong(2), it.getLong(3), 0)
        }.distinctBy { it.path }
    }

    // ---------- pemindaian (iteratif, tanpa rekursi -> tidak bisa stack overflow / loop symlink) ----------
    private fun insert(s: SQLiteStatement, parent: String, name: String, dir: Boolean, size: Long, mtime: Long, cat: Int, v: Int, n: Int) {
        s.clearBindings()
        s.bindString(1, parent); s.bindString(2, name); s.bindLong(3, if (dir) 1 else 0)
        s.bindLong(4, size); s.bindLong(5, mtime); s.bindLong(6, cat.toLong()); s.bindLong(7, v.toLong()); s.bindLong(8, n.toLong())
        s.executeInsert()
    }

    private fun scanTree(root: String, v: Int, ins: SQLiteStatement, cancel: () -> Boolean, onRow: () -> Unit): Long {
        val st0 = try { Os.lstat(root) } catch (e: Exception) { return 0L }
        if (OsConstants.S_ISLNK(st0.st_mode)) return 0L
        if (!OsConstants.S_ISDIR(st0.st_mode)) {
            val nm = root.substringAfterLast('/')
            insert(ins, root.substringBeforeLast('/'), nm, false, st0.st_size, st0.st_mtime * 1000, Cat.ofName(nm).ordinal, v, 0)
            onRow()
            return st0.st_size
        }
        val stack = ArrayList<Fr>()
        stack.add(Fr(root, File(root).list() ?: emptyArray(), st0.st_mtime * 1000))
        var total = 0L
        while (stack.isNotEmpty()) {
            if (cancel()) break
            val top = stack[stack.size - 1]
            if (top.i < top.names.size) {
                val nm = top.names[top.i++]
                val p = top.path + "/" + nm
                val st = try { Os.lstat(p) } catch (e: Exception) { continue }
                val mode = st.st_mode
                if (OsConstants.S_ISLNK(mode)) continue
                top.n++
                if (OsConstants.S_ISDIR(mode)) {
                    stack.add(Fr(p, File(p).list() ?: emptyArray(), st.st_mtime * 1000))
                } else if (OsConstants.S_ISREG(mode)) {
                    insert(ins, top.path, nm, false, st.st_size, st.st_mtime * 1000, Cat.ofName(nm).ordinal, v, 0)
                    top.size += st.st_size
                    onRow()
                }
            } else {
                stack.removeAt(stack.size - 1)
                insert(ins, top.path.substringBeforeLast('/'), top.path.substringAfterLast('/'), true, top.size, top.mtime, -1, v, top.n)
                if (stack.isEmpty()) total = top.size else stack[stack.size - 1].size += top.size
            }
        }
        return total
    }

    /** Scan penuh semua storage. Index lama tetap dipakai sampai scan baru selesai. */
    fun fullScan() {
        if (running || !this::db.isInitialized) return
        running = true; progress = 0; error = null; cancelFlag = false
        thread(name = "indexer", isDaemon = true) {
            try {
                val roots = Roots.all(app)
                db.execSQL("DROP TABLE IF EXISTS f_new")
                db.execSQL("CREATE TABLE f_new$SCHEMA")
                val ins = db.compileStatement(insSql("f_new"))
                var cnt = 0
                db.beginTransaction()
                try {
                    roots.forEachIndexed { v, r ->
                        scanTree(r.absolutePath, v, ins, { cancelFlag }) {
                            cnt++
                            if (cnt % 2000 == 0) progress = cnt
                            if (cnt % 40000 == 0) {
                                db.setTransactionSuccessful(); db.endTransaction(); db.beginTransaction()
                            }
                        }
                    }
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
                ins.close()
                if (!cancelFlag) {
                    synchronized(wlock) {
                        db.beginTransaction()
                        try {
                            db.execSQL("DROP TABLE IF EXISTS f")
                            db.execSQL("ALTER TABLE f_new RENAME TO f")
                            mkIdx(db)
                            db.setTransactionSuccessful()
                        } finally { db.endTransaction() }
                    }
                    Prefs(app).put("idx_ok", true)
                    ready = true
                    synchronized(attempted) { attempted.clear() }
                } else db.execSQL("DROP TABLE IF EXISTS f_new")
            } catch (t: Throwable) {
                error = t.message ?: t.javaClass.simpleName
            }
            running = false
            version++
        }
    }

    private fun volOf(path: String): Int =
        Roots.all(app).indexOfFirst { path == it.absolutePath || path.startsWith(it.absolutePath + "/") }

    /** Perbarui index untuk 1 file/folder (setelah hapus/pindah/salin/dll atau refresh manual). */
    fun refresh(path: String) {
        if (!this::db.isInitialized) return
        val f = File(path)
        val parent = f.parent ?: return
        val v = volOf(path)
        if (v < 0) return
        try {
            synchronized(wlock) {
                db.beginTransaction()
                try {
                    val old = sizeOf(path)
                    db.execSQL(
                        "DELETE FROM f WHERE (parent=? AND name=?) OR parent=? OR (parent>=? AND parent<?)",
                        arrayOf<Any?>(parent, f.name, path, "$path/", path + "0")
                    )
                    var nw: Long? = null
                    val st = try { Os.lstat(path) } catch (e: Exception) { null }
                    if (st != null && !OsConstants.S_ISLNK(st.st_mode)) {
                        val ins = db.compileStatement(insSql("f"))
                        nw = scanTree(path, v, ins, { false }) {}
                        ins.close()
                    }
                    val delta = (nw ?: 0L) - (old ?: 0L)
                    val dn = (if (nw != null) 1 else 0) - (if (old != null) 1 else 0)
                    if (delta != 0L || dn != 0) {
                        var a: String? = parent
                        var first = true
                        while (a != null) {
                            val ap = File(a).parent
                            if (ap != null) {
                                db.execSQL(
                                    "UPDATE f SET size=size+?, n=n+? WHERE parent=? AND name=?",
                                    arrayOf<Any?>(delta, if (first) dn else 0, ap, File(a).name)
                                )
                            }
                            first = false
                            a = ap
                        }
                    }
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
            }
            version++
        } catch (t: Throwable) { error = t.message }
    }

    // ---------- foto: subkategori & tag hasil analisis ----------
    private fun photoCond(sub: String): String = when (sub) {
        "SHOT" -> SHOT
        "CAM" -> CAM
        "WA" -> WA
        "TG" -> TG
        "DL" -> DL
        "SOC" -> SOC
        "CHART" -> "(COALESCE(t.tag,0) & 1) != 0"
        "FACE" -> "(COALESCE(t.tag,0) & 2) != 0"
        "OTHER" -> "NOT ($SHOT OR $CAM OR $WA OR $TG OR $DL OR $SOC)"
        else -> "1=1"
    }

    private const val PJOIN = "FROM f LEFT JOIN t ON t.path = f.parent || '/' || f.name"

    fun photoFiles(sub: String, v: Vol, o: String, limit: Int): List<Rec> {
        val ob = when (o) { "NEW" -> "f.mtime DESC"; "NAME" -> "f.name COLLATE NOCASE"; else -> "f.size DESC" }
        return rows(
            "SELECT f.parent,f.name,f.size,f.mtime $PJOIN WHERE f.dir=0 AND f.cat=${Cat.PHOTO.ordinal} AND f.v IN (${vl(v)}) " +
                "AND f.parent NOT LIKE '%/Android/data/${app.packageName}%' AND ${photoCond(sub)} ORDER BY $ob LIMIT $limit"
        ) { Rec(it.getString(0), it.getString(1), false, it.getLong(2), it.getLong(3), 0) }.distinctBy { it.path }
    }

    fun photoCounts(v: Vol): Map<String, Int> {
        val keys = PHOTO_SUBS.map { it.first }.filter { it != "ALL" }
        val sums = keys.joinToString(",") { "SUM(CASE WHEN ${photoCond(it)} THEN 1 ELSE 0 END)" }
        val r = rows(
            "SELECT COUNT(*),$sums $PJOIN WHERE f.dir=0 AND f.cat=${Cat.PHOTO.ordinal} AND f.v IN (${vl(v)}) " +
                "AND f.parent NOT LIKE '%/Android/data/${app.packageName}%'"
        ) { c -> listOf(c.getInt(0)) + keys.indices.map { c.getInt(it + 1) } }.firstOrNull() ?: return emptyMap()
        return mapOf("ALL" to r[0]) + keys.mapIndexed { i, k -> k to r[i + 1] }
    }

    fun untaggedCount(): Int =
        rows("SELECT COUNT(*) $PJOIN WHERE f.dir=0 AND f.cat=${Cat.PHOTO.ordinal} AND f.size>15000 AND t.path IS NULL") { it.getInt(0) }.firstOrNull() ?: 0

    fun untagged(limit: Int): List<Rec> =
        rows("SELECT f.parent,f.name,f.size,f.mtime $PJOIN WHERE f.dir=0 AND f.cat=${Cat.PHOTO.ordinal} AND f.size>15000 AND t.path IS NULL LIMIT $limit") {
            Rec(it.getString(0), it.getString(1), false, it.getLong(2), it.getLong(3), 0)
        }

    fun putTags(batch: List<Triple<String, Long, Int>>) {
        synchronized(wlock) {
            db.beginTransaction()
            try {
                val st = db.compileStatement("INSERT OR REPLACE INTO t(path,mtime,tag) VALUES(?,?,?)")
                for (b in batch) {
                    st.clearBindings(); st.bindString(1, b.first); st.bindLong(2, b.second); st.bindLong(3, b.third.toLong()); st.executeInsert()
                }
                st.close()
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }
    }

    fun refreshOnce(path: String) {
        val first = synchronized(attempted) { attempted.add(path) }
        if (first) thread(isDaemon = true) { refresh(path) }
    }
}
