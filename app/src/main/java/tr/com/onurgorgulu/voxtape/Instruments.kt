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
import androidx.compose.foundation.clickable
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
 * Sesle dalgalanan ışık kumaşı. Hazır resim değildir: her karede ekranın kendi çözünürlüğünde,
 * köşeleri renkli bir ağ olarak çizilir. Kumaşın katlandığı yerde teller sıklaşır ve parlar.
 */
private const val THREADS = 15

private class Silk {
    private val s = 46
    private val n = 110
    private val verts = FloatArray(s * n * 2)
    private val cols = IntArray(s * n * 2) // Android, köşe başına bir renk ister; dizi vertexCount kadar olmalı
    private val ys = FloatArray(s * n)
    private val idx = ShortArray((s - 1) * (n - 1) * 6).also {
        var i = 0
        for (k in 0 until s - 1) for (x in 0 until n - 1) {
            val a = (k * n + x).toShort(); val b = (a + 1).toShort(); val c = (a + n).toShort(); val d = (c + 1).toShort()
            it[i++] = a; it[i++] = b; it[i++] = c; it[i++] = b; it[i++] = d; it[i++] = c
        }
    }
    private val gr = 9
    private val gv = FloatArray(gr * n * 2)
    private val gc = IntArray(gr * n * 2)
    private val gi = ShortArray((gr - 1) * (n - 1) * 6).also {
        var i = 0
        for (k in 0 until gr - 1) for (x in 0 until n - 1) {
            val a = (k * n + x).toShort(); val b = (a + 1).toShort(); val c = (a + n).toShort(); val d = (c + 1).toShort()
            it[i++] = a; it[i++] = b; it[i++] = c; it[i++] = b; it[i++] = d; it[i++] = c
        }
    }
    private val env = FloatArray(n) { x -> cos((x / (n - 1f) - .5f) * 2 * PI.toFloat() / 2 * .985f).coerceAtLeast(0f) }
    private val envY = FloatArray(n) { env[it].pow(1.3f) }
    private val envA = FloatArray(n) { env[it].pow(.5f) }
    private val tmp = FloatArray(s * n)
    private val hue = FloatArray(n)
    private val sx = FloatArray(n)
    private val cx = FloatArray(n)
    private val path = android.graphics.Path()
    private val shaders = arrayOfNulls<Shader>(THREADS + 1)
    private var lineW = 0f
    private var lineFor: Skin? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private var rampFor: Skin? = null
    private val ramp = IntArray(256)

    /** out += amp * sin(2π·fx·x + phase + fu·u) */
    private fun wave(out: FloatArray, amp: Float, fx: Float, phase: Float, fu: Float) {
        for (x in 0 until n) { val a = x / (n - 1f) * 2 * PI.toFloat() * fx + phase; sx[x] = sin(a) * amp; cx[x] = cos(a) * amp }
        for (k in 0 until s) {
            val b = k / (s - 1f) * fu; val su = sin(b); val cu = cos(b)
            var i = k * n
            for (x in 0 until n) out[i++] += sx[x] * cu + cx[x] * su
        }
    }

    private fun rgb(p: Float) = ramp[(p.coerceIn(0f, 1f) * 255).toInt()]

