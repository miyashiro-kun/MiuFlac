package com.ian.miuflac

import android.content.Context
import android.media.*
import android.net.Uri
import androidx.compose.runtime.*

object Player {
    var playing by mutableStateOf<Uri?>(null); private set
    private var media: MediaPlayer? = null
    private var ready = false
    private var release: (() -> Unit)? = null

    val position: Int get() = if (ready) runCatching { media!!.currentPosition }.getOrDefault(0) else 0
    val duration: Int get() = if (ready) runCatching { media!!.duration }.getOrDefault(0) else 0
    fun seek(ms: Int) { if (ready) runCatching { media?.seekTo(ms) } }

    /** [from] is the other version of the same song: switching keeps the position. */
    fun toggle(ctx: Context, uri: Uri, from: Uri?) {
        val at = if (from != null && playing == from) position else 0
        val same = playing == uri
        stop()
        if (same) return
        val audio = ctx.getSystemService(AudioManager::class.java)
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener {
                when (it) {
                    AudioManager.AUDIOFOCUS_LOSS -> stop()
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (ready) media?.pause()
                    AudioManager.AUDIOFOCUS_GAIN -> if (ready) media?.start()
                }
            }.build()
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        release = { audio.abandonAudioFocusRequest(focus) }
        val m = MediaPlayer()
        media = m; playing = uri
        runCatching {
            m.setAudioAttributes(attributes)
            m.setDataSource(ctx.applicationContext, uri)
            m.setOnPreparedListener { ready = true; it.seekTo(at); it.start() }
            m.setOnCompletionListener { stop() }
            m.setOnErrorListener { _, _, _ -> stop(); true }
            m.prepareAsync()
        }.onFailure { stop() }
    }

    fun stop() {
        ready = false; media?.release(); media = null; playing = null
        release?.invoke(); release = null
    }
}
