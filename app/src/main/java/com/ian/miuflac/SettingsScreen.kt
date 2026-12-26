package com.ian.miuflac

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsContent(
    settings: Settings,
    folderName: String?,
    onChange: (Settings) -> Unit,
    onPickFolder: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp, 4.dp, 20.dp, 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Pengaturan", style = MaterialTheme.typography.headlineMedium)

        Section("Preset") {
            Preset.entries.chunked(2).forEach { pair ->
                Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pair.forEach { p ->
                        val on = settings.preset == p
                        Column(Modifier.weight(1f).fillMaxHeight().chosen(on, RoundedCornerShape(22.dp))
                            .selectable(on) { onChange(settings.copy(preset = p)) }.padding(14.dp)) {
                            val ink = if (on) Color.White else MaterialTheme.colorScheme.onSurface
                            // bars grow with the strength of the effect
                            Row(Modifier.height(24.dp), verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                listOf(8, 14, 10, 16).forEach { h ->
                                    Box(Modifier.width(5.dp).height((4 + h * p.amount * 0.8f).dp)
                                        .clip(CircleShape).background(ink))
                                }
                            }
                            Text(p.label, Modifier.padding(top = 8.dp), color = ink,
                                style = MaterialTheme.typography.titleMedium)
                            Text(p.note, color = ink.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        Section("Target loudness") {
            val enabled = settings.preset != Preset.ORIGINAL
            FlowRow(Modifier.alpha(if (enabled) 1f else 0.4f), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Loudness.entries.forEach {
                    val short = when (it) {
                        Loudness.SOURCE -> "Ikuti asli"
                        Loudness.OFF -> "Mati"
                        else -> "${it.lufs?.toInt()} LUFS"
                    }
                    Pick(short, settings.loudness == it, enabled) { onChange(settings.copy(loudness = it)) }
                }
            }
            Hint(if (enabled) settings.loudness.label else "Tidak dipakai pada preset Asli")
        }

        Section("Nama file") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Naming.entries.forEach {
                    Pick(it.label, settings.naming == it) { onChange(settings.copy(naming = it)) }
                }
            }
            Hint("Contoh: " + when (settings.naming) {
                Naming.SOURCE -> "lagu_saya.flac"
                Naming.ARTIST_TITLE -> "Artis - Judul.flac"
                Naming.TRACK_TITLE -> "01 - Judul.flac"
            })
        }

        Section("Folder tujuan") {
            Text(folderName ?: "${Output.DEFAULT} (bawaan)")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pick("Pilih folder", false, onClick = onPickFolder)
                if (settings.folder != null)
                    TextButton({ onChange(settings.copy(folder = null)) }) { Text("Pakai bawaan") }
            }
        }

        Section("Tag") {
            Row(Modifier.fillMaxWidth().toggleable(settings.copyTags) { onChange(settings.copy(copyTags = it)) },
                verticalAlignment = Alignment.CenterVertically) {
                Text("Salin tag dan cover art (hanya FLAC)", Modifier.weight(1f).padding(end = 12.dp))
                Switch(checked = settings.copyTags, onCheckedChange = null)
            }
        }

        Section("Tema") {
            Quality(ThemeMode.entries.map { it.label }, settings.theme.ordinal, "") {
                onChange(settings.copy(theme = ThemeMode.entries[it]))
            }
        }

        Section("Update aplikasi") { UpdateContent() }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
        .animateContentSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        content()
    }
}

/** Gradient when chosen, plain otherwise, like the controls on the main screen. */
@Composable
private fun Modifier.chosen(on: Boolean, shape: androidx.compose.ui.graphics.Shape) =
    clip(shape).then(if (on) Modifier.background(Glow)
    else Modifier.background(MaterialTheme.colorScheme.surfaceVariant))

@Composable
private fun Pick(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Box(Modifier.chosen(selected, CircleShape).selectable(selected, enabled = enabled, onClick = onClick)
        .padding(18.dp, 12.dp)) {
        Text(label, color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
