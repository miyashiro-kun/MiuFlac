package com.ian.miuflac

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.*
import kotlinx.coroutines.launch

/** "Tambah" panel: two liquid drops to choose from, then the link field in the same panel. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddSheet(onFile: () -> Unit, onLink: (String) -> Unit, onClose: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var typing by rememberSaveable { mutableStateOf(false) }
    var link by rememberSaveable { mutableStateOf("") }
    // slide the panel away first, then act
    fun finish(action: () -> Unit) {
        scope.launch { sheet.hide(); onClose(); action() }
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = sheet,
        shape = RoundedCornerShape(topStart = 40.dp, topEnd = 40.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        AnimatedContent(typing, Modifier.verticalScroll(rememberScrollState()), label = "add", transitionSpec = {
            val d = if (targetState) 1 else -1
            (slideInHorizontally { it * d } + fadeIn()) togetherWith (slideOutHorizontally { -it * d } + fadeOut())
        }) { form ->
            Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(if (form) "Tempel link" else "Tambah lagu", style = MaterialTheme.typography.headlineSmall)
                if (!form) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Choice("Pilih file", "Lagu dari HP ini", false, Modifier.weight(1f)) { finish(onFile) }
                    Choice("Tempel link", "YouTube atau link audio", true, Modifier.weight(1f)) { typing = true }
                } else LinkForm(link, { link = it }, { typing = false }) { val text = link; finish { onLink(text) } }
            }
        }
    }
}

@Composable
private fun Choice(title: String, note: String, isLink: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val phase by rememberInfiniteTransition(label = "c").animateFloat(0f, (2 * PI).toFloat(),
        infiniteRepeatable(tween(3200, easing = LinearEasing)), label = "cp")
    // the liquid pours in when the panel opens
    val fill = remember { Animatable(0f) }
    LaunchedEffect(Unit) { fill.animateTo(0.68f, spring(0.55f, 60f)) }
    Column(modifier.clip(RoundedCornerShape(32.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
        .clickable(onClick = onClick).padding(12.dp, 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val dim = MaterialTheme.colorScheme.surfaceVariant
        Canvas(Modifier.size(96.dp).clip(CircleShape)) {
            drawRect(dim)
            val base = size.height * (1 - fill.value)
            val wave = Path().apply {
                moveTo(0f, size.height)
                for (i in 0..24) lineTo(size.width * i / 24,
                    base + sin(i / 24f * 7f + phase + if (isLink) 2f else 0f) * 5.dp.toPx())
                lineTo(size.width, size.height); close()
            }
            drawPath(wave, Glow)
            val line = Stroke(4.dp.toPx(), cap = StrokeCap.Round)
            val u = size.width / 24
            if (isLink) rotate(-45f) {
                // two chain loops
                val loop = Size(u * 8, u * 5)
                val round = CornerRadius(u * 2.5f)
                drawRoundRect(Color.White, Offset(u * 5.5f, u * 9.5f), loop, round, style = line)
                drawRoundRect(Color.White, Offset(u * 10.5f, u * 9.5f), loop, round, style = line)
            } else {
                // a music note
                drawCircle(Color.White, u * 2, Offset(u * 9.5f, u * 16))
                drawLine(Color.White, Offset(u * 11.2f, u * 16), Offset(u * 11.2f, u * 7), 4.dp.toPx(), StrokeCap.Round)
                drawLine(Color.White, Offset(u * 11.2f, u * 7), Offset(u * 16, u * 9.5f), 4.dp.toPx(), StrokeCap.Round)
            }
        }
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(note, textAlign = TextAlign.Center, minLines = 2, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LinkForm(text: String, onText: (String) -> Unit, onBack: () -> Unit, onSubmit: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val url = Importer.link(text)
    val kind = when {
        text.isBlank() -> "Bisa video YouTube, playlist, atau link file audio"
        url == null -> "Belum ada link di teks itu"
        Importer.isPlaylist(url) -> "Playlist YouTube terdeteksi"
        Importer.isYouTube(url) -> "Video YouTube terdeteksi"
        else -> "Link audio terdeteksi"
    }
    OutlinedTextField(text, onText, Modifier.fillMaxWidth(), singleLine = true, shape = CircleShape,
        placeholder = { Text("https://…") },
        trailingIcon = {
            if (text.isEmpty()) TextButton({ clipboard.getText()?.let { onText(it.text) } }) { Text("Tempel") }
            else TextButton({ onText("") }) { Text("Hapus") }
        })
    Text(kind, Modifier.animateContentSize(), style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Box(Modifier.fillMaxWidth().height(56.dp).alpha(if (url != null) 1f else 0.4f).clip(CircleShape).background(Glow)
        .clickable(enabled = url != null, onClick = onSubmit), Alignment.Center) {
        Text("Unduh", color = Color.White, style = MaterialTheme.typography.titleMedium)
    }
    TextButton(onBack, Modifier.fillMaxWidth()) { Text("Kembali") }
}
