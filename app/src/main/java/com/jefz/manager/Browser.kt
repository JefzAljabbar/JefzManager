package com.jefz.manager

import android.content.Context
import android.os.StatFs
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DeleteDialog(n: Int, onBin: () -> Unit, onPerm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Hapus $n item?") },
        text = { Text("Recycle Bin = bisa dikembalikan. Permanen = langsung hilang.") },
        confirmButton = {
            Row {
                TextButton(onClick = onBin) { Text("♻ Recycle Bin") }
                TextButton(onClick = onPerm) { Text("Permanen") }
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Batal") } }
    )
}

private data class Space(val total: Long, val free: Long)

private fun space(f: File): Space? = try {
    val st = StatFs(f.absolutePath)
    Space(st.blockCountLong * st.blockSizeLong, st.availableBlocksLong * st.blockSizeLong)
} catch (e: Exception) { null }

@Composable
private fun SpaceCard(label: String, sp: Space?, onClick: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clickable { onClick() }) {
        Column(Modifier.padding(16.dp)) {
            Text(label, fontWeight = FontWeight.Bold)
            if (sp == null) {
                Text("Ketuk untuk membuka", fontSize = 12.sp)
            } else {
                val used = sp.total - sp.free
                val tot = maxOf(1L, sp.total)
                Text("Sisa ${Fmt.size(sp.free)}", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                LinearProgressIndicator(progress = { used.toFloat() / tot }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).height(8.dp))
                Text("Terpakai ${Fmt.size(used)} dari ${Fmt.size(sp.total)} (${used * 100 / tot}%)", fontSize = 12.sp)
            }
        }
    }
}

data class Ent(val path: String, val dir: Boolean, val size: Long, val mtime: Long, val n: Int) {
    val name: String get() = path.substringAfterLast('/')
}

