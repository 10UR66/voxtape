package tr.com.onurgorgulu.voxtape

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private const val DB_MIN = -60f
private const val SWEEP = 88f // derece, dikeyin iki yanına yarısı
private val Ink = Color(0xFF2B2520)
private val InkRed = Color(0xFFB92C17)

/** Arkadan aydınlatmalı ibreli seviye göstergesi. Işık yalnızca kayıt sürerken tam yanar. */
@Composable
fun VuMeter(db: Float, clipping: Boolean, lit: Boolean, modifier: Modifier = Modifier) {
    val pos by animateFloatAsState(
        ((db - DB_MIN) / -DB_MIN).coerceIn(0f, 1f), spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow), label = "ibre"
    )
    val light by animateFloatAsState(if (lit) 1f else 0.35f, spring(stiffness = Spring.StiffnessLow), label = "isik")
    val tm = rememberTextMeasurer()
    val d = LocalDeck.current
    Canvas(modifier.semantics { contentDescription = if (!lit) t("Ses seviyesi göstergesi", "Level meter") else t("Ses seviyesi ${db.toInt()} desibel", "Level ${db.toInt()} decibels") }) {
        val r = 18.dp.toPx()
        val bezel = 9.dp.toPx()
        // Metal çerçeve
        drawRoundRect(d.shade.copy(alpha = .35f), Offset(0f, 4.dp.toPx()), size, CornerRadius(r))
        drawRoundRect(
            Brush.verticalGradient(if (d.dark) listOf(Color(0xFF4A5154), Color(0xFF1A1D1F), Color(0xFF2E3335)) else listOf(Color(0xFFFDFDFD), Color(0xFF9DA5A4), Color(0xFFD7DBDA))),
            size = size, cornerRadius = CornerRadius(r)
        )
        val face = Rect(bezel, bezel, size.width - bezel, size.height - bezel)
        val fr = CornerRadius(r - bezel * .6f)
        val clip = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(face, fr)) }
        clipPath(clip) {
            fun lamp(c: Color, dim: Color) = androidx.compose.ui.graphics.lerp(dim, c, light)
            drawRect(
                Brush.radialGradient(
                    listOf(lamp(Color(0xFFFFF4D6), Color(0xFFC9BFA6)), lamp(Color(0xFFF8DFA8), Color(0xFFAFA58D)), lamp(Color(0xFFD9A552), Color(0xFF857C69))),
                    center = Offset(face.center.x, face.bottom), radius = face.width * .72f
                ), face.topLeft, face.size
            )
            val pivot = Offset(face.center.x, face.bottom + face.height * .34f)
            val rad = face.height * 1.02f
            fun at(p: Float, k: Float): Offset {
                val a = Math.toRadians((-SWEEP / 2 + SWEEP * p).toDouble())
                return Offset(pivot.x + (sin(a) * rad * k * 1.25f).toFloat(), pivot.y - (cos(a) * rad * k).toFloat())
            }
            fun arc(a: Float, b: Float, c: Color, w: Dp) {
                val path = Path()
                for (i in 0..40) { val o = at(a + (b - a) * i / 40, 1f); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
                drawPath(path, c, style = Stroke(w.toPx(), cap = StrokeCap.Butt))
            }
            val hi = 1 - 9f / 60f
            arc(0f, hi, Ink, 1.5.dp); arc(hi, 1f, InkRed, 5.dp)
            for (v in -60..0 step 5) {
                val p = (v + 60) / 60f
                val major = v % 10 == 0
                drawLine(if (p > hi) InkRed else Ink, at(p, 1f), at(p, if (major) 1.09f else 1.05f), (if (major) 2 else 1).dp.toPx())
                if (major) {
                    val l = tm.measure("${-v}", TextStyle(fontFamily = Condensed, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = if (p > hi) InkRed else Ink))
                    val o = at(p, 1.19f)
                    drawText(l, topLeft = Offset(o.x - l.size.width / 2, o.y - l.size.height / 2))
                }
            }
            fun word(s: String, p: Float, c: Color) {
                val l = tm.measure(s, TextStyle(fontFamily = Barlow, fontWeight = FontWeight.Medium, fontSize = 13.sp, color = c))
                val o = at(p, .84f)
                drawText(l, topLeft = Offset(o.x - l.size.width / 2, o.y - l.size.height / 2))
            }
            word(t("Kısık", "Low"), .17f, Ink); word(t("İyi", "Good"), .5f, Ink); word(t("Yüksek", "High"), .87f, InkRed)
            // İbre ve yere düşen gölgesi
            val tip = at(pos, 1.07f)
            val sh = Offset(5.dp.toPx(), 4.dp.toPx())
            drawLine(Color.Black.copy(alpha = .18f), pivot + sh, tip + sh, 3.dp.toPx(), StrokeCap.Round)
            drawLine(Color(0xFF17130F), pivot, tip, 2.2.dp.toPx(), StrokeCap.Round)
            // Tepe lambası
            val lampC = Offset(face.right - 20.dp.toPx(), face.bottom - 20.dp.toPx())
            if (clipping) drawCircle(Brush.radialGradient(listOf(Color(0xCCFF3B1F), Color.Transparent), lampC, 24.dp.toPx()), 24.dp.toPx(), lampC)
            drawCircle(Color(0xFF3A1A12), 6.5.dp.toPx(), lampC)
            drawCircle(if (clipping) Color(0xFFFF5236) else Color(0xFF7C2A1B), 5.dp.toPx(), lampC)
            // Pivot kapağı
            drawOval(Color(0xFF1A1C1D), Offset(face.center.x - 46.dp.toPx(), face.bottom - 13.dp.toPx()), Size(92.dp.toPx(), 40.dp.toPx()))
            // Cam yansıması ve iç gölge
            val glass = Path().apply {
                moveTo(face.left, face.top); lineTo(face.left + face.width * .46f, face.top)
                lineTo(face.left + face.width * .24f, face.bottom); lineTo(face.left, face.bottom); close()
            }
            drawPath(glass, Brush.verticalGradient(listOf(Color.White.copy(alpha = .20f), Color.White.copy(alpha = .02f)), face.top, face.bottom))
            drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .34f), Color.Transparent), face.top, face.top + 16.dp.toPx()), face.topLeft, Size(face.width, 16.dp.toPx()))
        }
    }
}

