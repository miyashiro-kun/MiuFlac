package com.ian.miuflac

import android.content.Context
import android.net.Uri
import java.io.*

/** Keeps the queue and the list of finished songs on disk, so a killed app can carry on. */
object Store {
    private fun queueFile(ctx: Context) = File(ctx.filesDir, "queue")
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("done", Context.MODE_PRIVATE)

    fun save(ctx: Context, items: List<Item>) {
        runCatching {
            val temp = File(ctx.filesDir, "queue.tmp")
            DataOutputStream(temp.outputStream().buffered()).use { out ->
                out.writeInt(items.size)
                items.forEach {
                    out.writeUTF(it.uri.toString()); out.writeUTF(it.name); out.writeUTF(it.link.orEmpty())
                    out.writeBoolean(it.status == "Selesai"); out.writeUTF(it.output?.toString().orEmpty())
                }
            }
            temp.renameTo(queueFile(ctx)) // replaced in one step, never left half written
        }
    }

    fun load(ctx: Context): List<Item> = runCatching {
        DataInputStream(queueFile(ctx).inputStream().buffered()).use { input ->
            List(input.readInt()) {
                Item(Uri.parse(input.readUTF()), input.readUTF(), input.readUTF().ifEmpty { null }).apply {
                    val done = input.readBoolean()
                    val saved = input.readUTF()
                    if (done) { status = "Selesai"; output = Uri.parse(saved) }
                }
            }
        }.filter { it.uri.scheme != "file" || File(it.uri.path!!).exists() }
    }.getOrDefault(emptyList())

    // a different format or preset counts as a new job
    private fun job(source: String, s: Settings) = "$source|${s.format.name}|${s.preset.name}"

    fun finished(ctx: Context, source: String, s: Settings, output: Uri) =
        prefs(ctx).edit().putString(job(source, s), output.toString()).apply()

    /** The earlier result for this song, or null if there is none or its file is gone. */
    fun result(ctx: Context, source: String, s: Settings): Uri? {
        val uri = prefs(ctx).getString(job(source, s), null)?.let(Uri::parse) ?: return null
        val exists = runCatching { ctx.contentResolver.openFileDescriptor(uri, "r")!!.close() }.isSuccess
        return if (exists) uri else null
    }
}
