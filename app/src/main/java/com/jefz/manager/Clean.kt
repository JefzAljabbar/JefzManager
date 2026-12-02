package com.jefz.manager

import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class JG(val label: String, val emoji: String, val defaultOn: Boolean) {
    TEMP("File temp & log", "📝", true),
    THUMB("Thumbnail & LOST.DIR", "🖼", true),
    TRASH("File .trashed", "🗑", true),
    EMPTYF("File kosong (0 byte)", "⚪", true),
    CACHE("Cache app (Android/data)", "🧊", true),
    EMPTYD("Folder kosong", "📁", false),
    APK("APK sisa (installer)", "📦", false)
}

data class Junk(val g: JG, val path: String, val size: Long)

class JunkVM : ViewModel() {
    var scanning by mutableStateOf(false)
    var cleaning by mutableStateOf(false)
    var scanned by mutableStateOf(false)
    var list by mutableStateOf(listOf<Junk>())
    val on = mutableStateMapOf<JG, Boolean>()

    fun isOn(g: JG) = on[g] ?: g.defaultOn

    fun scan(app: Context) {
        viewModelScope.launch {
            scanning = true
            list = withContext(Dispatchers.IO) { scanJunk(app) }
            scanned = true
            scanning = false
        }
    }

    fun clean(app: Context, bin: Boolean) {
        viewModelScope.launch {
            cleaning = true
            val sel = list.filter { isOn(it.g) }
            val freed = withContext(Dispatchers.IO) {
                var f = 0L
                val paths = ArrayList<String>()
                for (j in sel) {
                    val file = File(j.path)
                    val viaBin = bin && j.g != JG.CACHE
                    val ok = if (viaBin) Bin.trash(app, file) != null else file.deleteRecursively()
                    if (ok) {
                        f += j.size; paths.add(j.path)
                        if (!viaBin) Idx.refresh(j.path)
                    }
                }
                FileOps.scan(app, paths)
                f
            }
            toast(app, "Dibersihkan ${Fmt.size(freed)}")
            list = list.filter { it !in sel }
            cleaning = false
        }
    }

    /** Semua dari index (instan) -> tidak menelusuri storage lagi. */
    private fun scanJunk(app: Context): List<Junk> {
        val out = ArrayList<Junk>()
        val ok = "AND parent NOT LIKE '%/Android/%'"
        fun add(g: JG, where: String) {
            out.addAll(Idx.rows("SELECT parent,name,size FROM f WHERE $where") { Junk(g, it.getString(0) + "/" + it.getString(1), it.getLong(2)) })
        }
        val tmp = listOf("tmp", "temp", "log", "bak", "old", "dmp", "chk").joinToString(" OR ") { "name LIKE '%.$it'" }
        add(JG.TEMP, "dir=0 AND ($tmp) $ok")
        add(JG.THUMB, "dir=1 AND name IN ('.thumbnails','.thumbnail','LOST.DIR') $ok")
        add(JG.THUMB, "dir=0 AND name LIKE '.thumbdata%' $ok")
        add(JG.TRASH, "dir=0 AND name LIKE '.trashed-%' $ok")
        add(JG.EMPTYF, "dir=0 AND size=0 AND name != '.nomedia' $ok")
        add(JG.EMPTYD, "dir=1 AND n=0 $ok")
        add(JG.APK, "dir=0 AND cat=${Cat.APK.ordinal} $ok")
        out.addAll(
            Idx.rows("SELECT parent,name,size FROM f WHERE dir=1 AND name='cache' AND size>0 AND parent LIKE '%/Android/data/%'") {
                Junk(JG.CACHE, it.getString(0) + "/" + it.getString(1), it.getLong(2))
            }.filter {
                val pd = File(it.path).parentFile
                pd?.parentFile?.name == "data" && pd.name != app.packageName
            }
        )
        // buang item yang berada di dalam folder yang sudah ikut dihapus (thumbnail/cache)
        val roots = out.filter { it.g == JG.THUMB || it.g == JG.CACHE }.map { it.path + "/" }
        return out.filter { j -> roots.none { r -> j.path.startsWith(r) } }.distinctBy { it.path }
    }
}

@Composable
fun CleanScreen() {
    var t by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = t) {
            listOf("🧹 Sampah & Cache", "🤖 Otomatis").forEachIndexed { i, s ->
                Tab(selected = t == i, onClick = { t = i }, text = { Text(s) })
            }
        }
        if (t == 0) JunkScreen() else AutoScreen()
    }
}

@Composable
fun JunkScreen(vm: JunkVM = viewModel()) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext
    var toBin by remember { mutableStateOf(false) }
    val selSize = vm.list.filter { vm.isOn(it.g) }.sumOf { it.size }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Button(onClick = { vm.scan(app) }, enabled = !vm.scanning && !vm.cleaning, modifier = Modifier.fillMaxWidth()) {
                Text(if (vm.scanning) "Memindai…" else "🔍 Scan sampah")
            }
        }
        if (vm.scanning || vm.cleaning) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (vm.scanned) {
            items(JG.values().toList()) { g ->
                val l = vm.list.filter { it.g == g }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = vm.isOn(g), onCheckedChange = { vm.on[g] = it })
                    Column(Modifier.weight(1f)) {
                        Text("${g.emoji} ${g.label}")
                        if (g == JG.CACHE && l.isEmpty() && Build.VERSION.SDK_INT >= 30)
                            Text("Android 11+ memblokir akses ini → pakai tab Otomatis", fontSize = 10.sp)
                    }
                    Text("${l.size} • ${Fmt.size(l.sumOf { it.size })}", fontSize = 12.sp)
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Pakai Recycle Bin", Modifier.weight(1f))
                    Switch(checked = toBin, onCheckedChange = { toBin = it })
                }
            }
            item {
                Button(onClick = { vm.clean(app, toBin) }, enabled = selSize >= 0 && vm.list.any { vm.isOn(it.g) } && !vm.cleaning, modifier = Modifier.fillMaxWidth()) {
                    Text("🧹 Bersihkan (${Fmt.size(selSize)})", fontWeight = FontWeight.Bold)
                }
            }
        }
        item {
            OutlinedButton(onClick = {
                app.cacheDir.deleteRecursively(); app.externalCacheDir?.deleteRecursively()
                toast(app, "Cache JefzManager dibersihkan")
            }, modifier = Modifier.fillMaxWidth()) { Text("🧊 Bersihkan cache JefzManager sendiri") }
        }
    }
}
