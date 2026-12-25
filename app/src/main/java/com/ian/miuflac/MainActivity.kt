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

val STAGES = listOf("Decode ke float 32-bit", "Atur gain", "Bersihkan sub-bass", "Perbaikan Mid/Side",
    "EQ subtraktif", "Pertegas transien", "Harmonik (4x oversampling)", "Normalisasi loudness",
    "Limiter -1 dBTP", "Ekspor FLAC 24-bit")

class Item(val uri: Uri, val name: String) {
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
    var settings by mutableStateOf(Settings.load(app)); private set
    var skipped by mutableStateOf(emptySet<Int>()); private set // stages not run with these settings
    var stage by mutableStateOf(0); private set      // index into STAGES
    var fraction by mutableStateOf(0f); private set  // -1 = unknown
    var current by mutableStateOf(0); private set    // 1-based file number, 0 = not started
    var busy by mutableStateOf(false); private set
    var failed by mutableStateOf(false); private set
    var summary by mutableStateOf(""); private set

    @Volatile private var stopRequested = false
    fun stop() { stopRequested = true }
    fun remove(item: Item) { if (!busy) { queue.remove(item); current = 0; summary = "" } }

    fun clearQueue() { if (!busy) { queue.clear(); current = 0; summary = "" } }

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

    fun pick(uris: List<Uri>) {
        if (uris.isEmpty()) return
        queue.removeAll { it.status == "Selesai" }; summary = ""; current = 0; failed = false
        for (uri in uris.filter { u -> queue.none { it.uri == u } }) {
            var name = "audio"
            getApplication<Application>().contentResolver.query(uri, null, null, null, null)?.use {
                if (it.moveToFirst()) name = it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
            }
            queue.add(Item(uri, name))
        }
    }

    fun convertAll(tree: Uri) {
        if (busy || queue.isEmpty()) return
        busy = true; summary = ""; stopRequested = false; current = 0; stage = 0
        val options = settings
        skipped = when {
            options.preset == Preset.ORIGINAL -> (1..8).toSet()
            options.loudness == Loudness.OFF -> setOf(7)
            else -> emptySet()
        }
        queue.forEach { it.status = "Menunggu"; it.before = null; it.after = null; it.output = null }
        Player.stop()
        getApplication<Application>().startForegroundService(
            Intent(getApplication(), ConvertService::class.java))
        scope.launch {
            var ok = 0
            for ((i, item) in queue.withIndex()) {
                if (stopRequested) break
                current = i + 1; item.status = "Dikerjakan"
                if (convert(item, tree, options)) ok++
            }
            summary = (if (stopRequested) "Dihentikan. " else "") + "$ok dari ${queue.size} berhasil"
            busy = false
        }
    }

    private fun report(s: Int, f: Float) {
        // cancel at the next progress step; a finished file is kept
        if (stopRequested && s < STAGES.size) throw CancellationException()
        // avoid recomposing for changes smaller than 1%
        if (s != stage || f < 0 || f >= 1f || abs(f - fraction) >= 0.01f) { stage = s; fraction = f }
    }

    private fun convert(item: Item, tree: Uri, options: Settings): Boolean {
        val resolver = getApplication<Application>().contentResolver
        var target: Uri? = null
        failed = false
        return try {
            report(0, 0f)
            val audio = Decoder.decode(getApplication(), item.uri) { report(0, it) }
            item.before = Analysis.of(audio)
            // the Asli preset skips all processing, restoration included
            if (options.preset != Preset.ORIGINAL && audio.rate == Restore.RATE && Restore.enabled(getApplication())) {
                item.status = "Restorasi AI"
                Restore.process(getApplication(), audio) { report(0, it) }
                item.status = "Dikerjakan"
            }
            Dsp.process(audio, options.preset.amount, options.loudness.lufs) { s, f -> report(s, f) }
            item.after = Analysis.of(audio)
            report(9, 0f)
            val tags = if (options.copyTags) readTags(getApplication(), item.uri) else null
            val dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            target = DocumentsContract.createDocument(resolver, dir, "audio/flac",
                item.name.substringBeforeLast('.') + ".flac") ?: error("Tidak bisa membuat file")
            resolver.openOutputStream(target!!, "wt")!!.buffered().use { out ->
                Flac.write(audio, out, tags) { report(9, it) }
            }
            report(STAGES.size, 1f)
            item.output = target
            History.add(getApplication(), Entry(System.currentTimeMillis(), item.name, item.uri, target!!,
                options.preset.label, item.before!!, item.after!!))
            item.status = "Selesai"
            true
        } catch (e: Throwable) {
            target?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
                background = c(0xFF140F1F), surface = c(0xFF140F1F), surfaceVariant = c(0xFF2A2040))
            else lightColorScheme(primary = violet, background = c(0xFFF8F4FF), surface = c(0xFFF8F4FF),
                surfaceVariant = c(0xFFE9DFFA))
            MaterialTheme(colorScheme = colors) {
                // no ripple anywhere in the app
                @OptIn(ExperimentalMaterial3Api::class)
                CompositionLocalProvider(LocalRippleConfiguration provides null) { Screen(vm) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Screen(vm: Converter) {
    val notify = rememberLauncherForActivityResult(RequestPermission()) {}
    val open = rememberLauncherForActivityResult(OpenMultipleDocuments()) { vm.pick(it) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var convertAfterPick by rememberSaveable { mutableStateOf(false) }
    val folder = rememberLauncherForActivityResult(OpenDocumentTree()) {
        if (it != null) {
            vm.setFolder(it)
            if (convertAfterPick) vm.convertAll(it)
        }
    }
    BackHandler(showSettings) { showSettings = false }
    val colors = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    Scaffold { pad ->
        androidx.compose.animation.Crossfade(showSettings, label = "screen") { inSettings ->
        if (inSettings) Column(Modifier.padding(pad)) {
            TextButton(onClick = { showSettings = false }) { Text("‹ Kembali") }
            SettingsContent(vm.settings, vm.folderName(), vm::update,
                onPickFolder = { convertAfterPick = false; folder.launch(null) }, modifier = Modifier)
        }
        else ConvertScreen(vm,
            onAdd = { open.launch(arrayOf("audio/*")) },
            onSettings = { showSettings = true },
            onStart = {
                if (Build.VERSION.SDK_INT >= 33 &&
                    ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    notify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                val saved = vm.settings.folder
                // ask again if the saved permission was revoked
                if (saved != null && ctx.contentResolver.persistedUriPermissions.any { it.uri == saved && it.isWritePermission })
                    vm.convertAll(saved)
                else { convertAfterPick = true; folder.launch(null) }
            },
            modifier = Modifier.padding(pad))
        }
    }
}
