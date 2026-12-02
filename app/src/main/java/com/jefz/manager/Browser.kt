package com.jefz.manager

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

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

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BrowserScreen(path: String?, setPath: (String?) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dir = path?.let { File(it) }
    val roots = remember { Roots.all(ctx) }
    var rev by remember { mutableIntStateOf(0) }
    var files by remember { mutableStateOf(listOf<File>()) }
    val sizes = remember { mutableStateMapOf<String, Long>() }
    val sel = remember { mutableStateListOf<String>() }
    var clip by remember { mutableStateOf(listOf<File>()) }
    var cut by remember { mutableStateOf(false) }
    var askDel by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }

    val isRoot = dir != null && roots.any { it.absolutePath == dir.absolutePath }

    LaunchedEffect(path, rev) {
        sel.clear(); sizes.clear()
        val list = withContext(Dispatchers.IO) {
            if (dir == null) roots else (dir.listFiles()?.toList() ?: emptyList())
        }
        files = list
        withContext(Dispatchers.IO) {
            list.map { f -> async { sizes[f.absolutePath] = FileOps.sizeOf(f) } }.awaitAll()
        }
    }

    BackHandler(enabled = dir != null || sel.isNotEmpty()) {
        if (sel.isNotEmpty()) sel.clear() else setPath(if (isRoot) null else dir?.parent)
    }

    val sorted by remember {
        derivedStateOf {
            files.sortedWith(compareByDescending<File> { sizes[it.absolutePath] ?: -1L }.thenBy { it.name.lowercase() })
        }
    }
    val total = sizes.values.sum()
    val maxS = (sizes.values.maxOrNull() ?: 1L).coerceAtLeast(1L)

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
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (dir != null) TextButton(onClick = { setPath(if (isRoot) null else dir.parent) }) { Text("⬆") }
            Column(Modifier.weight(1f)) {
                Text(dir?.absolutePath ?: "Penyimpanan", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (sizes.size < files.size) "Menghitung… ${Fmt.size(total)}" else "Total ${Fmt.size(total)} • ${files.size} item",
                    fontSize = 12.sp
                )
            }
            TextButton(onClick = { rev++ }) { Text("🔄") }
        }
        busy?.let { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(it, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp)) }

        if (sel.isNotEmpty()) {
            val chosen = sel.map { File(it) }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
                Text("${sel.size}✔", Modifier.align(Alignment.CenterVertically).padding(horizontal = 6.dp))
                TextButton(onClick = { clip = chosen; cut = false; sel.clear() }) { Text("Salin") }
                TextButton(onClick = { clip = chosen; cut = true; sel.clear() }) { Text("Pindah") }
                TextButton(onClick = { askDel = true }) { Text("Hapus") }
                TextButton(onClick = { sel.clear(); sel.addAll(files.map { it.absolutePath }) }) { Text("Semua") }
                val one = chosen.singleOrNull()
                if (one != null && one.isFile && one.extension.lowercase() in setOf("zip", "apk", "jar", "xapk", "apks")) {
                    TextButton(onClick = {
                        scope.launch {
                            busy = "Mengekstrak…"
                            val n = withContext(Dispatchers.IO) {
                                val out = FileOps.uniqueDest(one.parentFile!!, one.nameWithoutExtension)
                                FileInputStream(one).use { Zip.extract(it, out) }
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
                            clip.forEach { s ->
                                val d = FileOps.uniqueDest(target, s.name)
                                if (d.absolutePath.startsWith(s.absolutePath + "/")) return@forEach
                                if (cut) FileOps.move(s, d) else FileOps.copy(s, d)
                                touched.add(d.absolutePath); touched.add(s.absolutePath)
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
            items(sorted, key = { it.absolutePath }) { f ->
                val p = f.absolutePath
                val s = sizes[p]
                val picked = p in sel
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (picked) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .combinedClickable(
                            onClick = {
                                if (sel.isNotEmpty()) { if (picked) sel.remove(p) else sel.add(p) }
                                else if (f.isDirectory) setPath(p) else openFile(ctx, f)
                            },
                            onLongClick = { if (picked) sel.remove(p) else sel.add(p) }
                        )
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (f.isDirectory) "📁" else Cat.of(f).emoji, fontSize = 22.sp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        val name = if (dir == null) {
                            if (f.absolutePath == Roots.internal().absolutePath) "Internal storage" else "SD card (${f.name})"
                        } else f.name
                        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        LinearProgressIndicator(progress = { (s ?: 0L).toFloat() / maxS }, modifier = Modifier.fillMaxWidth().height(3.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(s?.let { Fmt.size(it) } ?: "…", fontSize = 13.sp)
                }
            }
        }
    }
    if (askDel) DeleteDialog(sel.size, { doDelete(true) }, { doDelete(false) }, { askDel = false })
}
