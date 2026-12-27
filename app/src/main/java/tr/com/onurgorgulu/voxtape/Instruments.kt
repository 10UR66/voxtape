package tr.com.onurgorgulu.voxtape

import android.graphics.BlendMode
import android.graphics.Canvas as NCanvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.provider.Settings
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Kayıt sürerken akan ses çizgileri. Yeni ses kırmızı imlecin yanında oluşur, sola kayar.
 * [wave] son değerler (her biri 50 ms), [count] baştan beri üretilen değer sayısı.
 */
@Composable
fun LiveLines(wave: List<Float>, count: Long, running: Boolean, marks: List<Marker>, modifier: Modifier = Modifier) {
    val d = LocalSkin.current
    val c = LocalContext.current
    val still = remember { Settings.Global.getFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    val target by rememberUpdatedState(count)
    var pos by remember { mutableDoubleStateOf(count.toDouble()) }
    // Değerler kesik kesik gelir; konum her karede akıtılır ki çizgiler takılmadan kaysın
    LaunchedEffect(running, still) {
        var last = 0L
        while (running && !still) withFrameNanos { n ->
            val dt = if (last == 0L) 0.0 else ((n - last) / 1e9).coerceAtMost(.1); last = n
            val gap = target - pos
            pos = if (gap > 30 || gap < 0) target.toDouble() else minOf(target.toDouble(), pos + dt * 20 * (1 + (gap - 3) * .15).coerceAtLeast(.3))
        }
    }
    val at = if (running && !still) pos else count.toDouble()
    Canvas(modifier.clearAndSetSemantics {}) {
        val px = 3.5.dp.toPx() // bir değerin genişliği; bir çizgi iki değer
        val head = size.width * .74f
        val top = 16.dp.toPx(); val foot = 26.dp.toPx()
        val mid = top + (size.height - top - foot) / 2; val half = (size.height - top - foot) / 2 - 6.dp.toPx()
        val w = 4.dp.toPx(); val near = head - 6.dp.toPx()
        val fill = Brush.verticalGradient(listOf(d.ramp[2], d.ramp[1], d.ramp[0], d.ramp[1], d.ramp[2]), mid - half, mid + half)
        fun fade(x: Float) = (x / (size.width * .28f)).coerceIn(0f, 1f)
        val first = count - wave.size
        var g = (at / 2).toLong()
        while (g >= 0) {
            val x = near - ((at - g * 2) * px).toFloat()
            if (x < -w) break
            val i = (g * 2 - first).toInt()
            if (i < 0) break
            if (i < wave.size && x <= near) {
                val v = maxOf(wave[i], wave.getOrElse(i + 1) { 0f })
                val grow = ((near - x) / (px * 2)).coerceIn(0f, 1f) // imleçten çıkarken büyür
                val h = (v.pow(.7f) * half * grow).coerceAtLeast(1.5.dp.toPx())
                drawLine(fill, Offset(x, mid - h), Offset(x, mid + h), w, StrokeCap.Round, alpha = fade(x))
            }
            g--
        }
        var x = head + 9.dp.toPx()
        while (x < size.width) { drawCircle(d.muted, 1.1.dp.toPx(), Offset(x, mid), .55f); x += 7.dp.toPx() }
        // Zaman cetveli: çeyrek saniyede bir çentik, tam saniyede uzunu
        val y = size.height - foot + 12.dp.toPx()
        var k = kotlin.math.ceil((at + (size.width - head) / px) / 5).toLong()
        while (k >= -200) {
            val tx = head - ((at - k * 5) * px).toFloat()
            if (tx < 0) break
            if (tx <= size.width) drawLine(d.muted, Offset(tx, y), Offset(tx, y + (if (k.mod(4L) == 0L) 9 else 5).dp.toPx()), 1.3.dp.toPx(), alpha = .5f * fade(tx).coerceAtLeast(.25f))
            k--
        }
        marks.forEach { m -> val mx = near - ((at - m.ms / 50.0) * px).toFloat(); if (mx > 0 && mx < near) flag(mx, d.text.copy(alpha = fade(mx))) }
        drawLine(d.red, Offset(head, 5.dp.toPx()), Offset(head, size.height - foot + 2.dp.toPx()), 2.5.dp.toPx(), StrokeCap.Round)
        drawCircle(d.red, 5.5.dp.toPx(), Offset(head, 6.dp.toPx()))
    }
}

/** Listedeki küçük ses çizgisi. */
@Composable
fun MiniWave(peaks: ByteArray, modifier: Modifier = Modifier) {
    val col = LocalSkin.current.let { if (it.dark) it.ramp[1] else it.accent }
    // Bu kadar küçükte ortalama düz çıkar; kaydın farklı yerlerinden örnek alınır
    val bars = remember(peaks) { ByteArray(14) { i -> if (peaks.isEmpty()) 0 else peaks[((i + .37f) / 14 * peaks.size).toInt()] } }
    Canvas(modifier.clearAndSetSemantics {}) {
        val step = size.width / 14
        for (i in 0 until 14) {
            val v = bars.getOrElse(i) { 0 }.toInt() and 0xFF
            val h = ((v / 255f).pow(.8f) * size.height / 2).coerceAtLeast(1.dp.toPx())
            drawLine(col, Offset((i + .5f) * step, size.height / 2 - h), Offset((i + .5f) * step, size.height / 2 + h), step * .5f, StrokeCap.Round)
        }
    }
}

/** Renkli yuvarlak oynat/duraklat düğmesi. */
@Composable
fun PlayButton(playing: Boolean, label: String, onClick: () -> Unit, size: Dp, enabled: Boolean = true) {
    val d = LocalSkin.current
    Box(
        Modifier.size(size).alpha(if (enabled) 1f else .4f).semantics { contentDescription = label }
            .drawBehind { if (size > 60.dp) { val r = this.size.minDimension * .72f; val o = center + Offset(0f, 7.dp.toPx()); drawCircle(Brush.radialGradient(listOf(d.ramp[0].copy(alpha = .42f), Color.Transparent), o, r), r, o) } }
            .clip(CircleShape).background(d.play).clickable(enabled = enabled, role = Role.Button, onClick = onClick), Alignment.Center
    ) { Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, Modifier.size(size * .46f), tint = Color.White) }
}

