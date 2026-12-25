package com.ian.miuflac

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.*

@Composable
fun Comparison(before: Stats, after: Stats) {
    val old = MaterialTheme.colorScheme.outline
    val new = MaterialTheme.colorScheme.primary
    var matched by remember { mutableStateOf(true) }
    val small = MaterialTheme.typography.labelSmall

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("■ Sebelum", color = old, style = MaterialTheme.typography.labelLarge)
            Text("■ Sesudah", color = new, style = MaterialTheme.typography.labelLarge)
        }

        Text("Spektrum frekuensi", style = MaterialTheme.typography.titleSmall)
        // Shift "before" by the loudness difference so only tonal changes remain visible.
        val shift = if (matched) (after.lufs - before.lufs).toFloat() else 0f
        val top = max(before.spectrum.max() + shift, after.spectrum.max()) + 3f
        Canvas(Modifier.fillMaxWidth().height(140.dp)) {
            val w = size.width / Analysis.BANDS
            fun h(db: Float) = ((db - (top - 60f)) / 60f).coerceIn(0f, 1f) * size.height
            for (i in 0 until Analysis.BANDS) {
                val a = h(before.spectrum[i] + shift)
                val b = h(after.spectrum[i])
                drawRect(old, Offset(i * w + w * 0.08f, size.height - a), Size(w * 0.4f, a))
                drawRect(new, Offset(i * w + w * 0.52f, size.height - b), Size(w * 0.4f, b))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("30 Hz (bass)", style = small)
            Text("treble 20 kHz", style = small)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = matched, onCheckedChange = { matched = it })
            Spacer(Modifier.width(8.dp))
            Text("Samakan volume (lihat perubahan nada saja)", style = MaterialTheme.typography.bodySmall)
        }

        Text("Bentuk gelombang", style = MaterialTheme.typography.titleSmall)
        val scale = max(1f, max(before.wave.max(), after.wave.max()))
        Wave(before.wave, scale, old)
        Wave(after.wave, scale, new)

        Metric("Loudness (LUFS)", before.lufs, after.lufs)
        Metric("True peak (dBTP)", before.truePeak, after.truePeak)
    }
}

@Composable
private fun Wave(wave: FloatArray, scale: Float, color: Color) {
    Canvas(Modifier.fillMaxWidth().height(56.dp)) {
        val w = size.width / wave.size
        wave.forEachIndexed { i, v ->
            val h = max(1f, v / scale * size.height)
            drawRect(color, Offset(i * w, (size.height - h) / 2), Size(w * 0.7f, h))
        }
    }
}

@Composable
private fun Metric(label: String, before: Double, after: Double) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(String.format(Locale.US, "%.1f → %.1f", before, after), style = MaterialTheme.typography.bodyMedium)
    }
}
