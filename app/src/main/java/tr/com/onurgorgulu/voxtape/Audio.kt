package tr.com.onurgorgulu.voxtape

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/** Hazır kayıt modları. Kullanıcı kHz/bit hızı ile uğraşmaz. */
enum class Mode(
    private val trLabel: String, private val enLabel: String, private val trInfo: String, private val enInfo: String,
    /** Uzaktaki sesi en çok bu kadar yükseltir (dB); 0 ise sese hiç dokunulmaz. */
    val bitrate: Int, val boostDb: Float, val skipSilence: Boolean,
) {
    NOT("Sesli not", "Voice note", "Yakın konuşma, doğal ses", "Close speech, natural sound", 128_000, 24f, false),
    TOPLANTI("Toplantı", "Meeting", "Masadaki herkesin sesini dengeler", "Balances everyone at the table", 128_000, 30f, false),
    DERS("Ders", "Lecture", "Uzaktaki konuşmacıyı yükseltir", "Brings up a distant speaker", 128_000, 34f, false),
    GECE("Gece", "Night", "Sessizliği atlar, yalnızca sesleri saklar", "Skips silence, keeps only the sounds", 96_000, 28f, true),
    MUZIK("Müzik", "Music", "En yüksek kalite, sese dokunulmaz", "Highest quality, sound left untouched", 192_000, 0f, false);

    /** Telefonların kendi hızı; başka hızda sistem araya dönüştürücü koyar. */
    val sampleRate get() = 48000
    val label get() = t(trLabel, enLabel)
    val info get() = t(trInfo, enInfo)

    companion object { fun of(name: String?) = entries.firstOrNull { it.name == name } ?: NOT }
}

const val SILENT_DB = -90f

fun toDb(v: Float): Float = if (v <= 0.00003f) SILENT_DB else 20f * log10(v)

/**
 * Konuşmayı doğal duyulacak düzeye getirir. Kazanç yalnızca konuşma varken ve yavaş değişir;
 * aralarda sabit kalır, böylece nefes alma ve metalik titreme etkisi olmaz.
 */
class Leveler(rate: Int, private val boostDb: Float) {
    var gainDb = minOf(boostDb, 15f); private set
    private var noise = -60f
    private var speech = Float.NaN
    private var last = dbToGain(gainDb)
    private val step = 1024f / rate // hızlar saniyeye göre
    // 75 Hz altını keser: masa titreşimi ve uğultu
    private val b0: Double; private val a1: Double; private val a2: Double
    private var x1 = 0.0; private var x2 = 0.0; private var y1 = 0.0; private var y2 = 0.0
    private var f = FloatArray(1024)

    init {
        val w = 2 * Math.PI * 75 / rate; val c = kotlin.math.cos(w); val al = kotlin.math.sin(w) / 1.41421356
        b0 = (1 + c) / 2 / (1 + al); a1 = -2 * c / (1 + al); a2 = (1 - al) / (1 + al)
    }

    fun process(b: ShortArray) {
        val n = b.size
        if (n == 0) return
        if (f.size < n) f = FloatArray(n)
        var e = 0.0; var pk = 0f
        for (i in 0 until n) {
            val x = b[i] / 32768.0
            val y = b0 * (x - 2 * x1 + x2) - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y
            f[i] = y.toFloat(); e += y * y; pk = max(pk, abs(f[i]))
        }
        val db = toDb(sqrt(e / n).toFloat())
        val dt = step * n / 1024f
        noise = (if (db < noise) noise + (db - noise) * .2f else minOf(db, noise + 1.2f * dt)).coerceAtLeast(-85f)
        if (db > noise + 10 && db > -66) {
            speech = if (speech.isNaN()) db else speech + (db - speech) * minOf(1f, dt * 2.5f)
            // Arka plan hışırtısını duyulur düzeye çıkarma
            val top = minOf(boostDb, -38f - noise).coerceAtLeast(0f)
            val want = (-19f - speech).coerceIn(-6f, top)
            gainDb += (want - gainDb).coerceIn(-18f * dt, 4f * dt)
        }
        if (pk > 0f) gainDb = minOf(gainDb, toDb(.92f / pk))
        val g = dbToGain(gainDb)
        val ramp = if (g < last) minOf(n, 256) else n
        for (i in 0 until n) {
            val k = if (i < ramp) last + (g - last) * i / ramp else g
            b[i] = (softLimit(f[i] * k) * 32767f).toInt().toShort()
        }
        last = g
    }
}

fun dbToGain(db: Float) = Math.pow(10.0, db / 20.0).toFloat()

/** Tavana yaklaşan sesi sertçe kesmek yerine yumuşatır. */
fun softLimit(x: Float): Float {
    val knee = 0.85f
    val a = abs(x)
    if (a <= knee) return x
    val y = knee + (1 - knee) * (1 - exp(-(a - knee) / (1 - knee)))
    return if (x < 0) -y else y
}

fun rms(buf: ShortArray, n: Int): Float {
    if (n == 0) return 0f
    var s = 0.0
    for (i in 0 until n) { val v = buf[i] / 32768.0; s += v * v }
    return sqrt(s / n).toFloat()
}

