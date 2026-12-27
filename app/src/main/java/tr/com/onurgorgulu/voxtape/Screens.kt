package tr.com.onurgorgulu.voxtape

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import java.text.SimpleDateFormat
import java.util.Date

private val Tnum = TextStyle(fontFamily = Sora, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum")

@Composable
fun Root(app: App, micDenied: MutableState<Boolean>, onRecord: () -> Unit) {
    var page by rememberSaveable { mutableStateOf("ana") }
    var openId by rememberSaveable { mutableLongStateOf(-1L) }
    val d = LocalSkin.current
    val ctx = LocalContext.current
    val snack = remember { SnackbarHostState() }
    val event by Recorder.event.collectAsStateWithLifecycle()
    val rec by Recorder.state.collectAsStateWithLifecycle()
    val recs by app.store.recordings.collectAsStateWithLifecycle()
    val open = recs.firstOrNull { it.id == openId }

    LaunchedEffect(event) {
        val e = event ?: return@LaunchedEffect
        when (e) {
            is RecEvent.Message -> snack.showSnackbar(e.text, withDismissAction = true, duration = SnackbarDuration.Long)
            is RecEvent.Saved -> if (snack.showSnackbar(t("Kayıt saklandı", "Recording saved"), t("Aç", "Open"), duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) openId = e.id
        }
        if (Recorder.event.value === e) Recorder.event.value = null
    }
    // Kayıt başlayınca her zaman kayıt ekranı görünür
    LaunchedEffect(rec.status == Status.IDLE) { if (rec.status != Status.IDLE) { app.player.close(); openId = -1L; page = "ana" } }
    if (micDenied.value) AlertDialog(
        onDismissRequest = { micDenied.value = false },
        title = { Text(t("Mikrofon izni kapalı", "Microphone access is off")) },
        text = { Text(t("Ses kaydedebilmek için ayarlarda İzinler bölümünden mikrofona izin verin.", "To record, allow the microphone under Permissions in the app settings.")) },
        confirmButton = { TextButton({ micDenied.value = false; (ctx as? MainActivity)?.openAppSettings() }) { Text(t("Ayarları aç", "Open settings")) } },
        dismissButton = { TextButton({ micDenied.value = false }) { Text(t("Vazgeç", "Cancel")) } },
    )
    fun back() { if (openId != -1L) { app.player.close(); openId = -1L } else page = "ana" }
    BackHandler(openId != -1L || page != "ana") { back() }

    Scaffold(containerColor = d.bg, snackbarHost = { SnackbarHost(snack) }, contentWindowInsets = WindowInsets(0)) { pad ->
        AnimatedContent(
            if (open != null) "oynat" else page, Modifier.padding(pad),
            transitionSpec = { (fadeIn() + slideInVertically { it / 28 }) togetherWith fadeOut() }, label = "ekran"
        ) { s ->
            when (s) {
                "ana" -> HomeScreen(app, rec, recs, onRecord, { page = it }, { openId = it })
                "kayitlar" -> Column(Modifier.fillMaxSize().safeDrawingPadding()) { Header(t("Kayıtlar", "Recordings"), ::back); LibraryScreen(app, recs) { openId = it } }
                "ayarlar" -> Column(Modifier.fillMaxSize().safeDrawingPadding()) { Header(t("Ayarlar", "Settings"), ::back); SettingsScreen(app, rec.status == Status.IDLE) }
                else -> {
                    // Çıkış geçişi sırasında kayıt null olabilir
                    var last by remember { mutableStateOf(open) }
                    if (open != null) last = open
                    last?.let { PlayerScreen(app, it, ::back) }
                }
            }
        }
    }
}

@Composable
private fun Header(title: String, onBack: () -> Unit, sub: String? = null, end: @Composable () -> Unit = {}) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically
) {
    GlassButton(Icons.AutoMirrored.Rounded.ArrowBack, t("Geri", "Back"), onBack, size = 48.dp)
    Column(Modifier.weight(1f)) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, color = LocalSkin.current.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = LocalSkin.current.muted)
    }
    end()
}

// ---------------------------------------------------------------- Ana ekran ve kayıt

