package com.jefz.manager

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Tema "kaca air": latar gradasi air bergerak pelan + permukaan transparan berbingkai kilau. */
val GlassScheme = darkColorScheme(
    primary = Color(0xFF5EEAD4), onPrimary = Color(0xFF00201C),
    primaryContainer = Color(0x555EEAD4), onPrimaryContainer = Color.White,
    secondary = Color(0xFF7DD3FC), onSecondary = Color(0xFF002B3D),
    secondaryContainer = Color(0x447DD3FC), onSecondaryContainer = Color.White,
    tertiary = Color(0xFFA5B4FC),
    background = Color.Transparent, onBackground = Color(0xFFEAF6FF),
    surface = Color.Transparent, onSurface = Color(0xFFEAF6FF),
    surfaceVariant = Color(0x26FFFFFF), onSurfaceVariant = Color(0xCCEAF6FF),
    surfaceContainer = Color(0x80062A44), surfaceContainerHigh = Color(0xF20B2C47),
    surfaceContainerHighest = Color(0x33FFFFFF),
    outline = Color(0x66FFFFFF), outlineVariant = Color(0x33FFFFFF),
    error = Color(0xFFFF8A80)
)

fun Modifier.glass(shape: Shape = RoundedCornerShape(18.dp), strong: Boolean = false): Modifier =
    this.clip(shape)
        .background(Brush.linearGradient(listOf(Color.White.copy(alpha = if (strong) 0.30f else 0.16f), Color.White.copy(alpha = if (strong) 0.14f else 0.06f))))
        .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.08f))), shape)

@Composable
fun GlassCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.glass(), content = content)
}

/** Bar aksi (salin/pindah/hapus...) -> kaca lebih pekat + semburat aqua supaya jelas beda dari daftar. */
@Composable
fun GlassBar(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
            .glass(RoundedCornerShape(16.dp), strong = true)
            .background(Color(0x3322D3EE))
            .horizontalScroll(rememberScrollState()).padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/** Angka jumlah terpilih. Ketuk = pilih semua; saat semua terpilih berubah jadi pil terisi dengan centang. */
@Composable
fun SelChip(n: Int, total: Int, onClick: () -> Unit) {
    val all = total > 0 && n >= total
    Box(
        Modifier.padding(horizontal = 4.dp).clip(RoundedCornerShape(50))
            .background(if (all) MaterialTheme.colorScheme.primary else Color(0x40FFFFFF))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(
            if (all) "✓ $n" else "$n/$total", fontWeight = FontWeight.Bold,
            color = if (all) MaterialTheme.colorScheme.onPrimary else Color.White
        )
    }
}

@Composable
fun WaterBackground() {
    val t = rememberInfiniteTransition(label = "water")
    val p by t.animateFloat(0f, 1f, infiniteRepeatable(tween(26000, easing = LinearEasing), RepeatMode.Reverse), label = "p")
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Brush.verticalGradient(listOf(Color(0xFF06223D), Color(0xFF0B4A6F), Color(0xFF0F766E))))
        fun blob(cx: Float, cy: Float, r: Float, c: Color) =
            drawCircle(Brush.radialGradient(listOf(c, Color.Transparent), center = Offset(cx, cy), radius = r), radius = r, center = Offset(cx, cy))
        blob(size.width * (0.15f + 0.6f * p), size.height * 0.18f, size.width * 0.75f, Color(0x6638BDF8))
        blob(size.width * (0.95f - 0.6f * p), size.height * 0.52f, size.width * 0.85f, Color(0x5514B8A6))
        blob(size.width * 0.3f, size.height * (0.95f - 0.35f * p), size.width * 0.75f, Color(0x55818CF8))
    }
}
