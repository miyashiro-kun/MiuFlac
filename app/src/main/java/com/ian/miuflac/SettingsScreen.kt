package com.ian.miuflac

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun SettingsContent(
    settings: Settings,
    folderName: String?,
    onChange: (Settings) -> Unit,
    onPickFolder: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Title("Preset")
        Preset.entries.forEach {
            Choice(it.label, it.note, settings.preset == it) { onChange(settings.copy(preset = it)) }
        }

        Title("Target loudness")
        val on = settings.preset != Preset.ORIGINAL
        if (!on) Text("Tidak dipakai pada preset Asli", style = MaterialTheme.typography.bodySmall)
        Loudness.entries.forEach {
            Choice(it.label, null, settings.loudness == it, on) { onChange(settings.copy(loudness = it)) }
        }

        Title("Kedalaman bit")
        BitDepth.entries.forEach { Choice(it.label, null, settings.depth == it) { onChange(settings.copy(depth = it)) } }

        Title("Nama file")
        Naming.entries.forEach { Choice(it.label, null, settings.naming == it) { onChange(settings.copy(naming = it)) } }

        Title("Folder tujuan")
        Text(folderName ?: "${Output.DEFAULT} (bawaan)")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onPickFolder) { Text("Pilih folder") }
            if (settings.folder != null) TextButton(onClick = { onChange(settings.copy(folder = null)) }) { Text("Pakai bawaan") }
        }

        Title("Tag")
        Row(Modifier.fillMaxWidth().toggleable(settings.copyTags) { onChange(settings.copy(copyTags = it)) }
            .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Salin tag dan cover art", Modifier.weight(1f))
            Switch(checked = settings.copyTags, onCheckedChange = null)
        }

        Title("Tema")
        ThemeMode.entries.forEach {
            Choice(it.label, null, settings.theme == it) { onChange(settings.copy(theme = it)) }
        }
    }
}

@Composable
private fun Title(text: String) {
    Text(text, Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun Choice(label: String, note: String?, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, enabled = enabled, onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(label)
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
