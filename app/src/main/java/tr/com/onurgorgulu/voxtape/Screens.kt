package tr.com.onurgorgulu.voxtape

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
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
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date

private val TimeStyle = TextStyle(fontFamily = Condensed, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum")

@Composable
fun Root(app: App, micDenied: MutableState<Boolean>, onRecord: () -> Unit, start: String = "kaydet") {
    var tab by rememberSaveable { mutableStateOf(start) }
    var openId by rememberSaveable { mutableLongStateOf(-1L) }
    val d = LocalDeck.current
    val ctx = LocalContext.current
    val snack = remember { SnackbarHostState() }
    val event by Recorder.event.collectAsStateWithLifecycle()
    val rec by Recorder.state.collectAsStateWithLifecycle()
    val recs by app.store.recordings.collectAsStateWithLifecycle()
    val open = recs.firstOrNull { it.id == openId }
    val upd by app.updater.state.collectAsStateWithLifecycle()
    val newVersion = upd is UpdateState.Available || upd is UpdateState.Ready

    LaunchedEffect(event) {
        val e = event ?: return@LaunchedEffect
        when (e) {
            is RecEvent.Message -> snack.showSnackbar(e.text, withDismissAction = true, duration = SnackbarDuration.Long)
            is RecEvent.Saved -> if (snack.showSnackbar(t("Kayıt saklandı", "Recording saved"), t("Aç", "Open"), duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) openId = e.id
        }
        if (Recorder.event.value === e) Recorder.event.value = null
    }
    if (micDenied.value) AlertDialog(
        onDismissRequest = { micDenied.value = false },
        title = { Text(t("Mikrofon izni kapalı", "Microphone access is off")) },
        text = { Text(t("Ses kaydedebilmek için ayarlarda İzinler bölümünden mikrofona izin verin.", "To record, allow the microphone under Permissions in the app settings.")) },
        confirmButton = { TextButton({ micDenied.value = false; (ctx as? MainActivity)?.openAppSettings() }) { Text(t("Ayarları aç", "Open settings")) } },
        dismissButton = { TextButton({ micDenied.value = false }) { Text(t("Vazgeç", "Cancel")) } },
    )

    BackHandler(openId != -1L || tab != "kaydet") { if (openId != -1L) { app.player.close(); openId = -1L } else tab = "kaydet" }

    Scaffold(
        Modifier.background(Brush.verticalGradient(listOf(d.top, d.bottom))),
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            if (open == null) NavigationBar(containerColor = d.panel, tonalElevation = 0.dp) {
                @Composable fun RowScope.item(k: String, name: String, i: ImageVector) = NavigationBarItem(
                    tab == k, { tab = k },
                    { BadgedBox({ if (k == "ayarlar" && newVersion) Badge(containerColor = d.amber) }) { Icon(i, if (k == "ayarlar" && newVersion) t("Yeni sürüm var", "New version available") else null) } }, label = { Text(name) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = d.amber, selectedTextColor = d.text, indicatorColor = d.well, unselectedIconColor = d.muted, unselectedTextColor = d.muted
                    )
                )
                item("kaydet", t("Kaydet", "Record"), Icons.Rounded.Mic)
                item("kayitlar", t("Kayıtlar", "Library"), Icons.Rounded.LibraryMusic)
                item("ayarlar", t("Ayarlar", "Settings"), Icons.Rounded.Tune)
            }
        }
    ) { pad ->
        AnimatedContent(
            if (open != null) "oynat" else tab, Modifier.padding(pad).consumeWindowInsets(pad),
            transitionSpec = { (fadeIn() + slideInVertically { it / 24 }) togetherWith fadeOut() }, label = "ekran"
        ) { s ->
            when (s) {
                "kaydet" -> RecordScreen(app, rec, onRecord)
                "kayitlar" -> LibraryScreen(app, recs) { openId = it }
                "ayarlar" -> SettingsScreen(app, rec.status == Status.IDLE)
                else -> {
                    // Çıkış geçişi sırasında kayıt null olabilir
                    var last by remember { mutableStateOf(open) }
                    if (open != null) last = open
                    last?.let { PlayerScreen(app, it, rec.status != Status.IDLE) { app.player.close(); openId = -1L } }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Kaydet

@Composable
fun RecordScreen(app: App, rec: RecState, onRecord: () -> Unit) {
    val d = LocalDeck.current
    val ctx = LocalContext.current
    val mode by app.prefs.mode.collectAsStateWithLifecycle()
    val skip by app.prefs.skipAlways.collectAsStateWithLifecycle()
    val idle = rec.status == Status.IDLE
    val live = rec.status == Status.RECORDING
    val win = LocalWindowInfo.current.containerSize
    val wide = win.width > win.height

    val meter = @Composable { m: Modifier -> VuMeter(if (live) rec.levelDb else SILENT_DB, rec.clipping && live, live, m) }
    val readout = @Composable {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(formatTime(rec.elapsedMs), style = TimeStyle, fontSize = 76.sp, lineHeight = 80.sp, color = if (idle) d.muted else d.text)
            val (line, warn) = when {
                rec.status == Status.SAVING -> t("Kayıt saklanıyor…", "Saving…") to false
                rec.status == Status.PAUSED -> t("Duraklatıldı", "Paused") to false
                rec.micTaken -> t("Mikrofonu başka bir uygulama kullanıyor. Boşalınca kayıt sürer.", "Another app is using the microphone. Recording continues when it is free.") to true
                live && rec.clipping -> t("Ses patlıyor, telefonu biraz uzaklaştırın", "Too loud, move the phone back a little") to true
                live && rec.tooQuiet -> t("Ses çok kısık, telefonu yaklaştırın", "Too quiet, move the phone closer") to true
                live && rec.skipping -> t("Sessizlik atlanıyor", "Skipping silence") to false
                live -> t("${rec.mode.label} kaydı sürüyor", "Recording: ${rec.mode.label}") to false
                else -> t("Yaklaşık ${remaining(ctx, mode)} saatlik yer var", "Room for about ${remaining(ctx, mode)} hours") to false
            }
            Text(line, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyMedium, color = if (warn) d.amber else d.muted, textAlign = TextAlign.Center, minLines = 1)
        }
    }
    val lower = @Composable {
        if (idle) Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Mode.entries.forEach { m -> Pill(m.label, m == mode) { app.prefs.setMode(m) } }
            }
            Text(
                mode.info + if (skip && !mode.skipSilence) t(". Sessizlik atlanır", ". Skips silence") else "",
                Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyMedium, color = d.muted, textAlign = TextAlign.Center
            )
        } else LiveWave(rec.wave, live, rec.markers, rec.elapsedMs, Modifier.fillMaxWidth().height(104.dp))
    }
    val controls = @Composable {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
            if (idle || rec.status == Status.SAVING) DeckButton(Icons.Rounded.Mic, t("Kayda başla", "Start recording"), onRecord, size = 128.dp, red = true, enabled = idle)
            else {
                Labeled(t("İşaretle", "Mark")) { DeckButton(Icons.Rounded.Flag, t("İşaretle", "Mark"), { Recorder.send(ctx, "mark") }, enabled = live) }
                Labeled(if (live) t("Duraklat", "Pause") else t("Devam et", "Resume")) {
                    DeckButton(
                        if (live) Icons.Rounded.Pause else Icons.Rounded.Mic, if (live) t("Duraklat", "Pause") else t("Devam et", "Resume"),
                        { Recorder.send(ctx, if (live) "pause" else "resume") }, size = 104.dp, red = true
                    )
                }
                Labeled(t("Bitir", "Finish")) { DeckButton(Icons.Rounded.Stop, t("Bitir ve sakla", "Finish and save"), { Recorder.send(ctx, "stop") }) }
            }
        }
    }

    if (wide) Row(Modifier.fillMaxSize().padding(20.dp), Arrangement.spacedBy(24.dp), Alignment.CenterVertically) {
        meter(Modifier.weight(1f).fillMaxHeight().heightIn(max = 260.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) { readout(); lower(); controls() }
    } else BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = maxHeight).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
            Arrangement.SpaceBetween
        ) {
            meter(Modifier.fillMaxWidth().aspectRatio(1.72f))
            readout(); lower(); controls()
        }
    }
}

