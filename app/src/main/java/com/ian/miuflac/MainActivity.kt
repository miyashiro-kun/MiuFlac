package com.ian.miuflac

import android.app.Application
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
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
    "EQ subtraktif", "Pertegas transien", "Harmonik (4x oversampling)", "Normalisasi -14 LUFS",
    "Limiter -1 dBTP", "Ekspor FLAC 24-bit")

class Item(val uri: Uri, val name: String) {
    var status by mutableStateOf("Menunggu")
    var before by mutableStateOf<Stats?>(null)
    var after by mutableStateOf<Stats?>(null)
}

class Converter(app: Application) : AndroidViewModel(app) {
    val queue = mutableStateListOf<Item>()
    var stage by mutableStateOf(0); private set      // index into STAGES
    var fraction by mutableStateOf(0f); private set  // -1 = unknown
    var current by mutableStateOf(0); private set    // 1-based file number, 0 = not started
    var busy by mutableStateOf(false); private set
    var failed by mutableStateOf(false); private set
    var summary by mutableStateOf(""); private set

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
        queue.forEach { it.status = "Menunggu"; it.before = null; it.after = null }
        viewModelScope.launch(Dispatchers.Default) {
            var ok = 0
            queue.forEachIndexed { i, item ->
                current = i + 1; item.status = "Dikerjakan"
                if (convert(item, tree)) ok++
            }
            summary = "$ok dari ${queue.size} berhasil"
            busy = false
        }
    }

    private fun report(s: Int, f: Float) {
        // avoid recomposing for changes smaller than 1%
        if (s != stage || f < 0 || f >= 1f || abs(f - fraction) >= 0.01f) { stage = s; fraction = f }
    }

    private fun convert(item: Item, tree: Uri): Boolean {
        val resolver = getApplication<Application>().contentResolver
        var target: Uri? = null
        failed = false
        return try {
            report(0, 0f)
            val audio = Decoder.decode(getApplication(), item.uri) { report(0, it) }
            item.before = Analysis.of(audio)
            Dsp.process(audio) { s, f -> report(s, f) }
            item.after = Analysis.of(audio)
            report(9, 0f)
            val dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            target = DocumentsContract.createDocument(resolver, dir, "audio/flac",
                item.name.substringBeforeLast('.') + ".flac") ?: error("Tidak bisa membuat file")
            resolver.openOutputStream(target!!, "wt")!!.buffered().use { out ->
                Flac.write(audio, out) { report(9, it) }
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
        enableEdgeToEdge() // status bar icons follow light/dark, matching the tinted app bar
        setContent {
            val dark = isSystemInDarkTheme()
            val ctx = LocalContext.current
            val colors = if (Build.VERSION.SDK_INT >= 31) {
                if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
            } else if (dark) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = colors) { Screen() }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Screen(vm: Converter = viewModel()) {
    val open = rememberLauncherForActivityResult(OpenMultipleDocuments()) { vm.pick(it) }
    val folder = rememberLauncherForActivityResult(OpenDocumentTree()) { it?.let(vm::convertAll) }
    val colors = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf<Item?>(null) }
    Scaffold(topBar = {
        // The app bar paints behind the status bar, so both share one tint.
        CenterAlignedTopAppBar(
            title = { Text("MiuFlac") },
            colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                containerColor = colors.primaryContainer,
                scrolledContainerColor = colors.primaryContainer,
                titleContentColor = colors.onPrimaryContainer))
    }) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            FilledTonalButton(onClick = { open.launch(arrayOf("audio/*")) }, enabled = !vm.busy,
                modifier = Modifier.fillMaxWidth()) { Text("Pilih file audio") }
            Button(onClick = { folder.launch(null) }, enabled = vm.queue.isNotEmpty() && !vm.busy,
                modifier = Modifier.fillMaxWidth()) { Text("Pilih folder dan konversi") }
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
                val done = i < vm.stage
                val active = i == vm.stage
                val error = active && vm.failed
                Column {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                            color = if (done || active) colors.onSurface else colors.outline)
                        Text(
                            when { done -> "✓ selesai"; error -> "gagal"; active -> "dikerjakan"; else -> "menunggu" },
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