@Composable
fun HomeScreen(app: App, rec: RecState, recs: List<Recording>, onRecord: () -> Unit, go: (String) -> Unit, onOpen: (Long) -> Unit) {
    val d = LocalSkin.current
    val ctx = LocalContext.current
    val mode by app.prefs.mode.collectAsStateWithLifecycle()
    val skip by app.prefs.skipAlways.collectAsStateWithLifecycle()
    val idle = rec.status == Status.IDLE
    val live = rec.status == Status.RECORDING
    val level = if (live && !rec.micTaken) ((rec.levelDb + 52f) / 42f).coerceIn(0f, 1f) else 0f

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > maxHeight
        val free = maxHeight - WindowInsets.safeDrawing.asPaddingValues().let { it.calculateTopPadding() + it.calculateBottomPadding() }
        val shown = emptyList<Recording>() // ana ekran sade: kayıtlar yalnızca Kayıtlar sayfasında

        val controls = @Composable { m: Modifier ->
            Row(m.fillMaxWidth().padding(horizontal = 36.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                if (idle || rec.status == Status.SAVING) {
                    GlassButton(Icons.Rounded.FolderOpen, t("Tüm kayıtlar", "All recordings"), { go("kayitlar") }, enabled = idle)
                    RecordButton(Icons.Rounded.Mic, t("Kayda başla", "Start recording"), onRecord, enabled = idle)
                    GlassButton(Icons.Rounded.Tune, t("Ayarlar", "Settings"), { go("ayarlar") }, enabled = idle)
                } else {
                    Named(t("İşaretle", "Mark")) { GlassButton(Icons.Rounded.Flag, t("İşaretle", "Mark"), { Recorder.send(ctx, "mark") }, size = 64.dp, enabled = live) }
                    RecordButton(
                        if (live) Icons.Rounded.Pause else Icons.Rounded.Mic, if (live) t("Duraklat", "Pause") else t("Devam et", "Resume"),
                        { Recorder.send(ctx, if (live) "pause" else "resume") }, size = 104.dp
                    )
                    Named(t("Bitir", "Finish")) { GlassButton(Icons.Rounded.Check, t("Bitir ve sakla", "Finish and save"), { Recorder.send(ctx, "stop") }, size = 64.dp) }
                }
            }
        }
        val modes = @Composable {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 18.dp), Arrangement.spacedBy(2.dp)) {
                Mode.entries.forEach { m ->
                    Box(
                        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).then(if (m == mode) Modifier.border(1.5.dp, d.accent, RoundedCornerShape(24.dp)) else Modifier)
                            .selectable(m == mode, role = Role.RadioButton) { app.prefs.setMode(m) }.padding(horizontal = 16.dp), Alignment.Center
                    ) { Text(m.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight(if (m == mode) 600 else 500), color = if (m == mode) d.text else d.muted) }
                }
            }
        }
        val status = @Composable {
            val (line, warn) = when {
                rec.status == Status.SAVING -> t("Kayıt saklanıyor…", "Saving…") to false
                rec.status == Status.PAUSED -> t("Duraklatıldı", "Paused") to false
                rec.micTaken -> t("Mikrofonu başka bir uygulama kullanıyor. Boşalınca kayıt sürer.", "Another app is using the microphone. Recording continues when it is free.") to true
                live && rec.clipping -> t("Ses patlıyor, telefonu biraz uzaklaştırın", "Too loud, move the phone back a little") to true
                live && rec.tooQuiet -> t("Ses çok kısık, telefonu yaklaştırın", "Too quiet, move the phone closer") to true
                live && rec.skipping -> t("Sessizlik atlanıyor", "Skipping silence") to false
                else -> t("Ses seviyesi iyi", "Level is good") to false
            }
            val lvl by animateFloatAsState(if (live) ((rec.levelDb + 60f) / 60f).coerceIn(0f, 1f) else 0f, label = "seviye")
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                    Text(line, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = if (warn) d.accent else d.muted)
                    if (live) Text("${rec.levelDb.toInt()} dB", style = Tnum, fontSize = 14.sp, color = d.muted)
                }
                Box(Modifier.padding(top = 9.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(d.line).drawBehind {
                    drawRoundRect(Brush.horizontalGradient(d.ramp), size = size.copy(width = size.width * lvl), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
                })
                if (rec.markers.isNotEmpty()) Text(
                    t("${rec.markers.size} işaret, son: ${formatTime(rec.markers.last().ms)}", "${rec.markers.size} marker(s), last: ${formatTime(rec.markers.last().ms)}"),
                    Modifier.padding(top = 14.dp), style = MaterialTheme.typography.bodyMedium, color = d.text
                )
            }
        }
        val clock = @Composable {
            val txt = formatTime(rec.elapsedMs)
            Clock(txt, if (txt.length > 5) 58.sp else 82.sp, d.text)
        }
        val recTop = @Composable {
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(if (live) d.red else d.muted))
                    Text(if (live) t("Kaydediyor", "Recording") else if (rec.status == Status.PAUSED) t("Duraklatıldı", "Paused") else t("Saklanıyor", "Saving"), Modifier.padding(start = 9.dp), style = MaterialTheme.typography.titleSmall, color = d.text)
                }
                Text(rec.mode.label, style = MaterialTheme.typography.titleSmall, color = d.muted)
            }
        }
        val title = @Composable {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 16.dp)) {
                Text("Voxtape", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall, color = d.text)
                Text(t("Yaklaşık ${remaining(ctx, mode)} saatlik yer var", "Room for about ${remaining(ctx, mode)} hours"), style = MaterialTheme.typography.bodySmall, color = d.muted)
            }
        }
        val info = @Composable {
            Text(
                mode.info + if (skip && !mode.skipSilence) t(". Sessizlik atlanır", ". Skips silence") else "",
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp), style = MaterialTheme.typography.bodySmall, color = d.muted
            )
        }

        if (wide) Row(Modifier.fillMaxSize().safeDrawingPadding(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { if (idle) title() else recTop(); SilkWave(level, Modifier.fillMaxWidth().weight(1f)) }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
                if (idle) { modes(); info() } else { clock(); status() }
                controls(Modifier.padding(vertical = 14.dp))
            }
        } else if (idle) Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
            title()
            SilkWave(level, Modifier.fillMaxWidth().weight(1f).heightIn(min = 90.dp))
            modes(); info()
            Column(
                Modifier.fillMaxWidth().padding(top = 8.dp)
                    .then(if (d.dark) Modifier else Modifier.shadow(22.dp, RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp), ambientColor = d.shade, spotColor = d.shade))
                    .clip(RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp)).background(Brush.verticalGradient(listOf(d.sheetTop, d.sheet)))
                    .drawBehind { drawLine(Brush.horizontalGradient(listOf(Color.Transparent, d.edge, Color.Transparent)), Offset(0f, .5.dp.toPx()), Offset(size.width, .5.dp.toPx()), 1.dp.toPx()) }
                    .navigationBarsPadding().padding(top = 18.dp, bottom = 18.dp)
            ) {
                if (shown.isNotEmpty()) {
                    Text(t("Son kayıtlar", "Recent"), Modifier.padding(horizontal = 24.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = d.text)
                    shown.forEachIndexed { i, r ->
                        Row(Modifier.fillMaxWidth().clickable(onClickLabel = t("Aç", "Open")) { onOpen(r.id) }.padding(horizontal = 24.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(r.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = d.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(preview(r) ?: dateOf(r), Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = d.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(formatTime(r.durationMs), Modifier.padding(start = 14.dp), style = Tnum, fontSize = 15.sp, color = d.text)
                        }
                        if (i < shown.lastIndex) HorizontalDivider(Modifier.padding(horizontal = 24.dp), color = d.line)
                    }
                }
                controls(Modifier.padding(top = 12.dp))
            }
        } else Column(Modifier.fillMaxSize().safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            recTop(); clock()
            SilkWave(level, Modifier.fillMaxWidth().weight(1f))
            Box(Modifier.heightIn(min = 96.dp)) { status() }
            controls(Modifier.padding(top = 20.dp, bottom = 30.dp))
        }
    }
}

private fun preview(r: Recording) = (r.tr ?: r.en)?.lines?.firstOrNull()?.label
private fun dateOf(r: Recording) = SimpleDateFormat(t("d MMMM, HH.mm", "d MMMM, HH:mm"), Lang.locale).format(Date(r.created))
private fun remaining(c: Context, m: Mode) = (c.filesDir.usableSpace / 2 / (m.bitrate / 8) / 3600).coerceAtLeast(0)

@Composable
private fun Named(label: String, button: @Composable () -> Unit) = Column(Modifier.widthIn(min = 72.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Spacer(Modifier.height(26.dp)) // yazının yüksekliği kadar: düğmeler ortadakiyle aynı hizada kalır
    button()
    Text(label, Modifier.padding(top = 6.dp).height(20.dp).clearAndSetSemantics {}, style = MaterialTheme.typography.bodySmall, color = LocalSkin.current.muted)
}

@Composable
private fun Pill(name: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val d = LocalSkin.current
    Box(
        modifier.heightIn(min = 46.dp).clip(RoundedCornerShape(23.dp)).background(if (on) d.on else d.panel).border(1.dp, if (on) Color.Transparent else d.line, RoundedCornerShape(23.dp))
            .selectable(on, role = Role.RadioButton, onClick = onClick).padding(horizontal = 17.dp), Alignment.Center
    ) { Text(name, style = MaterialTheme.typography.labelLarge, color = if (on) d.onText else d.text) }
}

// ---------------------------------------------------------------- Kayıtlar

private const val ALL = "\u0000hepsi"
private const val FAV = "\u0000yildiz"
private const val TRASH = "\u0000cop"

@Composable
fun LibraryScreen(app: App, recs: List<Recording>, onOpen: (Long) -> Unit) {
    val d = LocalSkin.current
    val folders by app.store.folders.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(ALL) }
    var q by rememberSaveable { mutableStateOf("") }
    var newFolder by remember { mutableStateOf(false) }
    var dropFolder by remember { mutableStateOf(false) }
    if (filter !in listOf(ALL, FAV, TRASH) && filter !in folders) filter = ALL
    val needle = q.trim().lowercase(TR)
    val list = recs.filter { r ->
        (if (filter == TRASH) r.trashedAt > 0 else r.trashedAt == 0L && (filter == ALL || (filter == FAV && r.favorite) || r.folder == filter)) &&
            (needle.isEmpty() || r.title.lowercase(TR).contains(needle) || r.markers.any { it.label.lowercase(TR).contains(needle) } ||
                listOfNotNull(r.tr, r.en).any { x -> x.lines.any { it.label.lowercase(TR).contains(needle) } })
    }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            q, { q = it }, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp), singleLine = true,
            placeholder = { Text(t("Ad veya söz ara", "Search names or speech")) }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = { if (q.isNotEmpty()) IconButton({ q = "" }) { Icon(Icons.Rounded.Close, t("Aramayı temizle", "Clear search")) } },
            shape = RoundedCornerShape(14.dp), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        )
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
            Pill(t("Tümü", "All"), filter == ALL) { filter = ALL }
            Pill(t("Yıldızlı", "Starred"), filter == FAV) { filter = FAV }
            folders.forEach { f -> Pill(f, filter == f) { filter = f } }
            Pill(t("+ Klasör", "+ Folder"), false) { newFolder = true }
            Pill(t("Çöp kutusu", "Trash"), filter == TRASH) { filter = TRASH }
        }
        if (filter == TRASH && list.isNotEmpty())
            Text(t("Buradaki kayıtlar 30 gün sonra kalıcı olarak silinir.", "Recordings here are permanently deleted after 30 days."), Modifier.padding(horizontal = 20.dp).padding(bottom = 8.dp), style = MaterialTheme.typography.bodySmall, color = d.muted)
        if (filter in folders) TextButton({ dropFolder = true }, Modifier.padding(horizontal = 8.dp)) { Text(t("Bu klasörü kaldır", "Remove this folder")) }

        if (list.isEmpty()) Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            val (a, b) = when {
                needle.isNotEmpty() -> t("Sonuç yok", "No results") to t("“${q.trim()}” adında bir kayıt ya da işaret bulunamadı.", "No recording or marker matches “${q.trim()}”.")
                filter == TRASH -> t("Çöp kutusu boş", "Trash is empty") to t("Sildiğiniz kayıtlar 30 gün burada bekler.", "Deleted recordings stay here for 30 days.")
                filter == FAV -> t("Yıldızlı kayıt yok", "No starred recordings") to t("Bir kaydın menüsünden yıldız ekleyebilirsiniz.", "Add a star from a recording’s menu.")
                filter != ALL -> t("Klasör boş", "This folder is empty") to t("Kaydın menüsünden “Klasöre taşı” seçeneğini kullanın.", "Use “Move to folder” in a recording’s menu.")
                else -> t("Henüz kayıt yok", "No recordings yet") to t("Kaydet ekranındaki kırmızı düğmeye basın, kaydınız burada görünür.", "Press the red button on the Record screen and your recording appears here.")
            }
            Text(a, style = MaterialTheme.typography.titleLarge, color = d.text)
            Text(b, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, color = d.muted, textAlign = TextAlign.Center)
        } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list, key = { it.id }) { r -> RecordingRow(app, r, folders, Modifier.animateItem()) { onOpen(r.id) } }
        }
    }
    if (newFolder) NameDialog(t("Yeni klasör", "New folder"), "", t("Oluştur", "Create"), { newFolder = false }) { n -> app.scope.launch { app.store.addFolder(n) } }
    if (dropFolder) AlertDialog(
        { dropFolder = false }, title = { Text(t("“$filter” kaldırılsın mı?", "Remove “$filter”?")) }, text = { Text(t("İçindeki kayıtlar silinmez, Tümü bölümünde kalır.", "Its recordings are not deleted. They stay under All.")) },
        confirmButton = { TextButton({ dropFolder = false; val f = filter; filter = ALL; app.scope.launch { app.store.removeFolder(f) } }) { Text(t("Kaldır", "Remove")) } },
        dismissButton = { TextButton({ dropFolder = false }) { Text(t("Vazgeç", "Cancel")) } })
}

