package com.ian.miuflac

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
internal val Glow = Brush.linearGradient(listOf(Violet, Pink))

@Composable
fun ConvertScreen(vm: Converter, onAdd: () -> Unit, onSettings: () -> Unit, onStart: () -> Unit, modifier: Modifier) {
    var tab by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf<Long?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var link by rememberSaveable { mutableStateOf<String?>(null) } // null = dialog closed
    Column(modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Tabs(tab) { tab = it }
            Spacer(Modifier.weight(1f))
            Box {
                TextButton({ menu = true }, enabled = !vm.busy) { Text("+ Tambah") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Pilih file") }, { menu = false; onAdd() })
                    DropdownMenuItem({ Text("Tempel link") }, { menu = false; link = "" })
                }
            }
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
    // a long playlist would stall if the phone went to sleep
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(vm.importing != null) {
        view.keepScreenOn = vm.importing != null
        onDispose { view.keepScreenOn = false }
    }
    link?.let { text ->
        AlertDialog(
            onDismissRequest = { link = null },
            title = { Text("Tempel link") },
            text = { OutlinedTextField(text, { link = it }, singleLine = true,
                label = { Text("Link audio atau YouTube") }) },
            confirmButton = { TextButton({ vm.importLink(text); link = null },
                enabled = text.isNotBlank()) { Text("Unduh") } },
            dismissButton = { TextButton({ link = null }) { Text("Batal") } })
    }
    if (confirm && vm.busy) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Hentikan konversi?") },
        text = { Text("File yang sedang diproses dibatalkan. Yang sudah selesai tetap tersimpan.") },
        confirmButton = { TextButton({ vm.stop(); confirm = false }) { Text("Hentikan") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Lanjutkan") } })
}

/** Underline that stretches like liquid: the leading edge moves faster than the trailing one. */
@Composable
private fun Tabs(tab: Int, onTab: (Int) -> Unit) {
    val fast = spring<androidx.compose.ui.unit.Dp>(0.65f, 500f)
    val slow = spring<androidx.compose.ui.unit.Dp>(0.8f, 120f)
    val left by animateDpAsState(if (tab == 0) 8.dp else 104.dp, if (tab == 0) fast else slow, label = "l")
    val right by animateDpAsState(if (tab == 0) 88.dp else 184.dp, if (tab == 1) fast else slow, label = "r")
    Box(Modifier.width(192.dp).height(48.dp)) {
        Row {
            listOf("Studio", "Riwayat").forEachIndexed { i, label ->
                val scale by animateFloatAsState(if (tab == i) 1.15f else 0.9f, spring(0.6f, 300f), label = "s")
                Box(Modifier.size(96.dp, 44.dp).clickable { onTab(i) }, Alignment.Center) {
                    Text(label, Modifier.scale(scale).alpha(if (tab == i) 1f else 0.5f),
                        style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        Box(Modifier.align(Alignment.BottomStart).offset(x = left).width((right - left).coerceAtLeast(8.dp))
            .height(5.dp).clip(CircleShape).background(Glow))
    }
}

@Composable
private fun Studio(vm: Converter, onStop: () -> Unit, onStart: () -> Unit, onAdd: () -> Unit, onDone: (Item) -> Unit) {
    Column(Modifier.fillMaxSize()) {
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        // centered while empty, then slides up to make room for the list
        val top by animateDpAsState(
            if (vm.queue.isEmpty()) ((maxHeight - 260.dp) / 2).coerceAtLeast(0.dp) else 28.dp,
            spring(0.75f, 140f), label = "top")
        LazyColumn(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
            item {
                Spacer(Modifier.height(top))
                Orb(vm) { if (vm.busy) onStop() else if (vm.queue.isEmpty()) onAdd() else onStart() }
            }
            item {
                val label = when {
                    vm.busy -> STAGES[vm.stage.coerceAtMost(STAGES.lastIndex)]
                    vm.importing != null -> vm.importing!!
                    vm.summary.isNotEmpty() -> vm.summary
                    vm.queue.isEmpty() -> "Tambahkan lagu untuk mulai"
                    else -> "${vm.queue.size} file siap, preset ${vm.settings.preset.label}"
                }
                AnimatedContent(label, Modifier.padding(vertical = 20.dp), label = "stage",
                    contentAlignment = Alignment.Center, transitionSpec = {
                        (slideInVertically { it } + fadeIn() + scaleIn(initialScale = 0.8f)) togetherWith
                            (slideOutVertically { -it } + fadeOut()) using SizeTransform(clip = false)
                    }) {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant) {
                        Text(it, Modifier.padding(20.dp, 10.dp), textAlign = TextAlign.Center)
                    }
                }
            }
            if (vm.importing != null) item {
                TextButton(vm::cancelDownloads) { Text("${vm.importing.orEmpty()}  •  Batalkan") }
            }
            if (vm.queue.isNotEmpty()) item {
                Card(Modifier.fillMaxWidth().animateContentSize(spring(0.8f, 300f)), shape = RoundedCornerShape(36.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.padding(start = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${vm.queue.size} file", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            TextButton(vm::clearQueue, enabled = !vm.busy) { Text("Bersihkan") }
                        }
                        vm.queue.forEach { item -> key(item.uri) {
                            Swipeable(!vm.busy, CircleShape, { vm.remove(item) }) { QueueRow(vm, item, onDone) }
                        } }
                    }
                }
            }
        }
    }
    // format choices stay pinned at the bottom
    if (!vm.busy) FormatMenu(vm)
    }
}

@Composable
private fun QueueRow(vm: Converter, item: Item, onDone: (Item) -> Unit) {
    val active = vm.busy && vm.queue.getOrNull(vm.current - 1) === item
    val a by animateFloatAsState(if (active || !vm.busy) 1f else 0.45f, label = "a")
    val glow by animateFloatAsState(if (active) 0.3f else 0f, tween(500), label = "g")
    Row(Modifier.fillMaxWidth().clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest)
        .background(Violet.copy(alpha = glow))
        .clickable(enabled = item.status == "Selesai") { onDone(item) }.alpha(a).padding(18.dp, 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (item.status == "Selesai") "Selesai, ketuk untuk bandingkan" else item.status,
                style = MaterialTheme.typography.labelSmall)
        }
        if (!vm.busy && item.status != "Selesai") Text("✕", Modifier.clickable { vm.remove(item) }.padding(8.dp))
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
    var ask by remember { mutableStateOf(false) }
    if (History.list.isEmpty()) Box(Modifier.fillMaxSize(), Alignment.Center) {
        Text("Hasil konversi akan tersimpan di sini")
    } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, 8.dp, 20.dp, 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${History.list.size} lagu", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
                TextButton({ ask = true }) { Text("Bersihkan riwayat") }
            }
        }
        items(History.list, key = { it.time }) { e ->
            val expanded = open == e.time
            val corner by animateDpAsState(if (expanded) 32.dp else 48.dp, label = "c")
            val spin by animateFloatAsState(if (expanded) 180f else 0f, spring(0.6f, 80f), label = "spin")
            // no swiping while open: the seek bar and graphs need horizontal drags
            Swipeable(!expanded, RoundedCornerShape(corner), {
                if (Player.playing == e.source || Player.playing == e.output) Player.stop()
                History.delete(ctx, e)
            }, Modifier.animateItem(placementSpec = null)) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(corner))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(12.dp)) {
                Row(Modifier.fillMaxWidth().clickable { onOpen(if (expanded) null else e.time) },
                    verticalAlignment = Alignment.CenterVertically) {
                    // the song's waveform wrapped into a disc
                    Canvas(Modifier.size(64.dp).rotate(spin)) {
                        val top = max(e.after.wave.max(), 0.01f)
                        for (i in 0 until 48) {
                            val a = (i * 2 * PI / 48).toFloat()
                            val dir = Offset(cos(a), sin(a))
                            val len = e.after.wave[i * e.after.wave.size / 48] / top * size.width * 0.24f
                            drawLine(Glow, center + dir * (size.width * 0.22f),
                                center + dir * (size.width * 0.24f + len), 2.dp.toPx(), StrokeCap.Round)
                        }
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        Text("Preset ${e.preset}, ${android.text.format.DateUtils.getRelativeTimeSpanString(e.time)}",
                            style = MaterialTheme.typography.labelSmall)
                    }
                }
                AnimatedVisibility(expanded,
                    enter = expandVertically(spring(0.85f, 250f)) + fadeIn(),
                    exit = shrinkVertically(spring(0.85f, 250f)) + fadeOut()) {
                  Column {
                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Pill(if (Player.playing == e.source) "■ Asli" else "▶ Asli", Player.playing == e.source) {
                            Player.toggle(ctx, e.source, e.output)
                        }
                        Pill(if (Player.playing == e.output) "■ Hasil" else "▶ Hasil", Player.playing == e.output) {
                            Player.toggle(ctx, e.output, e.source)
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton({ Player.stop(); History.delete(ctx, e) }) { Text("Hapus") }
                    }
                    if (Player.playing == e.source || Player.playing == e.output) SeekBar()
                    Comparison(e.before, e.after)
                  }
                }
            }
            }
        }
    }
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text("Bersihkan semua riwayat?") },
        text = { Text("Data perbandingan dihapus. File hasil konversi tetap ada.") },
        confirmButton = { TextButton({ Player.stop(); History.clear(ctx); ask = false }) { Text("Bersihkan") } },
        dismissButton = { TextButton({ ask = false }) { Text("Batal") } })
}