/** Kayıt sürerken sağdan sola akan dalga. */
@Composable
fun LiveWave(wave: List<Float>, active: Boolean, markers: List<Marker>, elapsedMs: Long, modifier: Modifier = Modifier) {
    val d = LocalDeck.current
    Canvas(modifier) {
        well(d)
        val n = Recorder.WAVE_POINTS
        val pad = 14.dp.toPx()
        val step = (size.width - pad * 2) / n
        val mid = size.height / 2
        val h = size.height / 2 - 14.dp.toPx()
        drawLine(d.muted.copy(alpha = .35f), Offset(pad, mid), Offset(size.width - pad, mid), 1.dp.toPx())
        val first = n - wave.size
        wave.forEachIndexed { i, v ->
            val x = pad + (first + i + .5f) * step
            val a = (sqrt(v.coerceIn(0f, 1f)) * h).coerceAtLeast(1.dp.toPx())
            val c = when { v > .97f -> d.red; active -> d.wave; else -> d.muted }
            drawLine(c.copy(alpha = .45f + .55f * (first + i) / n), Offset(x, mid - a), Offset(x, mid + a), step * .62f, StrokeCap.Round)
        }
        markers.forEach { m ->
            val back = (elapsedMs - m.ms) / Recorder.PEAK_MS.toFloat()
            if (back < wave.size) flag(size.width - pad - back * step, d.red)
        }
    }
}

private fun DrawScope.well(d: Deck) {
    val r = CornerRadius(14.dp.toPx())
    drawRoundRect(d.well, cornerRadius = r)
    drawRoundRect(Brush.verticalGradient(listOf(d.shade.copy(alpha = if (d.dark) .8f else .45f), d.edge.copy(alpha = .8f))), cornerRadius = r, style = Stroke(1.dp.toPx()))
}

private fun DrawScope.flag(x: Float, c: Color) {
    val t = 5.dp.toPx()
    drawLine(c, Offset(x, t), Offset(x, size.height - t), 1.5.dp.toPx())
    drawPath(Path().apply { moveTo(x, t); lineTo(x + 9.dp.toPx(), t + 4.5.dp.toPx()); lineTo(x, t + 9.dp.toPx()); close() }, c)
}

