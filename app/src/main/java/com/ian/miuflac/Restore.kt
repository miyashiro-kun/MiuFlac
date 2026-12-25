package com.ian.miuflac

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.*

/**
 * Apollo restoration (ONNX export by aruiki, original by Kai Li and Yi Luo, CC BY-SA 4.0).
 * The model takes the STFT as re, im [batch, 442, frames]: 44.1 kHz, Hann 882, hop 441.
 */
object Restore {
    const val RATE = 44100
    private const val WIN = 882
    private const val HOP = 441
    private const val BINS = 442
    private const val CHUNK = HOP * 300 // 3 s
    private const val OVERLAP = HOP * 50
    private const val FRAMES = CHUNK / HOP + 1

    private val cosT = FloatArray(WIN) { cos(2 * PI * it / WIN).toFloat() }
    private val sinT = FloatArray(WIN) { sin(2 * PI * it / WIN).toFloat() }
    private val hann = FloatArray(WIN) { 0.5f - 0.5f * cosT[it] }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("restore", Context.MODE_PRIVATE)
    fun bundled(ctx: Context) = ctx.assets.list("")?.contains("restore.onnx") == true
    fun enabled(ctx: Context) = bundled(ctx) && prefs(ctx).getBoolean("on", true)
    fun setEnabled(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("on", on).apply()

    private fun model(ctx: Context): File {
        val file = File(ctx.filesDir, "apollo.onnx")
        if (!file.exists()) {
            val tmp = File(ctx.filesDir, "apollo.tmp")
            ctx.assets.open("restore.onnx").use { i -> tmp.outputStream().use { i.copyTo(it) } }
            check(tmp.renameTo(file))
        }
        return file
    }

    private fun stft(x: FloatArray, b: Int, re: FloatArray, im: FloatArray) {
        val frame = FloatArray(WIN)
        for (t in 0 until FRAMES) {
            for (n in 0 until WIN) {
                var i = t * HOP - HOP + n // centred frames with reflected edges
                if (i < 0) i = -i
                if (i >= CHUNK) i = 2 * CHUNK - 2 - i
                frame[n] = x[i] * hann[n]
            }
            for (k in 0 until BINS) {
                var r = 0f; var m = 0f; var p = 0
                for (n in 0 until WIN) {
                    r += frame[n] * cosT[p]; m -= frame[n] * sinT[p]
                    p += k; if (p >= WIN) p -= WIN
                }
                val at = (b * BINS + k) * FRAMES + t
                re[at] = r; im[at] = m
            }
        }
    }

    private fun istft(re: FloatArray, im: FloatArray, b: Int): FloatArray {
        val y = FloatArray(CHUNK)
        val norm = FloatArray(CHUNK)
        for (t in 0 until FRAMES) for (n in 0 until WIN) {
            val i = t * HOP - HOP + n
            if (i < 0 || i >= CHUNK) continue
            val base = b * BINS * FRAMES + t
            var v = re[base] + re[base + HOP * FRAMES] * (if (n % 2 == 0) 1 else -1)
            var p = n
            for (k in 1 until HOP) {
                v += 2 * (re[base + k * FRAMES] * cosT[p] - im[base + k * FRAMES] * sinT[p])
                p += n; if (p >= WIN) p -= WIN
            }
            y[i] += v / WIN * hann[n]
            norm[i] += hann[n] * hann[n]
        }
        for (i in y.indices) if (norm[i] > 1e-8f) y[i] /= norm[i]
        return y
    }

    /** Replaces the samples in place, in overlapping 3 s chunks to limit memory. */
    fun process(ctx: Context, audio: Audio, progress: (Float) -> Unit) {
        val env = OrtEnvironment.getEnvironment()
        val channels = audio.ch.size
        val total = audio.ch[0].size
        val shape = longArrayOf(channels.toLong(), BINS.toLong(), FRAMES.toLong())
        env.createSession(model(ctx).path, OrtSession.SessionOptions()).use { session ->
            var start = 0
            var tail: List<FloatArray>? = null
            while (start < total) {
                progress(start.toFloat() / total)
                val re = FloatArray(channels * BINS * FRAMES)
                val im = FloatArray(re.size)
                audio.ch.forEachIndexed { c, a ->
                    val x = FloatArray(CHUNK)
                    a.copyInto(x, 0, start, min(total, start + CHUNK))
                    stft(x, c, re, im)
                }
                OnnxTensor.createTensor(env, FloatBuffer.wrap(re), shape).use { r ->
                    OnnxTensor.createTensor(env, FloatBuffer.wrap(im), shape).use { i ->
                        session.run(mapOf("re" to r, "im" to i)).use { out ->
                            check(out.size() == 2) { "Output model tidak cocok" }
                            (out[0] as OnnxTensor).floatBuffer.get(re)
                            (out[1] as OnnxTensor).floatBuffer.get(im)
                        }
                    }
                }
                val last = start + CHUNK >= total
                val keep = if (last) total - start else CHUNK - OVERLAP
                val next = ArrayList<FloatArray>()
                audio.ch.forEachIndexed { c, a ->
                    val y = istft(re, im, c)
                    val old = tail?.get(c)
                    for (i in 0 until keep) {
                        var v = y[i]
                        if (old != null && i < old.size) {
                            val w = i.toFloat() / old.size // crossfade the seam
                            v = old[i] * (1 - w) + v * w
                        }
                        a[start + i] = v
                    }
                    if (!last) next.add(y.copyOfRange(CHUNK - OVERLAP, CHUNK))
                }
                if (last) break
                tail = next
                start += CHUNK - OVERLAP
            }
        }
        progress(1f)
    }
}
