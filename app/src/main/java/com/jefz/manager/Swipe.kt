package com.jefz.manager

import android.content.Context
import android.net.Uri
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.VideoView
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.positionChanged
import coil.request.ImageRequest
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.ImageLoader
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    var vol by mutableStateOf(Vol.INTERNAL)
    var folder by mutableStateOf<String?>(null)
    val undo = mutableStateListOf<Act>()
    val redo = mutableStateListOf<Act>()
    val cur: Media? get() = items.getOrNull(idx)

    fun kinds(): String = when (filter) {
        "PHOTO" -> "${Cat.PHOTO.ordinal}"
        "VIDEO" -> "${Cat.VIDEO.ordinal}"
        else -> "${Cat.PHOTO.ordinal},${Cat.VIDEO.ordinal}"
    }

    private var job: Job? = null

    fun load(app: Context, start: String? = null) {
        job?.cancel()
        job = viewModelScope.launch {
            loading = true
            val kept = Prefs(app).strs("kept")
            val fo = folder
            val l = withContext(Dispatchers.IO) {
                var r = Idx.media(vol, kinds(), fo, order)
                    .map { Media(it.path, Cat.ofName(it.name) == Cat.VIDEO, it.size) }
                    .filter { (it.path !in kept || it.path == start) && File(it.path).exists() }
                if (r.isEmpty() && fo != null) {
                    r = (File(fo).listFiles()?.toList() ?: emptyList())
                        .filter { f -> f.isFile && Cat.of(f).let { c -> c == Cat.PHOTO || c == Cat.VIDEO } }
                        .sortedByDescending { it.lastModified() }
                        .map { Media(it.absolutePath, Cat.of(it) == Cat.VIDEO, it.length()) }
                }
                if (start != null && r.none { it.path == start } && File(start).exists()) {
                    r = listOf(Media(start, Cat.ofName(start) == Cat.VIDEO, File(start).length())) + r
                }
                r
            }
            items = l
            idx = if (start != null) maxOf(0, l.indexOfFirst { it.path == start }) else 0
            freed = 0L
            undo.clear(); redo.clear()
            loading = false
        }
    }

    /** Dipanggil saat foto/video dibuka dari tab Storage: swipe dimulai dari file itu, di folder yang sama. */
    fun openAt(app: Context, path: String) {
        val roots = Roots.all(app)
        vol = if (roots.indexOfFirst { path.startsWith(it.absolutePath + "/") } == 1) Vol.EXTERNAL else Vol.INTERNAL
        filter = "ALL"
        folder = File(path).parent
        load(app, path)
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
fun SwipeScreen(openBin: () -> Unit, req: String?, onReqDone: () -> Unit, vm: SwipeVM = viewModel()) {
    val app = LocalContext.current.applicationContext
    val loader = remember { Img.loader(app) }
    var pick by remember { mutableStateOf(false) }
    LaunchedEffect(req) { if (req != null) { vm.openAt(app, req); onReqDone() } }
    LaunchedEffect(Idx.ready) { if (Idx.ready && req == null && vm.items.isEmpty() && !vm.loading) vm.load(app) }

    Column(Modifier.fillMaxSize().padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Vol.values().forEach { v ->
                FilterChip(selected = vm.vol == v, onClick = { vm.vol = v; vm.folder = null; vm.load(app) }, label = { Text(v.label) })
            }
            listOf("ALL" to "Semua", "PHOTO" to "Foto", "VIDEO" to "Video").forEach { (k, l) ->
                FilterChip(selected = vm.filter == k, onClick = { vm.filter = k; vm.folder = null; vm.load(app) }, label = { Text(l) })
            }
            listOf("NEW" to "Terbaru", "BIG" to "Terbesar").forEach { (k, l) ->
                FilterChip(selected = vm.order == k, onClick = { vm.order = k; vm.load(app) }, label = { Text(l) })
            }
        }
        OutlinedButton(onClick = { pick = true }, modifier = Modifier.fillMaxWidth()) {
            Text("📁 " + (vm.folder?.removePrefix("/storage/emulated/0/") ?: "Semua folder"), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            "${minOf(vm.idx, vm.items.size)}/${vm.items.size} • Dibersihkan ${Fmt.size(vm.freed)}",
            fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp)
        )
        vm.cur?.let { c ->
            Text("📁 " + prettyPath(File(c.path).parent ?: ""), fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text("⬆ geser atas = HAPUS    ⬇ geser bawah = SIMPAN", fontSize = 11.sp)
        Text("🔍 foto: cubit 2 jari / ketuk 2x = zoom  •  🎬 video: ketuk = putar/jeda", fontSize = 10.sp)
        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
            val m = vm.cur
            when {
                !Idx.ready && vm.items.isEmpty() && !vm.loading -> Text(if (Idx.running) "Mengindeks penyimpanan… ${Idx.progress} file" else "Index belum ada. Buka tab Detektor → Perbarui index.")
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

    if (pick) {
        val folders by produceState(emptyList<Triple<String, Int, Long>>(), vm.vol, vm.filter) {
            value = withContext(Dispatchers.IO) { Idx.mediaFolders(vm.vol, vm.kinds()) }
        }
        var fq by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pick = false },
            title = { Text("Pilih folder") },
            text = {
                Column {
                    OutlinedTextField(fq, { fq = it }, label = { Text("Cari folder") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        item {
                            Text("📚 Semua folder", Modifier.fillMaxWidth().clickable { vm.folder = null; pick = false; vm.load(app) }.padding(10.dp), fontWeight = FontWeight.Bold)
                        }
                        items(folders.filter { fq.isBlank() || it.first.contains(fq, true) }, key = { it.first }) { f ->
                            Column(Modifier.fillMaxWidth().clickable { vm.folder = f.first; pick = false; vm.load(app) }.padding(10.dp)) {
                                Text(f.first.removePrefix("/storage/emulated/0/"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${f.second} file • ${Fmt.size(f.third)}", fontSize = 11.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pick = false }) { Text("Tutup") } }
        )
    }
}

private fun fmtTime(ms: Int): String { val t = ms / 1000; return "%d:%02d".format(t / 60, t % 60) }

@Composable
private fun SwipeCard(m: Media, vm: SwipeVM, app: Context, loader: ImageLoader) {
    var dy by remember(m.path) { mutableFloatStateOf(0f) }
    var scale by remember(m.path) { mutableFloatStateOf(1f) }
    var off by remember(m.path) { mutableStateOf(Offset.Zero) }
    var videoOn by remember(m.path) { mutableStateOf(false) }
    var vv by remember(m.path) { mutableStateOf<VideoView?>(null) }
    var pos by remember(m.path) { mutableIntStateOf(0) }
    var dur by remember(m.path) { mutableIntStateOf(1) }
    var isPlay by remember(m.path) { mutableStateOf(false) }
    val thr = with(LocalDensity.current) { 110.dp.toPx() }
    LaunchedEffect(vm.busy) { if (!vm.busy) dy = 0f }
    LaunchedEffect(videoOn, vv) {
        while (videoOn) {
            vv?.let { pos = it.currentPosition; dur = maxOf(1, it.duration); isPlay = it.isPlaying }
            delay(250)
        }
    }
    val a = (abs(dy) / thr).coerceIn(0f, 1f)

    Box(
        Modifier.fillMaxSize()
            .offset { IntOffset(0, dy.roundToInt()) }
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF111111))
            // foto: ketuk 2x = zoom. video: ketuk = putar / jeda
            .pointerInput(m.path) {
                detectTapGestures(
                    onDoubleTap = { if (!m.video) { if (scale > 1f) { scale = 1f; off = Offset.Zero } else scale = 2.5f } },
                    onTap = {
                        if (m.video) {
                            if (!videoOn) videoOn = true
                            else vv?.let { if (it.isPlaying) it.pause() else it.start() }
                        }
                    }
                )
            }
            // 2 jari = zoom/geser (foto); 1 jari = swipe atas/bawah, atau geser gambar saat zoom
            .pointerInput(m.path) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val ev = awaitPointerEvent()
                        if (ev.changes.none { it.isConsumed }) {
                            val pressed = ev.changes.count { it.pressed }
                            if (!m.video && (pressed >= 2 || scale > 1f)) {
                                dy = 0f
                                val z = ev.calculateZoom()
                                val pan = ev.calculatePan()
                                if (z != 1f || pan != Offset.Zero) {
                                    val ns = (scale * z).coerceIn(1f, 6f)
                                    scale = ns
                                    if (ns > 1f) {
                                        val mx = size.width * (ns - 1f) / 2f
                                        val my = size.height * (ns - 1f) / 2f
                                        off = Offset((off.x + pan.x).coerceIn(-mx, mx), (off.y + pan.y).coerceIn(-my, my))
                                    } else off = Offset.Zero
                                    ev.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            } else if (pressed == 1) {
                                val d = ev.calculatePan().y
                                if (d != 0f) {
                                    dy += d
                                    ev.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            }
                        }
                    } while (ev.changes.any { it.pressed })
                    if (scale <= 1f) {
                        if (dy < -thr) vm.swipe(app, true)
                        else if (dy > thr) vm.swipe(app, false)
                        else dy = 0f
                    }
                }
            }
    ) {
        val zoomMod = Modifier.fillMaxSize().graphicsLayer {
            scaleX = scale; scaleY = scale; translationX = off.x; translationY = off.y
        }
        if (videoOn) {
            AndroidView(
                factory = { c ->
                    val v = VideoView(c)
                    v.isClickable = false
                    v.isFocusable = false
                    v.setVideoURI(Uri.fromFile(File(m.path)))
                    v.setOnPreparedListener { mp -> mp.isLooping = true; v.start() }
                    v.setOnErrorListener { _, _, _ ->
                        toast(app, "Format video ini tidak didukung pemutar internal")
                        videoOn = false
                        true
                    }
                    vv = v
                    FrameLayout(c).apply {
                        addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER))
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
            DisposableEffect(Unit) { onDispose { try { vv?.stopPlayback() } catch (e: Exception) { } } }
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 32.dp)
                    .background(Color(0x99000000), RoundedCornerShape(12.dp)),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (isPlay) "⏸" else "▶", fontSize = 22.sp, color = Color.White,
                    modifier = Modifier.clickable { vv?.let { if (it.isPlaying) it.pause() else it.start() } }.padding(10.dp)
                )
                Slider(
                    value = pos.toFloat().coerceIn(0f, dur.toFloat()),
                    onValueChange = { pos = it.toInt(); vv?.seekTo(it.toInt()) },
                    valueRange = 0f..dur.toFloat(), modifier = Modifier.weight(1f)
                )
                Text("${fmtTime(pos)}/${fmtTime(dur)}", fontSize = 11.sp, color = Color.White, modifier = Modifier.padding(end = 10.dp))
            }
        } else {
            AsyncImage(
                model = ImageRequest.Builder(app).data(File(m.path)).size(2400).build(),
                contentDescription = null, imageLoader = loader,
                contentScale = ContentScale.Fit, modifier = zoomMod
            )
            if (m.video) Text("▶", fontSize = 56.sp, color = Color.White, modifier = Modifier.align(Alignment.Center))
        }
        if (dy < 0f) Box(Modifier.fillMaxSize().background(Color.Red.copy(alpha = 0.4f * a)), contentAlignment = Alignment.Center) {
            Text("🗑 HAPUS", fontSize = 32.sp, color = Color.White, fontWeight = FontWeight.Bold)
        } else if (dy > 0f) Box(Modifier.fillMaxSize().background(Color(0xFF16A34A).copy(alpha = 0.4f * a)), contentAlignment = Alignment.Center) {
            Text("✅ SIMPAN", fontSize = 32.sp, color = Color.White, fontWeight = FontWeight.Bold)
        }
        Text(
            File(m.path).name + " • " + Fmt.size(m.size) + if (scale > 1.01f) "  🔍 ${"%.1f".format(scale)}x" else "",
            color = Color.White, fontSize = 12.sp,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x99000000)).padding(6.dp)
        )
    }
}
