package com.jefz.manager

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        Idx.init(this)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) { Root() }
            }
        }
    }
}

@Composable
fun Root() {
    val ctx = LocalContext.current
    val act = ctx as ComponentActivity
    var ok by remember { mutableStateOf(Perm.has(ctx)) }
    DisposableEffect(act) {
        val ob = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) ok = Perm.has(ctx) }
        act.lifecycle.addObserver(ob)
        onDispose { act.lifecycle.removeObserver(ob) }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { ok = Perm.has(ctx) }
    if (ok) Home()
    else Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("🧹 JefzManager", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))
        Text("Butuh izin \"Akses semua file\" untuk melihat ukuran, membersihkan, dan memindahkan file.")
        Spacer(Modifier.height(16.dp))
        Button(onClick = {
            if (Build.VERSION.SDK_INT >= 30) {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}")))
            } else {
                launcher.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
            }
        }) { Text("Berikan izin") }
    }
}

@Composable
fun Home() {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var browse by rememberSaveable { mutableStateOf<String?>(null) }
    var showBin by rememberSaveable { mutableStateOf(false) }
    var swipeReq by rememberSaveable { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    var crash by remember { mutableStateOf(CrashLog.take(ctx)) }
    LaunchedEffect(Unit) { if (!Idx.ready && !Idx.running) Idx.fullScan() }
    crash?.let { c ->
        AlertDialog(
            onDismissRequest = { crash = null },
            title = { Text("Aplikasi sempat crash") },
            text = { androidx.compose.foundation.text.selection.SelectionContainer { Text(c, fontSize = 10.sp, modifier = Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) } },
            confirmButton = { TextButton(onClick = { crash = null }) { Text("Tutup") } }
        )
    }
    val history = remember { mutableStateListOf<Int>() }
    fun go(i: Int) {
        if (i == tab) return
        history.add(tab)
        if (history.size > 20) history.removeAt(0)
        tab = i
    }
    // Back: kembali ke halaman/tab sebelumnya, bukan langsung keluar. Keluar hanya dari tab Storage paling awal.
    BackHandler(enabled = history.isNotEmpty() || tab != 0) {
        if (history.isNotEmpty()) tab = history.removeAt(history.lastIndex) else tab = 0
    }
    val tabs = listOf("📂" to "Storage", "🔍" to "Detektor", "👆" to "Swipe", "🧹" to "Bersih", "🧰" to "Alat")

    if (showBin) {
        BackHandler { showBin = false }
        BinScreen { showBin = false }
    } else {
        Scaffold(bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { i, t ->
                    NavigationBarItem(selected = tab == i, onClick = { go(i) }, icon = { Text(t.first) }, label = { Text(t.second) })
                }
            }
        }) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                when (tab) {
                    0 -> BrowserScreen(browse, { browse = it }, { swipeReq = it; go(2) })
                    1 -> DetectorScreen()
                    2 -> SwipeScreen(openBin = { showBin = true }, req = swipeReq, onReqDone = { swipeReq = null })
                    3 -> CleanScreen()
                    else -> ToolsScreen({ showBin = true }) { p -> browse = p; go(0) }
                }
            }
        }
    }
}
