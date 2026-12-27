package tr.com.onurgorgulu.voxtape

import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    lateinit var store: Store
    lateinit var prefs: Prefs
    lateinit var player: Player
    lateinit var updater: Updater
    lateinit var transcriber: Transcriber

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this); store = Store(this); player = Player(this); updater = Updater(this); transcriber = Transcriber(this)
        // Liste, yeni bir kayıt başlayamadan alınır; böylece süren kayda dokunulmaz
        val left = store.leftovers()
        scope.launch {
            store.reload()
            store.purgeOldTrash()
            var saved = 0; var failed = 0
            for (s in left) if (s.id != Recorder.activeSession)
                runCatching { if (store.finish(s, recovered = true) != null) saved++ }.onFailure { failed++ }
            if (saved > 0) Recorder.event.value = RecEvent.Message(t("Yarım kalan $saved kayıt kurtarıldı.", "Recovered $saved interrupted recording(s)."))
            else if (failed > 0) Recorder.event.value = RecEvent.Message(t("Yarım kalan bir kayıt henüz kurtarılamadı. Telefonda yer açıp uygulamayı yeniden açın.", "An interrupted recording could not be recovered yet. Free up some space and reopen the app."))
        }
    }
}

class Prefs(c: Context) {
    private val p = c.getSharedPreferences("ayarlar", Context.MODE_PRIVATE)
    init {
        // Dil bir kez belirlenir ve saklanır; yurt dışına çıkınca kendiliğinden değişmez
        if (!p.contains("dil")) p.edit().putString("dil", if (Lang.detect(c)) "tr" else "en").apply()
        Lang.turkish = p.getString("dil", "tr") == "tr"
    }
    fun setTurkish(v: Boolean) { Lang.turkish = v; p.edit().putString("dil", if (v) "tr" else "en").apply() }
    val theme = MutableStateFlow(p.getString("tema", "koyu")!!)
    val mode = MutableStateFlow(Mode.of(p.getString("mod", null)))
    val keepScreen = MutableStateFlow(p.getBoolean("ekran", false))
    val skipAlways = MutableStateFlow(p.getBoolean("sessizlik", false))
    fun setTheme(v: String) { theme.value = v; p.edit().putString("tema", v).apply() }
    fun setMode(v: Mode) { mode.value = v; p.edit().putString("mod", v.name).apply() }
    fun setKeepScreen(v: Boolean) { keepScreen.value = v; p.edit().putBoolean("ekran", v).apply() }
    /** Telefonun kendi gürültü temizliği; bazı telefonlarda sesi metalikleştirir, bu yüzden kapalı gelir. */
    val clean = MutableStateFlow(p.getBoolean("temizle", false))
    fun setClean(v: Boolean) { clean.value = v; p.edit().putBoolean("temizle", v).apply() }
    fun setSkip(v: Boolean) { skipAlways.value = v; p.edit().putBoolean("sessizlik", v).apply() }
}

data class PlayState(val id: Long = -1, val playing: Boolean = false, val posMs: Long = 0, val durMs: Long = 0, val speed: Float = 1f, val error: Boolean = false)

class Player(private val c: Context) {
    val state = MutableStateFlow(PlayState())
    private var mp: MediaPlayer? = null
    private var changed = false
    private val h = Handler(Looper.getMainLooper())
    private val am = c.getSystemService(AudioManager::class.java)
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs)
        .setOnAudioFocusChangeListener { if (it < 0 && it != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) pause() }.build()
    private val tick = object : Runnable {
        override fun run() {
            val m = mp ?: return
            state.update { it.copy(posMs = m.currentPosition.toLong()) }
            if (state.value.playing) h.postDelayed(this, 40)
        }
    }

    fun open(r: Recording) {
        if (state.value.id == r.id && mp != null) return
        close()
        try {
            changed = false
            mp = MediaPlayer().apply {
                setAudioAttributes(attrs)
                setWakeMode(c, PowerManager.PARTIAL_WAKE_LOCK)
                setDataSource(c, Uri.parse(r.uri))
                setOnCompletionListener { state.update { it.copy(playing = false, posMs = it.durMs) }; am.abandonAudioFocusRequest(focus) }
                prepare()
            }
            state.value = PlayState(r.id, durMs = mp!!.duration.toLong(), speed = state.value.speed)
        } catch (e: Exception) {
            mp?.release(); mp = null
            state.value = PlayState(r.id, durMs = r.durationMs, error = true)
        }
    }

    fun toggle() = if (state.value.playing) pause() else play()

    fun play() {
        val m = mp ?: return
        if (am.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        if (state.value.posMs >= state.value.durMs - 60) m.seekTo(0)
        m.start()
        // Normal hızda hız ayarına hiç dokunma: bazı telefonlar sesi boşuna yeniden işler
        val v = state.value.speed
        if (v != 1f || changed) { m.playbackParams = m.playbackParams.setSpeed(v); changed = true }
        state.update { it.copy(playing = true) }
        h.removeCallbacks(tick); h.post(tick)
    }

    fun pause() {
        mp?.let { if (it.isPlaying) it.pause() }
        state.update { it.copy(playing = false) }
        am.abandonAudioFocusRequest(focus)
    }

    fun seek(ms: Long) {
        val t = ms.coerceIn(0, state.value.durMs)
        mp?.seekTo(t, MediaPlayer.SEEK_CLOSEST)
        state.update { it.copy(posMs = t) }
    }

    fun speed(v: Float) {
        state.update { it.copy(speed = v) }
        // Dururken hız vermek çalmayı başlatır; bu yüzden yalnızca çalarken uygula
        if (state.value.playing) mp?.let { it.playbackParams = it.playbackParams.setSpeed(v); changed = true }
    }

    fun close() {
        h.removeCallbacks(tick)
        mp?.release(); mp = null
        am.abandonAudioFocusRequest(focus)
        state.update { PlayState(speed = it.speed) }
    }
}

