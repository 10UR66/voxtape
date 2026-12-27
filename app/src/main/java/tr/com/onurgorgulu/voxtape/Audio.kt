package tr.com.onurgorgulu.voxtape

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/** Hazır kayıt modları. Kullanıcı kHz/bit hızı ile uğraşmaz. */
enum class Mode(
    private val trLabel: String, private val enLabel: String, private val trInfo: String, private val enInfo: String,
    val sampleRate: Int, val bitrate: Int, val gain: Float, val skipSilence: Boolean,
) {
    NOT("Sesli not", "Voice note", "Yakın konuşma, küçük dosya", "Close speech, small file", 44100, 64_000, 1f, false),
    TOPLANTI("Toplantı", "Meeting", "Masadaki herkes için biraz güçlendirilmiş ses", "Slightly boosted to catch everyone at the table", 44100, 96_000, 1.6f, false),
    DERS("Ders", "Lecture", "Uzaktaki konuşmacı için güçlü ses", "Strong boost for a distant speaker", 44100, 96_000, 2.5f, false),
    GECE("Gece", "Night", "Sessizliği atlar, yalnızca sesleri saklar", "Skips silence, keeps only the sounds", 44100, 64_000, 2.5f, true),
    MUZIK("Müzik", "Music", "En yüksek kalite, sese dokunulmaz", "Highest quality, sound left untouched", 48000, 192_000, 1f, false);

    val label get() = t(trLabel, enLabel)
    val info get() = t(trInfo, enInfo)

    companion object { fun of(name: String?) = entries.firstOrNull { it.name == name } ?: NOT }
}

const val SILENT_DB = -90f

fun toDb(v: Float): Float = if (v <= 0.00003f) SILENT_DB else 20f * log10(v)

/** Kazanç uygular; tavana yaklaşan sesi sertçe kesmek yerine yumuşatır. */
fun applyGain(buf: ShortArray, n: Int, gain: Float) {
    if (gain == 1f) return
    val knee = 0.8f
    for (i in 0 until n) {
        val x = buf[i] / 32768f * gain
        val a = abs(x)
        val y = if (a <= knee) a else knee + (1 - knee) * (1 - exp(-(a - knee) / (1 - knee)))
        buf[i] = ((if (x < 0) -y else y) * 32767f).toInt().toShort()
    }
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

fun formatTime(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}