@Composable
private fun RecordingRow(app: App, r: Recording, folders: List<String>, modifier: Modifier, onOpen: () -> Unit) {
    val d = LocalSkin.current
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(d.panel)
            .clickable(enabled = r.trashedAt == 0L, onClickLabel = t("Aç", "Open"), onClick = onOpen).padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (r.favorite) Icon(Icons.Rounded.Star, t("Yıldızlı", "Starred"), Modifier.padding(end = 4.dp).size(18.dp), tint = d.accent)
                Text(r.title, style = MaterialTheme.typography.titleMedium, color = d.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            val extra = buildList {
                add(SimpleDateFormat(t("d MMMM, HH.mm", "d MMMM, HH:mm"), Lang.locale).format(Date(r.created)))
                add("%.1f MB".format(Lang.locale, r.size / 1e6))
                if (r.markers.isNotEmpty()) add(t("${r.markers.size} işaret", "${r.markers.size} marker(s)"))
                r.folder?.let(::add)
            }
            preview(r)?.let { Text(it, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = d.text.copy(alpha = .8f), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Text(extra.joinToString("  ·  "), Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = d.muted)
        }
        Text(formatTime(r.durationMs), Modifier.padding(start = 12.dp), style = Tnum, fontSize = 15.sp, color = d.text)
        RecordingMenu(app, r, folders)
    }
}

@Composable
private fun RecordingMenu(app: App, r: Recording, folders: List<String>, onTrashed: () -> Unit = {}) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf("") }
    fun io(f: () -> Unit) { open = false; dialog = ""; app.scope.launch { f() } }
    Box {
        IconButton({ open = true }) { Icon(Icons.Rounded.MoreVert, t("${r.title} için seçenekler", "Options for ${r.title}"), tint = LocalSkin.current.muted) }
        DropdownMenu(open, { open = false }) {
            @Composable fun item(t: String, i: ImageVector, f: () -> Unit) = DropdownMenuItem({ Text(t) }, f, leadingIcon = { Icon(i, null) })
            if (r.trashedAt > 0) {
                item(t("Geri yükle", "Restore"), Icons.Rounded.RestoreFromTrash) { io { app.store.restore(r) } }
                item(t("Kalıcı olarak sil", "Delete permanently"), Icons.Rounded.DeleteForever) { open = false; dialog = "sil" }
            } else {
                item(t("Paylaş", "Share"), Icons.Rounded.Share) { open = false; share(ctx, r) }
                item(t("Adını değiştir", "Rename"), Icons.Rounded.Edit) { open = false; dialog = "ad" }
                item(t("Klasöre taşı", "Move to folder"), Icons.Rounded.Folder) { open = false; dialog = "klasor" }
                item(if (r.favorite) t("Yıldızı kaldır", "Remove star") else t("Yıldız ekle", "Add star"), if (r.favorite) Icons.Rounded.StarOutline else Icons.Rounded.Star) { io { app.store.favorite(r) } }
                item(t("Çöp kutusuna at", "Move to trash"), Icons.Rounded.Delete) { onTrashed(); io { app.store.trash(r) } }
            }
        }
    }
    when (dialog) {
        "ad" -> NameDialog(t("Kaydın adı", "Recording name"), r.title, t("Kaydet", "Save"), { dialog = "" }) { n -> io { app.store.rename(r, n) } }
        "sil" -> AlertDialog(
            { dialog = "" }, title = { Text(t("Kalıcı olarak silinsin mi?", "Delete permanently?")) }, text = { Text(t("“${r.title}” telefondan silinir ve geri getirilemez.", "“${r.title}” will be deleted from the phone and cannot be brought back.")) },
            confirmButton = { TextButton({ io { app.store.deleteForever(r) } }) { Text(t("Sil", "Delete"), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ dialog = "" }) { Text(t("Vazgeç", "Cancel")) } })
        "klasor" -> AlertDialog(
            { dialog = "" }, title = { Text(t("Klasöre taşı", "Move to folder")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (folders.isEmpty()) Text(t("Henüz klasör yok. Kayıtlar ekranındaki “+ Klasör” ile oluşturabilirsiniz.", "No folders yet. Create one with “+ Folder” in the Library."))
                    else (listOf<String?>(null) + folders).forEach { f ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(r.folder == f, role = Role.RadioButton) { io { app.store.move(r, f) } }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(r.folder == f, null); Text(f ?: t("Klasörsüz", "No folder"), Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton({ dialog = "" }) { Text(t("Kapat", "Close")) } })
    }
}

@Composable
fun ShareScreen(r: Recording, lang: String, onBack: () -> Unit) {
    val d = LocalSkin.current
    val c = LocalContext.current
    val clip = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val doc = remember(r, lang, Lang.turkish) { textDoc(r, lang) }
    var kind by rememberSaveable { mutableStateOf(DocKind.PDF) }
    var said by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val page by produceState<android.graphics.Bitmap?>(null, doc) { value = withContext(Dispatchers.IO) { runCatching { firstPage(makeFile(c, doc, DocKind.PDF), 1000) }.getOrNull() } }
    fun go(to: String) {
        if (busy) return
        busy = true; said = null
        scope.launch {
            try {
                val f = if (kind == DocKind.MESAJ) null else withContext(Dispatchers.IO) { makeFile(c, doc, kind) }
                when {
                    to != "kaydet" -> sendDoc(c, doc, kind, f, to)
                    f == null -> { clip.setText(AnnotatedString(messageText(doc, false))); said = t("Metin kopyalandı.", "Text copied.") }
                    else -> { withContext(Dispatchers.IO) { saveDoc(c, f, kind) }; said = t("İndirilenler içindeki Voxtape klasörüne kaydedildi.", "Saved to the Voxtape folder in Downloads.") }
                }
            } catch (e: Exception) { said = t("Belge hazırlanamadı. Telefonda boş yer olduğundan emin olup tekrar deneyin.", "The document could not be created. Check free space and try again.") }
            busy = false
        }
    }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
        Header(t("Metni paylaş", "Share text"), onBack)
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 36.dp, vertical = 8.dp), Alignment.TopCenter) {
            val box = Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)).background(Color.White)
            if (kind == DocKind.MESAJ) Text(messageText(doc, false), box.verticalScroll(rememberScrollState()).padding(18.dp), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF1B2233))
            else Box(box.verticalScroll(rememberScrollState())) {
                page?.let { Image(it.asImageBitmap(), t("Belgenin ilk sayfası", "First page of the document"), Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), Arrangement.spacedBy(8.dp)) {
            Pill("PDF", kind == DocKind.PDF, Modifier.weight(1f)) { kind = DocKind.PDF; said = null }
            Pill("Word", kind == DocKind.WORD, Modifier.weight(1f)) { kind = DocKind.WORD; said = null }
            Pill(t("Mesaj", "Message"), kind == DocKind.MESAJ, Modifier.weight(1f)) { kind = DocKind.MESAJ; said = null }
        }
        Text(
            said ?: when (kind) {
                DocKind.PDF -> t("Her telefonda aynı görünür. WhatsApp ve e-posta için en uygunu.", "Looks the same on every phone. Best for WhatsApp and email.")
                DocKind.WORD -> t("Karşı taraf üzerinde düzeltme yapabilir.", "The other person can edit it.")
                DocKind.MESAJ -> t("Dosya olmadan, doğrudan yazı olarak gider.", "Sent as plain text, without a file.")
            }, Modifier.fillMaxWidth().padding(horizontal = 24.dp).heightIn(min = 40.dp), style = MaterialTheme.typography.bodySmall, color = if (said != null) d.accent else d.muted, textAlign = TextAlign.Center
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)).background(Brush.verticalGradient(listOf(d.sheetTop, d.sheet))).navigationBarsPadding().padding(start = 10.dp, end = 10.dp, bottom = 16.dp),
            Arrangement.SpaceEvenly
        ) {
            Named("WhatsApp") { GlassButton(Icons.AutoMirrored.Rounded.Chat, "WhatsApp", { go("whatsapp") }, size = 60.dp, enabled = !busy) }
            Named(t("E-posta", "Email")) { GlassButton(Icons.Rounded.Mail, t("E-posta", "Email"), { go("posta") }, size = 60.dp, enabled = !busy) }
            Named(t("Diğer", "More")) { GlassButton(Icons.Rounded.Share, t("Diğer", "More"), { go("diger") }, size = 60.dp, enabled = !busy) }
            if (kind == DocKind.MESAJ) Named(t("Kopyala", "Copy")) { GlassButton(Icons.Rounded.ContentCopy, t("Kopyala", "Copy"), { go("kaydet") }, size = 60.dp, enabled = !busy) }
            else Named(t("Kaydet", "Save")) { GlassButton(Icons.Rounded.Download, t("Kaydet", "Save"), { go("kaydet") }, size = 60.dp, enabled = !busy) }
        }
    }
}

