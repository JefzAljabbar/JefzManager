package com.jefz.manager

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val FORCE = listOf("Force stop", "Paksa berhenti", "Berhenti paksa", "Hentikan paksa", "Paksa henti")
private val OKTXT = listOf("OK", "Force stop", "Paksa berhenti", "Ya", "Berhenti")
private val STORAGE = listOf("Storage & cache", "Penyimpanan & cache", "Penyimpanan", "Storage", "Memori")
private val CACHE = listOf("Clear cache", "Hapus cache", "Bersihkan cache", "Kosongkan cache")
private val CLEARDATA = listOf("Clear storage", "Clear data", "Clear all data", "Hapus penyimpanan", "Hapus data", "Hapus semua data", "Kosongkan penyimpanan")
private val CONFIRM = listOf("OK", "Delete", "Hapus", "Ya", "Clear", "Hapus data")

/**
 * Otomasi lewat Accessibility: buka Info Aplikasi tiap app -> klik Clear cache -> klik Force stop.
 * Android tidak mengizinkan app biasa melakukan ini langsung, jadi service ini "menekan tombol" seperti jari.
 */
class JefzAccessibilityService : AccessibilityService() {
    companion object {
        val status = MutableStateFlow("Siap.")
        @Volatile var inst: JefzAccessibilityService? = null

        fun enabled(ctx: Context): Boolean {
            val s = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            return s.contains(ctx.packageName + "/")
        }

        fun start(pkgs: List<String>, stop: Boolean, cache: Boolean, data: Boolean = false): Boolean {
            val i = inst ?: return false
            i.begin(pkgs, stop, cache, data)
            return true
        }

        fun cancel() { inst?.job?.cancel(); status.value = "⏹ Dihentikan" }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    var job: Job? = null

    override fun onServiceConnected() { inst = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onUnbind(intent: Intent?): Boolean {
        inst = null
        scope.cancel()
        return super.onUnbind(intent)
    }

    fun begin(pkgs: List<String>, stop: Boolean, cache: Boolean, data: Boolean) {
        job?.cancel()
        job = scope.launch { runJob(pkgs, stop, cache, data) }
    }

    private suspend fun runJob(pkgs: List<String>, stop: Boolean, cache: Boolean, data: Boolean) {
        var done = 0
        for ((i, p) in pkgs.withIndex()) {
            if (i > 0 && rootInActiveWindow?.packageName == packageName) {
                status.value = "⏹ Dihentikan (kamu membuka JefzManager)"
                return
            }
            status.value = "⏳ ${i + 1}/${pkgs.size}  $p"
            try {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$p"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                )
            } catch (e: Exception) { continue }
            delay(1100)
            if (cache) {
                if (!findClick(CACHE)) {
                    if (waitClick(STORAGE, 1500)) {
                        delay(700)
                        waitClick(CACHE, 1500)
                        performGlobalAction(GLOBAL_ACTION_BACK)
                        delay(600)
                    }
                }
            }
            if (data) {
                var opened = false
                if (!findClick(CLEARDATA)) {
                    if (waitClick(STORAGE, 1500)) {
                        opened = true
                        delay(700)
                        waitClick(CLEARDATA, 1500)
                    }
                }
                delay(500)
                waitClick(CONFIRM, 2000)
                if (opened) { delay(500); performGlobalAction(GLOBAL_ACTION_BACK); delay(600) }
            }
            if (stop) {
                if (waitClick(FORCE, 1500)) {
                    delay(500)
                    waitClick(OKTXT, 1500)
                }
            }
            done++
        }
        performGlobalAction(GLOBAL_ACTION_HOME)
        status.value = "✅ Selesai: $done/${pkgs.size} app"
    }

    private fun findClick(texts: List<String>): Boolean {
        val root = rootInActiveWindow ?: return false
        for (t in texts) {
            for (n in root.findAccessibilityNodeInfosByText(t)) {
                var c: AccessibilityNodeInfo? = n
                while (c != null && !c.isClickable) c = c.parent
                if (c != null && c.isEnabled) {
                    c.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    return true
                }
            }
        }
        return false
    }

    private suspend fun waitClick(texts: List<String>, timeout: Long): Boolean {
        var t = 0L
        while (t < timeout) {
            if (findClick(texts)) return true
            delay(300); t += 300
        }
        return false
    }
}

@Composable
fun AutoScreen() {
    val ctx = LocalContext.current
    val p = remember { Prefs(ctx) }
    var mode by remember { mutableStateOf(p.str("mode", "ALL")) }
    var inc by remember { mutableStateOf(p.strs("inc")) }
    var exc by remember { mutableStateOf(p.strs("exc")) }
    var doStop by remember { mutableStateOf(p.bool("stop", true)) }
    var doCache by remember { mutableStateOf(p.bool("cache", true)) }
    var sys by remember { mutableStateOf(p.bool("sys", false)) }
    var q by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<List<String>?>(null) }
    val apps by produceState(emptyList<AppInfo>()) { value = withContext(Dispatchers.IO) { Apps.launchable(ctx) } }
    val accOn by produceState(false) { while (true) { value = JefzAccessibilityService.enabled(ctx); delay(1000) } }
    val status by JefzAccessibilityService.status.collectAsState()

    val list = if (mode == "INCLUDE") inc else exc
    val shown = apps.filter { q.isBlank() || it.label.contains(q, true) || it.pkg.contains(q, true) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("Layanan aksesibilitas: ${if (accOn) "AKTIF ✅" else "MATI ❌"}", fontWeight = FontWeight.Bold)
                    if (!accOn) {
                        Text("Aktifkan \"JefzManager Auto\" agar bisa menekan Force stop / Clear cache otomatis.", fontSize = 12.sp)
                        Button(onClick = {
                            ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }) { Text("Buka pengaturan") }
                        Text(
                            "Jika muncul \"app is obscuring a permission request\": tutup semua jendela melayang / overlay (floating window, bubble, filter layar, perekam layar, widget mengambang) lalu coba lagi. " +
                                "Android 13+: bila tombol abu-abu, buka Info Aplikasi JefzManager → ⋮ → \"Izinkan pengaturan terbatas\".",
                            fontSize = 11.sp
                        )
                    }
                    Text(status, fontSize = 12.sp)
                }
            }
        }
        item {
            Text("Target aplikasi", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("ALL" to "Semua", "INCLUDE" to "Include", "EXCLUDE" to "Exclude").forEach { (k, l) ->
                    FilterChip(selected = mode == k, onClick = { mode = k; p.put("mode", k) }, label = { Text(l) })
                }
            }
            Text(
                when (mode) {
                    "INCLUDE" -> "Hanya app yang dicentang di bawah."
                    "EXCLUDE" -> "Semua app user KECUALI yang dicentang (misal: musik/YouTube)."
                    else -> "Semua app yang kamu pasang."
                }, fontSize = 12.sp
            )
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(doCache, { doCache = it; p.put("cache", it) }); Text("Clear cache")
                Spacer(Modifier.width(12.dp))
                Checkbox(doStop, { doStop = it; p.put("stop", it) }); Text("Force stop")
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(sys, { sys = it; p.put("sys", it) }); Text("Termasuk app sistem (mode Semua/Exclude)", fontSize = 12.sp)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = accOn && (doStop || doCache), onClick = {
                    val t = Apps.targets(ctx, apps, mode, inc, exc, sys)
                    if (t.isEmpty()) toast(ctx, "Tidak ada app target") else confirm = t
                }) { Text("▶ Mulai otomatis") }
                OutlinedButton(onClick = { JefzAccessibilityService.cancel() }) { Text("⏹ Stop") }
            }
            Text("Saat berjalan layar akan berpindah-pindah ke Info Aplikasi. Buka JefzManager lagi untuk menghentikan.", fontSize = 11.sp)
        }
        if (mode != "ALL") {
            item { OutlinedTextField(q, { q = it }, label = { Text("Cari app (${list.size} dipilih)") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
            items(shown, key = { it.pkg }) { a ->
                Row(
                    Modifier.fillMaxWidth().clickable {
                        val n = if (a.pkg in list) list - a.pkg else list + a.pkg
                        if (mode == "INCLUDE") { inc = n; p.put("inc", n) } else { exc = n; p.put("exc", n) }
                    },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = a.pkg in list, onCheckedChange = null)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(a.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(a.pkg, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }

    confirm?.let { t ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Jalankan untuk ${t.size} app?") },
            text = { Text("${if (doCache) "Clear cache" else ""}${if (doCache && doStop) " + " else ""}${if (doStop) "Force stop" else ""}. App yang sedang dipakai (musik, dll) akan berhenti.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    if (!JefzAccessibilityService.start(t, doStop, doCache)) toast(ctx, "Aktifkan layanan aksesibilitas dulu")
                }) { Text("Mulai") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Batal") } }
        )
    }
}
