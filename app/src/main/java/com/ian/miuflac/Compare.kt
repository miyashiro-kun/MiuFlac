package com.ian.miuflac

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.*

private val Purple = Color(0xFF8B3DFF)
private val Magenta = Color(0xFFFF4FD8)

@Composable
fun Pill(text: String, on: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsStatePill(if (on) Purple else MaterialTheme.colorScheme.surface)
    Text(text, Modifier.clip(CircleShape).background(bg).clickable(onClick = onClick).padding(16.dp, 8.dp),
        color = if (on) Color.White else MaterialTheme.colorScheme.onSurface,
        style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun animateColorAsStatePill(c: Color) = androidx.compose.animation.animateColorAsState(c, label = "pill")

/** One chart: "before" left of the handle, "after" right of it. Drag to wipe. */
@Composable
fun Comparison(before: Stats, after: Stats) {
    var wave by remember { mutableStateOf(false) }
    var matched by remember { mutableStateOf(true) }
    var split by remember { mutableFloatStateOf(0.5f) }
    var dragging by remember { mutableStateOf(false) }
    val intro = remember { Animatable(1f) }
    LaunchedEffect(Unit) { intro.animateTo(0.5f, spring(0.55f, 60f)) }
    val cut = if (dragging || !intro.isRunning && split != 0.5f) split else intro.value
    val morph by animateFloatAsState(if (wave) 1f else 0f, spring(0.8f, 120f), label = "morph")
    val shift by animateFloatAsState(if (matched) (after.lufs - before.lufs).toFloat() else 0f, label = "shift")
    val top = max(before.spectrum.max() + shift, after.spectrum.max()) + 3f
    val peak = max(0.01f, max(before.wave.max(), after.wave.max()))

    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Spektrum", !wave) { wave = false }
            Pill("Gelombang", wave) { wave = true }
        }
        Canvas(Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.surface)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(onDragStart = { dragging = true; split = it.x / size.width }) { change, _ ->
                    split = (change.position.x / size.width).coerceIn(0f, 1f)
                }
            }) {
            val n = 80
            // bars morph from a bottom-anchored spectrum into a centred waveform
            fun bars(s: Stats, add: Float, brush: Brush) {
                val w = size.width / n
                for (i in 0 until n) {
                    val spec = ((s.spectrum[i * s.spectrum.size / n] + add - (top - 60f)) / 60f).coerceIn(0f, 1f)
                    val amp = s.wave[i * s.wave.size / n] / peak
                    val h = max(2f, (spec + (amp - spec) * morph) * size.height * 0.85f)
                    val y = (size.height - h) * (1f - 0.5f * morph)
                    drawRoundRect(brush, Offset(i * w + w * 0.15f, y), Size(w * 0.7f, h), CornerRadius(w))
                }
            }
            val x = size.width * cut
            clipRect(right = x) { bars(before, shift, SolidColor(Color.Gray)) }
            clipRect(left = x) { bars(after, 0f, Brush.verticalGradient(listOf(Magenta, Purple))) }
            drawLine(Magenta, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
            drawCircle(Color.White, 10.dp.toPx(), Offset(x, size.height / 2))
            drawCircle(Purple, 10.dp.toPx(), Offset(x, size.height / 2), style = Stroke(3.dp.toPx()))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Sebelum", color = Color.Gray)
            Text("Geser garisnya", style = MaterialTheme.typography.labelSmall)
            Text("Sesudah", color = Purple)
        }
        if (!wave) Pill(if (matched) "Volume disamakan" else "Volume asli", matched) { matched = !matched }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Metric("Loudness, LUFS", before.lufs, after.lufs, Modifier.weight(1f))
            Metric("True peak, dBTP", before.truePeak, after.truePeak, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Metric(label: String, before: Double, after: Double, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surface).padding(14.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall)
        Text("%.1f".format(Locale.US, after), style = MaterialTheme.typography.headlineMedium, color = Purple)
        Text("dari %.1f (%+.1f)".format(Locale.US, before, after - before), style = MaterialTheme.typography.labelSmall)
    }
}
