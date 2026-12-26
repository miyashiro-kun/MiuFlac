package com.ian.miuflac

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.stream.ContentAvailability
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

private const val AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"
private const val MAX_VIDEOS = 200
private const val MAX_BYTES = 500L * 1024 * 1024

/** Brings shared audio (direct link, YouTube link or another app's file) into app storage. */
object Importer {
    private fun root(ctx: Context) = File(ctx.filesDir, "downloads")

    /** First web link inside shared text, which often carries a title as well. */
    fun link(text: String): String? =
        Regex("""https?://\S+""", RegexOption.IGNORE_CASE).find(text)?.value?.trimEnd('.', ',', ')', '"')

    fun isYouTube(url: String): Boolean {
        val host = Uri.parse(url).host?.lowercase() ?: return false
        return host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com")
    }

    /** Same video, same key, however the link is written. */
    fun key(url: String): String {
        if (!isYouTube(url)) return url
        val uri = Uri.parse(url)
        return "yt:" + (uri.getQueryParameter("v") ?: uri.lastPathSegment ?: url)
    }

    fun isPlaylist(url: String): Boolean {
        val uri = Uri.parse(url)
        return isYouTube(url) && uri.path == "/playlist" && uri.getQueryParameter("list") != null
    }

    /** Video links of a playlist, and how many members-only or paid videos were left out. */
    fun playlist(url: String): Pair<List<String>, Int> {
        init()
        val info = PlaylistInfo.getInfo(url)
        val items = ArrayList(info.relatedItems)
        var next = info.nextPage
        while (Page.isValid(next) && items.size < MAX_VIDEOS) {
            val page = PlaylistInfo.getMoreItems(ServiceList.YouTube, url, next)
            items.addAll(page.items)
            next = page.nextPage
        }
        val videos = items.take(MAX_VIDEOS)
        val open = videos.filter {
            it.contentAvailability != ContentAvailability.MEMBERSHIP &&
                it.contentAvailability != ContentAvailability.PAID
        }
        require(videos.isNotEmpty()) { "Playlist kosong atau private" }
        return open.map { it.url }.distinct() to (videos.size - open.size)
    }

    /** Removes downloads that neither the queue nor the history points to. */
    fun prune(ctx: Context, keep: Set<Uri>) {
        root(ctx).listFiles()?.forEach { dir ->
            if (dir.listFiles()?.none { Uri.fromFile(it) in keep } != false) dir.deleteRecursively()
        }
    }

    fun fromLink(ctx: Context, url: String, progress: (Float) -> Unit): File {
        if (!isYouTube(url)) return direct(ctx, url, progress)
        var attempt = 0
        while (true) {
            try {
                return youtube(ctx, url, progress)
            } catch (e: IllegalStateException) {
                // the stream address is sometimes refused; wait a bit and ask for a new one
                if (e.message?.contains("HTTP 403") != true || ++attempt >= 4) throw e
                Thread.sleep(1500L * attempt)
            }
        }
    }

    fun fromUri(ctx: Context, uri: Uri, progress: (Float) -> Unit): File {
        // only content:, so another app cannot point us at our own private files
        require(uri.scheme == "content") { "File tidak didukung" }
        var name = "audio"
        var size = -1L
        ctx.contentResolver.query(uri, null, null, null, null)?.use {
            if (it.moveToFirst()) {
                val n = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (n >= 0) name = it.getString(n) ?: name
                val s = it.getColumnIndex(OpenableColumns.SIZE)
                if (s >= 0 && !it.isNull(s)) size = it.getLong(s)
            }
        }
        return save(ctx, name) { file ->
            ctx.contentResolver.openInputStream(uri)!!.use { copy(it, file, 0, size, progress) }
        }
    }

    private fun save(ctx: Context, name: String, write: (File) -> Unit): File {
        val dir = File(root(ctx), System.currentTimeMillis().toString()).apply { mkdirs() }
        val clean = name.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_").trim().trimStart('.')
        val ext = clean.substringAfterLast('.', "").take(8)
        val base = (if (ext.isEmpty()) clean else clean.substringBeforeLast('.')).take(60).ifBlank { "audio" }
        val file = File(dir, if (ext.isEmpty()) base else "$base.$ext")
        try { write(file) } catch (e: Throwable) { dir.deleteRecursively(); throw e }
        return file
    }