/** Rakamları sabit genişlikte dizer; süre akarken yazı titremez. */
@Composable
fun Clock(text: String, size: TextUnit, color: Color, modifier: Modifier = Modifier, weight: FontWeight = FontWeight.Light) {
    val em = with(LocalDensity.current) { size.toDp() }
    Row(modifier.clearAndSetSemantics { contentDescription = text }) {
        text.forEach { ch ->
            Box(Modifier.width(em * if (ch.isDigit()) .70f else .27f), Alignment.Center) {
                Text(ch.toString(), fontFamily = Sora, fontWeight = weight, fontSize = size, lineHeight = size * 1.1f, color = color, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Visible)
            }
        }
    }
}

private fun DrawScope.flag(x: Float, c: Color) {
    drawLine(c, Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx())
    drawPath(Path().apply { moveTo(x, 0f); lineTo(x + 9.dp.toPx(), 4.5.dp.toPx()); lineTo(x, 9.dp.toPx()); close() }, c)
}

/** Kaydın tamamı; dokunup sürükleyerek konum seçilir. */
@Composable
fun SeekWave(peaks: ByteArray, progress: Float, markers: List<Float>, onSeek: (Float) -> Unit, modifier: Modifier = Modifier) {
    val d = LocalSkin.current
    val seek by rememberUpdatedState(onSeek)
    Canvas(
        modifier
            .semantics { contentDescription = t("Dalga formu, konum yüzde ${(progress * 100).toInt()}", "Waveform, position ${(progress * 100).toInt()} percent") }
            .pointerInput(Unit) { detectTapGestures { seek((it.x / size.width).coerceIn(0f, 1f)) } }
            .pointerInput(Unit) { detectHorizontalDragGestures { c, _ -> c.consume(); seek((c.position.x / size.width).coerceIn(0f, 1f)) } }
    ) {
        val step = 4.dp.toPx()
        val n = (size.width / step).toInt().coerceAtLeast(1)
        val bars = overview(peaks, n)
        val mid = size.height / 2
        val h = size.height / 2 - 3.dp.toPx()
        val grad = Brush.horizontalGradient(d.ramp)
        for (i in 0 until n) {
            val a = (bars[i] * h).coerceAtLeast(1.dp.toPx())
            val x = (i + .5f) * size.width / n
            if ((i + .5f) / n <= progress) drawLine(grad, Offset(x, mid - a), Offset(x, mid + a), step * .58f, StrokeCap.Round)
            else drawLine(d.muted.copy(alpha = .42f), Offset(x, mid - a), Offset(x, mid + a), step * .58f, StrokeCap.Round)
        }
        markers.forEach { flag(it * size.width, d.red) }
        val x = progress * size.width
        drawLine(d.text, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx(), StrokeCap.Round)
    }
}