private fun share(c: Context, r: Recording) {
    val i = Intent(Intent.ACTION_SEND).setType("audio/mp4").putExtra(Intent.EXTRA_STREAM, Uri.parse(r.uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    c.startActivity(Intent.createChooser(i, r.title))
}

@Composable
private fun NameDialog(title: String, initial: String, ok: String, onClose: () -> Unit, onDone: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    fun done() { if (name.isNotBlank()) { onDone(name); onClose() } }
    AlertDialog(
        onClose, title = { Text(title) },
        text = {
            OutlinedTextField(name, { name = it }, singleLine = true, keyboardActions = KeyboardActions { done() },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done))
        },
        confirmButton = { TextButton(::done, enabled = name.isNotBlank()) { Text(ok) } }, dismissButton = { TextButton(onClose) { Text(t("Vazgeç", "Cancel")) } })
}

// ---------------------------------------------------------------- Oynatıcı ve metin

@Composable
fun PlayerScreen(app: App, r: Recording, onBack: () -> Unit) {
    val d = LocalSkin.current
    val p by app.player.state.collectAsStateWithLifecycle()
    val folders by app.store.folders.collectAsStateWithLifecycle()
    val work by app.transcriber.work.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Marker?>(null) }
    var tab by rememberSaveable(r.id) { mutableStateOf(if (r.tr == null && r.en != null) "en" else if (Lang.turkish || r.tr != null) "tr" else "en") }
    val clip = LocalClipboardManager.current
    LaunchedEffect(r.id) { app.player.open(r) }
    val dur = p.durMs.coerceAtLeast(1)
    val text = if (tab == "isaret") null else r.text(tab)
    var sharing by rememberSaveable(r.id) { mutableStateOf(false) }
    if (sharing && text != null && text.lines.isNotEmpty()) {
        BackHandler { sharing = false }
        ShareScreen(r, tab) { sharing = false }
        return
    }
    fun saveMarks(m: List<Marker>) { app.scope.launch { app.store.setMarkers(r.id, m) } }

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
        Header(r.title, onBack, dateOf(r)) { RecordingMenu(app, r, folders, onTrashed = onBack) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
            Pill("Türkçe", tab == "tr", Modifier.weight(1f)) { tab = "tr" }
            Pill("English", tab == "en", Modifier.weight(1f)) { tab = "en" }
            Pill(t("İşaretler", "Markers"), tab == "isaret", Modifier.weight(1.15f)) { tab = "isaret" }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val w = work?.takeIf { it.id == r.id && it.lang == tab }
            if (tab == "isaret") LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 12.dp, top = 12.dp, bottom = 20.dp)) {
                item { TextButton({ saveMarks(r.markers + Marker(p.posMs, t("İşaret ${r.markers.size + 1}", "Marker ${r.markers.size + 1}"))) }, enabled = !p.error, contentPadding = PaddingValues(0.dp)) { Text(t("${formatTime(p.posMs)} anına işaret koy", "Add marker at ${formatTime(p.posMs)}")) } }
                if (r.markers.isEmpty()) item { Text(t("Önemli anlara işaret koyun, sonra dokunup o ana dönün.", "Mark important moments, then tap to jump back."), style = MaterialTheme.typography.bodyMedium, color = d.muted) }
                items(r.markers) { m ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { app.player.seek(m.ms) }.heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(formatTime(m.ms), Modifier.widthIn(min = 66.dp), style = Tnum, fontSize = 15.sp, color = d.accent)
                        Text(m.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = d.text)
                        IconButton({ editing = m }) { Icon(Icons.Rounded.Edit, t("${m.label} adını değiştir", "Rename ${m.label}"), tint = d.muted) }
                        IconButton({ saveMarks(r.markers - m) }) { Icon(Icons.Rounded.Close, t("${m.label} işaretini kaldır", "Remove ${m.label}"), tint = d.muted) }
                    }
                }
            } else if (text == null || text.lines.isEmpty()) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                Text(
                    if (w?.running == true) t("Yazıya dökülüyor, %${w.percent}", "Transcribing, ${w.percent}%") else if (text?.complete == true) t("Konuşma bulunamadı", "No speech found") else t("Bu kayıt henüz yazıya dökülmedi", "Not transcribed yet"),
                    style = MaterialTheme.typography.titleMedium, color = d.text, textAlign = TextAlign.Center
                )
                Text(
                    w?.message ?: t("Konuşma telefonunuzda yazıya dökülür, ses hiçbir yere gönderilmez. Kayıtta konuşulan dili seçin.", "Speech is turned into text on your phone; the audio is never sent anywhere. Choose the language spoken in the recording."),
                    Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = if (w?.message != null) d.accent else d.muted, textAlign = TextAlign.Center
                )
                if (w?.running == true) OutlinedButton({ app.transcriber.cancel() }, Modifier.padding(top = 18.dp)) { Text(t("Durdur", "Stop")) }
                else Button({ app.transcriber.start(r, tab) }, Modifier.padding(top = 18.dp).heightIn(min = 50.dp), enabled = !p.error) { Text(if (tab == "tr") t("Türkçe metne çevir", "Transcribe in Turkish") else t("İngilizce metne çevir", "Transcribe in English")) }
            } else Column {
                if (w?.running != true) Button({ app.player.pause(); sharing = true }, Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp).heightIn(min = 52.dp)) {
                    Icon(Icons.Rounded.Share, null, Modifier.size(20.dp)); Text(t("Metni paylaş", "Share text"), Modifier.padding(start = 9.dp), fontSize = 16.sp)
                }
                val now = text.lines.indexOfLast { it.ms <= p.posMs + 50 }
                val ls = rememberLazyListState()
                LaunchedEffect(now, p.playing) { if (p.playing && now >= 0) ls.animateScrollToItem(now, -120) }
                LazyColumn(state = ls, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    itemsIndexed(text.lines) { i, l ->
                        val on = i == now && p.posMs > 0
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = t("Buradan dinle", "Play from here")) { app.player.seek(l.ms); app.player.play() }) {
                            Text(formatTime(l.ms), style = Tnum, fontSize = 14.sp, color = if (on) d.accent else d.muted)
                            Text(l.label, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyLarge, fontSize = 17.sp, lineHeight = 27.sp, color = if (on || p.posMs == 0L) d.text else d.muted)
                        }
                    }
                    item {
                        Column(Modifier.padding(top = 4.dp)) {
                            w?.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = d.accent) }
                            if (w?.running == true) Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(t("Yazıya dökülüyor, %${w.percent}", "Transcribing, ${w.percent}%"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = d.muted)
                                TextButton({ app.transcriber.cancel() }) { Text(t("Durdur", "Stop")) }
                            } else Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                                if (!text.complete) Pill(t("Kaldığı yerden sürdür", "Continue"), true) { app.transcriber.start(r, tab) }
                                Pill(t("Metni kopyala", "Copy text"), false) { clip.setText(AnnotatedString(text.lines.joinToString("\n") { it.label })) }
                                if (text.complete) Pill(t("Yeniden çevir", "Transcribe again"), false) { app.transcriber.start(r, tab) }
                            }
                        }
                    }
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().then(if (d.dark) Modifier else Modifier.shadow(20.dp, RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp), ambientColor = d.shade, spotColor = d.shade))
                .clip(RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp)).background(Brush.verticalGradient(listOf(d.sheetTop, d.sheet))).navigationBarsPadding().padding(horizontal = 22.dp, vertical = 20.dp)
        ) {
            if (p.error) Text(t("Bu kaydın dosyası bulunamadı. Dosya başka bir uygulamayla silinmiş veya taşınmış olabilir.", "This recording’s file was not found. Another app may have deleted or moved it."), Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.bodyMedium, color = d.accent)
            SeekWave(r.peaks, p.posMs.toFloat() / dur, r.markers.map { it.ms.toFloat() / dur }, { app.player.seek((it * dur).toLong()) }, Modifier.fillMaxWidth().height(64.dp))
            Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp), Arrangement.SpaceBetween) {
                Text(formatTime(p.posMs), style = Tnum, fontSize = 15.sp, color = d.text)
                Text(formatTime(p.durMs), style = Tnum, fontSize = 15.sp, color = d.muted)
            }
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                var menu by remember { mutableStateOf(false) }
                GlassButton(Icons.Rounded.Replay10, t("10 saniye geri", "Back 10 seconds"), { app.player.seek(p.posMs - 10_000) }, enabled = !p.error)
                Box(
                    Modifier.size(78.dp).clip(CircleShape).background(d.on).clickable(enabled = !p.error, role = Role.Button, onClick = app.player::toggle), Alignment.Center
                ) { Icon(if (p.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (p.playing) t("Duraklat", "Pause") else t("Oynat", "Play"), Modifier.size(36.dp), tint = d.onText) }
                GlassButton(Icons.Rounded.Forward10, t("10 saniye ileri", "Forward 10 seconds"), { app.player.seek(p.posMs + 10_000) }, enabled = !p.error)
                Box {
                    fun name(v: Float) = (if (v % 1f == 0f) "${v.toInt()}" else "$v".replace('.', if (Lang.turkish) ',' else '.')) + "x"
                    Box(Modifier.size(56.dp).clip(CircleShape).background(d.panel).border(1.dp, d.line, CircleShape).clickable(role = Role.Button, onClickLabel = t("Dinleme hızı", "Playback speed")) { menu = true }, Alignment.Center) {
                        Text(name(p.speed), style = MaterialTheme.typography.labelLarge, color = d.text)
                    }
                    DropdownMenu(menu, { menu = false }) { listOf(.75f, 1f, 1.25f, 1.5f, 2f).forEach { v -> DropdownMenuItem({ Text(name(v)) }, { app.player.speed(v); menu = false }) } }
                }
            }
        }
    }
    editing?.let { m -> NameDialog(t("İşaretin adı", "Marker name"), m.label, t("Kaydet", "Save"), { editing = null }) { n -> saveMarks(r.markers.map { if (it === m) m.copy(label = n.trim()) else it }) } }
}