sealed interface UpdateState {
    data object Unknown : UpdateState
    data object Checking : UpdateState
    data object Latest : UpdateState
    data class Available(val version: String, val notes: String, val url: String) : UpdateState
    data class Downloading(val percent: Int) : UpdateState
    data class Ready(val file: File) : UpdateState
    data class Failed(val text: String) : UpdateState
}

fun isNewer(remote: String, local: String): Boolean {
    fun p(s: String) = s.removePrefix("v").split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
    val a = p(remote); val b = p(local)
    for (i in 0 until maxOf(a.size, b.size)) {
        val d = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
        if (d != 0) return d > 0
    }
    return false
}

/** Güncellemeleri deponun ota klasöründen alır. Farklı imzalı bir APK'yı Android zaten kurmaz. */
class Updater(private val c: Context) {
    val state = MutableStateFlow<UpdateState>(UpdateState.Unknown)

    fun check(quiet: Boolean) {
        if (state.value is UpdateState.Downloading || state.value is UpdateState.Ready) return
        state.value = UpdateState.Checking
        state.value = try {
            val con = URL(BASE + "version.json?t=" + System.currentTimeMillis()).openConnection() as HttpURLConnection
            con.connectTimeout = 10_000; con.readTimeout = 10_000; con.useCaches = false
            if (con.responseCode == 200) {
                val j = JSONObject(con.inputStream.bufferedReader().use { it.readText() })
                val v = j.getString("version")
                if (isNewer(v, BuildConfig.VERSION_NAME))
                    UpdateState.Available(v, j.optString(if (Lang.turkish) "tr" else "en"), BASE + j.getString("apk")) else UpdateState.Latest
            } else if (quiet) UpdateState.Unknown
            else UpdateState.Failed(t("Sunucu yanıt vermedi. Biraz sonra tekrar deneyin.", "The server did not respond. Try again in a while."))
        } catch (e: Exception) {
            if (quiet) UpdateState.Unknown else UpdateState.Failed(t("Bağlantı kurulamadı. İnternetinizi kontrol edin.", "Could not connect. Check your internet connection."))
        }
    }

    fun download(u: UpdateState.Available) {
        state.value = UpdateState.Downloading(0)
        try {
            val dir = File(c.cacheDir, "update").apply { deleteRecursively(); mkdirs() }
            val f = File(dir, "voxtape.apk")
            val con = URL(u.url).openConnection() as HttpURLConnection
            con.connectTimeout = 15_000; con.readTimeout = 30_000
            check(con.responseCode == 200)
            val total = con.contentLengthLong
            var done = 0L
            con.inputStream.use { i -> f.outputStream().use { o ->
                val b = ByteArray(65536)
                while (true) {
                    val n = i.read(b); if (n < 0) break
                    o.write(b, 0, n); done += n
                    if (total > 0) state.value = UpdateState.Downloading((done * 100 / total).toInt())
                }
            } }
            check(total <= 0 || done == total)
            state.value = UpdateState.Ready(f)
        } catch (e: Exception) {
            state.value = UpdateState.Failed(t("İndirme yarıda kaldı. Tekrar deneyin.", "The download was interrupted. Try again."))
        }
    }

    fun installIntent(f: File): Intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(FileProvider.getUriForFile(c, "${c.packageName}.files", f), "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

    companion object { const val BASE = BuildConfig.UPDATE_URL }
}