/** Baca isi folder dari index (instan). Kalau folder belum terindeks, tampilkan daftar biasa lalu index di background (sekali). */
private fun loadDir(ctx: Context, dir: File?): List<Ent> {
    if (dir == null) return Roots.all(ctx).map { Ent(it.absolutePath, true, Idx.sizeOf(it.absolutePath) ?: -1L, it.lastModified(), 0) }
    val rows = Idx.children(dir.absolutePath)
    if (rows.isNotEmpty()) return rows.map { Ent(it.path, it.dir, it.size, it.mtime, it.n) }
    val l = dir.listFiles()?.toList() ?: emptyList()
    if (l.isNotEmpty()) Idx.refreshOnce(dir.absolutePath)
    return l.map { Ent(it.absolutePath, it.isDirectory, if (it.isFile) it.length() else -1L, it.lastModified(), 0) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BrowserScreen(path: String?, setPath: (String?) -> Unit, openMedia: (String) -> Unit, openViewer: (String, String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dir = path?.let { File(it) }
    val roots = remember { Roots.all(ctx) }
    var rev by remember { mutableIntStateOf(0) }
    var sort by rememberSaveable { mutableStateOf("SIZE") }
    val sel = remember { mutableStateListOf<String>() }
    var clip by remember { mutableStateOf(listOf<String>()) }
    var cut by remember { mutableStateOf(false) }
    var askDel by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    val df = remember { SimpleDateFormat("dd MMM yyyy", Locale.getDefault()) }
    val isRoot = dir != null && roots.any { it.absolutePath == dir.absolutePath }

    val ents by produceState(emptyList<Ent>(), path, rev, Idx.version) {
        value = withContext(Dispatchers.IO) { loadDir(ctx, dir).distinctBy { it.path } }
    }
    LaunchedEffect(path) { sel.clear() }

    BackHandler(enabled = dir != null || sel.isNotEmpty()) {
        if (sel.isNotEmpty()) sel.clear() else setPath(if (isRoot) null else dir?.parent)
    }

    val shown = remember(ents, sort) {
        when (sort) {
            "NAME" -> ents.sortedWith(compareBy<Ent>({ !it.dir }, { it.name.lowercase() }))
            "DATE" -> ents.sortedByDescending { it.mtime }
            else -> ents.sortedWith(compareByDescending<Ent> { it.size }.thenBy { it.name.lowercase() })
        }
    }
    val total = ents.sumOf { maxOf(0L, it.size) }
    val maxS = (ents.maxOfOrNull { it.size } ?: 1L).coerceAtLeast(1L)

    fun doDelete(bin: Boolean) {
        val c = sel.map { File(it) }
        askDel = false
        scope.launch {
            busy = "Menghapus…"
            val freed = FileOps.delete(ctx, c, bin)
            busy = null
            toast(ctx, "Dibebaskan ${Fmt.size(freed)}")
            rev++
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (dir != null) TextButton(onClick = { setPath(if (isRoot) null else dir.parent) }) { Text("⬆") }
            Column(Modifier.weight(1f)) {
                Text(dir?.absolutePath ?: "Penyimpanan", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (dir != null) Text("Total ${Fmt.size(total)} • ${ents.size} item", fontSize = 12.sp)
            }
            TextButton(onClick = {
                scope.launch {
                    busy = "Memperbarui…"
                    withContext(Dispatchers.IO) { if (dir != null) Idx.refresh(dir.absolutePath) else Idx.fullScan() }
                    busy = null; rev++
                }
            }) { Text("🔄") }
        }
        if (dir != null) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("SIZE" to "Ukuran", "NAME" to "Nama", "DATE" to "Tanggal").forEach { (k, l) ->
                FilterChip(selected = sort == k, onClick = { sort = k }, label = { Text(l, fontSize = 12.sp) })
            }
        }
        if (Idx.running) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("Mengindeks penyimpanan… ${Idx.progress} file (sekali saja, hasilnya disimpan)", fontSize = 11.sp, modifier = Modifier.padding(horizontal = 12.dp))
        }
        busy?.let { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(it, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp)) }

        val spaces = remember(path, rev, Idx.version) { roots.map { it to space(it) } }
        if (dir == null) {
            spaces.forEach { (r, sp) ->
                SpaceCard(
                    if (r.absolutePath == Roots.internal().absolutePath) "💾 Memori internal" else "💾 SD card",
                    sp
                ) { setPath(r.absolutePath) }
            }
        } else {
            val sp = spaces.firstOrNull { (r, _) -> dir.absolutePath.startsWith(r.absolutePath) }?.second
            if (sp != null) Text(
                "💾 Sisa ${Fmt.size(sp.free)} • Terpakai ${Fmt.size(sp.total - sp.free)} dari ${Fmt.size(sp.total)}",
                fontSize = 11.sp, modifier = Modifier.padding(horizontal = 12.dp)
            )
        }

        if (sel.isNotEmpty()) {
            val chosen = sel.map { File(it) }
            GlassBar {
                SelChip(sel.size, ents.size) {
                    if (sel.size >= ents.size) sel.clear() else { sel.clear(); sel.addAll(ents.map { it.path }) }
                }
                TextButton(onClick = { clip = sel.toList(); cut = false; sel.clear() }) { Text("Salin") }
                TextButton(onClick = { clip = sel.toList(); cut = true; sel.clear() }) { Text("Pindah") }
                TextButton(onClick = { askDel = true }) { Text("Hapus") }
                val one = chosen.singleOrNull()
                if (one != null && one.isFile) {
                    if (Kinds.isZip(one.name) || one.extension.equals("apk", true)) TextButton(onClick = { openViewer("ZIP", one.absolutePath) }) { Text("Lihat ZIP") }
                    TextButton(onClick = { openViewer("TEXT", one.absolutePath) }) { Text("Teks") }
                }
                if (one != null && one.isFile && one.extension.lowercase() in setOf("zip", "apk", "jar", "xapk", "apks")) {
                    TextButton(onClick = {
                        scope.launch {
                            busy = "Mengekstrak…"
                            val n = withContext(Dispatchers.IO) {
                                val out = FileOps.uniqueDest(one.parentFile!!, one.nameWithoutExtension)
                                val r = FileInputStream(one).use { Zip.extract(it, out) }
                                Idx.refresh(out.absolutePath)
                                r
                            }
                            busy = null
                            toast(ctx, if (n >= 0) "Terekstrak $n file" else "Gagal mengekstrak")
                            rev++
                        }
                    }) { Text("Ekstrak") }
                }
            }
        } else if (clip.isNotEmpty()) {
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${clip.size} item (${if (cut) "pindah" else "salin"})", Modifier.weight(1f), fontSize = 13.sp)
                Button(enabled = dir != null && busy == null, onClick = {
                    val target = dir ?: return@Button
                    scope.launch {
                        busy = "Menempel…"
                        withContext(Dispatchers.IO) {
                            val touched = ArrayList<String>()
                            clip.forEach { sp ->
                                val s = File(sp)
                                val d = FileOps.uniqueDest(target, s.name)
                                if (d.absolutePath.startsWith(s.absolutePath + "/")) return@forEach
                                if (cut) FileOps.move(s, d) else FileOps.copy(s, d)
                                touched.add(d.absolutePath); touched.add(s.absolutePath)
                                if (cut) Idx.refresh(s.absolutePath)
                                Idx.refresh(d.absolutePath)
                            }
                            FileOps.scan(ctx, touched)
                        }
                        clip = emptyList(); busy = null; rev++
                    }
                }) { Text("Tempel") }
                TextButton(onClick = { clip = emptyList() }) { Text("Batal") }
            }
        }

        LazyColumn(Modifier.weight(1f)) {
            items(if (dir == null) emptyList<Ent>() else shown, key = { it.path }) { e ->
                val p = e.path
                val picked = p in sel
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (picked) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .combinedClickable(
                            onClick = {
                                if (sel.isNotEmpty()) { if (picked) sel.remove(p) else sel.add(p) }
                                else if (e.dir) setPath(p)
                                else if (Cat.ofName(e.name).let { it == Cat.PHOTO || it == Cat.VIDEO }) openMedia(p)
                                else if (Kinds.isText(e.name)) openViewer("TEXT", p)
                                else if (Kinds.isZip(e.name)) openViewer("ZIP", p)
                                else openFile(ctx, File(p))
                            },
                            onLongClick = { if (picked) sel.remove(p) else sel.add(p) }
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FileIcon(p, e.dir)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        val name = if (dir == null) {
                            if (p == Roots.internal().absolutePath) "Internal storage" else "SD card (${e.name})"
                        } else e.name
                        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (e.dir) (if (e.size >= 0 && dir != null) "${e.n} item" else "") else df.format(Date(e.mtime)),
                            fontSize = 11.sp
                        )
                        LinearProgressIndicator(progress = { maxOf(0L, e.size).toFloat() / maxS }, modifier = Modifier.fillMaxWidth().height(3.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(if (e.size >= 0) Fmt.size(e.size) else "…", fontSize = 13.sp)
                }
            }
        }
    }
    if (askDel) DeleteDialog(sel.size, { doDelete(true) }, { doDelete(false) }, { askDel = false })
}
