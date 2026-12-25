package com.ian.miuflac

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.mutableStateListOf
import java.io.*

class Entry(val time: Long, val name: String, val source: Uri, val output: Uri, val preset: String,
            val before: Stats, val after: Stats)

/** Finished conversions, newest first, one small file each. */
object History {
    val list = mutableStateListOf<Entry>()
    private var loaded = false
    private fun dir(ctx: Context) = File(ctx.filesDir, "history").apply { mkdirs() }

    private fun DataOutputStream.floats(a: FloatArray) { writeInt(a.size); a.forEach { writeFloat(it) } }
    private fun DataInputStream.floats() = FloatArray(readInt()) { readFloat() }
    private fun DataOutputStream.stats(s: Stats) { floats(s.spectrum); floats(s.wave); writeDouble(s.lufs); writeDouble(s.truePeak) }
    private fun DataInputStream.stats() = Stats(floats(), floats(), readDouble(), readDouble())

    @Synchronized
    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        dir(ctx).listFiles()?.sortedByDescending { it.name }?.forEach { f ->
            runCatching {
                DataInputStream(f.inputStream().buffered()).use {
                    list.add(Entry(it.readLong(), it.readUTF(), Uri.parse(it.readUTF()), Uri.parse(it.readUTF()),
                        it.readUTF(), it.stats(), it.stats()))
                }
            }
        }
    }

    fun add(ctx: Context, e: Entry) {
        // keep the original playable after a restart
        runCatching { ctx.contentResolver.takePersistableUriPermission(e.source, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        runCatching {
            DataOutputStream(File(dir(ctx), e.time.toString()).outputStream().buffered()).use {
                it.writeLong(e.time); it.writeUTF(e.name); it.writeUTF(e.source.toString())
                it.writeUTF(e.output.toString()); it.writeUTF(e.preset); it.stats(e.before); it.stats(e.after)
            }
        }
        list.add(0, e)
        while (list.size > 50) delete(ctx, list.last())
    }

    fun clear(ctx: Context) { list.toList().forEach { delete(ctx, it) } }

    fun delete(ctx: Context, e: Entry) { File(dir(ctx), e.time.toString()).delete(); list.remove(e) }
}