    /** Appends [input] to [file]; [done] bytes are already there. Returns the new size. */
    private fun copy(input: InputStream, file: File, done: Long, total: Long, progress: (Float) -> Unit): Long {
        var n = done
        java.io.FileOutputStream(file, done > 0).use { out ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                n += read
                require(n <= MAX_BYTES) { "File lebih dari 500 MB" }
                out.write(buffer, 0, read)
                progress(if (total > 0) (n.toFloat() / total).coerceAtMost(1f) else -1f)
            }
        }
        return n
    }

    private fun open(url: String, range: String? = null, agent: String = AGENT): HttpURLConnection {
        var next = URL(url)
        repeat(6) {
            val c = next.openConnection() as HttpURLConnection
            c.connectTimeout = 20_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", agent)
            if (range != null) c.setRequestProperty("Range", range)
            val code = c.responseCode
            if (code !in listOf(301, 302, 303, 307, 308)) {
                if (code !in 200..299) { c.disconnect(); error("Server menjawab HTTP $code") }
                return c
            }
            next = URL(next, c.getHeaderField("Location") ?: error("Redirect tanpa tujuan"))
            c.disconnect()
        }
        error("Terlalu banyak redirect")
    }

    private fun direct(ctx: Context, url: String, progress: (Float) -> Unit): File {
        val c = open(url)
        try {
            val type = c.contentType?.substringBefore(';')?.trim()?.lowercase() ?: ""
            require(!type.startsWith("text/") && !type.startsWith("image/")) {
                "Link ini bukan link langsung ke file audio"
            }
            var name = URLUtil.guessFileName(c.url.toString(), c.getHeaderField("Content-Disposition"), type)
            // guessFileName falls back to .bin
            if (name.endsWith(".bin")) name = name.removeSuffix(".bin") +
                (MimeTypeMap.getSingleton().getExtensionFromMimeType(type)?.let { ".$it" } ?: "")
            val total = c.contentLengthLong
            return save(ctx, name) { file ->
                val n = c.inputStream.use { copy(it, file, 0, total, progress) }
                require(n > 0 && (total < 0 || n == total)) { "Unduhan terputus" }
            }
        } finally { c.disconnect() }
    }

    private var ready = false
    private fun init() { if (!ready) { NewPipe.init(Web); ready = true } }

    private fun youtube(ctx: Context, url: String, progress: (Float) -> Unit): File {
        init()
        val info = StreamInfo.getInfo(url)
        val streams = info.audioStreams.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
        // skip dubbed tracks when the original one is marked
        val original = streams.filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }
        val best = original.ifEmpty { streams }.maxByOrNull { it.averageBitrate }
            ?: error("Audio tidak tersedia (siaran langsung atau dibatasi)")
        val ext = best.format?.suffix ?: "m4a"
        // the stream server may refuse a client other than the one the address was made for
        val agent = when {
            YoutubeParsingHelper.isAndroidStreamingUrl(best.content) -> YoutubeParsingHelper.getAndroidUserAgent(null)
            YoutubeParsingHelper.isIosStreamingUrl(best.content) -> YoutubeParsingHelper.getIosUserAgent(null)
            else -> AGENT
        }
        return save(ctx, "${info.name.replace('.', ' ').take(60)}.$ext") { file ->
            // YouTube slows down one big request, so fetch in 1 MB pieces
            var done = 0L
            var total = -1L
            do {
                val c = open(best.content, "bytes=$done-${done + 1024 * 1024 - 1}", agent)
                try {
                    val partial = c.responseCode == 206
                    require(partial || done == 0L) { "Server menolak unduhan bertahap" }
                    if (total < 0) total = if (partial)
                        c.getHeaderField("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: -1L
                    else c.contentLengthLong
                    require(total > 0) { "Ukuran audio tidak diketahui" }
                    val before = done
                    done = c.inputStream.use { copy(it, file, done, total, progress) }
                    require(done > before) { "Unduhan terputus" }
                } finally { c.disconnect() }
            } while (done < total)
        }
    }

    /** HTTP client that NewPipeExtractor asks for. */
    private object Web : Downloader() {
        override fun execute(request: Request): Response {
            val c = URL(request.url()).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 20_000
                c.readTimeout = 30_000
                c.requestMethod = request.httpMethod()
                c.setRequestProperty("User-Agent", AGENT)
                request.headers().forEach { (key, values) ->
                    c.setRequestProperty(key, null)
                    values.forEach { c.addRequestProperty(key, it) }
                }
                request.dataToSend()?.let { data -> c.doOutput = true; c.outputStream.use { it.write(data) } }
                val code = c.responseCode
                if (code == 429) throw ReCaptchaException("YouTube meminta captcha, coba lagi nanti", request.url())
                val body = (if (code >= 400) c.errorStream else c.inputStream)
                    ?.bufferedReader()?.use { it.readText() } ?: ""
                return Response(code, c.responseMessage, c.headerFields.filterKeys { it != null }, body, c.url.toString())
            } finally { c.disconnect() }
        }
    }
}
