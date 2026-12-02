package com.jefz.manager

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Rec(val path: String, val size: Long, val mod: Long)

class DetVM : ViewModel() {
    var vol by mutableStateOf(Vol.INTERNAL)
    var scanning by mutableStateOf(false)
    var count by mutableIntStateOf(0)
    var data by mutableStateOf<Map<Cat, List<Rec>>>(emptyMap())
    var totals by mutableStateOf<Map<Cat, Long>>(emptyMap())
    private var job: Job? = null

    fun scan(ctx: Context) {
        job?.cancel()
        val roots = Roots.of(ctx.applicationContext, vol)
        job = viewModelScope.launch {
            scanning = true; count = 0; data = emptyMap(); totals = emptyMap()
            val res = withContext(Dispatchers.IO) {
                val m = Cat.values().associateWith { ArrayList<Rec>() }
                var n = 0
                fun walk(d: File, depth: Int) {
                    if (depth > 40 || !isActive) return
                    val k = d.listFiles() ?: return
                    for (f in k) {
                        if (f.isDirectory) walk(f, depth + 1)
                        else {
                            m[Cat.of(f)]!!.add(Rec(f.absolutePath, f.length(), f.lastModified()))
                            n++
                            if (n % 1000 == 0) count = n
                        }
                    }
                }
                roots.forEach { walk(it, 0) }
                count = n
                m.mapValues { e -> e.value.sortedByDescending { it.size } }
            }
            data = res
            totals = res.mapValues { e -> e.value.sumOf { it.size } }
            scanning = false
        }
    }

    fun remove(paths: Set<String>) {
        data = data.mapValues { e -> e.value.filter { it.path !in paths } }
        totals = data.mapValues { e -> e.value.sumOf { it.size } }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DetectorScreen(vm: DetVM = viewModel()) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var sort by rememberSaveable { mutableStateOf("SIZE") }
    val sel = remember { mutableStateListOf<String>() }
    var askDel by remember { mutableStateOf(false) }
    val cat = open?.let { Cat.valueOf(it) }

    BackHandler(enabled = cat != null) { if (sel.isNotEmpty()) sel.clear() else open = null }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Vol.values().forEach { v ->
                FilterChip(selected = vm.vol == v, onClick = { vm.vol = v }, label = { Text(v.label) })
            }
        }
        Button(onClick = { vm.scan(ctx) }, enabled = !vm.scanning, modifier = Modifier.fillMaxWidth()) {
            Text(if (vm.scanning) "Memindai… ${vm.count} file" else "🔍 Scan ${vm.vol.label}")
        }
        Spacer(Modifier.height(8.dp))

        if (cat == null) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(Cat.values().toList()) { c ->
                    val n = vm.data[c]?.size ?: 0
                    Card(Modifier.fillMaxWidth().clickable(enabled = n > 0) { open = c.name; sel.clear() }) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(c.emoji, fontSize = 26.sp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(c.label, fontWeight = FontWeight.Bold)
                                Text("$n file", fontSize = 12.sp)
                            }
                            Text(Fmt.size(vm.totals[c] ?: 0L))
                        }
                    }
                }
            }
        } else {
            val list = remember(vm.data, cat, sort) {
                val l = vm.data[cat] ?: emptyList()
                when (sort) {
                    "NEW" -> l.sortedByDescending { it.mod }
                    "NAME" -> l.sortedBy { it.path.substringAfterLast('/').lowercase() }
                    else -> l
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${cat.emoji} ${cat.label} (${list.size})", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                listOf("SIZE" to "Besar", "NEW" to "Baru", "NAME" to "Nama").forEach { (k, l) ->
                    FilterChip(selected = sort == k, onClick = { sort = k }, label = { Text(l, fontSize = 11.sp) }, modifier = Modifier.padding(start = 4.dp))
                }
            }
            if (sel.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${sel.size} dipilih", Modifier.weight(1f))
                    TextButton(onClick = { sel.clear(); sel.addAll(list.map { it.path }) }) { Text("Semua") }
                    TextButton(onClick = { sel.clear() }) { Text("Batal") }
                    Button(onClick = { askDel = true }) { Text("🗑 Hapus") }
                }
            }
            val df = remember { SimpleDateFormat("dd MMM yyyy", Locale.getDefault()) }
            LazyColumn(Modifier.weight(1f)) {
                items(list, key = { it.path }) { r ->
                    val picked = r.path in sel
                    Row(
                        Modifier.fillMaxWidth()
                            .background(if (picked) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                            .combinedClickable(
                                onClick = { if (sel.isNotEmpty()) { if (picked) sel.remove(r.path) else sel.add(r.path) } else openFile(ctx, File(r.path)) },
                                onLongClick = { if (picked) sel.remove(r.path) else sel.add(r.path) }
                            )
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(r.path.substringAfterLast('/'), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(r.path.substringBeforeLast('/') + " • " + df.format(Date(r.mod)), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(Fmt.size(r.size), fontSize = 13.sp)
                    }
                }
            }
        }
    }

    if (askDel) {
        fun go(bin: Boolean) {
            val paths = sel.toSet()
            askDel = false
            scope.launch {
                val freed = FileOps.delete(ctx, paths.map { File(it) }, bin)
                vm.remove(paths); sel.clear()
                toast(ctx, "Dibebaskan ${Fmt.size(freed)}")
            }
        }
        DeleteDialog(sel.size, { go(true) }, { go(false) }, { askDel = false })
    }
}
