package tr.com.onurgorgulu.voxtape

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Marker(val ms: Long, val label: String)

data class Recording(
    val id: Long, val uri: String, val title: String, val created: Long, val durationMs: Long,
    val size: Long, val mode: String, val folder: String?, val favorite: Boolean, val trashedAt: Long,
    val peaks: ByteArray, val markers: List<Marker>, val tr: Transcript? = null, val en: Transcript? = null,
    /** Kaydın gerçek saatle eşleştiği noktalar (ms | saat); duraklatma ve atlanan sessizlikte yenisi eklenir. */
    val clock: List<Marker> = emptyList(),
) {
    /** Kayıttaki bir anın gerçek saati; eski kayıtlarda bilinmez. */
    fun wall(ms: Long): Long? = clock.lastOrNull { it.ms <= ms }?.let { c -> c.label.toLongOrNull()?.plus(ms - c.ms) }
    fun text(lang: String) = if (lang == "tr") tr else en
}

fun encodeMarkers(m: List<Marker>) = m.joinToString("\n") { "${it.ms}|${it.label.replace('\n', ' ')}" }
fun decodeMarkers(s: String) = s.lines().mapNotNull { l ->
    val ms = l.substringBefore('|').toLongOrNull() ?: return@mapNotNull null
    Marker(ms, l.substringAfter('|', ""))
}

private val AUTO = Regex("^(.+?) \\d{1,2} \\p{L}{3,5}\\.? \\d{2}[.:]\\d{2}$")
/** Otomatik adın sonundaki tarih, yanında zaten yazdığı için ekranda gösterilmez. */
val Recording.shortTitle get() = AUTO.find(title)?.groupValues?.get(1) ?: title

val TR: Locale = Locale.forLanguageTag("tr-TR")
fun defaultTitle(mode: Mode, at: Long) = "${mode.label} ${SimpleDateFormat("d MMM HH.mm", Lang.locale).format(Date(at))}"

