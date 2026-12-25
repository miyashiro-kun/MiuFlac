package com.ian.miuflac

import android.media.*
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

object Encoder {
    /** WAV (PCM 16/24-bit). */
    fun wav(audio: Audio, os: OutputStream, bits: Int, progress: (Float) -> Unit) {
        val ch = audio.ch.size; val total = audio.ch[0].size; val width = bits / 8
        val size = total * ch * width
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + size + (size and 1)).put("WAVEfmt ".toByteArray())
        h.putInt(16).putShort(1).putShort(ch.toShort()).putInt(audio.rate).putInt(audio.rate * ch * width)
        h.putShort((ch * width).toShort()).putShort(bits.toShort()).put("data".toByteArray()).putInt(size)
        os.write(h.array())
        val scale = 1 shl (bits - 1)
        for (i in 0 until total) {
            if (i and 0xFFFF == 0) progress(i.toFloat() / total)
            for (a in audio.ch) {
                val v = (a[i] * scale).roundToInt().coerceIn(-scale, scale - 1)
                for (b in 0 until width) os.write(v shr (8 * b))
            }
        }
        if (size and 1 == 1) os.write(0)
    }

    /** AIFF (big-endian PCM 16/24-bit). */
    fun aiff(audio: Audio, os: OutputStream, bits: Int, progress: (Float) -> Unit) {
        val ch = audio.ch.size; val total = audio.ch[0].size; val width = bits / 8
        val size = total * ch * width
        val high = 31 - Integer.numberOfLeadingZeros(audio.rate)
        val h = ByteBuffer.allocate(54)
        h.put("FORM".toByteArray()).putInt(46 + size + (size and 1)).put("AIFFCOMM".toByteArray())
        h.putInt(18).putShort(ch.toShort()).putInt(total).putShort(bits.toShort())
        h.putShort((16383 + high).toShort()).putLong(audio.rate.toLong() shl (63 - high)) // 80-bit float
        h.put("SSND".toByteArray()).putInt(8 + size).putInt(0).putInt(0)
        os.write(h.array())
        val scale = 1 shl (bits - 1)
        for (i in 0 until total) {
            if (i and 0xFFFF == 0) progress(i.toFloat() / total)
            for (a in audio.ch) {
                val v = (a[i] * scale).roundToInt().coerceIn(-scale, scale - 1)
                for (b in width - 1 downTo 0) os.write(v shr (8 * b))
            }
        }
        if (size and 1 == 1) os.write(0)
    }

    fun mp3(audio: Audio, os: OutputStream, kbps: Int, progress: (Float) -> Unit) {
        val total = audio.ch[0].size
        val h = Mp3.open(audio.rate, audio.ch.size, kbps)
        check(h != 0L) { "Encoder MP3 gagal dibuka" }
        val out = ByteArray(32768)
        var done = false
        try {
            var pos = 0
            while (pos < total) {
                progress(pos.toFloat() / total)
                val n = min(8192, total - pos)
                val size = Mp3.encode(h, audio.ch[0], audio.ch[audio.ch.size - 1], pos, n, out)
                check(size >= 0) { "Encode MP3 gagal" }
                os.write(out, 0, size); pos += n
            }
            done = true
        } finally {
            val size = Mp3.flush(h, out) // also frees the encoder
            if (done && size > 0) os.write(out, 0, size)
        }
    }

    /** AAC (M4A) or Opus (Ogg) through the system encoder, written to [file]. */
    fun lossy(audio: Audio, format: OutFormat, kbps: Int, file: File, progress: (Float) -> Unit) {
        val ch = audio.ch.size; val total = audio.ch[0].size
        val opus = format == OutFormat.OPUS
        val amr = format == OutFormat.AMR
        val muxed = opus || format == OutFormat.M4A
        val mime = if (opus) "audio/opus" else if (amr) "audio/amr-wb" else "audio/mp4a-latm"
        val config = MediaFormat.createAudioFormat(mime, audio.rate, ch).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, if (amr) 23850 else kbps * 1000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            if (!opus && !amr) setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        }
        val codec = MediaCodec.createEncoderByType(mime)
        var muxer: MediaMuxer? = null
        val raw = if (muxed) null else file.outputStream().buffered()
        try {
            codec.configure(config, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val mux = if (!muxed) null else MediaMuxer(file.path, if (opus) MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG
                else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mux
            if (amr) raw?.write("#!AMR-WB\n".toByteArray())
            val rates = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000)
            val info = MediaCodec.BufferInfo()
            var track = -1; var pos = 0; var sent = false
            while (true) {
                if (!sent) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val b = codec.getInputBuffer(i)!!.order(ByteOrder.nativeOrder())
                        b.clear()
                        val n = min(b.capacity() / (2 * ch), total - pos)
                        for (k in pos until pos + n) for (a in audio.ch)
                            b.putShort((a[k] * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
                        sent = n == 0
                        codec.queueInputBuffer(i, 0, n * 2 * ch, pos * 1_000_000L / audio.rate,
                            if (sent) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        pos += n
                        progress(pos.toFloat() / total)
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (mux != null) { track = mux.addTrack(codec.outputFormat); mux.start() }
                }
                if (o < 0) continue
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0)
                {
                    val data = codec.getOutputBuffer(o)!!
                    if (mux != null) mux.writeSampleData(track, data, info) else {
                        data.position(info.offset); data.limit(info.offset + info.size)
                        if (!amr) { // ADTS header in front of every AAC frame
                            val len = info.size + 7
                            intArrayOf(0xFF, 0xF1, 0x40 or (rates.indexOf(audio.rate) shl 2) or (ch shr 2),
                                ((ch and 3) shl 6) or (len shr 11), (len shr 3) and 255,
                                ((len and 7) shl 5) or 0x1F, 0xFC).forEach { raw!!.write(it) }
                        }
                        val bytes = ByteArray(info.size); data.get(bytes); raw!!.write(bytes)
                    }
                }
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            mux?.stop()
        } finally {
            runCatching { muxer?.release() }
            raw?.close()
            codec.release()
        }
    }

    /** Windowed-sinc resampler with a 512-phase table. */
    fun resample(audio: Audio, rate: Int): Audio {
        if (rate == audio.rate) return audio
        val step = audio.rate.toDouble() / rate
        val fc = min(1.0, 1 / step) * 0.95
        val half = ceil(16 / fc).toInt()
        val table = Array(513) { p ->
            val h = FloatArray(2 * half) { k ->
                val t = k - half + 1 - p / 512.0
                val x = PI * t * fc
                val sinc = if (abs(x) < 1e-9) 1.0 else sin(x) / x
                (sinc * (0.42 + 0.5 * cos(PI * t / half) + 0.08 * cos(2 * PI * t / half))).toFloat()
            }
            val sum = h.sum()
            FloatArray(h.size) { h[it] / sum }
        }
        val length = (audio.ch[0].size / step).toInt()
        return Audio(rate, Array(audio.ch.size) { c ->
            val a = audio.ch[c]
            FloatArray(length) { n ->
                val t = n * step
                val i = t.toInt()
                val h = table[((t - i) * 512).roundToInt()]
                var v = 0f
                for (k in h.indices) { val j = i + k - half + 1; if (j >= 0 && j < a.size) v += a[j] * h[k] }
                v
            }
        })
    }
}

object Mp3 {
    init { System.loadLibrary("miuflac") }
    external fun open(rate: Int, channels: Int, kbps: Int): Long
    external fun encode(handle: Long, left: FloatArray, right: FloatArray, offset: Int, count: Int, out: ByteArray): Int
    external fun flush(handle: Long, out: ByteArray): Int
}