/** Swipe either way to remove. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Swipeable(enabled: Boolean, shape: Shape, onDismiss: () -> Unit, modifier: Modifier = Modifier,
                      content: @Composable () -> Unit) {
    val state = rememberSwipeToDismissBoxState()
    val dismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(state.currentValue) {
        if (state.currentValue != SwipeToDismissBoxValue.Settled) dismiss()
    }
    SwipeToDismissBox(state, modifier = modifier,
        enableDismissFromStartToEnd = enabled, enableDismissFromEndToStart = enabled,
        backgroundContent = {
            val side = state.dismissDirection
            if (side != SwipeToDismissBoxValue.Settled) Box(
                Modifier.fillMaxSize().clip(shape).background(MaterialTheme.colorScheme.errorContainer)
                    .padding(horizontal = 24.dp),
                if (side == SwipeToDismissBoxValue.StartToEnd) Alignment.CenterStart else Alignment.CenterEnd
            ) { Text("Hapus", color = MaterialTheme.colorScheme.onErrorContainer) }
        }) { content() }
}

@Composable
private fun SeekBar() {
    var position by remember { mutableIntStateOf(0) }
    var duration by remember { mutableIntStateOf(0) }
    var drag by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            position = Player.position; duration = Player.duration
            kotlinx.coroutines.delay(250)
        }
    }
    fun time(ms: Int) = android.text.format.DateUtils.formatElapsedTime(ms / 1000L)
    val max = duration.coerceAtLeast(1).toFloat()
    val value = (drag ?: position.toFloat()).coerceIn(0f, max)
    Column {
        Slider(value, { drag = it }, valueRange = 0f..max, onValueChangeFinished = {
            drag?.let { Player.seek(it.toInt()); position = it.toInt() }; drag = null
        })
        Text("${time(value.toInt())} / ${time(duration)}", style = MaterialTheme.typography.labelSmall)
    }
}

/** Each format is a small orb that fills with liquid when chosen, echoing the main button. */
@Composable
private fun FormatMenu(vm: Converter) {
    val s = vm.settings
    val phase by rememberInfiniteTransition(label = "f").animateFloat(0f, (2 * PI).toFloat(),
        infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "fp")
    val dim = MaterialTheme.colorScheme.surfaceVariant
    val formats = OutFormat.entries.filter { it != OutFormat.OPUS || android.os.Build.VERSION.SDK_INT >= 29 }
        .sortedBy { it.lossy }
    Column(Modifier.fillMaxWidth().padding(bottom = 20.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // full width, so orbs fade out at the screen edges instead of being cut off inside a gap
        val scroll = rememberScrollState()
        Row(Modifier.fadingEdges(scroll).horizontalScroll(scroll).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            formats.forEach { f ->
                val on = s.format == f
                val size by animateDpAsState(if (on) 78.dp else 60.dp, spring(0.5f, 300f), label = "size")
                val level by animateFloatAsState(if (on) 0.72f else 0f, spring(0.7f, 60f), label = "fill")
                Box(Modifier.size(size).clip(CircleShape).background(dim)
                    .clickable { vm.update(s.copy(format = f)) }, Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        if (level <= 0.01f) return@Canvas
                        val base = this.size.height * (1 - level)
                        val wave = Path().apply {
                            moveTo(0f, this@Canvas.size.height)
                            for (i in 0..24) lineTo(this@Canvas.size.width * i / 24,
                                base + sin(i / 24f * 7f + phase) * 4.dp.toPx())
                            lineTo(this@Canvas.size.width, this@Canvas.size.height); close()
                        }
                        drawPath(wave, Glow)
                    }
                    Text(f.label.substringBefore(' '), color = if (on) Color.White
                        else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Text(when (s.format) {
            OutFormat.AMR -> "Mono 16 kHz, untuk rekaman suara"
            OutFormat.FLAC -> "Lossless, tag dan cover ikut tersimpan"
            else -> if (s.format.lossy) "Lossy, ukuran file kecil" else "Lossless tanpa kompresi, ukuran besar"
        }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (s.format != OutFormat.AMR) AnimatedContent(s.format.lossy, Modifier.padding(horizontal = 20.dp), label = "quality") { lossy ->
            if (lossy) Quality(Bitrate.entries.map { "${it.kbps}" }, s.bitrate.ordinal, "kbps") {
                vm.update(s.copy(bitrate = Bitrate.entries[it]))
            } else Quality(BitDepth.entries.map { "${it.bits}-bit" }, s.depth.ordinal, "") {
                vm.update(s.copy(depth = BitDepth.entries[it]))
            }
        }
    }
}

/** Fades a side to transparent only while there is more to scroll in that direction. */
private fun Modifier.fadingEdges(scroll: ScrollState) = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val w = 40.dp.toPx()
        if (scroll.canScrollBackward) drawRect(
            Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), startX = 0f, endX = w),
            size = Size(w, size.height), blendMode = BlendMode.DstIn)
        if (scroll.canScrollForward) drawRect(
            Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = size.width - w, endX = size.width),
            topLeft = Offset(size.width - w, 0f), size = Size(w, size.height), blendMode = BlendMode.DstIn)
    }

/** A capsule with a gradient drop that slides to the selected value. */
@Composable
internal fun Quality(labels: List<String>, selected: Int, unit: String, onSelect: (Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().height(48.dp).clip(CircleShape)
        .background(MaterialTheme.colorScheme.surfaceVariant).padding(4.dp)) {
        val cell = maxWidth / labels.size
        val x by animateDpAsState(cell * selected, spring(0.6f, 250f), label = "drop")
        Box(Modifier.offset(x = x).width(cell).fillMaxHeight().clip(CircleShape).background(Glow))
        Row(Modifier.fillMaxSize()) {
            labels.forEachIndexed { i, text ->
                Box(Modifier.weight(1f).fillMaxHeight().clickable { onSelect(i) }, Alignment.Center) {
                    Text(if (i == selected && unit.isNotEmpty()) "$text $unit" else text,
                        color = if (i == selected) Color.White else MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
