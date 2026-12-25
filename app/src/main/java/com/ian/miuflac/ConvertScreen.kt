package com.ian.miuflac

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

@Composable
fun ConvertScreen(vm: Converter, onAdd: () -> Unit, onSettings: () -> Unit, onStart: () -> Unit, modifier: Modifier) {
    var confirm by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Item?>(null) }
    val running = if (vm.busy) vm.queue.getOrNull(vm.current - 1) else null
    val shown = running ?: selected?.takeIf { it in vm.queue } ?: vm.queue.getOrNull((vm.current - 1).coerceAtLeast(0))
    val list = rememberLazyListState()
    LaunchedEffect(vm.current) { if (vm.current > 0) list.animateScrollToItem(vm.current - 1) }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // antrean + tombol tambah dan pengaturan
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedCard(Modifier.weight(1f).height(152.dp)) {
                if (vm.queue.isEmpty()) Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Tekan + untuk menambah file") }
                else LazyColumn(state = list, contentPadding = PaddingValues(8.dp)) {
                    items(vm.queue) { item ->
                        Row(Modifier.fillMaxWidth().alpha(if (item === shown) 1f else 0.4f)
                            .clickable(enabled = !vm.busy) { selected = item }.padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(item.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (item.status == "Selesai") Text("✓", color = MaterialTheme.colorScheme.primary)
                            else if (!vm.busy) Text("✕", Modifier.clickable { vm.remove(item) }.padding(horizontal = 8.dp)
                                .semantics { contentDescription = "Hapus ${item.name}" })
                        }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalIconButton(onAdd, enabled = !vm.busy) {
                    Text("+", Modifier.semantics { contentDescription = "Tambah file" }, style = MaterialTheme.typography.headlineSmall)
                }
                FilledTonalIconButton(onSettings, enabled = !vm.busy) {
                    Text("⚙", Modifier.semantics { contentDescription = "Pengaturan" }, style = MaterialTheme.typography.titleLarge)
                }
            }
        }

        // progres melingkari tombol stop
        BoxWithConstraints(Modifier.fillMaxWidth().height(272.dp), contentAlignment = Alignment.CenterStart) {
            val stages = STAGES.indices.filter { it !in vm.skipped }
            val now = if (vm.current == 0) 0 else stages.count { it < vm.stage }
            val cardWidth = maxWidth - 104.dp
            stages.forEachIndexed { i, s ->
                key(s) { StageCard(vm, s, i - now, cardWidth) }
            }
            StopButton(vm.busy, enabled = vm.busy || vm.queue.isNotEmpty()) { if (vm.busy) confirm = true else onStart() }
        }
        if (vm.summary.isNotEmpty()) Text(vm.summary, style = MaterialTheme.typography.titleMedium)

        // info file
        ElevatedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Info file", style = MaterialTheme.typography.titleMedium)
                if (shown == null) Text("Belum ada file.") else {
                    Text(shown.name)
                    Text("Status: ${shown.status}")
                    Text("File ${vm.queue.indexOf(shown) + 1} dari ${vm.queue.size}")
                    Text("Preset: ${vm.settings.preset.label}")
                    Text("Folder: ${vm.folderName() ?: "belum dipilih"}")
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val out = shown.output
                        FilledTonalButton({ Player.toggle(ctx, shown.uri, out) }) {
                            Text(if (Player.playing == shown.uri) "■ Stop" else "▶ Asli")
                        }
                        if (out != null) Button({ Player.toggle(ctx, out, shown.uri) }) {
                            Text(if (Player.playing == out) "■ Stop" else "▶ Hasil")
                        }
                    }
                    shown.before?.let { Text("Loudness asli: %.1f LUFS".format(it.lufs)) }
                    val before = shown.before
                    val after = shown.after
                    if (before != null && after != null) Comparison(before, after)
                }
            }
        }
    }

    if (confirm && vm.busy) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Hentikan konversi?") },
        text = { Text("File yang sedang diproses dibatalkan. File yang sudah selesai tetap tersimpan.") },
        confirmButton = { TextButton({ vm.stop(); confirm = false }) { Text("Hentikan") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Lanjutkan") } })
}

/** [pos]: -1 selesai (atas), 0 berjalan (kanan), 1 menunggu (bawah), lainnya tersembunyi. */
@Composable
private fun StageCard(vm: Converter, stage: Int, pos: Int, width: androidx.compose.ui.unit.Dp) {
    val motion = spring<androidx.compose.ui.unit.Dp>(dampingRatio = 0.8f, stiffness = Spring.StiffnessLow)
    val x by animateDpAsState(when (pos) { 0 -> 104.dp; -1, 1 -> 56.dp; else -> 0.dp }, motion, label = "x")
    val y by animateDpAsState(96.dp * pos.coerceIn(-2, 2), motion, label = "y")
    val a by animateFloatAsState(when (pos) { 0 -> 1f; -1, 1 -> 0.4f; else -> 0f }, tween(400), label = "a")
    if (a == 0f) return
    val active = pos == 0 && vm.busy
    ElevatedCard(Modifier.offset(x, y).width(width).height(72.dp).alpha(a)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.Center) {
            Text(STAGES[stage], maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(when { pos < 0 -> "Selesai"; active -> "Dikerjakan"; else -> "Menunggu" },
                style = MaterialTheme.typography.labelMedium)
            if (active) {
                val bar = Modifier.fillMaxWidth().padding(top = 6.dp)
                if (vm.fraction < 0) LinearProgressIndicator(bar)
                else LinearProgressIndicator({ vm.fraction }, bar)
            }
        }
    }
}

@Composable
private fun StopButton(busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Surface(onClick, Modifier.size(88.dp).semantics { contentDescription = if (busy) "Hentikan konversi" else "Mulai konversi" },
        enabled = enabled, shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
        if (busy) Spinner()
        else Box(contentAlignment = Alignment.Center) { Text("Mulai", Modifier.alpha(if (enabled) 1f else 0.4f)) }
    }
}

@Composable
private fun Spinner() {
    val t by rememberInfiniteTransition(label = "spin").animateFloat(0f, 1f,
        infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "t")
    val color = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxSize().padding(6.dp)) {
        val line = Stroke(4.dp.toPx(), cap = StrokeCap.Round)
        drawArc(color, t * 360f, 100f, false, style = line)
        drawArc(color, t * 360f + 180f, 100f, false, style = line)
        val wave = Path()
        for (i in 0..40) {
            val p = i / 40f
            val px = size.width * (0.22f + 0.56f * p)
            val py = center.y + sin((p * 2 - t) * 2 * PI).toFloat() * sin(p * PI).toFloat() * size.height * 0.14f
            if (i == 0) wave.moveTo(px, py) else wave.lineTo(px, py)
        }
        drawPath(wave, color, style = line)
    }
}
