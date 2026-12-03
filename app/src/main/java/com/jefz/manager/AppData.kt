package com.jefz.manager

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.storage.StorageManager
import android.provider.Settings
import android.util.LruCache
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class AppSize(val pkg: String, val label: String, val system: Boolean, val app: Long, val data: Long, val cache: Long) {
    val total: Long get() = app + data
}

object AppStats {
    fun hasUsageAccess(ctx: Context): Boolean {
        val ao = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= 29)
            ao.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        else ao.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun load(ctx: Context): List<AppSize> {
        val pm = ctx.packageManager
        val ssm = if (Build.VERSION.SDK_INT >= 26) ctx.getSystemService(StorageStatsManager::class.java) else null
        val uh = Process.myUserHandle()
        return pm.getInstalledApplications(0).map { ai ->
            var a = try { File(ai.sourceDir).length() } catch (e: Exception) { 0L }
            var d = 0L
            var c = 0L
            if (ssm != null) try {
                val st = ssm.queryStatsForPackage(StorageManager.UUID_DEFAULT, ai.packageName, uh)
                a = st.appBytes; d = st.dataBytes; c = st.cacheBytes
            } catch (e: Throwable) { }
            AppSize(ai.packageName, ai.loadLabel(pm).toString(), (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0, a, d, c)
        }.sortedByDescending { it.total }
    }
}

object AppIcons {
    private val c = LruCache<String, ImageBitmap>(200)
    fun get(ctx: Context, pkg: String): ImageBitmap? {
        c.get(pkg)?.let { return it }
        return try { ctx.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap().also { c.put(pkg, it) } } catch (e: Throwable) { null }
    }
}

@Composable
private fun ActionBtn(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(text, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Start)
    }
}