private class Db(c: Context) : SQLiteOpenHelper(c, "kayitlar.db", null, 3) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE rec(id INTEGER PRIMARY KEY AUTOINCREMENT, session TEXT UNIQUE, uri TEXT NOT NULL, title TEXT NOT NULL,
            created INTEGER, duration INTEGER, size INTEGER, mode TEXT, folder TEXT, fav INTEGER DEFAULT 0,
            trashed INTEGER DEFAULT 0, peaks BLOB, markers TEXT, text_tr TEXT, text_en TEXT, clock TEXT)"""
        )
        db.execSQL("CREATE TABLE folder(name TEXT PRIMARY KEY)")
    }
    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {
        if (o < 2) { db.execSQL("ALTER TABLE rec ADD COLUMN text_tr TEXT"); db.execSQL("ALTER TABLE rec ADD COLUMN text_en TEXT") }
        if (o < 3) db.execSQL("ALTER TABLE rec ADD COLUMN clock TEXT")
    }
}

/** Kayıt sürerken veriler burada birikir; süreç ölse bile buradan kurtarılır. */
class Session(val dir: File) {
    val audio = File(dir, "ses.aac")
    val peaks = File(dir, "dalga.bin")
    val marks = File(dir, "isaretler.txt")
    val clock = File(dir, "saat.txt")
    /** Dönüştürülmekte olan dosyanın adresi; dönüştürme yarıda kalırsa artığı silmek için. */
    val pending = File(dir, "hedef.txt")
    private val meta = File(dir, "bilgi.txt")
    val id: String get() = dir.name
    val created: Long get() = id.toLongOrNull() ?: dir.lastModified()
    var mode: Mode
        get() = Mode.of(runCatching { meta.readText() }.getOrNull())
        set(v) = meta.writeText(v.name)
}

class Store(private val app: Context) {
    private val db = Db(app)
    private val sessions = File(app.filesDir, "oturumlar")
    val recordings = MutableStateFlow<List<Recording>>(emptyList())
    val folders = MutableStateFlow<List<String>>(emptyList())

    fun newSession(mode: Mode): Session {
        val d = File(sessions, System.currentTimeMillis().toString()).apply { mkdirs() }
        return Session(d).also { it.mode = mode }
    }

    fun leftovers(): List<Session> = sessions.listFiles()?.filter { it.isDirectory }?.map(::Session) ?: emptyList()

    @Synchronized
    fun reload() {
        val list = ArrayList<Recording>()
        db.readableDatabase.rawQuery(
            "SELECT id,uri,title,created,duration,size,mode,folder,fav,trashed,peaks,markers,text_tr,text_en,clock FROM rec ORDER BY created DESC", null
        ).use { c ->
            while (c.moveToNext()) list += Recording(
                c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), c.getLong(4), c.getLong(5), c.getString(6) ?: "",
                c.getString(7), c.getInt(8) == 1, c.getLong(9), c.getBlob(10) ?: ByteArray(0), decodeMarkers(c.getString(11) ?: ""),
                Transcript.decode(c.getString(12)), Transcript.decode(c.getString(13)), decodeMarkers(c.getString(14) ?: "")
            )
        }
        recordings.value = list
        val f = ArrayList<String>()
        db.readableDatabase.rawQuery("SELECT name FROM folder ORDER BY name", null).use { while (it.moveToNext()) f += it.getString(0) }
        folders.value = f
    }

    /**
     * Oturumu M4A yapıp telefonun ortak "Recordings/Voxtape" klasörüne koyar.
     * Geçici dosya ancak her şey başarıyla bitince silinir.
     * @return yeni kaydın kimliği; saklanacak ses yoksa null.
     */
    @Synchronized
    fun finish(s: Session, recovered: Boolean = false): Long? {
        db.readableDatabase.rawQuery("SELECT id FROM rec WHERE session=?", arrayOf(s.id)).use {
            if (it.moveToFirst()) { s.dir.deleteRecursively(); return it.getLong(0) }
        }
        if (!s.audio.exists() || s.audio.length() < 50) { s.dir.deleteRecursively(); return null }
        val title = defaultTitle(s.mode, s.created) + if (recovered) t(" (kurtarıldı)", " (recovered)") else ""
        val root = if (Build.VERSION.SDK_INT >= 31) Environment.DIRECTORY_RECORDINGS else Environment.DIRECTORY_MUSIC
        val cr = app.contentResolver
        if (s.pending.exists()) runCatching { cr.delete(Uri.parse(s.pending.readText()), null, null) }
        val uri = cr.insert(
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName(title))
                put(MediaStore.MediaColumns.MIME_TYPE, "audio/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$root/Voxtape")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        ) ?: error("Dosya oluşturulamadı")
        s.pending.writeText(uri.toString())
        try {
            val durationMs: Long
            val size: Long
            cr.openFileDescriptor(uri, "rw")!!.use { fd ->
                val muxer = MediaMuxer(fd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                durationMs = BufferedInputStream(s.audio.inputStream(), 1 shl 16).use { remux(it, muxer) }
                size = fd.statSize
            }
            cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            val peaks = downsample(if (s.peaks.exists()) s.peaks.readBytes() else ByteArray(0), 1600)
            val id = db.writableDatabase.insertOrThrow("rec", null, ContentValues().apply {
                put("session", s.id); put("uri", uri.toString()); put("title", title); put("created", s.created)
                put("duration", durationMs); put("size", size); put("mode", s.mode.name); put("peaks", peaks)
                put("markers", if (s.marks.exists()) s.marks.readText() else "")
                put("clock", if (s.clock.exists()) s.clock.readText() else "")
            })
            s.dir.deleteRecursively()
            reload()
            return id
        } catch (e: Exception) {
            runCatching { cr.delete(uri, null, null) }
            throw e
        }
    }

    private fun edit(id: Long, block: ContentValues.() -> Unit) {
        db.writableDatabase.update("rec", ContentValues().apply(block), "id=?", arrayOf(id.toString()))
        reload()
    }

    fun rename(r: Recording, title: String) {
        val t = title.trim().ifEmpty { return }
        runCatching {
            app.contentResolver.update(Uri.parse(r.uri), ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, fileName(t)) }, null, null)
        }
        edit(r.id) { put("title", t) }
    }
    fun favorite(r: Recording) = edit(r.id) { put("fav", if (r.favorite) 0 else 1) }
    fun move(r: Recording, folder: String?) = edit(r.id) { put("folder", folder) }
    fun trash(r: Recording) = edit(r.id) { put("trashed", System.currentTimeMillis()) }
    fun restore(r: Recording) = edit(r.id) { put("trashed", 0) }
    fun setMarkers(id: Long, m: List<Marker>) = edit(id) { put("markers", encodeMarkers(m.sortedBy { it.ms })) }

    @Synchronized
    fun setText(id: Long, lang: String, x: Transcript) = edit(id) { put(if (lang == "tr") "text_tr" else "text_en", x.encode()) }

    fun deleteForever(r: Recording) {
        runCatching { app.contentResolver.delete(Uri.parse(r.uri), null, null) }
        db.writableDatabase.delete("rec", "id=?", arrayOf(r.id.toString()))
        reload()
    }

    fun purgeOldTrash(now: Long = System.currentTimeMillis()) =
        recordings.value.filter { it.trashedAt > 0 && now - it.trashedAt > 30L * 86_400_000 }.forEach(::deleteForever)

    fun addFolder(name: String) {
        val n = name.trim().ifEmpty { return }
        db.writableDatabase.insertWithOnConflict("folder", null, ContentValues().apply { put("name", n) }, SQLiteDatabase.CONFLICT_IGNORE)
        reload()
    }

    /** Klasörü siler; içindeki kayıtlar silinmez, klasörsüz kalır. */
    fun removeFolder(name: String) {
        db.writableDatabase.update("rec", ContentValues().apply { putNull("folder") }, "folder=?", arrayOf(name))
        db.writableDatabase.delete("folder", "name=?", arrayOf(name))
        reload()
    }

    private fun fileName(t: String) = t.replace(Regex("[\\\\/:*?\"<>|\\n]"), "-").take(100) + ".m4a"

    companion object {
        /** ADTS akışını okur; bozuk ya da yarım son çerçevede durur. Dönen değer tam çerçevelerin süresi. */
        fun readFrames(input: InputStream, onFrame: (ByteArray, Int, Int) -> Unit): Int {
            val h = ByteArray(Adts.HEADER)
            var count = 0
            while (input.readNBytesCompat(h, h.size) == h.size) {
                val len = Adts.frameLength(h)
                if (len < 0) break
                val body = ByteArray(len - Adts.HEADER)
                if (input.readNBytesCompat(body, body.size) != body.size) break
                onFrame(body, count++, Adts.sampleRate(h))
            }
            return count
        }

        private fun InputStream.readNBytesCompat(b: ByteArray, n: Int): Int {
            var o = 0
            while (o < n) { val r = read(b, o, n - o); if (r < 0) break; o += r }
            return o
        }

        private fun remux(input: InputStream, muxer: MediaMuxer): Long {
            var track = -1
            var rate = 44100
            val info = MediaCodec.BufferInfo()
            try {
                val n = readFrames(input) { body, i, sr ->
                    if (track < 0) {
                        rate = sr
                        val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sr, 1)
                        f.setByteBuffer("csd-0", ByteBuffer.wrap(Adts.config(sr)))
                        track = muxer.addTrack(f)
                        muxer.start()
                    }
                    info.set(0, body.size, i * 1024L * 1_000_000 / rate, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    muxer.writeSampleData(track, ByteBuffer.wrap(body), info)
                }
                check(n > 0) { "Kayıtta ses bulunamadı" }
                muxer.stop()
                return n * 1024L * 1000 / rate
            } finally {
                muxer.release()
            }
        }
    }
}
