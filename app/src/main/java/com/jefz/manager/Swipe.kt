package com.jefz.manager

import android.content.Context
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.VideoFrameDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

data class Media(val path: String, val video: Boolean, val size: Long)
data class Act(val path: String, val del: Boolean, val bin: BinItem?, val size: Long)

class SwipeVM : ViewModel() {
    var items by mutableStateOf(listOf<Media>())
    var idx by mutableIntStateOf(0)
    var loading by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var freed by mutableLongStateOf(0L)
    var filter by mutableStateOf("ALL")
    var order by mutableStateOf("NEW")
    val undo = mutableStateListOf<Act>()
    val redo = mutableStateListOf<Act>()
    val cur: Media? get() = items.getOrNull(idx)

    fun load(app: Context) {
        viewModelScope.launch {
            loading = true
            val kept = Prefs(app).strs("kept")
            val l = withContext(Dispatchers.IO) {
                val all = query(app, filter).filter { it.path !in kept && File(it.path).exists() }
                if (order == "BIG") all.sortedByDescending { it.size } else all
            }
            items = l; idx = 0; freed = 0L
            undo.clear(); redo.clear()
            loading = false
        }
    }

    private fun query(app: Context, f: String): List<Media> {
        val out = ArrayList<Media>()
        val col = MediaStore.Files.FileColumns.MEDIA_TYPE
        val img = MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
        val vid = MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
        val where = when (f) {
            "PHOTO" -> "$col=$img"
            "VIDEO" -> "$col=$vid"
            else -> "$col=$img OR $col=$vid"
        }
        app.contentResolver.query(
            MediaStore.Files.getContentUri("external"),
            arrayOf(MediaStore.Files.FileColumns.DATA, col, MediaStore.Files.FileColumns.SIZE),
            where, null, "${MediaStore.Files.FileColumns.DATE_ADDED} DESC"
        )?.use { c ->
            while (c.moveToNext()) {
                val p = c.getString(0) ?: continue
                if (p.contains("/Android/data/")) continue
                out.add(Media(p, c.getInt(1) == vid, c.getLong(2)))
            }
        }
        return out
    }

    private fun addKept(app: Context, p: String) { val pr = Prefs(app); pr.put("kept", pr.strs("kept") + p) }
    private fun delKept(app: Context, p: String) { val pr = Prefs(app); pr.put("kept", pr.strs("kept") - p) }

    /** del=true -> geser ke atas (hapus ke Recycle Bin), false -> geser ke bawah (simpan) */
    fun swipe(app: Context, del: Boolean) {
        val m = cur ?: return
        if (busy) return
        busy = true
        viewModelScope.launch {
            val a = withContext(Dispatchers.IO) {
                if (del) Act(m.path, true, Bin.trash(app, File(m.path)), m.size)
                else { addKept(app, m.path); Act(m.path, false, null, m.size) }
            }
            if (del && a.bin == null) toast(app, "Gagal menghapus file ini")
            else {
                undo.add(a); redo.clear()
                if (del) freed += m.size
                idx++
            }
            busy = false
        }
    }

    fun undo(app: Context) {
        if (busy || undo.isEmpty()) return
        busy = true
        viewModelScope.launch {
            val a = undo.removeAt(undo.lastIndex)
            val ok = withContext(Dispatchers.IO) {
                if (a.del) (a.bin?.let { Bin.restore(app, it) } ?: false) else { delKept(app, a.path); true }
            }
            if (ok) {
                if (a.del) freed -= a.size
                redo.add(a)
                idx = maxOf(0, idx - 1)
            } else { undo.add(a); toast(app, "Gagal mengembalikan") }
            busy = false
        }
    }

    fun redo(app: Context) {
        if (busy || redo.isEmpty()) return
        busy = true
        viewModelScope.launch {
            val a = redo.removeAt(redo.lastIndex)
            val n = withContext(Dispatchers.IO) {
                if (a.del) a.copy(bin = Bin.trash(app, File(a.path))) else { addKept(app, a.path); a }
            }
            if (n.del && n.bin == null) { redo.add(a); toast(app, "Gagal menghapus ulang") }
            else {
                undo.add(n)
                if (n.del) freed += n.size
                idx++
            }
            busy = false
        }
    }
}

