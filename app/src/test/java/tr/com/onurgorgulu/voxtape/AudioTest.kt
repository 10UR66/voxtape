package tr.com.onurgorgulu.voxtape

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class AudioTest {
    private fun tone(n: Int, amp: Float) = ShortArray(n) { (sin(2 * PI * 300 * it / 44100) * amp * 32767).toInt().toShort() }
    private fun noise(n: Int, amp: Float) = ShortArray(n) { ((Random.nextFloat() * 2 - 1) * amp * 32767).toInt().toShort() }

    @Test fun adtsRoundTrip() {
        val bodies = List(50) { Random.nextBytes(100 + it * 37) }
        val data = bodies.fold(ByteArray(0)) { a, b -> a + Adts.header(b.size, 48000) + b }
        val got = ArrayList<ByteArray>()
        val n = Store.readFrames(data.inputStream()) { b, _, sr -> assertEquals(48000, sr); got += b }
        assertEquals(50, n)
        bodies.zip(got).forEach { (a, b) -> assertArrayEquals(a, b) }
    }

    @Test fun crashedFileKeepsWholeFrames() {
        val one = Adts.header(200, 44100) + ByteArray(200)
        assertEquals(2, Store.readFrames((one + one + one.copyOf(90)).inputStream()) { _, _, _ -> })
        assertEquals(1, Store.readFrames((one + ByteArray(300)).inputStream()) { _, _, _ -> })
    }

    /** Başlık ve config, ffmpeg'in ürettiğiyle bit bit aynı mı? */
    @Test fun matchesFfmpeg() {
        val f = File("build/ref.aac"); f.parentFile!!.mkdirs()
        for (rate in listOf(44100, 48000)) {
            val p = ProcessBuilder("ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "sine=d=3:r=$rate", "-ac", "1", "-c:a", "aac", f.path).inheritIO().start()
            assertEquals(0, p.waitFor())
            val raw = f.readBytes()
            var rebuilt = ByteArray(0)
            val n = Store.readFrames(raw.inputStream()) { b, _, sr -> assertEquals(rate, sr); rebuilt += Adts.header(b.size, sr) + b }
            assertTrue(n > 3 * rate / 1024 - 2)
            assertEquals(raw.size, rebuilt.size)
            f.writeBytes(rebuilt)
            assertEquals(0, ProcessBuilder("ffmpeg", "-v", "error", "-xerror", "-i", f.path, "-f", "null", "-").inheritIO().start().waitFor())
        }
        assertArrayEquals(byteArrayOf(0x12, 0x08), Adts.config(44100))
        assertArrayEquals(byteArrayOf(0x11, 0x88.toByte()), Adts.config(48000))
    }

    @Test fun gateSkipsSilenceKeepsSpeechAndOnset() {
        val g = SilenceGate(44100)
        var kept = 0
        fun push(sec: Int, f: () -> ShortArray): Int { var k = 0; repeat(sec * 43) { g.process(f()).forEach { k += it.size } }; kept += k; return k }
        push(5) { noise(1024, .002f) }
        assertTrue("sessizlik atlanmalı", push(20) { noise(1024, .002f) } < 44100)
        val speech = push(10) { tone(1024, .1f) }
        assertTrue("konuşma ve öncesi saklanmalı", speech >= 10 * 43 * 1024 + 44100 / 4)
        assertTrue(push(20) { noise(1024, .002f) } < 2 * 44100)
        // Çok uzun sürekli ses kendini sessizlik sanıp kapanmamalı
        assertTrue(push(60) { tone(1024, .1f) } >= 60 * 43 * 1024 * 0.98)
    }

    @Test fun gainNeverWraps() {
        val b = tone(4096, 1f); val src = b.copyOf()
        applyGain(b, b.size, 2.5f)
        for (i in b.indices) assertTrue(b[i] * src[i] >= 0)
        assertTrue(peak(b, b.size) <= 1f)
        val q = tone(4096, .1f); applyGain(q, q.size, 2.5f)
        assertEquals(.25f, peak(q, q.size), .01f)
    }

    @Test fun misc() {
        assertTrue(isNewer("v1.0.1", "1.0.0")); assertTrue(isNewer("1.10.0", "1.9.9")); assertFalse(isNewer("v1.0.0", "1.0.0")); assertFalse(isNewer("0.9", "1.0.0"))
        assertEquals("1:01:05", formatTime(3665_000)); assertEquals("00:09", formatTime(9_999))
        val m = listOf(Marker(1200, "Bütçe | ek"), Marker(5000, "Son"))
        assertEquals(m, decodeMarkers(encodeMarkers(m)))
        val d = downsample(ByteArray(1000) { if (it == 777) 200.toByte() else 1 }, 100)
        assertEquals(100, d.size); assertEquals(200, d[77].toInt() and 0xFF)
    }

    @Test fun language() {
        assertTrue(Lang.isTurkey("tr", "de", "DE")); assertTrue(Lang.isTurkey("", "", "TR")); assertTrue(Lang.isTurkey(null, "TR", "US"))
        assertFalse(Lang.isTurkey("de", "tr", "TR")); assertFalse(Lang.isTurkey("", "us", "TR")); assertFalse(Lang.isTurkey("", "", ""))
    }

    @Test fun transcriptStorage() {
        val x = Transcript(24_000, listOf(Marker(0, "Merhaba | nasılsınız"), Marker(12_000, "İyiyim")))
        assertEquals(x, Transcript.decode(x.encode())); assertNull(Transcript.decode(null)); assertTrue(Transcript.decode("-1\n")!!.complete)
    }

    @Test fun resampleAndCut() {
        for (rate in listOf(44100, 48000)) {
            val o = ShortSink(10); val r = Resampler(rate)
            for (i in 0 until rate * 10) r.push((sin(2 * PI * 440 * i / rate) * 12000).toInt().toShort(), o)
            assertEquals(160_000.0, o.n.toDouble(), 2.0)
            var z = 0; for (i in 1 until o.n) if (o.a[i - 1] < 0 && o.a[i] >= 0) z++
            assertEquals(4400.0, z.toDouble(), 3.0)
        }
        val a = tone(16000 * 24, .4f); for (i in 16000 * 17 until 16000 * 17 + 6400) a[i] = 0
        val c = cutPoint(a, a.size); assertTrue("$c", c in 16000 * 17 until 16000 * 17 + 6400)
        assertTrue(cutPoint(noise(8000, .1f), 8000) in 1..8000)
    }
}