    fun draw(c: NCanvas, w: Float, h: Float, t: Float, level: Float, skin: Skin, dp: Float) {
        if (rampFor !== skin) {
            rampFor = skin
            for (i in 0..255) {
                val p = i / 255f
                ramp[i] = (if (p < .5f) lerp(skin.ramp[0], skin.ramp[1], p * 2) else lerp(skin.ramp[1], skin.ramp[2], p * 2 - 1)).toArgb() and 0xFFFFFF
            }
        }
        val pi = PI.toFloat()
        val mid = h * .5f
        // sin(a + b) açılımıyla her karede on binlerce yerine birkaç yüz sinüs hesaplanır
        ys.fill(0f)
        val q = (1 - level) * .33f; val v = level * .46f
        wave(ys, q * .62f, 1.05f, t * .55f, 1.9f); wave(ys, q * .26f, 2.1f, -t * .4f, 2.6f)
        if (v > .002f) { wave(ys, v * .55f, 1.6f, t * 1.7f, 2.1f); wave(ys, v * .36f, 3.7f, -t * 2.3f, 3.3f); wave(ys, v * .17f, 8.3f, t * 3.4f, 1.7f) }
        tmp.fill(0f); wave(tmp, .58f, 1.1f / pi, 0f, pi)
        for (k in 0 until s) {
            val u = k / (s - 1f)
            for (x in 0 until n) { val i = k * n + x; ys[i] = mid + ys[i] * envY[x] * (.42f + tmp[i]) * h + (u - .5f) * .014f * h * env[x] }
        }
        tmp.fill(0f); wave(tmp, .5f, .045f * (n - 1) / (2 * pi), t * .5f, 5f)
        for (x in 0 until n) hue[x] = .28f * (.5f + .5f * sin(x * .04f + t * .35f))
        val add = skin.dark
        paint.blendMode = if (add) BlendMode.PLUS else BlendMode.SRC_OVER
        // Işığın çevreye yayılması
        if (add) {
            val spread = h * (.30f + .08f * level)
            for (x in 0 until n) {
                var a = 0f; for (k in 0 until s step 5) a += ys[k * n + x]
                val m = a / ((s + 4) / 5)
                val col = rgb(.18f + .30f * (.5f + .5f * sin(x * .06f + t * .3f)))
                for (r in 0 until gr) {
                    val q = (r / (gr - 1f) - .5f) * 2
                    val i = r * n + x
                    gv[i * 2] = w * x / (n - 1f); gv[i * 2 + 1] = m + q * spread
                    val g = (exp(-q * q * 4.2f) - .015f).coerceAtLeast(0f) * (.20f + .16f * level) * (.25f + .75f * env[x])
                    gc[i] = ((if (r == 0 || r == gr - 1) 0 else (g * 255).toInt()) shl 24) or col
                }
            }
            c.drawVertices(NCanvas.VertexMode.TRIANGLES, gv.size, gv, 0, null, 0, gc, 0, gi, 0, gi.size, paint)
        }
        val fine = 2.1f * dp
        for (k in 0 until s) {
            val u = k / (s - 1f)
            for (x in 0 until n) {
                val i = k * n + x
                val up = ys[(if (k > 0) k - 1 else 0) * n + x]; val dn = ys[(if (k < s - 1) k + 1 else k) * n + x]
                val gap = abs(dn - up) / (if (k == 0 || k == s - 1) 1f else 2f)
                val dens = (fine / (gap + fine * .28f)).coerceAtMost(3f)
                val z = .5f + tmp[i]; val sh = .45f + .55f * z * z
                val a = dens * sh * envA[x] * (if (add) .23f else .20f)
                verts[i * 2] = w * x / (n - 1f); verts[i * 2 + 1] = ys[i]
                cols[i] = ((a.coerceIn(0f, .8f) * 255).toInt() shl 24) or rgb(.72f * u + hue[x])
            }
        }
        c.drawVertices(NCanvas.VertexMode.TRIANGLES, verts.size, verts, 0, null, 0, cols, 0, idx, 0, idx.size, paint)
        // Kumaşın kenar telleri: ince ve keskin
        paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND
        if (lineW != w || lineFor !== skin) {
            lineW = w; lineFor = skin
            for (j in 0..THREADS) {
                val edge = j == 0 || j == THREADS
                val c0 = rgb(.12f + .84f * j / THREADS)
                val top = if (edge) (if (add) 235 else 200) else if (add) 84 else 70
                shaders[j] = LinearGradient(0f, 0f, w, 0f, intArrayOf(c0, (top shl 24) or c0, (top shl 24) or c0, c0), floatArrayOf(0f, .3f, .7f, 1f), Shader.TileMode.CLAMP)
            }
        }
        paint.color = -0x1000000
        for (j in 0..THREADS) {
            val k = j * (s - 1) / THREADS
            val edge = j == 0 || j == THREADS
            // Tek parça, yumuşatılmış yol: parçalı çizgide ek yerleri parlak noktalar bırakır
            path.rewind(); path.moveTo(0f, ys[k * n])
            for (x in 1 until n - 1) {
                val x0 = verts[(k * n + x) * 2]; val x1 = verts[(k * n + x + 1) * 2]
                path.quadTo(x0, ys[k * n + x], (x0 + x1) / 2, (ys[k * n + x] + ys[k * n + x + 1]) / 2)
            }
            path.lineTo(w, ys[k * n + n - 1])
            paint.shader = shaders[j]
            if (edge && add) {
                for (g in 6 downTo 1) { paint.strokeWidth = (1.5f + g * 1.7f) * dp; paint.alpha = 4 + (7 - g) * 4; c.drawPath(path, paint) }
                paint.alpha = 255
            }
            paint.strokeWidth = (if (edge) 1.5f else .7f) * dp
            c.drawPath(path, paint)
        }
        paint.shader = null
        paint.style = Paint.Style.FILL
    }
}

@Composable
fun SilkWave(level: Float, modifier: Modifier = Modifier) {
    val skin = LocalSkin.current
    val dp = LocalDensity.current.density
    val silk = remember { Silk() }
    val target by rememberUpdatedState(level)
    var time by remember { mutableFloatStateOf(1.6f) }
    var shown by remember { mutableFloatStateOf(level) }
    val ctx = LocalContext.current
    val still = remember { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    LaunchedEffect(still) {
        var last = 0L; var skip = false
        while (true) withFrameNanos { now ->
            // Sakinken yarı hızda çiz, pil harcama
            skip = !skip
            if (skip && target < .02f && shown < .02f) return@withFrameNanos
            val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(.1f)
            last = now
            shown += (target - shown) * (1 - exp(-dt * if (target > shown) 11f else 4f))
            if (!still) time += dt * (.8f + shown * .9f)
        }
    }
    Canvas(modifier.clearAndSetSemantics {}) {
        val t = time; val l = shown
        drawIntoCanvas { silk.draw(it.nativeCanvas, size.width, size.height, t, l, skin, dp) }
    }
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
        val bars = downsample(peaks, n)
        val mid = size.height / 2
        val h = size.height / 2 - 3.dp.toPx()
        val grad = Brush.horizontalGradient(d.ramp)
        for (i in 0 until n) {
            val v = if (bars.isEmpty()) 0f else (bars[(i.toLong() * bars.size / n).toInt()].toInt() and 0xFF) / 255f
            val a = (sqrt(v) * h).coerceAtLeast(1.dp.toPx())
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