@Composable
fun AppDataScreen(onClose: () -> Unit, openFolder: (String) -> Unit) {
    val ctx = LocalContext.current
    val act = ctx as ComponentActivity
    var rev by remember { mutableIntStateOf(0) }
    var filter by rememberSaveable { mutableStateOf("USER") }
    var sort by rememberSaveable { mutableStateOf("TOTAL") }
    var q by remember { mutableStateOf("") }
    var target by remember { mutableStateOf<AppSize?>(null) }
    var confirm by remember { mutableStateOf<Pair<String, AppSize>?>(null) }
    var loading by remember { mutableStateOf(true) }
    var all by remember { mutableStateOf(listOf<AppSize>()) }
    val access = remember(rev) { AppStats.hasUsageAccess(ctx) }
    val status by JefzAccessibilityService.status.collectAsState()

    LaunchedEffect(rev) {
        loading = true
        all = withContext(Dispatchers.IO) { AppStats.load(ctx) }
        loading = false
    }
    DisposableEffect(act) {
        var first = true
        val ob = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) { if (first) first = false else rev++ }
        }
        act.lifecycle.addObserver(ob)
        onDispose { act.lifecycle.removeObserver(ob) }
    }

    fun metric(a: AppSize) = when (sort) { "DATA" -> a.data; "CACHE" -> a.cache; "APP" -> a.app; else -> a.total }
    val shown = remember(all, filter, sort, q) {
        all.filter {
            val ok = when (filter) { "USER" -> !it.system; "SYS" -> it.system; else -> true }
            ok && (q.isBlank() || it.label.contains(q, true) || it.pkg.contains(q, true))
        }.sortedByDescending { metric(it) }
    }
    val maxV = maxOf(1L, shown.maxOfOrNull { metric(it) } ?: 1L)

    fun openAppInfo(pkg: String) {
        ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    fun runAuto(pkg: String, cache: Boolean, data: Boolean) {
        if (!JefzAccessibilityService.enabled(ctx)) { toast(ctx, "Aktifkan layanan aksesibilitas dulu (tab Bersih → Otomatis)"); return }
        if (!JefzAccessibilityService.start(listOf(pkg), false, cache, data)) toast(ctx, "Layanan aksesibilitas belum siap")
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text("⬅") }
            Column(Modifier.weight(1f)) {
                Text("📱 Data Aplikasi", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("${shown.size} app • total ${Fmt.size(shown.sumOf { it.total })}", fontSize = 12.sp)
            }
            TextButton(onClick = { rev++ }) { Text("🔄") }
        }
        if (status.startsWith("⏳") || status.startsWith("✅")) Text(status, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
        if (!access) {
            GlassCard(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text("Butuh izin \"Akses penggunaan\" untuk membaca ukuran data & cache tiap aplikasi. Tanpa izin hanya ukuran APK yang tampil.", fontSize = 12.sp)
                    Button(onClick = {
                        try { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        catch (e: Exception) { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }) { Text("Beri izin") }
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("USER" to "Aplikasi saya", "SYS" to "Sistem", "ALL" to "Semua").forEach { (k, l) ->
                FilterChip(selected = filter == k, onClick = { filter = k }, label = { Text(l, fontSize = 12.sp) })
            }
            listOf("TOTAL" to "Total", "DATA" to "Data", "CACHE" to "Cache", "APP" to "Aplikasi").forEach { (k, l) ->
                FilterChip(selected = sort == k, onClick = { sort = k }, label = { Text("↓ $l", fontSize = 12.sp) })
            }
        }
        OutlinedTextField(q, { q = it }, label = { Text("Cari aplikasi") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(shown, key = { it.pkg }) { a ->
                val icon by produceState<ImageBitmap?>(null, a.pkg) { value = withContext(Dispatchers.IO) { AppIcons.get(ctx, a.pkg) } }
                Row(Modifier.fillMaxWidth().clickable { target = a }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    val ic = icon
                    if (ic != null) Image(bitmap = ic, contentDescription = null, modifier = Modifier.size(44.dp)) else Spacer(Modifier.size(44.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(a.label + if (a.system) "  (sistem)" else "", maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                        Text("Data ${Fmt.size(a.data)} • Cache ${Fmt.size(a.cache)} • App ${Fmt.size(a.app)}", fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        LinearProgressIndicator(progress = { metric(a).toFloat() / maxV }, modifier = Modifier.fillMaxWidth().height(3.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(Fmt.size(metric(a)), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    target?.let { a ->
        AlertDialog(
            onDismissRequest = { target = null },
            title = { Text(a.label) },
            text = {
                Column {
                    Text(a.pkg, fontSize = 11.sp)
                    Text("Aplikasi ${Fmt.size(a.app)} • Data ${Fmt.size(a.data)} • Cache ${Fmt.size(a.cache)}", fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
                    ActionBtn("📂 Buka lokasi data (Info Aplikasi → Penyimpanan)") { target = null; openAppInfo(a.pkg) }
                    ActionBtn("📁 Buka folder datanya di Storage") {
                        target = null
                        val internal = Roots.internal()
                        val d = File(internal, "Android/data/${a.pkg}")
                        val m = File(internal, "Android/media/${a.pkg}")
                        when {
                            d.list() != null -> openFolder(d.absolutePath)
                            m.list() != null -> openFolder(m.absolutePath)
                            else -> toast(ctx, "Android 11+ memblokir folder Android/data. Pakai 'Buka lokasi data' atau 'Hapus data'.")
                        }
                    }
                    ActionBtn("🧹 Hapus cache (otomatis)") { target = null; runAuto(a.pkg, true, false) }
                    if (a.pkg != ctx.packageName) ActionBtn("🗑 Hapus data…") { target = null; confirm = "DATA" to a }
                    if (!a.system && a.pkg != ctx.packageName) ActionBtn("❌ Uninstall…") { target = null; confirm = "UNINSTALL" to a }
                }
            },
            confirmButton = { TextButton(onClick = { target = null }) { Text("Tutup") } }
        )
    }

    confirm?.let { (kind, a) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (kind == "DATA") "Hapus data ${a.label}?" else "Uninstall ${a.label}?") },
            text = {
                Text(
                    if (kind == "DATA") "SEMUA data aplikasi (login, pengaturan, file internal) akan dihapus dan tidak bisa dikembalikan." +
                        (if (a.system) "\n\n⚠ Ini aplikasi sistem, menghapus datanya bisa menyebabkan masalah." else "")
                    else "Aplikasi akan dihapus dari perangkat. Android akan meminta konfirmasi sekali lagi."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    if (kind == "DATA") runAuto(a.pkg, false, true)
                    else ctx.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${a.pkg}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text("Ya, lanjutkan", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Batal") } }
        )
    }
}
