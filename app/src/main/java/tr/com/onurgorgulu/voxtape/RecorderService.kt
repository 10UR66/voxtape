package tr.com.onurgorgulu.voxtape

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.FileOutputStream
import java.util.concurrent.Executors
import kotlin.math.max

enum class Status { IDLE, RECORDING, PAUSED, SAVING }

data class RecState(
    val status: Status = Status.IDLE,
    val mode: Mode = Mode.NOT,
    val elapsedMs: Long = 0,
    val levelDb: Float = SILENT_DB,
    val clipping: Boolean = false,
    val tooQuiet: Boolean = false,
    val skipping: Boolean = false,
    /** Telefon görüşmesi gibi başka bir uygulama mikrofonu aldı. */
    val micTaken: Boolean = false,
    val wave: List<Float> = emptyList(),
    /** Baştan beri üretilen çizgi değeri sayısı; [wave] bunların sonuncularıdır. */
    val waveCount: Long = 0,
    val markers: List<Marker> = emptyList(),
)

sealed interface RecEvent {
    data class Saved(val id: Long) : RecEvent
    data class Message(val text: String) : RecEvent
}

/** Arayüz ile servis arasındaki tek ortak nokta. */
object Recorder {
    const val PEAK_MS = 50
    const val WAVE_POINTS = 240
    val state = MutableStateFlow(RecState())
    val event = MutableStateFlow<RecEvent?>(null)
    @Volatile var activeSession: String? = null

    fun start(c: Context, mode: Mode, skipSilence: Boolean) = ContextCompat.startForegroundService(
        c, intent(c, "start").putExtra("mode", mode.name).putExtra("skip", skipSilence)
    )
    fun send(c: Context, action: String) { c.startService(intent(c, action)) }
    fun intent(c: Context, action: String) = Intent(c, RecorderService::class.java).setAction(action)
}

