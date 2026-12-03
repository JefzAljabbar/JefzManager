package com.jefz.manager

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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DetRow(r: Rec, cat: Cat, picked: Boolean, df: SimpleDateFormat, onClick: () -> Unit, onLong: () -> Unit) {
    val ctx = LocalContext.current
    val meta by produceState<ApkMeta?>(null, r.path) {
        value = if (cat == Cat.APK) withContext(Dispatchers.IO) { Apk.meta(ctx, r.path) } else null
    }
    Row(
        Modifier.fillMaxWidth()
            .background(if (picked) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLong)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FileIcon(r.path, false, 52.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            val m = meta
            Text(m?.label ?: r.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            if (m != null) {
                Text("v${m.ver} • ${m.pkg} • ${if (m.installed) "terpasang" else "belum terpasang"}", fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${r.name} • ${df.format(Date(r.mtime))}", fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                Text(prettyPath(r.parent), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(df.format(Date(r.mtime)), fontSize = 10.sp)
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(Fmt.size(r.size), fontSize = 13.sp)
    }
}

@Composable
fun DetectorScreen(openViewer: (String, String) -> Unit, openFolder: (String) -> Unit) {
    var apps by rememberSaveable { mutableStateOf(false) }
    if (apps) {
        BackHandler { apps = false }
        AppDataScreen({ apps = false }, openFolder)
    } else DetectorMain({ apps = true }, openViewer)
}

@Composable
private fun DetectorMain(openApps: () -> Unit, openViewer: (String, String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var volName by rememberSaveable { mutableStateOf("INTERNAL") }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var sub by rememberSaveable { mutableStateOf("ALL") }
    var sort by rememberSaveable { mutableStateOf("SIZE") }
    var rev by remember { mutableIntStateOf(0) }
    val sel = remember { mutableStateListOf<String>() }
    var askDel by remember { mutableStateOf(false) }
    val vol = Vol.valueOf(volName)
    val cat = open?.let { Cat.valueOf(it) }
    val df = remember { SimpleDateFormat("dd MMM yyyy", Locale.getDefault()) }
    val isPhoto = cat == Cat.PHOTO

    LaunchedEffect(cat) { if (cat == Cat.PHOTO) PhotoTag.start() }

    val stats by produceState(emptyMap<Int, Pair<Int, Long>>(), vol, Idx.version, rev) {
        value = withContext(Dispatchers.IO) { Idx.catStats(vol) }
    }
    val subCounts by produceState(emptyMap<String, Int>(), isPhoto, vol, Idx.version, PhotoTag.version, rev) {
        value = if (isPhoto) withContext(Dispatchers.IO) { Idx.photoCounts(vol) } else emptyMap()
    }
    val list by produceState(emptyList<Rec>(), cat, sub, vol, sort, Idx.version, PhotoTag.version, rev) {
        value = if (cat == null) emptyList()
        else withContext(Dispatchers.IO) {
            val l = if (cat == Cat.PHOTO && sub != "ALL") Idx.photoFiles(sub, vol, sort, 2000) else Idx.files(cat.ordinal, vol, sort, 2000)
            l.filter { File(it.path).exists() }
        }
    }

    BackHandler(enabled = cat != null) { if (sel.isNotEmpty()) sel.clear() else { open = null; sub = "ALL" } }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Vol.values().forEach { v ->
                FilterChip(selected = vol == v, onClick = { volName = v.name; sel.clear() }, label = { Text(v.label) })
            }
        }
        if (Idx.running) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Mengindeks… ${Idx.progress} file", fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { Idx.cancel() }) { Text("Batal") }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (Idx.ready) "Index tersimpan ✅" else "Index belum ada", fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { Idx.fullScan() }) { Text("🔄 Perbarui index") }
            }
        }
        Idx.error?.let { Text("Error: $it", fontSize = 11.sp, color = MaterialTheme.colorScheme.error) }

        if (cat == null) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    GlassCard(Modifier.fillMaxWidth().clickable { openApps() }) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("📱", fontSize = 26.sp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Data Aplikasi", fontWeight = FontWeight.Bold)
                                Text("Lihat aplikasi yang paling banyak makan space, bersihkan data/cache, uninstall", fontSize = 12.sp)
                            }
                        }
                    }
                }
                items(Cat.values().toList()) { c ->
                    val st = stats[c.ordinal]
                    val n = st?.first ?: 0
                    GlassCard(Modifier.fillMaxWidth().clickable(enabled = n > 0) { open = c.name; sub = "ALL"; sel.clear() }) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(c.emoji, fontSize = 26.sp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(c.label, fontWeight = FontWeight.Bold)
                                Text("$n file", fontSize = 12.sp)
                            }
                            Text(Fmt.size(st?.second ?: 0L))
                        }
                    }
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${cat.emoji} ${cat.label} (${stats[cat.ordinal]?.first ?: 0})", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                listOf("SIZE" to "Besar", "NEW" to "Baru", "NAME" to "Nama").forEach { (k, l) ->
                    FilterChip(selected = sort == k, onClick = { sort = k }, label = { Text(l, fontSize = 11.sp) }, modifier = Modifier.padding(start = 4.dp))
                }
            }
            if (isPhoto) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PHOTO_SUBS.forEach { (k, l) ->
                        FilterChip(
                            selected = sub == k, onClick = { sub = k; sel.clear() },
                            label = { Text("$l (${subCounts[k] ?: 0})", fontSize = 12.sp) }
                        )
                    }
                }
                if (PhotoTag.running) {
                    LinearProgressIndicator(progress = { if (PhotoTag.total > 0) PhotoTag.done.toFloat() / PhotoTag.total else 0f }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    Text("Menganalisis foto (orang / chart trading)… ${PhotoTag.done}/${PhotoTag.total}", fontSize = 11.sp)
                }
            }
            if ((stats[cat.ordinal]?.first ?: 0) > 2000) Text("Menampilkan 2000 teratas.", fontSize = 10.sp)
            if (sel.isNotEmpty()) {
                GlassBar {
                    SelChip(sel.size, list.size) {
                        if (sel.size >= list.size) sel.clear() else { sel.clear(); sel.addAll(list.map { it.path }) }
                    }
                    TextButton(onClick = { askDel = true }) { Text("🗑 Hapus") }
                    TextButton(onClick = { sel.clear() }) { Text("Batal") }
                }
            }
            LazyColumn(Modifier.weight(1f)) {
                items(list, key = { it.path }) { r ->
                    val picked = r.path in sel
                    DetRow(r, cat, picked, df,
                        onClick = {
                            if (sel.isNotEmpty()) { if (picked) sel.remove(r.path) else sel.add(r.path) }
                            else if (Kinds.isText(r.name)) openViewer("TEXT", r.path)
                            else if (Kinds.isZip(r.name)) openViewer("ZIP", r.path)
                            else openFile(ctx, File(r.path))
                        },
                        onLong = { if (picked) sel.remove(r.path) else sel.add(r.path) })
                }
            }
        }
    }

    if (askDel) {
        fun go(bin: Boolean) {
            val paths = sel.toList()
            askDel = false
            scope.launch {
                val freed = FileOps.delete(ctx, paths.map { File(it) }, bin)
                sel.clear(); rev++
                toast(ctx, "Dibebaskan ${Fmt.size(freed)}")
            }
        }
        DeleteDialog(sel.size, { go(true) }, { go(false) }, { askDel = false })
    }
}