// ---------------------------------------------------------------- Ayarlar

@SuppressLint("BatteryLife")
@Composable
fun SettingsScreen(app: App, idle: Boolean) {
    val d = LocalSkin.current
    val ctx = LocalContext.current
    val theme by app.prefs.theme.collectAsStateWithLifecycle()
    val keep by app.prefs.keepScreen.collectAsStateWithLifecycle()
    val clean by app.prefs.clean.collectAsStateWithLifecycle()
    val skip by app.prefs.skipAlways.collectAsStateWithLifecycle()
    val upd by app.updater.state.collectAsStateWithLifecycle()
    val pm = remember { ctx.getSystemService(PowerManager::class.java) }
    var free by remember { mutableStateOf(pm.isIgnoringBatteryOptimizations(ctx.packageName)) }
    LifecycleResumeEffect(Unit) { free = pm.isIgnoringBatteryOptimizations(ctx.packageName); onPauseOrDispose { } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp), Arrangement.spacedBy(12.dp)) {
        Panel(t("Güncelleme", "Updates")) {
            Text(t("Yüklü sürüm ${BuildConfig.VERSION_NAME}", "Installed version ${BuildConfig.VERSION_NAME}"), style = MaterialTheme.typography.bodyLarge, color = d.text)
            when (val u = upd) {
                is UpdateState.Available -> {
                    Text(t("Yeni sürüm hazır: ${u.version}", "New version available: ${u.version}"), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.titleSmall, color = d.accent)
                    if (u.notes.isNotBlank()) Text(u.notes.trim(), style = MaterialTheme.typography.bodyMedium, color = d.muted)
                    Button({ app.scope.launch { app.updater.download(u) } }, Modifier.padding(top = 8.dp)) { Text(t("İndir", "Download")) }
                }
                is UpdateState.Downloading -> {
                    Text(t("İndiriliyor, %${u.percent}", "Downloading, ${u.percent}%"), style = MaterialTheme.typography.bodyMedium, color = d.muted)
                    LinearProgressIndicator({ u.percent / 100f }, Modifier.fillMaxWidth().padding(top = 8.dp))
                }
                is UpdateState.Ready -> Button({
                    if (ctx.packageManager.canRequestPackageInstalls()) ctx.startActivity(app.updater.installIntent(u.file))
                    else ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")))
                }, Modifier.padding(top = 8.dp), enabled = idle) { Text(if (idle) t("Güncellemeyi kur", "Install update") else t("Kayıt bitince kurulabilir", "Install after recording")) }
                else -> {
                    val msg = when (u) { UpdateState.Checking -> t("Bakılıyor…", "Checking…"); UpdateState.Latest -> t("Yeni bir sürüm yok.", "You have the latest version."); is UpdateState.Failed -> u.text; else -> null }
                    if (msg != null) Text(msg, style = MaterialTheme.typography.bodyMedium, color = d.muted)
                    OutlinedButton({ app.scope.launch { app.updater.check(false) } }, Modifier.padding(top = 8.dp), enabled = u != UpdateState.Checking) { Text(t("Güncelleme ara", "Check for updates")) }
                }
            }
        }
        Panel(t("Kayıt", "Recording")) {
            Toggle(t("Gürültüyü azalt", "Reduce noise"), t("Telefonun kendi gürültü temizliğini kullanır. Sesi metalikleştirebilir.", "Uses the phone’s own noise reduction. It can make voices sound metallic."), clean, app.prefs::setClean)
            Toggle(t("Sessizliği atla", "Skip silence"), t("Her modda sessiz bölümler kaydedilmez. Gece modunda hep açıktır.", "Leaves out silent parts in every mode. Always on in Night mode."), skip, app.prefs::setSkip)
            Toggle(t("Ekranı açık tut", "Keep screen on"), t("Kayıt sürerken ekran kapanmaz, pil daha çok harcanır.", "The screen stays on while recording and uses more battery."), keep, app.prefs::setKeepScreen)
        }
        Panel(t("Arka planda kayıt", "Background recording")) {
            Text(
                if (free) t("Pil kısıtlaması kapalı. Ekran kapalıyken kayıt sürer.", "Battery limits are off. Recording continues with the screen off.")
                else t("Telefon pil tasarrufu için uzun kayıtları durdurabilir. Bu uygulama için kısıtlamayı kaldırın.", "To save battery, the phone may stop long recordings. Lift the limit for this app."),
                style = MaterialTheme.typography.bodyMedium, color = d.muted
            )
            if (!free) Button({
                runCatching { ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))) }
                    .onFailure { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            }, Modifier.padding(top = 8.dp)) { Text(t("Kısıtlamayı kaldır", "Lift the limit")) }
        }
        Panel("Dil / Language") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(true to "Türkçe", false to "English").forEach { (tr, name) ->
                    Box(
                        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(if (Lang.turkish == tr) d.on else d.bg)
                            .selectable(Lang.turkish == tr, role = Role.RadioButton) { app.prefs.setTurkish(tr) }.padding(horizontal = 16.dp), Alignment.Center
                    ) { Text(name, style = MaterialTheme.typography.labelLarge, color = if (Lang.turkish == tr) d.onText else d.text) }
                }
            }
        }
        Panel(t("Görünüm", "Appearance")) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("koyu" to t("Gece mavisi", "Midnight blue"), "acik" to t("İnci beyazı", "Pearl white"), "kirmizi" to t("Siyah ve kırmızı", "Black and red"), "sistem" to t("Telefona uy", "Match phone")).forEach { (k, name) ->
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(if (theme == k) d.on else d.bg)
                            .selectable(theme == k, role = Role.RadioButton) { app.prefs.setTheme(k) }.padding(horizontal = 16.dp), Alignment.Center
                    ) { Text(name, style = MaterialTheme.typography.labelLarge, color = if (theme == k) d.onText else d.text) }
                }
            }
        }
        Panel(t("Kayıtların yeri", "Where recordings are kept")) {
            Text(
                t("Kayıtlar M4A olarak telefonunuzdaki Voxtape klasöründe durur. Uygulamayı silseniz de dosyalar kalır. Ses hiçbir yere gönderilmez; internet yalnızca güncelleme için kullanılır.", "Recordings are kept as M4A files in the Voxtape folder on your phone. They stay even if you remove the app. Your audio is never sent anywhere; the internet is used only for updates."),
                style = MaterialTheme.typography.bodyMedium, color = d.muted
            )
        }
    }
}

@Composable
private fun Panel(title: String, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(LocalSkin.current.panel).padding(16.dp)
) {
    Text(title, Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.titleMedium, color = LocalSkin.current.text)
    content()
}

@Composable
private fun Toggle(t: String, info: String, on: Boolean, set: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = set).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically
) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) {
        Text(t, style = MaterialTheme.typography.bodyLarge, color = LocalSkin.current.text)
        Text(info, style = MaterialTheme.typography.bodySmall, color = LocalSkin.current.muted)
    }
    Switch(on, null)
}
