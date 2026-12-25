package com.ian.miuflac

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.ensureActive
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

val STAGES = listOf("Decode ke float 32-bit", "Atur gain", "Bersihkan sub-bass", "Perbaikan Mid/Side",
    "EQ subtraktif", "Pertegas transien", "Harmonik (4x oversampling)", "Normalisasi loudness",
    "Limiter -1 dBTP", "Ekspor")

class Item(val uri: Uri, val name: String, val link: String? = null) { // link: where it was downloaded from
    var status by mutableStateOf("Menunggu")
    var before by mutableStateOf<Stats?>(null)
    var after by mutableStateOf<Stats?>(null)
    var output by mutableStateOf<Uri?>(null)
}

class Converter(app: Application) : AndroidViewModel(app) {
    companion object {
        // one per process, so conversion survives the activity being closed
        private var instance: Converter? = null
        fun get(app: Application) = instance ?: Converter(app).also { instance = it }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val queue = mutableStateListOf<Item>()
    init { queue.addAll(Store.load(app)) }
    private fun save() = Store.save(getApplication(), queue)
    var settings by mutableStateOf(Settings.load(app)); private set
    var skipped by mutableStateOf(emptySet<Int>()); private set // stages not run with these settings
    var stage by mutableStateOf(0); private set      // index into STAGES
    var fraction by mutableStateOf(0f); private set  // -1 = unknown
    var current by mutableStateOf(0); private set    // 1-based file number, 0 = not started
    var busy by mutableStateOf(false); private set
    var failed by mutableStateOf(false); private set
    var summary by mutableStateOf(""); private set

    private var folderMissing = false
    @Volatile private var stopRequested = false
    fun stop() { stopRequested = true }
    fun remove(item: Item) { if (!busy) { queue.remove(item); current = 0; summary = ""; save() } }

    fun clearQueue() { if (!busy) { queue.clear(); current = 0; summary = ""; save() } }

    fun update(new: Settings) {
        settings = new
        new.save(getApplication())
    }

    fun setFolder(tree: Uri) {
        // keep access after the app restarts
        runCatching {
            getApplication<Application>().contentResolver.takePersistableUriPermission(
                tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        update(settings.copy(folder = tree))
    }

    fun folderName(): String? = settings.folder?.let {
        DocumentsContract.getTreeDocumentId(it).substringAfter(':').ifEmpty { "Penyimpanan utama" }
    }

    var importing by mutableStateOf<String?>(null); private set
    private val importLock = Mutex()
    private val downloads = SupervisorJob()
    fun cancelDownloads() { downloads.cancelChildren() }
    private var pending by mutableStateOf(0) // downloads running or waiting their turn
    /** True while the process must be kept alive. */
    val working get() = busy || pending > 0

    private class Source(val link: String?, val fetch: ((Float) -> Unit) -> java.io.File)
    private class Batch(val sources: List<Source>, val skipped: Int = 0)

    fun importLink(text: String) {
        val url = Importer.link(text)
        if (url == null) { if (!busy) summary = "Tidak ada link di teks itu"; return }
        fun one(link: String) = Source(Importer.key(link)) { Importer.fromLink(getApplication(), link, it) }
        download {
            if (!Importer.isPlaylist(url)) Batch(listOf(one(url)))
            else Importer.playlist(url).let { (videos, skipped) -> Batch(videos.map(::one), skipped) }
        }
    }

    fun importFile(uri: Uri) = download { Batch(listOf(Source(null) { p -> Importer.fromUri(getApplication(), uri, p) })) }

    private fun download(prepare: () -> Batch) {
        pending++
        // without a foreground service the phone kills the app as soon as it is left
        runCatching {
            getApplication<Application>().startForegroundService(
                Intent(getApplication(), ConvertService::class.java))
        }
        scope.launch(Dispatchers.Main + downloads) {
            importLock.withLock { // one at a time, so pruning never hits a running download
                if (!busy) summary = ""
                importing = "Menyiapkan unduhan…"
                var ok = 0
                try {
                    History.load(getApplication())
                    val keep = (queue.map { it.uri } + History.list.map { it.source }).toSet()
                    val batch = withContext(Dispatchers.IO) {
                        Importer.prune(getApplication(), keep)
                        prepare()
                    }
                    val total = batch.sources.size
                    var had = 0
                    var skipped = batch.skipped
                    var errors = 0
                    var streak = 0
                    var reason = ""
                    for ((i, source) in batch.sources.withIndex()) {
                        val link = source.link
                        if (link != null && (queue.any { it.link == link } ||
                                Store.result(getApplication(), link, settings) != null)) {
                            had++
                            continue
                        }
                        val label = if (total > 1) "Mengunduh ${i + 1}/$total" else "Mengunduh"
                        importing = "$label…"
                        try {
                            var last = -1
                            val file = withContext(Dispatchers.IO) {
                                source.fetch { f ->
                                    ensureActive() // lets "cancel" stop a running download
                                    val percent = (f * 100).toInt()
                                    if (f >= 0 && percent != last) { last = percent; importing = "$label: $percent%" }
                                }
                            }
                            // while converting, only append: the running loop picks it up
                            if (!busy) {
                                if (ok == 0) { queue.removeAll { it.status == "Selesai" }; current = 0; failed = false }
                                summary = ""
                            }
                            queue.add(Item(Uri.fromFile(file), file.name, link))
                            save()
                            ok++; streak = 0
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: ContentNotAvailableException) {
                            if (total == 1) throw e
                            skipped++ // private, members only, paid, deleted or blocked
                        } catch (e: Exception) {
                            // being blocked by YouTube would fail every remaining video too
                            // a captcha block or a dead connection would fail every remaining video too;
                            // anything else (HTTP 403, odd video) only skips this one
                            val offline = e is java.net.UnknownHostException || e is java.net.ConnectException ||
                                e is java.net.SocketTimeoutException
                            streak = if (offline) streak + 1 else 0
                            if (total == 1 || e is ReCaptchaException || e is SignInConfirmNotBotException ||
                                streak >= 5) throw e
                            errors++; reason = e.message.orEmpty()
                        }
                    }
                    if (total != 1 || skipped > 0 || had > 0) tell("$ok diunduh" +
                        (if (had > 0) ", $had sudah pernah diunduh dilewati" else "") +
                        (if (skipped > 0) ", $skipped private/member/tidak tersedia dilewati" else "") +
                        (if (errors > 0) ", $errors gagal: $reason" else ""))
                } catch (e: CancellationException) {
                    if (!busy) summary = "Unduhan dibatalkan. $ok tersimpan di antrean"
                    throw e
                } catch (e: Throwable) {
                    tell((if (ok > 0) "$ok diunduh, lalu berhenti: " else "Gagal mengunduh: ") + e.message)
                } finally { importing = null }
            }
        }.invokeOnCompletion { pending-- }
    }

    /** The status line shows conversion stages while busy, so use a toast then. */
    private fun tell(text: String) {
        if (busy) android.widget.Toast.makeText(getApplication<Application>(), text, android.widget.Toast.LENGTH_LONG).show()
        else summary = text
    }

    fun pick(uris: List<Uri>) {
        if (uris.isEmpty()) return
        queue.removeAll { it.status == "Selesai" }; summary = ""; current = 0; failed = false
        for (uri in uris.distinct().filter { u -> queue.none { it.uri == u } }) {
            var name = "audio"
            getApplication<Application>().contentResolver.query(uri, null, null, null, null)?.use {
                if (it.moveToFirst()) name = it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
            }
            // the permission must outlive the app, or a restored list cannot be read
            runCatching {
                getApplication<Application>().contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            queue.add(Item(uri, name))
        }
        save()
    }

    fun convertAll() {
        if (busy || queue.isEmpty()) return
        busy = true; summary = ""; stopRequested = false; current = 0; stage = 0
        val options = settings
        val tree = options.folder
        folderMissing = false
        skipped = when {
            options.preset == Preset.ORIGINAL -> (1..8).toSet()
            options.loudness == Loudness.OFF -> setOf(7)
            else -> emptySet()
        }
        // resume: skip finished files, unless all are finished (user wants to redo them)
        val redo = queue.all { it.status == "Selesai" }
        queue.filter { redo || it.status != "Selesai" }
            .forEach { it.status = "Menunggu"; it.before = null; it.after = null; it.output = null }
        save()
        Player.stop()
        getApplication<Application>().startForegroundService(
            Intent(getApplication(), ConvertService::class.java))
        scope.launch {
            var ok = 0
            var i = 0
            // the queue can grow while converting, so walk it by index
            while (true) {
                // checked on the main thread, where items are added, so a late one is not missed
                val item = withContext(Dispatchers.Main) {
                    queue.getOrNull(i)?.takeUnless { stopRequested }.also {
                        if (it == null) {
                            summary = (if (stopRequested) "Dihentikan. " else "") + "$ok dari ${queue.size} berhasil" +
                                (if (folderMissing) ". Folder pilihan tidak ada, disimpan di ${Output.DEFAULT}" else "")
                            busy = false
                        }
                    }
                } ?: break
                current = ++i
                if (item.status == "Selesai") { ok++; continue }
                // converted before with the same format and preset: keep that result
                val earlier = if (redo) null
                    else Store.result(getApplication(), item.link ?: item.uri.toString(), options)
                if (earlier != null) {
                    item.output = earlier; item.status = "Selesai"; ok++
                } else {
                    item.status = "Dikerjakan"
                    if (convert(item, tree, options)) ok++
                }
                withContext(Dispatchers.Main) { save() }
            }
        }
    }

    private fun report(s: Int, f: Float) {
        // cancel at the next progress step; a finished file is kept
        if (stopRequested && s < STAGES.size) throw CancellationException()
        // avoid recomposing for changes smaller than 1%
        if (s != stage || f < 0 || f >= 1f || abs(f - fraction) >= 0.01f) { stage = s; fraction = f }
    }

    private fun convert(item: Item, tree: Uri?, options: Settings): Boolean {
        val resolver = getApplication<Application>().contentResolver
        var target: Uri? = null
        failed = false
        return try {
            report(0, 0f)
            val format = options.format
            val source = Decoder.decode(getApplication(), item.uri) { report(0, it) }
            val resampled = Encoder.resample(source, format.rate(source.rate))
            val audio = if (format != OutFormat.AMR || resampled.ch.size == 1) resampled else Audio(resampled.rate,
                arrayOf(FloatArray(resampled.ch[0].size) { (resampled.ch[0][it] + resampled.ch[1][it]) / 2 }))
            item.before = Analysis.of(audio)
            Dsp.process(audio, options.preset.amount, options.loudness.lufs, options.loudness == Loudness.SOURCE,
                if (format.lossy) -1.5 else -1.0) { // lossy codecs overshoot, leave more room
                 s, f -> report(s, f) }
            item.after = Analysis.of(audio)
            report(9, 0f)
            val tags = readTags(getApplication(), item.uri)
            val folder = tree?.takeIf { Output.usable(getApplication(), it) }
            if (tree != null && folder == null) folderMissing = true
            target = Output.create(getApplication(), folder, options.naming.name(item.name.substringBeforeLast('.'), tags) + "." + format.ext, format.mime)
            resolver.openOutputStream(target!!, "wt")!!.buffered().use { out ->
                when {
                    format == OutFormat.FLAC -> Flac.write(audio, out, tags.takeIf { options.copyTags }, options.depth.bits) { report(9, it) }
                    format == OutFormat.WAV -> Encoder.wav(audio, out, options.depth.bits) { report(9, it) }
                    format == OutFormat.AIFF -> Encoder.aiff(audio, out, options.depth.bits) { report(9, it) }
                    format == OutFormat.MP3 -> Encoder.mp3(audio, out, options.bitrate.kbps) { report(9, it) }
                    else -> {
                        val temp = java.io.File.createTempFile("enc", null, getApplication<Application>().cacheDir)
                        try {
                            Encoder.lossy(audio, format, options.bitrate.kbps, temp) { report(9, it) }
                            temp.inputStream().use { it.copyTo(out) }
                        } finally { temp.delete() }
                    }
                }
            }
            Output.publish(getApplication(), target!!)
            report(STAGES.size, 1f)
            item.output = target
            History.add(getApplication(), Entry(System.currentTimeMillis(), item.name, item.uri, target!!,
                "${options.preset.label}, ${format.label}", item.before!!, item.after!!))
            item.status = "Selesai"
            Store.finished(getApplication(), item.link ?: item.uri.toString(), options, target!!)
            true
        } catch (e: Throwable) {
            target?.let { Output.delete(getApplication(), it) }
            item.after = null
            item.status = if (e is CancellationException) "Dibatalkan" else "Gagal: ${e.message}"
            failed = e !is CancellationException
            false
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) Player.stop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    /** Handles "Share" from other apps. */
    private fun receive(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND) return
        // reopening from recents must not download again
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val vm = Converter.get(application)
        @Suppress("DEPRECATION")
        val stream = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        if (stream != null) vm.importFile(stream)
        else intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.let { vm.importLink(it.toString()) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) receive(intent)
        // free the space used by the model of older versions
        java.io.File(filesDir, "apollo.onnx").delete()
        setContent {
            val vm = Converter.get(application)
            History.load(application)
            val dark = when (vm.settings.theme) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            // status bar icons follow the chosen theme, matching the tinted app bar
            DisposableEffect(dark) {
                val bar = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = bar, navigationBarStyle = bar)
                onDispose {}
            }
            val ctx = LocalContext.current
            val violet = androidx.compose.ui.graphics.Color(0xFF8B3DFF)
            fun c(v: Long) = androidx.compose.ui.graphics.Color(v)
            val colors = if (dark) darkColorScheme(primary = violet, onPrimary = c(0xFFFFFFFF),
                background = c(0xFF140F1F), surface = c(0xFF140F1F), surfaceVariant = c(0xFF2A2040),
                surfaceContainerLowest = c(0xFF100C19), surfaceContainerLow = c(0xFF1A1428),
                surfaceContainer = c(0xFF1E172E), surfaceContainerHigh = c(0xFF241C37),
                surfaceContainerHighest = c(0xFF2A2040))
            else lightColorScheme(primary = violet, background = c(0xFFF8F4FF), surface = c(0xFFF8F4FF),
                surfaceVariant = c(0xFFE9DFFA),
                surfaceContainerLowest = c(0xFFFFFFFF), surfaceContainerLow = c(0xFFF4EEFF),
                surfaceContainer = c(0xFFF1EAFD), surfaceContainerHigh = c(0xFFEDE4FC),
                surfaceContainerHighest = c(0xFFE9DFFA))
            MaterialTheme(colorScheme = colors) {
                // no ripple anywhere in the app
                @OptIn(ExperimentalMaterial3Api::class)
                CompositionLocalProvider(LocalRippleConfiguration provides null) { Screen(vm) }
            }
        }
    }
}

/** Asks once to be left out of battery optimization, so long jobs are not stopped. */
private fun askUnrestricted(ctx: android.content.Context) {
    val power = ctx.getSystemService(android.os.PowerManager::class.java)
    val prefs = ctx.getSharedPreferences("battery", android.content.Context.MODE_PRIVATE)
    if (power.isIgnoringBatteryOptimizations(ctx.packageName) || prefs.getBoolean("asked", false)) return
    prefs.edit().putBoolean("asked", true).apply()
    runCatching {
        ctx.startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${ctx.packageName}")))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Screen(vm: Converter) {
    val notify = rememberLauncherForActivityResult(RequestPermission()) {}
    val open = rememberLauncherForActivityResult(OpenMultipleDocuments()) { vm.pick(it) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    val folder = rememberLauncherForActivityResult(OpenDocumentTree()) {
        if (it != null) vm.setFolder(it)
    }
    val storage = rememberLauncherForActivityResult(RequestPermission()) { granted -> if (granted) vm.convertAll() }
    BackHandler(showSettings) { showSettings = false }
    val context = LocalContext.current
    LaunchedEffect(vm.working) { if (vm.working) askUnrestricted(context) }
    val colors = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    Scaffold { pad ->
        androidx.compose.animation.Crossfade(showSettings, label = "screen") { inSettings ->
        if (inSettings) Column(Modifier.padding(pad)) {
            TextButton(onClick = { showSettings = false }) { Text("‹ Kembali") }
            SettingsContent(vm.settings, vm.folderName(), vm::update,
                onPickFolder = { folder.launch(null) }, modifier = Modifier)
        }
        else ConvertScreen(vm,
            onAdd = { open.launch(arrayOf("audio/*")) },
            onSettings = { showSettings = true },
            onStart = {
                if (Build.VERSION.SDK_INT >= 33 &&
                    ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    notify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                // Android 9 and older need storage permission for the default folder
                if (Build.VERSION.SDK_INT < 29 &&
                    ctx.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
                    storage.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                else vm.convertAll()
            },
            modifier = Modifier.padding(pad))
        }
    }
}
