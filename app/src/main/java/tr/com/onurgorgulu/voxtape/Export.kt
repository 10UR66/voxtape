package tr.com.onurgorgulu.voxtape

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Belgenin bir satırı. [clock] gerçek saat; bilinmiyorsa null ve kayıttaki yer öne çıkar. */
data class DocRow(val clock: String?, val at: String, val text: String, val mark: String?)
data class TextDoc(val title: String, val day: String, val info: String, val rows: List<DocRow>, val note: String)

/** Kısa tanıma parçalarını okunur paragraflara toplar; işaretli yerler ayrı satır olur. */
fun paragraphs(lines: List<Marker>, marks: List<Marker>): List<Triple<Long, String, String?>> {
    val out = ArrayList<Triple<Long, String, String?>>()
    // Her işaret, söylendiği anda başlamış olan satıra aittir
    val byLine = marks.groupBy { m -> lines.indexOfLast { it.ms <= m.ms }.coerceAtLeast(0) }
    var start = 0L; val sb = StringBuilder(); var mark: String? = null
    fun flush() { if (sb.isNotEmpty()) out += Triple(start, sb.toString(), mark); sb.clear(); mark = null }
    lines.forEachIndexed { i, l ->
        val m = byLine[i]
        val full = sb.length > 420 || l.ms - start >= 45_000 || (sb.length > 160 && sb.last() in ".?!")
        if (sb.isNotEmpty() && (m != null || mark != null || full)) flush()
        if (sb.isEmpty()) start = l.ms
        if (m != null) mark = m.map { if (it.label.matches(Regex("(İşaret|Marker) \\d+"))) t("Önemli", "Important") else it.label }.distinct().joinToString(", ")
        if (sb.isNotEmpty()) sb.append(' ')
        sb.append(l.label.trim())
    }
    flush()
    return out
}

fun textDoc(r: Recording, lang: String): TextDoc {
    val x = r.text(lang) ?: Transcript(-1, emptyList())
    val hm = SimpleDateFormat(t("HH.mm", "HH:mm"), Lang.locale)
    fun clock(ms: Long) = r.wall(ms)?.let { hm.format(Date(it)) }
    val min = ((r.durationMs + 30_000) / 60_000).toInt()
    val length = if (r.durationMs < 60_000) t("${r.durationMs / 1000} saniye", "${r.durationMs / 1000} seconds")
        else if (min < 60) t("$min dakika", "$min min") else t("${min / 60} saat ${min % 60} dakika", "${min / 60} h ${min % 60} min")
    val span = clock(0)?.let { a -> val b = clock(r.durationMs); if (b == null || b == a) a else "$a – $b" } ?: hm.format(Date(r.created))
    return TextDoc(
        r.shortTitle, SimpleDateFormat("d MMMM yyyy, EEEE", Lang.locale).format(Date(r.created)),
        listOf(span, length, if (lang == "tr") t("Türkçe", "Turkish") else t("İngilizce", "English")).joinToString("   "),
        paragraphs(x.lines, r.markers).map { (ms, s, m) -> DocRow(clock(ms), formatTime(ms), s, m) },
        if (x.complete) t("Voxtape ile ses kaydından yazıya dökülmüştür.", "Transcribed from an audio recording with Voxtape.")
        else t("Voxtape ile ses kaydının bir bölümü yazıya dökülmüştür.", "Part of an audio recording, transcribed with Voxtape.")
    )
}

/** Mesaj olarak gönderilecek yazı. WhatsApp yıldız içindekini kalın gösterir; başka yerde yıldız konmaz. */
fun messageText(d: TextDoc, bold: Boolean): String {
    fun b(s: String) = if (bold) "*${s.replace("*", "").trim()}*" else s
    return b(d.title) + "\n" + d.day + "\n" + d.info.replace("   ", " · ") + d.rows.joinToString("") { r ->
        "\n\n" + b(r.clock ?: r.at) + (if (r.mark != null) "  (${r.mark})" else "") + "\n" + r.text
    }
}

private const val NAVY = 0xFF14204A.toInt()
private const val BLUE = 0xFF1E5CF3.toInt()
private const val GREY = 0xFF5B6784.toInt()
private const val INK = 0xFF1B2233.toInt()
private const val RED = 0xFFC4142F.toInt()

