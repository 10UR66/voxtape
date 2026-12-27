package tr.com.onurgorgulu.voxtape

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

/** Bir kaydın metni. [doneMs] nereye kadar çevrildiğini tutar; -1 tamamı demektir. */
data class Transcript(val doneMs: Long, val lines: List<Marker>) {
    val complete get() = doneMs < 0
    fun encode() = "$doneMs\n" + encodeMarkers(lines)
    companion object {
        fun decode(s: String?): Transcript? {
            if (s.isNullOrEmpty()) return null
            return Transcript(s.substringBefore('\n').toLongOrNull() ?: return null, decodeMarkers(s.substringAfter('\n', "")))
        }
    }
}

data class Work(val id: Long, val lang: String, val percent: Int, val message: String? = null, val running: Boolean = true)

/** 16 bit mono sesi 16 kHz'e indirir; parçalar arasında kesinti bırakmaz. */
class Resampler(private val rate: Int) {
    private var acc = 0.0; private var cnt = 0; private var pos = 0.0
    fun push(v: Short, out: ShortSink) {
        if (rate <= 16000) { // yükseltme gerekmez: kayıtlarımız 44,1/48 kHz
            out.add(v); return
        }
        acc += v; cnt++; pos += 16000.0 / rate
        if (pos >= 1.0) { pos -= 1.0; out.add((acc / cnt).toInt().toShort()); acc = 0.0; cnt = 0 }
    }
}

class ShortSink(cap: Int) {
    var a = ShortArray(cap); var n = 0
    fun add(v: Short) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v }
    fun dropFirst(k: Int) { System.arraycopy(a, k, a, 0, n - k); n -= k }
}

/**
 * Parçanın kesileceği yer: 12. saniyeden sonraki en sessiz an. Böylece kelime ortadan bölünmez.
 * @return örnek sayısı
 */
fun cutPoint(a: ShortArray, n: Int, rate: Int = 16000): Int {
    val win = rate / 10
    var best = n; var bestE = Double.MAX_VALUE
    var i = minOf(rate * 12, n - win)
    while (i >= 0 && i + win <= n) {
        var e = 0.0
        for (j in i until i + win) { val v = a[j].toDouble(); e += v * v }
        if (e < bestE) { bestE = e; best = i + win / 2 }
        i += win / 2
    }
    return best
}

/** Kaydı telefonun kendi çevrimdışı konuşma tanımasıyla yazıya döker. Ses telefondan çıkmaz. */
class Transcriber(private val app: App) {
    val work = MutableStateFlow<Work?>(null)
    private var job: Job? = null

    fun cancel() { job?.cancel() }

    fun start(r: Recording, lang: String) {
        val old = job
        job = app.scope.launch {
            old?.cancelAndJoin()
            work.value = Work(r.id, lang, 0)
            val msg = try {
                run(r, lang)
            } catch (e: kotlinx.coroutines.CancellationException) {
                work.value = null; throw e
            } catch (e: Exception) {
                t("Metne çevirme durdu. Tekrar deneyin.", "Transcription stopped. Try again.")
            }
            work.value = if (msg == null) null else Work(r.id, lang, 0, msg, false)
        }
    }

