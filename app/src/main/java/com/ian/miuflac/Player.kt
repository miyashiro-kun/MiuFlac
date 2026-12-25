package com.ian.miuflac

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.runtime.*

object Player {
    var playing by mutableStateOf<Uri?>(null); private set
    private var media: MediaPlayer? = null

    /** [from] is the other version of the same song: switching keeps the position. */
    fun toggle(ctx: Context, uri: Uri, from: Uri?) {
        val at = if (from != null && playing == from) runCatching { media?.currentPosition }.getOrNull() ?: 0 else 0
        val same = playing == uri
        stop()
        if (same) return
        val m = MediaPlayer()
        media = m; playing = uri
        runCatching {
            m.setDataSource(ctx.applicationContext, uri)
            m.setOnPreparedListener { it.seekTo(at); it.start() }
            m.setOnCompletionListener { stop() }
            m.prepareAsync()
        }.onFailure { stop() }
    }

    fun stop() { media?.release(); media = null; playing = null }
}
