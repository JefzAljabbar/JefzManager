package com.jefz.manager

import android.os.Environment
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipFile

// ======================= Syntax highlight =======================
private val KW = setOf(
    "fun", "val", "var", "class", "object", "interface", "if", "else", "when", "for", "while", "do", "return", "break", "continue",
    "import", "package", "public", "private", "protected", "static", "final", "void", "int", "long", "float", "double", "boolean",
    "string", "char", "new", "null", "true", "false", "this", "super", "try", "catch", "finally", "throw", "throws", "def", "lambda",
    "self", "from", "as", "in", "is", "not", "and", "or", "elif", "pass", "with", "yield", "async", "await", "function", "const",
    "let", "export", "default", "switch", "case", "enum", "struct", "impl", "pub", "mut", "use", "mod", "trait", "type", "extends",
    "implements", "override", "abstract", "open", "data", "sealed", "namespace", "using", "include", "define", "unsigned", "extern",
    "typedef", "None", "True", "False", "echo", "foreach", "SELECT", "FROM", "WHERE", "INSERT", "UPDATE", "DELETE", "JOIN", "ON",
    "select", "from", "where", "insert", "update", "delete", "join", "input", "datetime", "bool", "color", "OnInit", "OnTick",
    "OnDeinit", "OrderSend", "extern", "struct", "fn", "go", "func", "range", "defer", "chan", "map"
)

private fun re(comment: String) =
    Regex("($comment)" + """|("(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*'|`[^`]*`)|(\b\d+(?:\.\d+)?\b)|(\b[A-Za-z_][A-Za-z0-9_]*\b)""")

private val RE_C = re("""//[^\n]*|/\*[\s\S]*?\*/""")
private val RE_HASH = re("""#[^\n]*""")
private val RE_XML = re("""<!--[\s\S]*?-->""")
private val RE_SQL = re("""--[^\n]*|/\*[\s\S]*?\*/""")
private val HASH_EXT = setOf("py", "sh", "rb", "yml", "yaml", "toml", "ini", "conf", "cfg", "properties", "pl", "r", "mk", "gitignore")
private val PLAIN_EXT = setOf("txt", "md", "log", "csv", "tsv", "srt", "lrc", "vcf")

private fun regexFor(ext: String): Regex? = when {
    ext in PLAIN_EXT -> null
    ext in HASH_EXT -> RE_HASH
    ext == "xml" || ext == "html" || ext == "htm" -> RE_XML
    ext == "sql" -> RE_SQL
    else -> RE_C
}

private val S_KW = SpanStyle(color = Color(0xFF7DD3FC), fontWeight = FontWeight.Bold)
private val S_STR = SpanStyle(color = Color(0xFF86EFAC))
private val S_CMT = SpanStyle(color = Color(0xFF94A3B8), fontStyle = FontStyle.Italic)
private val S_NUM = SpanStyle(color = Color(0xFFFDBA74))

class CodeHighlight(private val ext: String) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val s = text.text
        val re = regexFor(ext)
        if (re == null || s.length > 250_000) return TransformedText(text, OffsetMapping.Identity)
        val b = AnnotatedString.Builder(s)
        for (m in re.findAll(s)) {
            val g = m.groups
            val st = when {
                g[1] != null -> S_CMT
                g[2] != null -> S_STR
                g[3] != null -> S_NUM
                else -> if (m.value in KW) S_KW else null
            }
            if (st != null) b.addStyle(st, m.range.first, m.range.last + 1)
        }
        return TransformedText(b.toAnnotatedString(), OffsetMapping.Identity)
    }
}

/** Isi kode/teks: nomor baris + highlight, bisa read-only atau diedit. */
@Composable
fun CodeBody(tfv: TextFieldValue, onChange: (TextFieldValue) -> Unit, ext: String, fs: Int, readOnly: Boolean, vs: ScrollState, modifier: Modifier = Modifier) {
    val lines = remember(tfv.text) { tfv.text.count { it == '\n' } + 1 }
    val gutter = remember(lines) { (1..lines).joinToString("\n") }
    val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = fs.sp, lineHeight = (fs * 1.45f).sp, color = Color(0xFFEAF6FF))
    val hl = remember(ext) { CodeHighlight(ext) }
    Row(modifier.verticalScroll(vs)) {
        Text(
            gutter, style = style.copy(color = Color(0x88FFFFFF), textAlign = TextAlign.End),
            modifier = Modifier.background(Color(0x22000000)).padding(horizontal = 6.dp)
        )
        Box(Modifier.horizontalScroll(rememberScrollState())) {
            BasicTextField(
                value = tfv, onValueChange = onChange, readOnly = readOnly, textStyle = style,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), visualTransformation = hl,
                modifier = Modifier.defaultMinSize(minWidth = 280.dp, minHeight = 300.dp).padding(horizontal = 8.dp)
            )
        }
    }
}

@Composable
private fun TopBar(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(8.dp).glass(RoundedCornerShape(16.dp), strong = true).padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically, content = content
    )
}

