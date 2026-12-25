package com.ian.miuflac

import android.content.Context
import android.media.*
import android.net.Uri
import java.nio.ByteOrder

class Audio(val rate: Int, val ch: Array<FloatArray>)

object Decoder {
    init { System.loadLibrary("miuflac") }
    private external fun decodeMp3(data: ByteArray, info: IntArray): FloatArray?

    /** [progress] gets 0..1, or -1 when the decoder cannot report it. */
    fun decode(ctx: Context, uri: Uri, progress: (Float) -> Unit): Audio {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(ctx, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")
            } ?: error("No audio track")
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            if (mime == "audio/mpeg") {
                progress(-1f)
                val info = IntArray(2)
                val bytes = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                val pcm = decodeMp3(bytes, info) ?: error("MP3 decode failed")
                return split(listOf(pcm), info[0], info[1])
            }
            extractor.selectTrack(track)
            return mediaCodec(extractor, format, mime, progress)
        } finally { extractor.release() }
    }

    private fun mediaCodec(ex: MediaExtractor, format: MediaFormat, mime: String, progress: (Float) -> Unit): Audio {
        val duration = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
        format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_FLOAT)
        val codec = MediaCodec.createDecoderByType(mime)
        val chunks = ArrayList<FloatArray>()
        var out = format
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            while (true) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                        inputDone = n < 0
                        codec.queueInputBuffer(i, 0, maxOf(n, 0), maxOf(ex.sampleTime, 0),
                            if (inputDone) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        ex.advance()
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) out = codec.outputFormat
                if (o < 0) continue
                out = codec.getOutputFormat(o)
                val b = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                b.position(info.offset); b.limit(info.offset + info.size)
                val enc = if (out.containsKey(MediaFormat.KEY_PCM_ENCODING))
                    out.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                chunks += when (enc) {
                    AudioFormat.ENCODING_PCM_FLOAT -> FloatArray(info.size / 4).also { b.asFloatBuffer().get(it) }
                    AudioFormat.ENCODING_PCM_16BIT -> b.asShortBuffer().let { s -> FloatArray(s.remaining()) { s.get() / 32768f } }
                    else -> error("Unsupported PCM encoding $enc")
                }
                codec.releaseOutputBuffer(o, false)
                progress(if (duration > 0) (info.presentationTimeUs.toFloat() / duration).coerceIn(0f, 1f) else -1f)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } finally { codec.release() }
        return split(chunks, out.getInteger(MediaFormat.KEY_SAMPLE_RATE), out.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
    }

    /** Deinterleave; keeps at most the first two channels. */
    private fun split(chunks: List<FloatArray>, rate: Int, channels: Int): Audio {
        val frames = chunks.sumOf { it.size } / channels
        require(frames > 0) { "Empty audio" }
        val ch = Array(minOf(channels, 2)) { FloatArray(frames) }
        var n = 0
        for (c in chunks) for (v in c) {
            val k = n % channels
            if (k < ch.size && n / channels < frames) ch[k][n / channels] = v
            n++
        }
        return Audio(rate, ch)
    }
}