fun peak(buf: ShortArray, n: Int): Float {
    var m = 0
    for (i in 0 until n) m = max(m, abs(buf[i].toInt()))
    return m / 32768f
}

/**
 * Sessizliği atlar. Ortam gürültüsünü öğrenir, eşiği onun üstüne kurar.
 * Ses gelince öncesindeki kısa bölümü de verir ki kelime başı kesilmesin.
 */
class SilenceGate(sampleRate: Int, private val marginDb: Float = 9f) {
    private val holdSamples = sampleRate * 3 / 2
    private val preRollSamples = sampleRate * 2 / 5
    private val pre = ArrayDeque<ShortArray>()
    private var preCount = 0
    private var floorDb = -55f
    private var quiet = 0
    var open = true
        private set

    fun process(chunk: ShortArray): List<ShortArray> {
        val db = toDb(rms(chunk, chunk.size))
        // Sessizleşince hızlı, gürültü artınca çok yavaş uyum sağla
        floorDb += if (db < floorDb) (db - floorDb) * 0.2f else (db - floorDb) * 0.0004f
        // Üst sınır: uzun süren gerçek ses gürültü sanılmasın; kararsızsa sakla
        floorDb = floorDb.coerceIn(-75f, -42f)
        val loud = db > floorDb + marginDb
        if (loud) quiet = 0 else quiet += chunk.size
        if (loud && !open) {
            open = true
            val out = pre.toList() + chunk
            pre.clear(); preCount = 0
            return out
        }
        if (open) {
            if (quiet > holdSamples) open = false
            return listOf(chunk)
        }
        pre.addLast(chunk); preCount += chunk.size
        while (preCount - pre.first().size >= preRollSamples) preCount -= pre.removeFirst().size
        return emptyList()
    }
}

/** AAC-LC ADTS çerçeveleri: dosya yarıda kalsa bile her çerçeve kendi başına okunabilir. */
object Adts {
    private val RATES = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000)
    const val HEADER = 7

    fun header(payload: Int, sampleRate: Int, channels: Int = 1): ByteArray {
        val len = payload + HEADER
        val r = RATES.indexOf(sampleRate).also { require(it >= 0) }
        return byteArrayOf(
            0xFF.toByte(), 0xF1.toByte(),
            ((1 shl 6) or (r shl 2) or (channels shr 2)).toByte(),
            (((channels and 3) shl 6) or (len shr 11)).toByte(),
            ((len shr 3) and 0xFF).toByte(),
            (((len and 7) shl 5) or 0x1F).toByte(),
            0xFC.toByte(),
        )
    }

    /** Başlıktan çerçeve boyu; geçersizse -1. */
    fun frameLength(h: ByteArray): Int {
        if (h[0] != 0xFF.toByte() || (h[1].toInt() and 0xF6) != 0xF0) return -1
        val len = ((h[3].toInt() and 3) shl 11) or ((h[4].toInt() and 0xFF) shl 3) or ((h[5].toInt() and 0xFF) shr 5)
        return if (len > HEADER) len else -1
    }

    fun sampleRate(h: ByteArray): Int = RATES.getOrElse((h[2].toInt() shr 2) and 0xF) { 44100 }

    /** MP4 için AudioSpecificConfig. */
    fun config(sampleRate: Int, channels: Int = 1): ByteArray {
        val r = RATES.indexOf(sampleRate)
        return byteArrayOf(((2 shl 3) or (r shr 1)).toByte(), (((r and 1) shl 7) or (channels shl 3)).toByte())
    }
}

/** Dalga formunu ekrana sığacak sayıda noktaya indirger (her aralığın en yükseği). */
fun downsample(p: ByteArray, max: Int): ByteArray {
    if (p.size <= max) return p
    return ByteArray(max) { i ->
        val a = (i.toLong() * p.size / max).toInt()
        val b = max(a + 1, ((i + 1L) * p.size / max).toInt())
        var m = 0
        for (j in a until b) m = max(m, p[j].toInt() and 0xFF)
        m.toByte()
    }
}

/**
 * Kaydın tümünü [n] çizgide gösterir (0..1). Uzun kayıtta her aralığın en yükseği alınırsa hepsi tavana değer;
 * ortalama alınıp aradaki fark açılır, konuşulan ve susulan yerler ayırt edilir.
 */
fun overview(p: ByteArray, n: Int): FloatArray {
    if (p.isEmpty()) return FloatArray(n)
    val v = FloatArray(n) { i ->
        val a = (i.toLong() * p.size / n).toInt().coerceAtMost(p.size - 1); val b = max(a + 1, ((i + 1L) * p.size / n).toInt()).coerceAtMost(p.size)
        var s = 0; for (j in a until b) s += p[j].toInt() and 0xFF
        s / 255f / (b - a)
    }
    val hi = v.max(); val lo = v.min()
    if (hi < .02f) return v
    val open = if (hi - lo > hi * .15f) 1f else 0f // baştan sona aynı düzeydeyse farkı zorla açma
    return FloatArray(n) { val r = v[it] / hi; val e = (v[it] - lo) / (hi - lo + 1e-6f); (if (open > 0) .12f + .88f * (.35f * r + .65f * e) else r * .7f) * minOf(1f, .45f + hi) }
}

fun formatTime(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}