/** Kaydın tamamı; dokunup sürükleyerek konum seçilir. */
@Composable
fun SeekWave(peaks: ByteArray, progress: Float, markers: List<Float>, onSeek: (Float) -> Unit, modifier: Modifier = Modifier) {
    val d = LocalDeck.current
    val seek by rememberUpdatedState(onSeek)
    Canvas(
        modifier
            .semantics { contentDescription = t("Dalga formu, konum yüzde ${(progress * 100).toInt()}", "Waveform, position ${(progress * 100).toInt()} percent") }
            .pointerInput(Unit) { val p = 14.dp.toPx(); detectTapGestures { seek(((it.x - p) / (size.width - 2 * p)).coerceIn(0f, 1f)) } }
            .pointerInput(Unit) {
                val p = 14.dp.toPx()
                detectHorizontalDragGestures { c, _ -> c.consume(); seek(((c.position.x - p) / (size.width - 2 * p)).coerceIn(0f, 1f)) }
            }
    ) {
        well(d)
        val pad = 14.dp.toPx()
        val w = size.width - pad * 2
        val step = 4.dp.toPx()
        val n = (w / step).toInt().coerceAtLeast(1)
        val bars = downsample(peaks, n)
        val mid = size.height / 2
        val h = size.height / 2 - 18.dp.toPx()
        for (i in 0 until n) {
            val v = if (bars.isEmpty()) 0f else (bars[(i.toLong() * bars.size / n).toInt()].toInt() and 0xFF) / 255f
            val a = (sqrt(v) * h).coerceAtLeast(1.dp.toPx())
            val x = pad + (i + .5f) * w / n
            drawLine(if ((i + .5f) / n <= progress) d.wave else d.muted.copy(alpha = .5f), Offset(x, mid - a), Offset(x, mid + a), step * .6f, StrokeCap.Round)
        }
        markers.forEach { flag(pad + it * w, d.red) }
        val x = pad + progress * w
        drawLine(d.text, Offset(x, 6.dp.toPx()), Offset(x, size.height - 6.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
        drawCircle(d.text, 5.dp.toPx(), Offset(x, size.height - 8.dp.toPx()))
    }
}

/** Basınca içeri giren yuvarlak cihaz düğmesi. */
@Composable
fun DeckButton(
    icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    size: Dp = 72.dp, red: Boolean = false, enabled: Boolean = true,
) {
    val d = LocalDeck.current
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val k by animateFloatAsState(if (pressed) 1f else 0f, spring(stiffness = Spring.StiffnessMedium), label = "basma")
    Box(
        modifier.size(size).alpha(if (enabled) 1f else .4f)
            .clickable(src, null, enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label }
            .drawBehind {
                val r = this.size.minDimension / 2
                val c = center
                // Yuva
                drawCircle(Brush.verticalGradient(listOf(d.shade.copy(alpha = if (d.dark) .9f else .55f), d.edge)), r)
                drawCircle(if (d.dark) Color(0xFF0A0B0C) else Color(0xFFAEB5B4), r * .955f)
                val cap = r * .87f
                val drop = (1 - k) * 5.dp.toPx()
                drawCircle(Color.Black.copy(alpha = .35f), cap, c + Offset(0f, drop))
                val body = if (red) listOf(Color(0xFFFF7A60), Color(0xFFE5432D), Color(0xFFAE2512))
                else if (d.dark) listOf(Color(0xFF596063), Color(0xFF363C3F), Color(0xFF23282A)) else listOf(Color(0xFFFFFFFF), Color(0xFFE9ECEB), Color(0xFFC3C9C8))
                scale(1 - k * .03f) {
                    drawCircle(Brush.verticalGradient(body, c.y - cap, c.y + cap), cap)
                    // Çukur yüzey: ortası ters ışık alır
                    drawCircle(Brush.verticalGradient(body.reversed(), c.y - cap, c.y + cap), cap * .8f, alpha = .55f)
                    drawCircle(Brush.verticalGradient(listOf(Color.White.copy(alpha = .55f), Color.Transparent), c.y - cap, c.y), cap - 1.dp.toPx(), style = Stroke(1.2.dp.toPx()))
                }
            },
        Alignment.Center
    ) {
        Icon(icon, null, Modifier.size(size * .38f).graphicsLayer { scaleX = 1 - k * .05f; scaleY = scaleX }, tint = if (red) Color.White else d.text)
    }
}