private fun remaining(c: Context, m: Mode) = (c.filesDir.usableSpace / 2 / (m.bitrate / 8) / 3600).coerceAtLeast(0)

@Composable
private fun Labeled(t: String, content: @Composable () -> Unit) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    content()
    Text(t, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, color = LocalDeck.current.muted)
}

@Composable
private fun Pill(t: String, on: Boolean, onClick: () -> Unit) {
    val d = LocalDeck.current
    Box(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
            .background(if (on) d.amber else d.panel)
            .selectable(on, role = Role.RadioButton, onClick = onClick).padding(horizontal = 16.dp),
        Alignment.Center
    ) { Text(t, style = MaterialTheme.typography.labelLarge, color = if (on) MaterialTheme.colorScheme.onPrimary else d.text) }
}

// ---------------------------------------------------------------- Kayıtlar

private const val ALL = "\u0000hepsi"
private const val FAV = "\u0000yildiz"
private const val TRASH = "\u0000cop"

@Composable
fun LibraryScreen(app: App, recs: List<Recording>, onOpen: (Long) -> Unit) {
    val d = LocalDeck.current
    val folders by app.store.folders.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(ALL) }
    var q by rememberSaveable { mutableStateOf("") }
    var newFolder by remember { mutableStateOf(false) }
    var dropFolder by remember { mutableStateOf(false) }
    if (filter !in listOf(ALL, FAV, TRASH) && filter !in folders) filter = ALL
    val needle = q.trim().lowercase(TR)
    val list = recs.filter { r ->
        (if (filter == TRASH) r.trashedAt > 0 else r.trashedAt == 0L && (filter == ALL || (filter == FAV && r.favorite) || r.folder == filter)) &&
            (needle.isEmpty() || r.title.lowercase(TR).contains(needle) || r.markers.any { it.label.lowercase(TR).contains(needle) })
    }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            q, { q = it }, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp), singleLine = true,
            placeholder = { Text(t("Kayıt veya işaret ara", "Search recordings or markers")) }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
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
    val d = LocalDeck.current
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(d.panel)
            .clickable(enabled = r.trashedAt == 0L, onClickLabel = t("Aç", "Open"), onClick = onOpen).padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (r.favorite) Icon(Icons.Rounded.Star, t("Yıldızlı", "Starred"), Modifier.padding(end = 4.dp).size(18.dp), tint = d.amber)
                Text(r.title, style = MaterialTheme.typography.titleMedium, color = d.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            val extra = buildList {
                add(SimpleDateFormat(t("d MMMM, HH.mm", "d MMMM, HH:mm"), Lang.locale).format(Date(r.created)))
                add("%.1f MB".format(Lang.locale, r.size / 1e6))
                if (r.markers.isNotEmpty()) add(t("${r.markers.size} işaret", "${r.markers.size} marker(s)"))
                r.folder?.let(::add)
            }
            Text(extra.joinToString("  ·  "), Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = d.muted)
        }
        Text(formatTime(r.durationMs), Modifier.padding(start = 12.dp), style = TimeStyle, fontSize = 21.sp, color = d.text)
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
        IconButton({ open = true }) { Icon(Icons.Rounded.MoreVert, t("${r.title} için seçenekler", "Options for ${r.title}"), tint = LocalDeck.current.muted) }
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

