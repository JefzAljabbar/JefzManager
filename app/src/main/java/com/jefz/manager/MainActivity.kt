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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        Idx.init(this)
        setContent {
            MaterialTheme(colorScheme = GlassScheme) {
                Box(Modifier.fillMaxSize()) {
                    WaterBackground()
                    Surface(Modifier.fillMaxSize(), color = Color.Transparent, contentColor = Color(0xFFEAF6FF)) { Root() }
                }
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
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var browse by rememberSaveable { mutableStateOf<String?>(null) }
    var showBin by rememberSaveable { mutableStateOf(false) }
    var swipeReq by rememberSaveable { mutableStateOf<String?>(null) }
    var viewer by rememberSaveable { mutableStateOf<String?>(null) } // "ZIP|path" atau "TEXT|path"
    var crash by remember { mutableStateOf(CrashLog.take(ctx)) }
    val history = remember { mutableStateListOf<Int>() }

    LaunchedEffect(Unit) { if (!Idx.ready && !Idx.running) Idx.fullScan() }
    crash?.let { c ->
        AlertDialog(
            onDismissRequest = { crash = null },
            title = { Text("Aplikasi sempat crash") },
            text = { SelectionContainer { Text(c, fontSize = 10.sp, modifier = Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) } },
            confirmButton = { TextButton(onClick = { crash = null }) { Text("Tutup") } }
        )
    }

    fun go(i: Int) {
        if (i == tab) return
        history.add(tab)
        if (history.size > 20) history.removeAt(0)
        tab = i
    }
    // Back: kembali ke halaman/tab sebelumnya, bukan langsung keluar.
    BackHandler(enabled = history.isNotEmpty() || tab != 0) {
        if (history.isNotEmpty()) tab = history.removeAt(history.lastIndex) else tab = 0
    }
    val openViewer: (String, String) -> Unit = { mode, p -> viewer = "$mode|$p" }
    val tabs = listOf("📂" to "Storage", "🔍" to "Detektor", "👆" to "Swipe", "🧹" to "Bersih", "🧰" to "Alat")

    val v = viewer
    if (v != null) {
        val p = v.substringAfter('|')
        if (v.startsWith("ZIP")) ZipViewScreen(p) { viewer = null } else TextEditorScreen(p) { viewer = null }
    } else if (showBin) {
        BackHandler { showBin = false }
        BinScreen { showBin = false }
    } else {
        Scaffold(
            containerColor = Color.Transparent, contentColor = Color(0xFFEAF6FF),
            bottomBar = {
                NavigationBar {
                    tabs.forEachIndexed { i, t ->
                        NavigationBarItem(selected = tab == i, onClick = { go(i) }, icon = { Text(t.first) }, label = { Text(t.second) })
                    }
                }
            }
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                when (tab) {
                    0 -> BrowserScreen(browse, { browse = it }, { swipeReq = it; go(2) }, openViewer)
                    1 -> DetectorScreen(openViewer) { p -> browse = p; go(0) }
                    2 -> SwipeScreen(openBin = { showBin = true }, req = swipeReq, onReqDone = { swipeReq = null })
                    3 -> CleanScreen()
                    else -> ToolsScreen({ showBin = true }) { p -> browse = p; go(0) }
                }
            }
        }
    }
}