fun writePdf(d: TextDoc, out: OutputStream) {
    val pw = 595; val ph = 842; val l = 50f; val rgt = 545f; val tx = 142f; val bottom = 780f
    fun paint(size: Float, c: Int, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textSize = size; color = c; typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }
    fun lay(s: String, p: TextPaint, w: Float, sp: Float = 1f) = StaticLayout.Builder.obtain(s, 0, s.length, p, w.toInt())
        .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, sp).setIncludePad(false).build()
    fun Canvas.put(x: Layout, a: Float, b: Float) { save(); translate(a, b); x.draw(this); restore() }
    val big = paint(16f, BLUE, true); val small = paint(9.5f, GREY); val txt = paint(11.5f, INK); val tag = paint(9.5f, RED, true); val head = paint(11.5f, -1, true); val foot = paint(8.5f, GREY)
    val title = lay(d.title, paint(25f, NAVY, true), rgt - l)
    val day = paint(12f, INK, true); val info = paint(12f, GREY)
    val body = d.rows.map { r -> r to lay(r.text, txt, rgt - tx - 10, 1.22f) }
    fun height(r: DocRow, x: Layout) = maxOf(x.height + 24f + if (r.mark != null) 14f else 0f, if (r.clock != null) 48f else 40f)
    // Önce sayfalara böl: altta "Sayfa 1 / 3" yazabilmek için toplam gerekir
    val pages = ArrayList<MutableList<Pair<DocRow, StaticLayout>>>().apply { add(ArrayList()) }
    val first = 50f + title.height + 58f
    var y = first + 30f
    for (e in body) {
        val h = height(e.first, e.second)
        if (y + h > bottom && pages.last().isNotEmpty()) { pages += ArrayList<Pair<DocRow, StaticLayout>>(); y = 50f + 30f }
        pages.last() += e; y += h
    }
    val pdf = PdfDocument()
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    pages.forEachIndexed { i, rows ->
        val pg = pdf.startPage(PdfDocument.PageInfo.Builder(pw, ph, i + 1).create())
        val c = pg.canvas
        var top = 50f
        if (i == 0) {
            c.put(title, l, top)
            val by = top + title.height + 24f
            c.drawText(d.day, l, by, day); c.drawText(d.info, l + day.measureText(d.day) + 14f, by, info)
            fill.color = BLUE; c.drawRect(l, by + 13f, rgt, by + 15.5f, fill)
            top = first
        }
        fill.color = NAVY; c.drawRect(l, top, rgt, top + 30f, fill)
        c.drawText(t("Saat", "Time"), l + 9, top + 19.5f, head); c.drawText(t("Konuşma", "Speech"), tx, top + 19.5f, head)
        top += 30f
        for ((r, x) in rows) {
            val h = height(r, x)
            if (r.mark != null) { fill.color = 0xFFEEF4FF.toInt(); c.drawRect(l, top, rgt, top + h, fill) }
            c.drawText(r.clock ?: r.at, l + 9, top + 25f, big)
            if (r.clock != null) c.drawText(r.at, l + 9, top + 39f, small)
            var ty = top + 11f
            if (r.mark != null) { c.drawText(r.mark, tx, ty + 9f, tag); ty += 14f }
            c.put(x, tx, ty)
            top += h
            fill.color = 0xFFD5DDEE.toInt(); c.drawRect(l, top - .8f, rgt, top, fill)
        }
        c.drawText(d.note, l, 808f, foot)
        val n = t("Sayfa ${i + 1} / ${pages.size}", "Page ${i + 1} / ${pages.size}")
        c.drawText(n, rgt - foot.measureText(n), 808f, foot)
        pdf.finishPage(pg)
    }
    pdf.writeTo(out); pdf.close()
}