// ======================= Editor teks / kode =======================
private const val MAX_CHARS = 600_000

@Composable
fun TextEditorScreen(path: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val f = File(path)
    val ext = f.extension.lowercase()
    var orig by remember { mutableStateOf<String?>(null) }
    var tfv by remember { mutableStateOf(TextFieldValue("")) }
    var truncated by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var fs by rememberSaveable { mutableIntStateOf(13) }
    var find by remember { mutableStateOf(false) }
    var q by remember { mutableStateOf("") }
    var askExit by remember { mutableStateOf(false) }
    val vs = rememberScrollState()
    val lhPx = with(LocalDensity.current) { (fs * 1.45f).sp.toPx() }

    LaunchedEffect(path) {
        val (txt, trunc) = withContext(Dispatchers.IO) {
            try {
                f.reader().use { r ->
                    val cb = CharArray(MAX_CHARS + 1)
                    var n = 0
                    while (n < cb.size) { val k = r.read(cb, n, cb.size - n); if (k < 0) break; n += k }
                    String(cb, 0, minOf(n, MAX_CHARS)) to (n > MAX_CHARS)
                }
            } catch (e: Exception) { "" to false }
        }
        orig = txt; tfv = TextFieldValue(txt); truncated = trunc
    }
    val dirty = orig != null && tfv.text != orig

    fun save(then: () -> Unit = {}) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) { try { f.writeText(tfv.text); true } catch (e: Exception) { false } }
            if (ok) {
                orig = tfv.text
                withContext(Dispatchers.IO) { Idx.refresh(path) }
                toast(ctx, "Tersimpan")
                then()
            } else toast(ctx, "Gagal menyimpan")
        }
    }
    fun close() { if (dirty) askExit = true else onClose() }
    fun findNext(fwd: Boolean) {
        if (q.isEmpty()) return
        val t = tfv.text
        var i = if (fwd) t.indexOf(q, tfv.selection.max, true) else t.lastIndexOf(q, maxOf(0, tfv.selection.min - 1), true)
        if (i < 0) i = if (fwd) t.indexOf(q, 0, true) else t.lastIndexOf(q, t.length, true)
        if (i >= 0) {
            tfv = tfv.copy(selection = TextRange(i, i + q.length))
            val line = t.substring(0, i).count { it == '\n' }
            scope.launch { vs.animateScrollTo(maxOf(0, (line * lhPx - 200).toInt())) }
        } else toast(ctx, "Tidak ditemukan")
    }

    BackHandler { if (find) find = false else close() }

    Column(Modifier.fillMaxSize()) {
        TopBar {
            TextButton(onClick = { close() }) { Text("⬅") }
            Text(f.name + if (dirty) " ●" else "", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
            TextButton(onClick = { find = !find }) { Text("🔍") }
            TextButton(onClick = { fs = maxOf(9, fs - 1) }) { Text("A−") }
            TextButton(onClick = { fs = minOf(26, fs + 1) }) { Text("A+") }
            TextButton(onClick = { editing = !editing }, enabled = !truncated) { Text(if (editing) "👁 Lihat" else "✏ Edit") }
            TextButton(onClick = { save() }, enabled = dirty && !truncated) { Text("💾") }
        }
        if (truncated) Text("File besar: hanya ${MAX_CHARS / 1000} ribu karakter pertama ditampilkan (read-only).", fontSize = 11.sp, modifier = Modifier.padding(horizontal = 12.dp))
        if (find) Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(q, { q = it }, singleLine = true, label = { Text("Cari") }, modifier = Modifier.weight(1f))
            TextButton(onClick = { findNext(false) }) { Text("▲") }
            TextButton(onClick = { findNext(true) }) { Text("▼") }
        }
        if (orig == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else CodeBody(tfv, { tfv = it }, ext, fs, !editing || truncated, vs, Modifier.weight(1f).fillMaxWidth())
    }

    if (askExit) AlertDialog(
        onDismissRequest = { askExit = false },
        title = { Text("Simpan perubahan?") },
        text = { Text(f.name) },
        confirmButton = { TextButton(onClick = { askExit = false; save { onClose() } }) { Text("Simpan") } },
        dismissButton = {
            Row {
                TextButton(onClick = { askExit = false }) { Text("Batal") }
                TextButton(onClick = { askExit = false; onClose() }) { Text("Buang", color = MaterialTheme.colorScheme.error) }
            }
        }
    )
}

// ======================= Penjelajah ZIP =======================
private data class ZEnt(val name: String, val dir: Boolean, val size: Long, val csize: Long)
private data class ZRow(val name: String, val full: String, val dir: Boolean, val size: Long, val n: Int)

private fun extractEntries(zipPath: String, key: String, isDir: Boolean, dest: File): Int {
    var n = 0
    val base = dest.apply { mkdirs() }.canonicalPath
    ZipFile(zipPath).use { z ->
        for (e in z.entries()) {
            val hit = if (isDir) e.name.startsWith(key) else e.name == key
            if (!hit || e.isDirectory) continue
            val out = File(dest, e.name)
            if (!out.canonicalPath.startsWith(base + File.separator)) continue
            out.parentFile?.mkdirs()
            z.getInputStream(e).use { i -> FileOutputStream(out).use { i.copyTo(it) } }
            n++
        }
    }
    return n
}

