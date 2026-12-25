package com.ian.miuflac

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.dp
import kotlin.math.*

private val Violet = Color(0xFF8B3DFF)
private val Pink = Color(0xFFFF4FD8)
private val Glow = Brush.linearGradient(listOf(Violet, Pink))

@Composable
fun ConvertScreen(vm: Converter, onAdd: () -> Unit, onSettings: () -> Unit, onStart: () -> Unit, modifier: Modifier) {
    var tab by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf<Long?>(null) }
    var confirm by remember { mutableStateOf(false) }
    Column(modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(200.dp).height(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
                val x by animateDpAsState(if (tab == 0) 0.dp else 100.dp, spring(0.7f, 300f), label = "tab")
                Box(Modifier.offset(x = x).size(100.dp, 44.dp).clip(CircleShape).background(Glow))
                Row {
                    listOf("Studio", "Riwayat").forEachIndexed { i, label ->
                        Box(Modifier.size(100.dp, 44.dp).clickable { tab = i }, Alignment.Center) {
                            Text(label, color = if (tab == i) Color.White else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            TextButton(onAdd, enabled = !vm.busy) { Text("+ File") }
            IconButton(onSettings, enabled = !vm.busy) { Text("⚙", style = MaterialTheme.typography.titleLarge) }
        }
        AnimatedContent(tab, Modifier.weight(1f), label = "page", transitionSpec = {
            val d = if (targetState > initialState) 1 else -1
            (slideInHorizontally { it * d } + fadeIn()) togetherWith (slideOutHorizontally { -it * d } + fadeOut())
        }) { page ->
            if (page == 0) Studio(vm, onStop = { confirm = true }, onStart = onStart, onAdd = onAdd) { item ->
                History.list.find { it.output == item.output }?.let { open = it.time; tab = 1 }
            } else Past(open) { open = it }
        }
    }
    if (confirm && vm.busy) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Hentikan konversi?") },
        text = { Text("File yang sedang diproses dibatalkan. Yang sudah selesai tetap tersimpan.") },
        confirmButton = { TextButton({ vm.stop(); confirm = false }) { Text("Hentikan") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Lanjutkan") } })
}

@Composable
private fun Studio(vm: Converter, onStop: () -> Unit, onStart: () -> Unit, onAdd: () -> Unit, onDone: (Item) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
        contentPadding = PaddingValues(bottom = 24.dp)) {
        item { Orb(vm) { if (vm.busy) onStop() else if (vm.queue.isEmpty()) onAdd() else onStart() } }
        item {
            val label = when {
                vm.busy -> STAGES[vm.stage.coerceAtMost(STAGES.lastIndex)]
                vm.summary.isNotEmpty() -> vm.summary
                vm.queue.isEmpty() -> "Tambahkan lagu untuk mulai"
                else -> "${vm.queue.size} file siap, preset ${vm.settings.preset.label}"
            }
            AnimatedContent(label, label = "stage", transitionSpec = {
                (slideInVertically { it } + fadeIn()) togetherWith (slideOutVertically { -it } + fadeOut())
            }) { Text(it, Modifier.padding(vertical = 16.dp), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center) }
        }
        items(vm.queue, key = { it.uri.toString() }) { item ->
            val active = vm.busy && vm.queue.getOrNull(vm.current - 1) === item
            val a by animateFloatAsState(if (active || !vm.busy) 1f else 0.45f, label = "a")
            val glow by animateFloatAsState(if (active) 0.25f else 0f, tween(500), label = "g")
            Row(Modifier.animateItem().fillMaxWidth().clip(CircleShape).background(Violet.copy(alpha = glow))
                .clickable(enabled = item.status == "Selesai") { onDone(item) }.alpha(a).padding(16.dp, 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (item.status == "Selesai") "Selesai, ketuk untuk bandingkan" else item.status,
                        style = MaterialTheme.typography.labelSmall)
                }
                if (!vm.busy && item.status != "Selesai") Text("✕", Modifier.clickable { vm.remove(item) }.padding(8.dp))
            }
        }
    }
}

/** Liquid fills with total progress; the dots around it are the stages. */
@Composable
private fun Orb(vm: Converter, onClick: () -> Unit) {
    val total = vm.queue.size.coerceAtLeast(1)
    val file = ((vm.stage + vm.fraction.coerceIn(0f, 1f)) / STAGES.size).coerceAtMost(1f)
    val target = if (vm.busy) (vm.current - 1 + file) / total else 0f
    val level by animateFloatAsState(target.coerceIn(0f, 1f), spring(1f, 40f), label = "level")
    val phase by rememberInfiniteTransition(label = "w").animateFloat(0f, (2 * PI).toFloat(),
        infiniteRepeatable(tween(if (vm.busy) 1600 else 4200, easing = LinearEasing)), label = "p")
    val dim = MaterialTheme.colorScheme.surfaceVariant
    Box(Modifier.size(260.dp).clip(CircleShape).clickable(onClick = onClick), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.width * 0.39f
            STAGES.indices.forEach {
                val ang = (it * 2 * PI / STAGES.size - PI / 2).toFloat()
                val on = vm.busy && it <= vm.stage
                val pulse = if (vm.busy && it == vm.stage) 1.5f + 0.4f * sin(phase * 2) else 1f
                drawCircle(if (on) Pink else dim, 4.dp.toPx() * pulse,
                    center + Offset(cos(ang), sin(ang)) * (size.width * 0.46f))
            }
            drawCircle(dim, r)
            val circle = Path().apply { addOval(Rect(center, r)) }
            clipPath(circle) {
                val base = center.y + r - 2 * r * (0.18f + 0.82f * level)
                listOf(0f to 0.45f, 2f to 1f).forEach { (shift, alpha) ->
                    val wave = Path().apply {
                        moveTo(0f, size.height)
                        for (i in 0..48) {
                            val x = size.width * i / 48
                            lineTo(x, base + sin(i / 48f * 9f + phase + shift) * 7.dp.toPx())
                        }
                        lineTo(size.width, size.height); close()
                    }
                    drawPath(wave, Glow, alpha = alpha)
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (vm.busy) "${(level * 100).toInt()}%" else if (vm.queue.isEmpty()) "+" else "Mulai",
                style = MaterialTheme.typography.displaySmall)
            if (vm.busy) Text("File ${vm.current} dari ${vm.queue.size}. Ketuk untuk berhenti",
                Modifier.width(140.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun Past(open: Long?, onOpen: (Long?) -> Unit) {
    val ctx = LocalContext.current
    if (History.list.isEmpty()) Box(Modifier.fillMaxSize(), Alignment.Center) {
        Text("Hasil konversi akan tersimpan di sini")
    } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        items(History.list, key = { it.time }) { e ->
            Column(Modifier.animateItem().fillMaxWidth()
                .animateContentSize(spring(0.8f, 300f)).clickable { onOpen(if (open == e.time) null else e.time) }
                .padding(vertical = 12.dp)) {
                Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                Text("Preset ${e.preset}", style = MaterialTheme.typography.labelSmall)
                Canvas(Modifier.fillMaxWidth().height(28.dp).padding(top = 6.dp)) {
                    val w = size.width / e.after.wave.size
                    val top = max(e.after.wave.max(), 0.01f)
                    e.after.wave.forEachIndexed { i, v ->
                        val h = v / top * size.height
                        drawRect(Glow, Offset(i * w, (size.height - h) / 2), Size(w * 0.6f, h))
                    }
                }
                if (open == e.time) {
                    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton({ Player.toggle(ctx, e.source, e.output) }) {
                            Text(if (Player.playing == e.source) "■ Stop" else "▶ Asli")
                        }
                        Button({ Player.toggle(ctx, e.output, e.source) }) {
                            Text(if (Player.playing == e.output) "■ Stop" else "▶ Hasil")
                        }
                        TextButton({ Player.stop(); History.delete(ctx, e) }) { Text("Hapus") }
                    }
                    Comparison(e.before, e.after)
                }
            }
        }
    }
}
