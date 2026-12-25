package com.ian.miuflac

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
private val Yellow = Color(0xFFFFC928)

@Composable
fun Pill(text: String, on: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsStatePill(if (on) Purple else MaterialTheme.colorScheme.surface)
    val fg by animateColorAsStatePill(if (on) Color.White else MaterialTheme.colorScheme.onSurface)
    Text(text, Modifier.clip(CircleShape).background(bg).clickable(onClick = onClick).padding(16.dp, 8.dp),
        color = fg,
        style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun animateColorAsStatePill(c: Color) = androidx.compose.animation.animateColorAsState(c, label = "pill")

/** Smooth curves: "after" filled purple, "before" dashed yellow. Touch to inspect a point. */
@Composable
fun Comparison(before: Stats, after: Stats) {
    var wave by remember { mutableStateOf(false) }
    var matched by remember { mutableStateOf(true) }
    var mark by remember { mutableStateOf<Int?>(null) }
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(wave) { reveal.snapTo(0f); reveal.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    val morph by animateFloatAsState(if (wave) 1f else 0f, spring(0.8f, 90f), label = "morph")
    val shift by animateFloatAsState(if (matched) (after.lufs - before.lufs).toFloat() else 0f, label = "shift")
    val top = max(before.spectrum.max() + shift, after.spectrum.max()) + 3f
    val peak = max(0.01f, max(before.wave.max(), after.wave.max()))
    val n = 24
    fun avg(a: FloatArray, i: Int) = a.copyOfRange(i * a.size / n, (i + 1) * a.size / n).average().toFloat()
    fun level(s: Stats, add: Float, i: Int): Float {
        val spec = ((avg(s.spectrum, i) + add - (top - 60f)) / 60f).coerceIn(0f, 1f)
        return spec + (avg(s.wave, i) / peak - spec) * morph
    }
    val grey = Color(0xFF9A94A8)

    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Spektrum", !wave) { wave = false; mark = null }
            Pill("Gelombang", wave) { wave = true; mark = null }
        }
        Column(Modifier.clip(RoundedCornerShape(24.dp)).background(Color(0xFF0B0710)).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("● Sesudah", color = Purple, style = MaterialTheme.typography.labelMedium)
                Text("┅ Sebelum", color = Yellow, style = MaterialTheme.typography.labelMedium)
            }
            Canvas(Modifier.fillMaxWidth().height(170.dp)
                .pointerInput(Unit) {
                    detectTapGestures { mark = (it.x / size.width * (n - 1)).roundToInt().coerceIn(0, n - 1) }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ ->
                        mark = (change.position.x / size.width * (n - 1)).roundToInt().coerceIn(0, n - 1)
                    }
                }) {
                val pad = 6.dp.toPx()
                fun point(v: Float, i: Int) =
                    Offset(size.width * i / (n - 1), size.height - pad - v * (size.height - 2 * pad))
                fun curve(s: Stats, add: Float) = Path().apply {
                    var last = point(level(s, add, 0), 0)
                    moveTo(last.x, last.y)
                    for (i in 1 until n) {
                        val next = point(level(s, add, i), i)
                        val mid = (last.x + next.x) / 2
                        cubicTo(mid, last.y, mid, next.y, next.x, next.y)
                        last = next
                    }
                }
                clipRect(right = size.width * reveal.value) {
                    val line = curve(after, 0f)
                    val fill = Path().apply {
                        addPath(line); lineTo(size.width, size.height); lineTo(0f, size.height); close()
                    }
                    drawPath(fill, Brush.verticalGradient(listOf(Purple.copy(alpha = 0.45f), Purple.copy(alpha = 0.03f))))
                    drawPath(line, Purple, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
                    drawPath(curve(before, shift), Yellow, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 7.dp.toPx()))))
                }
                mark?.let {
                    val p = point(level(after, 0f, it), it)
                    drawLine(grey.copy(alpha = 0.4f), Offset(p.x, 0f), Offset(p.x, size.height), 1.dp.toPx())
                    drawCircle(Color.White, 5.dp.toPx(), p)
                    drawCircle(Yellow, 5.dp.toPx(), point(level(before, shift, it), it))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val labels = if (wave) listOf("Awal", "Tengah", "Akhir") else listOf("30 Hz", "260 Hz", "2,3 kHz", "20 kHz")
                labels.forEach { Text(it, color = grey, style = MaterialTheme.typography.labelSmall) }
            }
            run {
                val it = mark
                val text = if (it == null) "Ketuk grafik untuk melihat detail" else if (wave) "Puncak: %.0f%% → %.0f%%".format(avg(before.wave, it) * 100, avg(after.wave, it) * 100)
                else "Selisih di titik ini: %+.1f dB".format(avg(after.spectrum, it) - avg(before.spectrum, it) - shift)
                Text(text, color = Color.White, style = MaterialTheme.typography.labelMedium)
            }
        }
        // one animation moves the button and the metrics below it together
        Column {
        androidx.compose.animation.AnimatedVisibility(!wave,
            enter = expandVertically(spring(0.9f, 300f)) + fadeIn(),
            exit = shrinkVertically(spring(0.9f, 300f)) + fadeOut()) {
            Box(Modifier.padding(bottom = 12.dp)) {
                Pill(if (matched) "Volume disamakan" else "Volume asli", matched) { matched = !matched }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Metric("Loudness, LUFS", before.lufs, after.lufs, Modifier.weight(1f))
            Metric("True peak, dBTP", before.truePeak, after.truePeak, Modifier.weight(1f))
        }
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
