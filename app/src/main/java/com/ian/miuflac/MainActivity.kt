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
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

val STAGES = listOf("Decode to 32-bit float", "Gain staging", "Sub-bass cleanup", "Mid/Side repair",
    "Subtractive EQ", "Transient shaping", "Harmonic excitation", "True-peak limiter", "24-bit FLAC export")

class Item(val uri: Uri, val name: String) { var status by mutableStateOf("Waiting") }

class Converter(app: Application) : AndroidViewModel(app) {
    val queue = mutableStateListOf<Item>()
    var stage by mutableStateOf(0); private set
    var current by mutableStateOf(0); private set
    var busy by mutableStateOf(false); private set
    var summary by mutableStateOf(""); private set

    fun pick(uris: List<Uri>) {
        if (uris.isEmpty()) return
        queue.clear(); summary = ""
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
        queue.forEach { it.status = "Waiting" }
        viewModelScope.launch(Dispatchers.Default) {
            var ok = 0
            queue.forEachIndexed { i, item ->
                current = i + 1; item.status = "Converting"
                if (convert(item, tree)) ok++
            }
            summary = "$ok of ${queue.size} converted"
            stage = 0; busy = false
        }
    }

    private fun convert(item: Item, tree: Uri): Boolean {
        val resolver = getApplication<Application>().contentResolver
        var target: Uri? = null
        return try {
            stage = 1
            val audio = Decoder.decode(getApplication(), item.uri)
            Dsp.process(audio) { stage = it }
            stage = 9
            val dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            target = DocumentsContract.createDocument(resolver, dir, "audio/flac",
                item.name.substringBeforeLast('.') + ".flac") ?: error("Cannot create file")
            resolver.openOutputStream(target!!, "wt")!!.buffered().use { Flac.write(audio, it) }
            item.status = "Done"
            true
        } catch (e: Throwable) {
            target?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
            item.status = "Failed: ${e.message}"
            false
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
    Scaffold(topBar = { CenterAlignedTopAppBar(title = { Text("MiuFlac") }) }) { pad ->
        Column(
            Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            FilledTonalButton(onClick = { open.launch(arrayOf("audio/*")) }, enabled = !vm.busy,
                modifier = Modifier.fillMaxWidth()) { Text("Choose audio files") }
            Button(onClick = { folder.launch(null) }, enabled = vm.queue.isNotEmpty() && !vm.busy,
                modifier = Modifier.fillMaxWidth()) { Text("Choose folder and convert") }
            if (vm.busy) {
                Text("File ${vm.current} of ${vm.queue.size}: ${STAGES[(vm.stage - 1).coerceIn(0, 8)]}")
                LinearProgressIndicator(
                    progress = { (vm.current - 1 + vm.stage / 10f) / vm.queue.size },
                    modifier = Modifier.fillMaxWidth())
            }
            if (vm.summary.isNotEmpty()) Text(vm.summary, style = MaterialTheme.typography.titleMedium)
            vm.queue.forEach { item ->
                ElevatedCard(Modifier.fillMaxWidth()) {
                    ListItem(headlineContent = { Text(item.name) }, supportingContent = { Text(item.status) })
                }
            }
        }
    }
}