class RecorderService : Service() {
    @Volatile private var running = false
    @Volatile private var paused = false
    @Volatile private var silenced = false
    private val lock = Object()
    private var worker: Thread? = null
    private var wake: PowerManager.WakeLock? = null
    private val store get() = (application as App).store
    private var session: Session? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        when (i?.action) {
            "start" -> start(Mode.of(i.getStringExtra("mode")), i.getBooleanExtra("skip", false))
            "pause" -> if (running && !paused) { paused = true; Recorder.state.update { it.copy(status = Status.PAUSED, levelDb = SILENT_DB) }; notifyNow() }
            "resume" -> if (running && paused) {
                paused = false
                Recorder.state.update { it.copy(status = Status.RECORDING) }
                synchronized(lock) { lock.notifyAll() }
                notifyNow()
            }
            "mark" -> if (running) mark()
            "stop" -> if (running) requestStop()
            else -> if (!running) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun start(mode: Mode, skip: Boolean) {
        // startForegroundService sonrası bildirim her durumda gösterilmek zorunda
        try {
            startForeground(1, notification(Status.RECORDING), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: Exception) {
            Recorder.event.value = RecEvent.Message(t("Kayıt başlatılamadı. Mikrofon iznini kontrol edin.", "Recording could not start. Check the microphone permission."))
            if (!running) stopSelf()
            return
        }
        if (running || worker != null) return
        running = true; paused = false; silenced = false
        wake = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "voxtape:kayit").apply { acquire() }
        Recorder.state.value = RecState(Status.RECORDING, mode)
        val s = store.newSession(mode)
        session = s
        Recorder.activeSession = s.id
        worker = Thread({ run(s, mode, skip) }, "kayit").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    private fun mark() {
        val s = session ?: return
        val st = Recorder.state.value
        val m = Marker(st.elapsedMs, t("İşaret ${st.markers.size + 1}", "Marker ${st.markers.size + 1}"))
        runCatching { s.marks.appendText((if (st.markers.isEmpty()) "" else "\n") + encodeMarkers(listOf(m))) }
        Recorder.state.update { it.copy(markers = it.markers + m) }
    }

    private fun requestStop() {
        running = false
        synchronized(lock) { lock.notifyAll() }
    }

    private fun run(s: Session, mode: Mode, skip: Boolean) {
        var problem: String? = null
        try {
            capture(s, mode, skip)
        } catch (e: OutOfSpace) {
            problem = t("Telefonda yer kalmadığı için kayıt durduruldu. O ana kadarki bölüm saklandı.", "Recording stopped because the phone is full. Everything up to that point is saved.")
        } catch (e: Exception) {
            problem = t("Mikrofon durdu. O ana kadarki bölüm saklandı.", "The microphone stopped. Everything up to that point is saved.")
        }
        running = false
        Recorder.state.update { it.copy(status = Status.SAVING, levelDb = SILENT_DB) }
        notifyNow()
        try {
            val id = store.finish(s)
            Recorder.event.value = when {
                id == null -> RecEvent.Message(t("Ses alınamadı, kayıt oluşturulmadı.", "No sound was captured, so nothing was saved."))
                problem != null -> RecEvent.Message(problem)
                else -> RecEvent.Saved(id)
            }
        } catch (e: Exception) {
            Recorder.event.value = RecEvent.Message(t("Kayıt dosyaya çevrilemedi. Ses güvende; uygulama yeniden açılınca tekrar denenecek.", "The file could not be created. Your audio is safe; the app will try again next time it opens."))
        }
        Recorder.activeSession = null
        wake?.let { if (it.isHeld) it.release() }
        ContextCompat.getMainExecutor(this).execute {
            worker = null; session = null
            Recorder.state.update { RecState(mode = it.mode) }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    /** Yalnızca geliştirme sürümü: emülatörde mikrofon olmadığı için ses dosyadan okunur. */
    private val testInput: ShortArray? by lazy {
        java.io.File(filesDir, "test.pcm").takeIf { it.exists() }?.readBytes()?.let { b ->
            ShortArray(b.size / 2).also { java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) }
        }
    }

    private class OutOfSpace : Exception()

    @SuppressLint("MissingPermission")
    private fun openMic(rate: Int, mode: Mode): AudioRecord {
        // MIC kaynağında üretici gürültü temizliği uygular ve ses metalikleşebilir. VOICE_RECOGNITION'da Android
        // gürültü temizleme ve otomatik kazancın kapalı olmasını şart koşar. Düzeyi Leveler ayarlar.
        val raw = getSystemService(AudioManager::class.java).getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val first = when {
            (application as App).prefs.clean.value && mode != Mode.MUZIK -> MediaRecorder.AudioSource.MIC
            mode == Mode.MUZIK && raw -> MediaRecorder.AudioSource.UNPROCESSED
            else -> MediaRecorder.AudioSource.VOICE_RECOGNITION
        }
        return try { openMic(rate, first) } catch (e: Exception) { if (first == MediaRecorder.AudioSource.MIC) throw e; openMic(rate, MediaRecorder.AudioSource.MIC) }
    }

    @SuppressLint("MissingPermission")
    private fun openMic(rate: Int, source: Int): AudioRecord {
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord(
            source, rate, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, max(min * 2, rate * 2)
        )
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); error("mikrofon") }
        r.registerAudioRecordingCallback(Executors.newSingleThreadExecutor { Thread(it).apply { isDaemon = true } },
            object : AudioManager.AudioRecordingCallback() {
                override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
                    silenced = configs.any { it.clientAudioSessionId == r.audioSessionId && it.isClientSilenced }
                    Recorder.state.update { it.copy(micTaken = silenced) }
                }
            })
        r.startRecording()
        if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) { r.release(); error("mikrofon") }
        return r
    }

    private fun capture(s: Session, mode: Mode, skip: Boolean) {
        val rate = mode.sampleRate
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, mode.bitrate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val out = FileOutputStream(s.audio)
        val peaksOut = FileOutputStream(s.peaks)
        var mic: AudioRecord? = null
        var written = 0L
        val info = MediaCodec.BufferInfo()

        fun drain(untilEnd: Boolean) {
            var idle = 0
            while (true) {
                val ix = codec.dequeueOutputBuffer(info, if (untilEnd) 10_000 else 0)
                if (ix == MediaCodec.INFO_TRY_AGAIN_LATER) { if (!untilEnd || ++idle > 100) return else continue }
                if (ix < 0) continue
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val b = ByteArray(Adts.HEADER + info.size)
                    Adts.header(info.size, rate).copyInto(b)
                    codec.getOutputBuffer(ix)!!.apply { position(info.offset); get(b, Adts.HEADER, info.size) }
                    out.write(b)
                }
                codec.releaseOutputBuffer(ix, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            }
        }

        fun feed(d: ShortArray, end: Boolean = false) {
            while (true) {
                val ix = codec.dequeueInputBuffer(10_000)
                drain(false)
                if (ix < 0) continue
                codec.getInputBuffer(ix)!!.apply { clear(); order(java.nio.ByteOrder.nativeOrder()); asShortBuffer().put(d) }
                codec.queueInputBuffer(ix, 0, d.size * 2, written * 1_000_000 / rate, if (end) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                written += d.size
                return
            }
        }

        try {
            mic = openMic(rate, mode)
            val gate = if (skip) SilenceGate(rate) else null
            val leveler = if (mode.boostDb > 0) Leveler(rate, mode.boostDb) else null
            val buf = ShortArray(1024)
            val perPeak = rate * Recorder.PEAK_MS / 1000
            var peakAcc = 0f; var peakN = 0
            val wave = ArrayDeque<Float>(); var waveCount = 0L
            var slow = -35f
            var clipUntil = 0L
            var base = Long.MIN_VALUE
            var lastUi = 0L; var lastSync = 0L; var failures = 0

            while (running) {
                if (paused) {
                    mic?.stop(); mic?.release(); mic = null
                    out.fd.sync()
                    synchronized(lock) { while (paused && running) lock.wait() }
                    if (!running) break
                    mic = openMic(rate, mode)
                }
                val n = mic!!.read(buf, 0, buf.size)
                if (n <= 0) {
                    if (++failures > 3) error("okuma $n")
                    mic.release(); mic = null
                    Thread.sleep(200)
                    mic = openMic(rate, mode)
                    continue
                }
                failures = 0
                if (BuildConfig.DEBUG) testInput?.let { t -> for (i in 0 until n) buf[i] = t[((written + i) % t.size).toInt()] }
                if (silenced) continue
                val now = System.currentTimeMillis()
                if (peak(buf, n) > 0.985f) clipUntil = now + 1200
                val level = minOf(0f, toDb(rms(buf, n)) + (leveler?.gainDb ?: 0f))
                slow += (level - slow) * 0.012f
                val chunk = buf.copyOf(n)
                for (c in gate?.process(chunk) ?: listOf(chunk)) {
                    val at = written * 1000 / rate
                    val b = now - at
                    // İlk anda ve her duraklamadan sonra gerçek saati not et
                    if (base == Long.MIN_VALUE || b - base > 1500) { base = b; runCatching { s.clock.appendText("$at|$now\n") } }
                    leveler?.process(c)
                    feed(c)
                    var o = 0
                    while (o < c.size) {
                        val take = minOf(perPeak - peakN, c.size - o)
                        peakAcc = max(peakAcc, peak(c.copyOfRange(o, o + take), take))
                        peakN += take; o += take
                        if (peakN == perPeak) {
                            peaksOut.write((peakAcc * 255).toInt().coerceIn(0, 255))
                            wave.addLast(peakAcc); waveCount++
                            if (wave.size > Recorder.WAVE_POINTS) wave.removeFirst()
                            peakAcc = 0f; peakN = 0
                        }
                    }
                }
                drain(false)
                if (now - lastUi > 45) {
                    lastUi = now
                    val ms = written * 1000 / rate
                    Recorder.state.update {
                        if (it.status != Status.RECORDING) it.copy(elapsedMs = ms)
                        else it.copy(
                            elapsedMs = ms, levelDb = level, clipping = now < clipUntil,
                            tooQuiet = gate == null && ms > 4000 && slow < -52f,
                            skipping = gate?.open == false, wave = wave.toList(), waveCount = waveCount
                        )
                    }
                }
                if (now - lastSync > 3000) {
                    lastSync = now
                    out.fd.sync()
                    // M4A'ya çevirirken geçici dosya kadar yer daha gerekir
                    if (filesDir.usableSpace < s.audio.length() + 40_000_000) throw OutOfSpace()
                }
            }
            feed(ShortArray(0), end = true)
            drain(true)
        } finally {
            runCatching { mic?.stop() }
            runCatching { mic?.release() }
            runCatching { out.fd.sync() }
            runCatching { out.close(); peaksOut.close() }
            runCatching { codec.stop() }
            codec.release()
        }
    }

    private fun notifyNow() = runCatching {
        getSystemService(NotificationManager::class.java).notify(1, notification(Recorder.state.value.status))
    }

    private fun notification(st: Status): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("kayit", t("Süren kayıt", "Active recording"), NotificationManager.IMPORTANCE_LOW))
        fun act(a: String, code: Int) = PendingIntent.getService(this, code, Recorder.intent(this, a), PendingIntent.FLAG_IMMUTABLE)
        val b = NotificationCompat.Builder(this, "kayit")
            .setSmallIcon(R.drawable.ic_mic).setOngoing(true).setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setColor(0xFFE5432D.toInt())
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        val ms = Recorder.state.value.elapsedMs
        when (st) {
            Status.PAUSED -> b.setContentTitle(t("Kayıt duraklatıldı", "Recording paused")).setContentText(formatTime(ms)).setShowWhen(false)
                .addAction(0, t("Devam et", "Resume"), act("resume", 1)).addAction(0, t("Bitir", "Finish"), act("stop", 3))
            Status.SAVING -> b.setContentTitle(t("Kayıt saklanıyor", "Saving recording")).setProgress(0, 0, true)
            else -> b.setContentTitle(t("Kayıt sürüyor", "Recording")).setUsesChronometer(true).setWhen(System.currentTimeMillis() - ms)
                .addAction(0, t("Duraklat", "Pause"), act("pause", 2)).addAction(0, t("İşaretle", "Mark"), act("mark", 4)).addAction(0, t("Bitir", "Finish"), act("stop", 3))
        }
        return b.build()
    }
}