    /** @return kullanıcıya gösterilecek sorun; her şey yolundaysa null */
    private suspend fun run(r: Recording, lang: String): String? {
        if (Build.VERSION.SDK_INT < 33) return t("Metne çevirme için Android 13 veya üzeri gerekiyor.", "Transcription needs Android 13 or later.")
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            return t("Metne çevirmek için mikrofon izni gerekiyor. İlk kaydınızda sorulacak.", "Transcription needs the microphone permission. It is asked on your first recording.")
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(app))
            return t(
                "Telefonda çevrimdışı konuşma tanıma bulunamadı. Play Store'dan Google'ın “Konuşma Hizmetleri” uygulamasını yükleyip güncelleyin.",
                "Offline speech recognition was not found. Install or update Google’s “Speech Services” app from the Play Store."
            )
        val tag = if (lang == "tr") "tr-TR" else "en-US"
        val prev = r.text(lang)
        val lines = ArrayList(prev?.takeIf { !it.complete }?.lines ?: emptyList())
        val from = prev?.takeIf { !it.complete }?.doneMs ?: 0L
        var err: Int? = null
        decode(r, from) { pcm, n, atMs, endMs ->
            val res = recognize(pcm, n, tag)
            if (res.isFailure) { err = (res.exceptionOrNull() as SpeechError).code; false }
            else {
                res.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let { lines += Marker(atMs, it) }
                app.store.setText(r.id, lang, Transcript(endMs, lines.toList()))
                work.value = Work(r.id, lang, (endMs * 100 / r.durationMs.coerceAtLeast(1)).toInt().coerceIn(0, 99))
                true
            }
        }
        val e = err
        if (e != null) return when (e) {
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                withContext(Dispatchers.Main) { runCatching { askModel(tag) } }
                t(
                    "Bu dilin paketi telefonda yok. İndirilmesi istendi; Wi-Fi'da birkaç dakika bekleyip tekrar deneyin.",
                    "The language pack is not on this phone. Its download was requested; wait a few minutes on Wi-Fi and try again."
                )
            }
            else -> t("Konuşma tanıma yanıt vermedi (kod $e). Tekrar denerseniz kaldığı yerden sürer.", "Speech recognition did not respond (code $e). Try again to continue from here.")
        }
        app.store.setText(r.id, lang, Transcript(-1, lines))
        return if (lines.isEmpty()) t("Bu kayıtta anlaşılır konuşma bulunamadı.", "No clear speech was found in this recording.") else null
    }

    private class SpeechError(val code: Int) : Exception()

    private fun intent(tag: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
        .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)

    @RequiresApi(33)
    private fun askModel(tag: String) {
        val s = SpeechRecognizer.createOnDeviceSpeechRecognizer(app)
        s.triggerModelDownload(intent(tag))
        s.destroy()
    }

    @RequiresApi(33)
    private suspend fun recognize(pcm: ShortArray, n: Int, tag: String): Result<String?> {
        val pipe = ParcelFileDescriptor.createPipe()
        val done = CompletableDeferred<Result<String?>>()
        val feeder = app.scope.launch {
            runCatching {
                ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { o ->
                    val b = ByteArray(n * 2 + 16000)
                    for (i in 0 until n) { b[i * 2] = pcm[i].toByte(); b[i * 2 + 1] = (pcm[i].toInt() shr 8).toByte() }
                    o.write(b) // sonda yarım saniye sessizlik: son kelime yutulmasın
                }
            }
        }
        var sr: SpeechRecognizer? = null
        try {
            withContext(Dispatchers.Main) {
                sr = SpeechRecognizer.createOnDeviceSpeechRecognizer(app).apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onResults(b: Bundle?) { done.complete(Result.success(b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())) }
                        override fun onError(e: Int) {
                            done.complete(if (e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) Result.success(null) else Result.failure(SpeechError(e)))
                        }
                        override fun onReadyForSpeech(b: Bundle?) = Unit
                        override fun onBeginningOfSpeech() = Unit
                        override fun onRmsChanged(v: Float) = Unit
                        override fun onBufferReceived(b: ByteArray?) = Unit
                        override fun onEndOfSpeech() = Unit
                        override fun onPartialResults(b: Bundle?) = Unit
                        override fun onEvent(i: Int, b: Bundle?) = Unit
                    })
                    startListening(
                        intent(tag).putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
                            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000)
                            .putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY)
                    )
                }
            }
            return withTimeoutOrNull(90_000) { done.await() } ?: Result.failure(SpeechError(-1))
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { runCatching { sr?.cancel() }; runCatching { sr?.destroy() } }
            feeder.cancel()
            runCatching { pipe[0].close() }
            runCatching { pipe[1].close() }
        }
    }

    /** M4A'yı çözer, 16 kHz'e indirir, sessiz yerlerden en çok 24 saniyelik parçalara böler. */
    private suspend fun decode(r: Recording, fromMs: Long, onChunk: suspend (ShortArray, Int, Long, Long) -> Boolean) {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(app as Context, Uri.parse(r.uri), null)
            val track = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
            ex.selectTrack(track)
            val f = ex.getTrackFormat(track)
            ex.seekTo(fromMs * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            val mc = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!)
            codec = mc
            mc.configure(f, null, null, 0); mc.start()
            var rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); var ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var rs = Resampler(rate)
            val sink = ShortSink(16000 * 30)
            val info = MediaCodec.BufferInfo()
            var base = fromMs * 16 // örnek cinsinden konum (16 örnek = 1 ms)
            var inEnd = false; var outEnd = false
            while (!outEnd) {
                coroutineContext.ensureActive()
                if (!inEnd) {
                    val i = mc.dequeueInputBuffer(5000)
                    if (i >= 0) {
                        val n = ex.readSampleData(mc.getInputBuffer(i)!!, 0)
                        if (n < 0) { mc.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inEnd = true }
                        else { mc.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = mc.dequeueOutputBuffer(info, 5000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val nf = mc.outputFormat
                    ch = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    nf.getInteger(MediaFormat.KEY_SAMPLE_RATE).let { if (it != rate) { rate = it; rs = Resampler(it) } }
                } else if (o >= 0) {
                    val sb = mc.getOutputBuffer(o)!!.apply { position(info.offset); limit(info.offset + info.size) }.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
                    while (sb.remaining() >= ch) { val v = sb.get(); for (k in 1 until ch) sb.get(); rs.push(v, sink) }
                    mc.releaseOutputBuffer(o, false)
                    outEnd = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                }
                while (sink.n >= 16000 * 24 || (outEnd && sink.n > 0)) {
                    val cut = if (sink.n >= 16000 * 24) cutPoint(sink.a, 16000 * 24) else sink.n
                    if (!onChunk(sink.a, cut, base / 16, (base + cut) / 16)) return
                    sink.dropFirst(cut); base += cut
                }
            }
        } finally {
            runCatching { codec?.stop() }; codec?.release(); ex.release()
        }
    }
}
