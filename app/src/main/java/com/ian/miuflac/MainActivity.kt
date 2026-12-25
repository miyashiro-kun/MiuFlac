package com.ian.miuflac

import android.app.Application
import android.content.Intent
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

val STAGES = listOf("Decode ke float 32-bit", "Atur gain", "Bersihkan sub-bass", "Perbaikan Mid/Side",
    "EQ subtraktif", "Pertegas transien", "Harmonik (4x oversampling)", "Normalisasi loudness",
    "Limiter -1 dBTP", "Ekspor FLAC 24-bit")

class Item(val uri: Uri, val name: String) {
    var status by mutableStateOf("Menunggu")
    var before by mutableStateOf<Stats?>(null)
    var after by mutableStateOf<Stats?>(null)
}

class Converter(app: Application) : AndroidViewModel(app) {
    val queue = mutableStateListOf<Item>()
    var settings by mutableStateOf(Settings.load(app)); private set
    var skipped by mutableStateOf(emptySet<Int>()); private set // stages not run with these settings
    var stage by mutableStateOf(0); private set      // index into STAGES
    var fraction by mutableStateOf(0f); private set  // -1 = unknown
    var current by mutableStateOf(0); private set    // 1-based file number, 0 = not started
    var busy by mutableStateOf(false); private set
    var failed by mutableStateOf(false); private set
    var summary by mutableStateOf(""); private set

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
        queue.clear(); summary = ""; current = 0; failed = false
        for (uri in uris) {
            var name = "audio"
            getApplication<Application>().contentResolver.query(uri, null, null, null, null)?.use {
                if (it.moveToFirst()) name = it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
            }
            queue.add(Item(uri, name))
        }
    }

    fun convertAll(tree: Uri) {
        if (busy || queue.isEmpty()) return
        busy = true; summary = ""
        val options = settings
        skipped = when {
            options.preset == Preset.ORIGINAL -> (1..8).toSet()
            options.loudness == Loudness.OFF -> setOf(7)
            else -> emptySet()
        }
        queue.forEach { it.status = "Menunggu"; it.before = null; it.after = null }
        viewModelScope.launch(Dispatchers.Default) {
            var ok = 0
            queue.forEachIndexed { i, item ->
                current = i + 1; item.status = "Dikerjakan"
                if (convert(item, tree, options)) ok++
            }
            summary = "$ok dari ${queue.size} berhasil"
            busy = false
        }
    }

    private fun report(s: Int, f: Float) {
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
            item.status = "Selesai"
            true
        } catch (e: Throwable) {
            target?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
            item.after = null
            item.status = "Gagal: ${e.message}"
            failed = true
            false
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val vm: Converter = viewModel()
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
            val colors = if (Build.VERSION.SDK_INT >= 31) {
                if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
            } else if (dark) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = colors) { Screen(vm) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Screen(vm: Converter = viewModel()) {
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
    var expanded by remember { mutableStateOf<Item?>(null) }
    Scaffold(topBar = {
        // The app bar paints behind the status bar, so both share one tint.
        CenterAlignedTopAppBar(
            title = { Text(if (showSettings) "Pengaturan" else "MiuFlac") },
            navigationIcon = {
                if (showSettings) TextButton(onClick = { showSettings = false }) { Text("Kembali") }
            },
            actions = {
                if (!showSettings) TextButton(onClick = { showSettings = true }, enabled = !vm.busy) { Text("Pengaturan") }
            },
            colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                containerColor = colors.primaryContainer,
                scrolledContainerColor = colors.primaryContainer,
                titleContentColor = colors.onPrimaryContainer))
    }) { pad ->
        if (showSettings) SettingsContent(vm.settings, vm.folderName(), vm::update,
            onPickFolder = { convertAfterPick = false; folder.launch(null) }, modifier = Modifier.padding(pad))
        else Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            FilledTonalButton(onClick = { open.launch(arrayOf("audio/*")) }, enabled = !vm.busy,
                modifier = Modifier.fillMaxWidth()) { Text("Pilih file audio") }
            Button(onClick = {
                val saved = vm.settings.folder
                // ask again if the saved permission was revoked
                if (saved != null && ctx.contentResolver.persistedUriPermissions.any { it.uri == saved && it.isWritePermission })
                    vm.convertAll(saved)
                else { convertAfterPick = true; folder.launch(null) }
            }, enabled = vm.queue.isNotEmpty() && !vm.busy,
                modifier = Modifier.fillMaxWidth()) { Text(if (vm.settings.folder == null) "Pilih folder dan konversi" else "Konversi") }
            Text("Preset: ${vm.settings.preset.label}" + (vm.folderName()?.let { " · Folder: $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall)
            if (vm.current > 0) Steps(vm)
            if (vm.summary.isNotEmpty()) Text(vm.summary, style = MaterialTheme.typography.titleMedium)
            vm.queue.forEach { item ->
                val before = item.before
                val after = item.after
                ElevatedCard(Modifier.fillMaxWidth()) {
                    ListItem(headlineContent = { Text(item.name) }, supportingContent = { Text(item.status) })
                    if (before != null && after != null) {
                        TextButton(onClick = { expanded = if (expanded === item) null else item },
                            modifier = Modifier.padding(horizontal = 8.dp)) {
                            Text(if (expanded === item) "Tutup perbandingan" else "Lihat sebelum / sesudah")
                        }
                        if (expanded === item) Box(Modifier.padding(16.dp)) { Comparison(before, after) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Steps(vm: Converter) {
    val colors = MaterialTheme.colorScheme
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("File ${vm.current} dari ${vm.queue.size}", style = MaterialTheme.typography.titleSmall)
            STAGES.forEachIndexed { i, label ->
                val skip = i in vm.skipped
                val done = i < vm.stage && !skip
                val active = i == vm.stage
                val error = active && vm.failed
                Column {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                            color = if (done || active) colors.onSurface else colors.outline)
                        Text(
                            when { skip -> "dilewati"; done -> "✓ selesai"; error -> "gagal"; active -> "dikerjakan"; else -> "menunggu" },
                            style = MaterialTheme.typography.labelMedium,
                            color = when { error -> colors.error; done || active -> colors.primary; else -> colors.outline })
                    }
                    if (active && !error) {
                        val bar = Modifier.fillMaxWidth().padding(top = 6.dp)
                        if (vm.fraction < 0) LinearProgressIndicator(modifier = bar)
                        else LinearProgressIndicator(progress = { vm.fraction }, modifier = bar)
                    }
                }
            }
        }
    }
}