@Composable
fun ZipViewScreen(path: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val zf = File(path)
    var prefix by remember { mutableStateOf("") }
    var ents by remember { mutableStateOf<List<ZEnt>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf<Pair<String, String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    val dest = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "JefzManager/Extract/${zf.nameWithoutExtension}")

    LaunchedEffect(path) {
        withContext(Dispatchers.IO) {
            try {
                ZipFile(path).use { z -> ents = z.entries().asSequence().map { ZEnt(it.name, it.isDirectory, it.size, it.compressedSize) }.toList() }
            } catch (e: Exception) { err = e.message ?: "Gagal membuka arsip" }
        }
    }
    BackHandler {
        when {
            text != null -> text = null
            prefix.isNotEmpty() -> prefix = prefix.trimEnd('/').substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
            else -> onClose()
        }
    }

    val rows = remember(ents, prefix) {
        val m = LinkedHashMap<String, ZRow>()
        ents?.forEach { e ->
            if (!e.name.startsWith(prefix) || e.name == prefix) return@forEach
            val rel = e.name.substring(prefix.length)
            val i = rel.indexOf('/')
            if (i >= 0) {
                val d = rel.substring(0, i)
                val cur = m[d]
                m[d] = ZRow(d, prefix + d + "/", true, (cur?.size ?: 0L) + maxOf(0L, e.size), (cur?.n ?: 0) + (if (e.dir) 0 else 1))
            } else m[rel] = ZRow(rel, e.name, false, e.size, 0)
        }
        m.values.sortedWith(compareBy<ZRow>({ !it.dir }, { it.name.lowercase() }))
    }

    fun extract(key: String, isDir: Boolean) {
        scope.launch {
            busy = true
            val n = withContext(Dispatchers.IO) { try { extractEntries(path, key, isDir, dest) } catch (e: Exception) { -1 } }
            busy = false
            if (n >= 0) { toast(ctx, "Terekstrak $n file ke ${dest.absolutePath}"); withContext(Dispatchers.IO) { Idx.refresh(dest.absolutePath) } }
            else toast(ctx, "Gagal mengekstrak")
        }
    }

    val t = text
    if (t != null) {
        val vs = rememberScrollState()
        var tv by remember(t.first, t.second.length) { mutableStateOf(TextFieldValue(t.second)) }
        Column(Modifier.fillMaxSize()) {
            TopBar {
                TextButton(onClick = { text = null }) { Text("⬅") }
                Text(t.first, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
            }
            CodeBody(tv, { tv = it }, t.first.substringAfterLast('.', "").lowercase(), 13, true, vs, Modifier.weight(1f).fillMaxWidth())
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        TopBar {
            TextButton(onClick = { if (prefix.isNotEmpty()) prefix = prefix.trimEnd('/').substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" } else onClose() }) { Text("⬅") }
            Column(Modifier.weight(1f)) {
                Text(zf.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                Text("/" + prefix + "  •  ${ents?.size ?: 0} entri", fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = { extract("", true) }, enabled = !busy && ents != null) { Text("⬇ Semua") }
        }
        if (busy || (ents == null && err == null)) LinearProgressIndicator(Modifier.fillMaxWidth())
        err?.let { Text("Error: $it", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp)) }
        LazyColumn(Modifier.weight(1f)) {
            items(rows, key = { it.full }) { r ->
                Row(
                    Modifier.fillMaxWidth().clickable {
                        if (r.dir) prefix = r.full
                        else scope.launch {
                            val textLike = Kinds.isText(r.name) && r.size <= MAX_CHARS
                            if (textLike) {
                                val s = withContext(Dispatchers.IO) {
                                    try { ZipFile(path).use { z -> z.getInputStream(z.getEntry(r.full)).bufferedReader().use { it.readText() } } } catch (e: Exception) { null }
                                }
                                if (s != null) text = r.name to s else toast(ctx, "Gagal membaca")
                            } else {
                                val out = File(ctx.cacheDir, "zipview/" + r.name)
                                val ok = withContext(Dispatchers.IO) {
                                    try {
                                        out.parentFile?.mkdirs()
                                        ZipFile(path).use { z -> z.getInputStream(z.getEntry(r.full)).use { i -> FileOutputStream(out).use { i.copyTo(it) } } }
                                        true
                                    } catch (e: Exception) { false }
                                }
                                if (ok) openFile(ctx, out) else toast(ctx, "Gagal membuka")
                            }
                        }
                    }.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    NameIcon(r.name, r.dir, 40.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (r.dir) "${r.n} file • ${Fmt.size(r.size)}" else Fmt.size(maxOf(0L, r.size)), fontSize = 11.sp)
                    }
                    TextButton(onClick = { extract(r.full, r.dir) }, enabled = !busy) { Text("⬇") }
                }
            }
        }
    }
}