/** Word dosyası: düzeni PDF ile aynıdır. Kitaplık kullanmadan yazılır, uygulamayı büyütmez. */
fun writeDocx(d: TextDoc, out: OutputStream) {
    fun esc(s: String) = buildString {
        for (ch in s) when {
            ch == '&' -> append("&amp;"); ch == '<' -> append("&lt;"); ch == '>' -> append("&gt;")
            ch == '\n' || ch == '\t' -> append(' '); ch < ' ' || ch == '\uFFFE' || ch == '\uFFFF' -> Unit
            else -> append(ch)
        }
    }
    fun run(s: String, size: Int, color: String, bold: Boolean = false) =
        "<w:r><w:rPr>${if (bold) "<w:b/><w:bCs/>" else ""}<w:color w:val=\"$color\"/><w:sz w:val=\"$size\"/><w:szCs w:val=\"$size\"/></w:rPr><w:t xml:space=\"preserve\">${esc(s)}</w:t></w:r>"
    fun p(runs: String, pr: String = "") = "<w:p>${if (pr.isEmpty()) "" else "<w:pPr>$pr</w:pPr>"}$runs</w:p>"
    fun cell(w: Int, body: String, fill: String?, line: Boolean) = "<w:tc><w:tcPr><w:tcW w:w=\"$w\" w:type=\"dxa\"/>" +
        (if (line) "<w:tcBorders><w:bottom w:val=\"single\" w:sz=\"6\" w:space=\"0\" w:color=\"D5DDEE\"/></w:tcBorders>" else "") +
        (if (fill != null) "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"$fill\"/>" else "") + "</w:tcPr>$body</w:tc>"
    val ns = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""
    val xml = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
    val doc = buildString {
        append("$xml<w:document $ns><w:body>")
        append(p("<w:r><w:t xml:space=\"preserve\">${esc(d.title)}</w:t></w:r>", "<w:pStyle w:val=\"Title\"/>"))
        append(p(run(d.day, 24, "1B2233", true) + run("   " + d.info, 24, "5B6784"), "<w:pBdr><w:bottom w:val=\"single\" w:sz=\"18\" w:space=\"12\" w:color=\"1E5CF3\"/></w:pBdr><w:spacing w:after=\"280\"/>"))
        append("<w:tbl><w:tblPr><w:tblW w:w=\"9638\" w:type=\"dxa\"/><w:tblLayout w:type=\"fixed\"/><w:tblCellMar><w:top w:w=\"150\" w:type=\"dxa\"/><w:left w:w=\"140\" w:type=\"dxa\"/><w:bottom w:w=\"150\" w:type=\"dxa\"/><w:right w:w=\"140\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr><w:tblGrid><w:gridCol w:w=\"1700\"/><w:gridCol w:w=\"7938\"/></w:tblGrid>")
        append("<w:tr><w:trPr><w:cantSplit/><w:tblHeader/></w:trPr>" + cell(1700, p(run(t("Saat", "Time"), 24, "FFFFFF", true)), "14204A", false) + cell(7938, p(run(t("Konuşma", "Speech"), 24, "FFFFFF", true)), "14204A", false) + "</w:tr>")
        for (r in d.rows) {
            val fill = if (r.mark != null) "EEF4FF" else null
            append("<w:tr><w:trPr><w:cantSplit/></w:trPr>")
            append(cell(1700, p(run(r.clock ?: r.at, 32, "1E5CF3", true)) + (if (r.clock != null) p(run(r.at, 20, "5B6784")) else ""), fill, true))
            append(cell(7938, (if (r.mark != null) p(run(r.mark, 20, "C4142F", true), "<w:spacing w:after=\"40\"/>") else "") + p(run(r.text, 24, "1B2233"), "<w:spacing w:line=\"300\" w:lineRule=\"auto\"/>"), fill, true))
            append("</w:tr>")
        }
        append("</w:tbl><w:p/><w:sectPr><w:footerReference w:type=\"default\" r:id=\"rId2\"/><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\" w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/></w:sectPr></w:body></w:document>")
    }
    fun field(f: String) = "<w:r><w:fldChar w:fldCharType=\"begin\"/></w:r><w:r><w:instrText xml:space=\"preserve\"> $f </w:instrText></w:r><w:r><w:fldChar w:fldCharType=\"separate\"/></w:r><w:r><w:t>1</w:t></w:r><w:r><w:fldChar w:fldCharType=\"end\"/></w:r>"
    fun plain(s: String) = "<w:r><w:t xml:space=\"preserve\">${esc(s)}</w:t></w:r>"
    val footer = "$xml<w:ftr $ns>" + p(plain(d.note) + "<w:r><w:tab/></w:r>" + plain(t("Sayfa ", "Page ")) + field("PAGE") + plain(" / ") + field("NUMPAGES"), "<w:pStyle w:val=\"Footer\"/>") + "</w:ftr>"
    val lang = if (Lang.turkish) "tr-TR" else "en-US"
    val styles = "$xml<w:styles $ns><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:eastAsia=\"Calibri\" w:cs=\"Calibri\"/><w:sz w:val=\"24\"/><w:szCs w:val=\"24\"/><w:lang w:val=\"$lang\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after=\"0\"/></w:pPr></w:pPrDefault></w:docDefaults>" +
        "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style>" +
        "<w:style w:type=\"paragraph\" w:styleId=\"Title\"><w:name w:val=\"Title\"/><w:basedOn w:val=\"Normal\"/><w:pPr><w:keepNext/><w:spacing w:after=\"80\"/></w:pPr><w:rPr><w:b/><w:bCs/><w:color w:val=\"14204A\"/><w:sz w:val=\"52\"/><w:szCs w:val=\"52\"/></w:rPr></w:style>" +
        "<w:style w:type=\"paragraph\" w:styleId=\"Footer\"><w:name w:val=\"footer\"/><w:basedOn w:val=\"Normal\"/><w:pPr><w:tabs><w:tab w:val=\"right\" w:pos=\"9638\"/></w:tabs></w:pPr><w:rPr><w:color w:val=\"5B6784\"/><w:sz w:val=\"18\"/><w:szCs w:val=\"18\"/></w:rPr></w:style></w:styles>"
    val rel = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    val pk = "http://schemas.openxmlformats.org/package/2006"
    val wm = "application/vnd.openxmlformats-officedocument.wordprocessingml"
    ZipOutputStream(out).use { z ->
        fun add(n: String, s: String) { z.putNextEntry(ZipEntry(n)); z.write(s.toByteArray()); z.closeEntry() }
        add("[Content_Types].xml", "$xml<Types xmlns=\"$pk/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/word/document.xml\" ContentType=\"$wm.document.main+xml\"/><Override PartName=\"/word/styles.xml\" ContentType=\"$wm.styles+xml\"/><Override PartName=\"/word/footer1.xml\" ContentType=\"$wm.footer+xml\"/></Types>")
        add("_rels/.rels", "$xml<Relationships xmlns=\"$pk/relationships\"><Relationship Id=\"rId1\" Type=\"$rel/officeDocument\" Target=\"word/document.xml\"/></Relationships>")
        add("word/_rels/document.xml.rels", "$xml<Relationships xmlns=\"$pk/relationships\"><Relationship Id=\"rId1\" Type=\"$rel/styles\" Target=\"styles.xml\"/><Relationship Id=\"rId2\" Type=\"$rel/footer\" Target=\"footer1.xml\"/></Relationships>")
        add("word/document.xml", doc); add("word/styles.xml", styles); add("word/footer1.xml", footer)
    }
}