// ---------------------------------------------------------------- Oynatıcı

@Composable
fun PlayerScreen(app: App, r: Recording, recording: Boolean, onBack: () -> Unit) {
    val d = LocalDeck.current
    val p by app.player.state.collectAsStateWithLifecycle()
    val folders by app.store.folders.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Marker?>(null) }
    LaunchedEffect(r.id) { app.player.open(r) }
    val dur = p.durMs.coerceAtLeast(1)
    fun saveMarks(m: List<Marker>) { app.scope.launch { app.store.setMarkers(r.id, m) } }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, t("Geri", "Back"), tint = d.text) }
            Text(r.title, Modifier.weight(1f).padding(horizontal = 4.dp), style = MaterialTheme.typography.titleLarge, color = d.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            RecordingMenu(app, r, folders, onTrashed = onBack)
        }
        SeekWave(r.peaks, p.posMs.toFloat() / dur, r.markers.map { it.ms.toFloat() / dur }, { app.player.seek((it * dur).toLong()) }, Modifier.fillMaxWidth().height(150.dp))
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.SpaceBetween, Alignment.Bottom) {
            Text(formatTime(p.posMs), style = TimeStyle, fontSize = 44.sp, color = d.text)
            Text(formatTime(p.durMs), Modifier.padding(bottom = 6.dp), style = TimeStyle, fontSize = 22.sp, color = d.muted)
        }
        val note = when {
            p.error -> t("Bu kaydın dosyası bulunamadı. Dosya başka bir uygulamayla silinmiş veya taşınmış olabilir.", "This recording’s file was not found. Another app may have deleted or moved it.")
            recording -> t("Kayıt sürerken dinleme kapalıdır.", "Playback is off while recording.")
            else -> null
        }
        if (note != null) Text(note, Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodyMedium, color = d.amber)
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
            DeckButton(Icons.Rounded.Replay10, t("10 saniye geri", "Back 10 seconds"), { app.player.seek(p.posMs - 10_000) }, enabled = !p.error)
            DeckButton(if (p.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (p.playing) t("Duraklat", "Pause") else t("Oynat", "Play"), app.player::toggle, size = 100.dp, enabled = !p.error && !recording)
            DeckButton(Icons.Rounded.Forward10, t("10 saniye ileri", "Forward 10 seconds"), { app.player.seek(p.posMs + 10_000) }, enabled = !p.error)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            listOf(.75f, 1f, 1.25f, 1.5f, 2f).forEach { v -> Pill((if (v % 1f == 0f) "${v.toInt()}" else "$v".replace('.', if (Lang.turkish) ',' else '.')) + "x", p.speed == v) { app.player.speed(v) } }
        }
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(t("İşaretler", "Markers"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = d.text)
            TextButton({ saveMarks(r.markers + Marker(p.posMs, t("İşaret ${r.markers.size + 1}", "Marker ${r.markers.size + 1}"))) }, enabled = !p.error) { Text(t("Buraya işaret koy", "Add marker here")) }
        }
        if (r.markers.isEmpty()) Text(t("Önemli anlara işaret koyun, sonra dokunup o ana dönün.", "Mark important moments, then tap to jump back."), style = MaterialTheme.typography.bodyMedium, color = d.muted)
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            items(r.markers) { m ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { app.player.seek(m.ms) }.heightIn(min = 52.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(formatTime(m.ms), Modifier.width(72.dp), style = TimeStyle, fontSize = 20.sp, color = d.amber)
                    Text(m.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = d.text)
                    IconButton({ editing = m }) { Icon(Icons.Rounded.Edit, t("${m.label} adını değiştir", "Rename ${m.label}"), tint = d.muted) }
                    IconButton({ saveMarks(r.markers - m) }) { Icon(Icons.Rounded.Close, t("${m.label} işaretini kaldır", "Remove ${m.label}"), tint = d.muted) }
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
    val d = LocalDeck.current
    val ctx = LocalContext.current
    val theme by app.prefs.theme.collectAsStateWithLifecycle()
    val keep by app.prefs.keepScreen.collectAsStateWithLifecycle()
    val skip by app.prefs.skipAlways.collectAsStateWithLifecycle()
    val upd by app.updater.state.collectAsStateWithLifecycle()
    val pm = remember { ctx.getSystemService(PowerManager::class.java) }
    var free by remember { mutableStateOf(pm.isIgnoringBatteryOptimizations(ctx.packageName)) }
    LifecycleResumeEffect(Unit) { free = pm.isIgnoringBatteryOptimizations(ctx.packageName); onPauseOrDispose { } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Panel(t("Güncelleme", "Updates")) {
            Text(t("Yüklü sürüm ${BuildConfig.VERSION_NAME}", "Installed version ${BuildConfig.VERSION_NAME}"), style = MaterialTheme.typography.bodyLarge, color = d.text)
            when (val u = upd) {
                is UpdateState.Available -> {
                    Text(t("Yeni sürüm hazır: ${u.version}", "New version available: ${u.version}"), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.titleSmall, color = d.amber)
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
                        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(if (Lang.turkish == tr) d.amber else d.well)
                            .selectable(Lang.turkish == tr, role = Role.RadioButton) { app.prefs.setTurkish(tr) }.padding(horizontal = 16.dp), Alignment.Center
                    ) { Text(name, style = MaterialTheme.typography.labelLarge, color = if (Lang.turkish == tr) MaterialTheme.colorScheme.onPrimary else d.text) }
                }
            }
        }
        Panel(t("Görünüm", "Appearance")) {
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                listOf("koyu" to t("Grafit", "Graphite"), "acik" to t("Alüminyum", "Aluminium"), "sistem" to t("Telefona uy", "Match phone")).forEach { (k, name) ->
                    Box(
                        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(if (theme == k) d.amber else d.well)
                            .selectable(theme == k, role = Role.RadioButton) { app.prefs.setTheme(k) }.padding(horizontal = 16.dp), Alignment.Center
                    ) { Text(name, style = MaterialTheme.typography.labelLarge, color = if (theme == k) MaterialTheme.colorScheme.onPrimary else d.text) }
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
    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(LocalDeck.current.panel).padding(16.dp)
) {
    Text(title, Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.titleMedium, color = LocalDeck.current.text)
    content()
}

@Composable
private fun Toggle(t: String, info: String, on: Boolean, set: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = set).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically
) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) {
        Text(t, style = MaterialTheme.typography.bodyLarge, color = LocalDeck.current.text)
        Text(info, style = MaterialTheme.typography.bodySmall, color = LocalDeck.current.muted)
    }
    Switch(on, null)
}
