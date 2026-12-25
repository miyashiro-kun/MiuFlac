package com.ian.miuflac

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.*

@Composable
fun Comparison(before: Stats, after: Stats) {
    val old = Color.Gray
    val new = Color(0xFFA020F0)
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
        val line = MaterialTheme.colorScheme.onSurface
        Canvas(Modifier.fillMaxWidth().height(180.dp).padding(horizontal = 4.dp)) {
            repeat(4) { val y = size.height * it / 3; drawLine(old.copy(alpha = 0.2f), Offset(0f, y), Offset(size.width, y)) }
            fun area(data: FloatArray, add: Float, fill: Color, stroke: Color, dot: Color) {
                val points = List(Analysis.BANDS) {
                    val h = ((data[it] + add - (top - 60f)) / 60f).coerceIn(0f, 1f)
                    Offset(size.width * it / (Analysis.BANDS - 1), size.height * (1 - h))
                }
                val path = Path().apply {
                    moveTo(points[0].x, points[0].y)
                    points.drop(1).forEach { lineTo(it.x, it.y) }
                }
                val under = Path().apply {
                    addPath(path); lineTo(size.width, size.height); lineTo(0f, size.height); close()
                }
                drawPath(under, Brush.verticalGradient(listOf(fill.copy(alpha = 0.8f), fill.copy(alpha = 0f))))
                drawPath(path, stroke, style = Stroke(2.dp.toPx()))
                points.forEach {
                    drawCircle(Color.White, 3.dp.toPx(), it)
                    drawCircle(dot, 3.dp.toPx(), it, style = Stroke(1.5.dp.toPx()))
                }
            }
            area(before.spectrum, shift, Color.Gray, Color.Gray, Color.Gray)
            area(after.spectrum, 0f, Color(0xFFE81CE8), line, Color(0xFFA020F0))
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