enum class DocKind(val ext: String, val mime: String) {
    PDF("pdf", "application/pdf"), WORD("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"), MESAJ("txt", "text/plain")
}

private fun fileName(d: TextDoc, k: DocKind) = d.title.replace(Regex("[\\\\/:*?\"<>|\\n]"), "-").trim().trimEnd('.').take(80).ifEmpty { "Voxtape" } + "." + k.ext

/** Paylaşılacak dosyayı önbellekte hazırlar; bir günden eski olanları siler. */
fun makeFile(c: Context, d: TextDoc, k: DocKind): File {
    val dir = File(c.cacheDir, "share").apply { mkdirs() }
    dir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 86_400_000) it.delete() }
    val f = File(dir, fileName(d, k))
    f.outputStream().buffered().use { if (k == DocKind.PDF) writePdf(d, it) else writeDocx(d, it) }
    return f
}

fun firstPage(f: File, width: Int): Bitmap = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
    PdfRenderer(fd).use { r -> r.openPage(0).use { p ->
        Bitmap.createBitmap(width, width * p.height / p.width, Bitmap.Config.ARGB_8888).also { it.eraseColor(-1); p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
    } }
}

fun sendDoc(c: Context, d: TextDoc, k: DocKind, f: File?, to: String) {
    val i = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_SUBJECT, d.title)
    if (k == DocKind.MESAJ || f == null) i.setType("text/plain").putExtra(Intent.EXTRA_TEXT, messageText(d, to == "whatsapp"))
    else {
        val u = FileProvider.getUriForFile(c, "${c.packageName}.files", f)
        i.setType(k.mime).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = ClipData.newRawUri(d.title, u)
        if (to == "posta") i.putExtra(Intent.EXTRA_TEXT, t("${d.title} kaydının yazıya dökülmüş hali ektedir.", "The transcript of ${d.title} is attached."))
    }
    fun open(x: Intent) = try { c.startActivity(x); true } catch (e: ActivityNotFoundException) { false }
    val done = when (to) {
        "whatsapp" -> open(Intent(i).setPackage("com.whatsapp")) || open(Intent(i).setPackage("com.whatsapp.w4b"))
        "posta" -> open(Intent(i).apply { selector = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")) })
        else -> false
    }
    if (!done) c.startActivity(Intent.createChooser(i, d.title))
}

/** Belgeyi telefonun İndirilenler/Voxtape klasörüne koyar. */
fun saveDoc(c: Context, f: File, k: DocKind) {
    val v = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, f.name); put(MediaStore.MediaColumns.MIME_TYPE, k.mime); put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Voxtape")
    }
    val u = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: error("kayıt yeri")
    c.contentResolver.openOutputStream(u)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
}