@Composable
fun SwipeScreen(openBin: () -> Unit, vm: SwipeVM = viewModel()) {
    val app = LocalContext.current.applicationContext
    val loader = remember { ImageLoader.Builder(app).components { add(VideoFrameDecoder.Factory()) }.build() }
    LaunchedEffect(Unit) { if (vm.items.isEmpty() && !vm.loading) vm.load(app) }

    Column(Modifier.fillMaxSize().padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("ALL" to "Semua", "PHOTO" to "Foto", "VIDEO" to "Video").forEach { (k, l) ->
                FilterChip(selected = vm.filter == k, onClick = { vm.filter = k; vm.load(app) }, label = { Text(l) })
            }
            listOf("NEW" to "Terbaru", "BIG" to "Terbesar").forEach { (k, l) ->
                FilterChip(selected = vm.order == k, onClick = { vm.order = k; vm.load(app) }, label = { Text(l) })
            }
        }
        Text(
            "${minOf(vm.idx, vm.items.size)}/${vm.items.size} • Dibersihkan ${Fmt.size(vm.freed)}",
            fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)
        )
        Text("⬆ geser atas = HAPUS    ⬇ geser bawah = SIMPAN", fontSize = 11.sp)
        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
            val m = vm.cur
            when {
                vm.loading -> CircularProgressIndicator()
                m == null -> Text("Tidak ada media lagi 🎉")
                else -> SwipeCard(m, vm, app, loader)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.undo(app) }, enabled = vm.undo.isNotEmpty() && !vm.busy) { Text("↩ Undo") }
            Button(onClick = { vm.redo(app) }, enabled = vm.redo.isNotEmpty() && !vm.busy) { Text("↪ Redo") }
            OutlinedButton(onClick = openBin) { Text("♻ Bin") }
        }
    }
}

@Composable
private fun SwipeCard(m: Media, vm: SwipeVM, app: Context, loader: ImageLoader) {
    var dy by remember(m.path) { mutableFloatStateOf(0f) }
    val thr = with(LocalDensity.current) { 110.dp.toPx() }
    LaunchedEffect(vm.busy) { if (!vm.busy) dy = 0f }
    val a = (abs(dy) / thr).coerceIn(0f, 1f)

    Box(
        Modifier.fillMaxSize()
            .offset { IntOffset(0, dy.roundToInt()) }
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF111111))
            .clickable { openFile(app, File(m.path)) }
            .pointerInput(m.path) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (dy < -thr) vm.swipe(app, true)
                        else if (dy > thr) vm.swipe(app, false)
                        else dy = 0f
                    },
                    onDragCancel = { dy = 0f },
                    onVerticalDrag = { c, d -> c.consume(); dy += d }
                )
            }
    ) {
        AsyncImage(
            model = File(m.path), contentDescription = null, imageLoader = loader,
            contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()
        )
        if (m.video) Text("▶", fontSize = 56.sp, color = Color.White, modifier = Modifier.align(Alignment.Center))
        if (dy < 0f) Box(Modifier.fillMaxSize().background(Color.Red.copy(alpha = 0.4f * a)), contentAlignment = Alignment.Center) {
            Text("🗑 HAPUS", fontSize = 32.sp, color = Color.White, fontWeight = FontWeight.Bold)
        } else if (dy > 0f) Box(Modifier.fillMaxSize().background(Color(0xFF16A34A).copy(alpha = 0.4f * a)), contentAlignment = Alignment.Center) {
            Text("✅ SIMPAN", fontSize = 32.sp, color = Color.White, fontWeight = FontWeight.Bold)
        }
        Text(
            File(m.path).name + " • " + Fmt.size(m.size),
            color = Color.White, fontSize = 12.sp,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x99000000)).padding(6.dp)
        )
    }
}
