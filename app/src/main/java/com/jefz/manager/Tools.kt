package com.jefz.manager

import android.os.Environment
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.VideoFrameDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ToolsScreen(openBin: () -> Unit, go: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var binInfo by remember { mutableStateOf("…") }
    var showApps by remember { mutableStateOf(false) }
    var q by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val l = withContext(Dispatchers.IO) { Bin.list(ctx) }
        binInfo = "${l.size} item • ${Fmt.size(l.sumOf { it.size })}"
    }
    val apps by produceState(emptyList<AppInfo>(), showApps) {
        if (showApps) value = withContext(Dispatchers.IO) { Apps.launchable(ctx) }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val name = ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (c.moveToFirst() && i >= 0) c.getString(i) else null
            } ?: "arsip"
            val root = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "JefzManager/Extract")
            val out = FileOps.uniqueDest(root, name.substringBeforeLast('.'))
            val n = withContext(Dispatchers.IO) {
                try { ctx.contentResolver.openInputStream(uri)!!.use { Zip.extract(it, out) } } catch (e: Exception) { -1 }
            }
            busy = false
            if (n >= 0) { toast(ctx, "Terekstrak $n file"); FileOps.scan(ctx, listOf(out.absolutePath)); withContext(Dispatchers.IO) { Idx.refresh(out.absolutePath) }; go(out.absolutePath) }
            else toast(ctx, "Gagal (hanya ZIP/APK/JAR)")
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            GlassCard(Modifier.fillMaxWidth().clickable { openBin() }) {
                Column(Modifier.padding(14.dp)) {
                    Text("♻ Recycle Bin", fontWeight = FontWeight.Bold)
                    Text(binInfo, fontSize = 12.sp)
                }
            }
        }
        item {
            GlassCard(Modifier.fillMaxWidth().clickable(enabled = !busy) { picker.launch(arrayOf("*/*")) }) {
                Column(Modifier.padding(14.dp)) {
                    Text("🗜 Ekstrak arsip (ZIP / APK / JAR)", fontWeight = FontWeight.Bold)
                    Text(if (busy) "Mengekstrak…" else "Hasil di Download/JefzManager/Extract. Di tab Storage: tahan file → Ekstrak.", fontSize = 12.sp)
                }
            }
        }
        item {
            GlassCard(Modifier.fillMaxWidth().clickable { showApps = !showApps }) {
                Column(Modifier.padding(14.dp)) {
                    Text("📦 Ambil APK dari aplikasi terpasang", fontWeight = FontWeight.Bold)
                    Text("Disimpan ke Download/JefzManager/APK (termasuk split APK).", fontSize = 12.sp)
                }
            }
        }
        item {
            GlassCard(Modifier.fillMaxWidth().clickable {
                ctx.cacheDir.deleteRecursively()
                ctx.externalCacheDir?.deleteRecursively()
                toast(ctx, "Cache JefzManager dibersihkan")
            }) {
                Column(Modifier.padding(14.dp)) {
                    Text("🧊 Bersihkan cache JefzManager", fontWeight = FontWeight.Bold)
                    Text("Termasuk cache thumbnail.", fontSize = 12.sp)
                }
            }
        }
        if (showApps) {
            item { OutlinedTextField(q, { q = it }, label = { Text("Cari app") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
            items(apps.filter { q.isBlank() || it.label.contains(q, true) || it.pkg.contains(q, true) }, key = { it.pkg }) { a ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(a.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(a.pkg, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton(onClick = {
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { try { Apps.extractApk(ctx, a.pkg) } catch (e: Exception) { null } }
                            if (r != null) { toast(ctx, "Tersimpan: ${r.first().name}"); go(r.first().parentFile!!.absolutePath) }
                            else toast(ctx, "Gagal mengambil APK")
                        }
                    }) { Text("Ekstrak") }
                }
            }
        }
    }
}

@Composable
fun BinScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf(listOf<BinItem>()) }
    var askEmpty by remember { mutableStateOf(false) }
    val loader = remember { ImageLoader.Builder(ctx).components { add(VideoFrameDecoder.Factory()) }.build() }
    val df = remember { SimpleDateFormat("dd MMM HH:mm", Locale.getDefault()) }
    fun refresh() { scope.launch { list = withContext(Dispatchers.IO) { Bin.list(ctx) } } }
    LaunchedEffect(Unit) { refresh() }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text("⬅") }
            Column(Modifier.weight(1f)) {
                Text("♻ Recycle Bin", fontWeight = FontWeight.Bold)
                Text("${list.size} item • ${Fmt.size(list.sumOf { it.size })}", fontSize = 12.sp)
            }
            Button(onClick = { askEmpty = true }, enabled = list.isNotEmpty()) { Text("Kosongkan") }
        }
        if (list.isEmpty()) Text("Kosong.", Modifier.padding(16.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(list, key = { it.id }) { b ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(
                        model = Bin.file(ctx, b), contentDescription = null, imageLoader = loader,
                        contentScale = ContentScale.Crop, modifier = Modifier.size(52.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(b.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${Fmt.size(b.size)} • ${df.format(Date(b.time))}", fontSize = 11.sp)
                        Text(b.orig.substringBeforeLast('/'), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton(onClick = {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { Bin.restore(ctx, b) }
                            if (!ok) toast(ctx, "Gagal mengembalikan")
                            refresh()
                        }
                    }) { Text("↩") }
                    TextButton(onClick = {
                        scope.launch { withContext(Dispatchers.IO) { Bin.purge(ctx, b) }; refresh() }
                    }) { Text("🗑") }
                }
            }
        }
    }
    if (askEmpty) AlertDialog(
        onDismissRequest = { askEmpty = false },
        title = { Text("Kosongkan Recycle Bin?") },
        text = { Text("Semua file di dalamnya dihapus permanen.") },
        confirmButton = {
            TextButton(onClick = {
                askEmpty = false
                scope.launch { withContext(Dispatchers.IO) { Bin.empty(ctx) }; refresh() }
            }) { Text("Kosongkan") }
        },
        dismissButton = { TextButton(onClick = { askEmpty = false }) { Text("Batal") } }
    )
}