/** Yuvarlak cam düğme. */
@Composable
fun GlassButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 56.dp, enabled: Boolean = true) {
    val d = LocalSkin.current
    Box(
        modifier.size(size).alpha(if (enabled) 1f else .4f).semantics { contentDescription = label }
            .clickable(remember { MutableInteractionSource() }, null, enabled, role = Role.Button, onClick = onClick)
            .drawBehind {
                val r = this.size.minDimension / 2
                if (!d.dark) drawCircle(Brush.radialGradient(listOf(d.shade.copy(alpha = .30f), Color.Transparent), center + Offset(0f, 5.dp.toPx()), r * 1.25f), r * 1.25f, center + Offset(0f, 5.dp.toPx()))
                drawCircle(d.panel, r)
                drawCircle(d.line, r - .5.dp.toPx(), style = Stroke(1.dp.toPx()))
                drawCircle(Brush.verticalGradient(listOf(d.edge, Color.Transparent), 0f, r), r - .5.dp.toPx(), style = Stroke(1.dp.toPx()))
            }, Alignment.Center
    ) { Icon(icon, null, Modifier.size(size * .42f), tint = d.text) }
}

/** Kırmızı kayıt düğmesi; basınca içeri girer. */
@Composable
fun RecordButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 96.dp, enabled: Boolean = true) {
    val d = LocalSkin.current
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val k by animateFloatAsState(if (pressed) 1f else 0f, spring(stiffness = Spring.StiffnessMedium), label = "basma")
    Box(
        modifier.size(size).alpha(if (enabled) 1f else .5f).semantics { contentDescription = label }
            .clickable(src, null, enabled, role = Role.Button, onClick = onClick)
            .drawBehind {
                val r = this.size.minDimension / 2
                val g = r * 1.42f
                drawCircle(Brush.radialGradient(0f to d.red.copy(alpha = .50f), .62f to d.red.copy(alpha = .26f), 1f to Color.Transparent, center = center + Offset(0f, 5.dp.toPx()), radius = g), g, center + Offset(0f, 5.dp.toPx()))
                drawCircle(if (d.dark) d.sheet else Color.White, r)
                drawCircle(if (d.dark) d.edge else d.line, r - .75.dp.toPx(), style = Stroke(1.5.dp.toPx()))
                val c = r - 6.dp.toPx()
                scale(1 - k * .05f) {
                    drawCircle(Brush.radialGradient(0f to Color(0xFFFF8375), .5f to Color(0xFFF0313A), 1f to Color(0xFFC30F27), center = center - Offset(0f, c), radius = c * 2.05f), c)
                    drawCircle(Brush.verticalGradient(listOf(Color.White.copy(alpha = .6f), Color.Transparent), center.y - c, center.y - c * .2f), c - .6.dp.toPx(), style = Stroke(1.2.dp.toPx()))
                }
            }, Alignment.Center
    ) { Icon(icon, null, Modifier.size(size * .37f), tint = Color.White) }
}
