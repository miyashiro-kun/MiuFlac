package com.ian.miuflac

import kotlin.math.*

/** Snapshot used for the before/after comparison. */
class Stats(
    val spectrum: FloatArray, // dB per log-spaced band, 30 Hz .. 20 kHz
    val wave: FloatArray,     // absolute peak per time bucket
    val lufs: Double,
    val truePeak: Double,
)

object Analysis {
    const val BANDS = 40
    private const val BUCKETS = 160
    private const val N = 4096

    fun of(audio: Audio): Stats {
        val ch = audio.ch
        val n = ch[0].size
        val wave = FloatArray(BUCKETS)
        for (a in ch) for (i in 0 until n) {
            val b = (i.toLong() * BUCKETS / n).toInt()
            wave[b] = max(wave[b], abs(a[i]))
        }
        return Stats(spectrum(audio), wave, Dsp.loudness(ch, audio.rate), Dsp.truePeakDb(ch))
    }

    /** Average power spectrum of up to 200 windows spread over the track (mean of channel powers). */
    private fun spectrum(audio: Audio): FloatArray {
        val n = audio.ch[0].size
        val power = DoubleArray(N / 2)
        val windows = (n / N).coerceIn(1, 200)
        val re = DoubleArray(N)
        val im = DoubleArray(N)
        for (w in 0 until windows) {
            val start = if (windows == 1) 0 else ((n - N).toLong() * w / (windows - 1)).toInt()
            for (a in audio.ch) {
                for (i in 0 until N) {
                    val x = if (start + i < n) a[start + i] else 0f
                    re[i] = x * (0.5 - 0.5 * cos(2 * PI * i / N))
                    im[i] = 0.0
                }
                fft(re, im)
                for (k in power.indices) power[k] += re[k] * re[k] + im[k] * im[k]
            }
        }
        val norm = windows * audio.ch.size * (N / 4.0) * (N / 4.0)
        val top = min(20000.0, audio.rate / 2.0)
        val hz = audio.rate.toDouble() / N
        return FloatArray(BANDS) { b ->
            val lo = 30 * (top / 30).pow(b.toDouble() / BANDS)
            val hi = 30 * (top / 30).pow((b + 1.0) / BANDS)
            val from = (lo / hz).roundToInt().coerceIn(1, N / 2 - 1)
            val to = (hi / hz).roundToInt().coerceIn(from + 1, N / 2)
            var sum = 0.0
            for (k in from until to) sum += power[k]
            (10 * log10(sum / norm + 1e-12)).toFloat()
        }
    }

    /** In-place radix-2 FFT; size must be a power of two. */
    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
            if (i < j) {
                re[i] = re[j].also { re[j] = re[i] }
                im[i] = im[j].also { im[j] = im[i] }
            }
        }
        var len = 2
        while (len <= n) {
            val wr = cos(-2 * PI / len); val wi = sin(-2 * PI / len)
            for (i in 0 until n step len) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val a = i + k; val b = a + len / 2
                    val tr = re[b] * cr - im[b] * ci
                    val ti = re[b] * ci + im[b] * cr
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                    val t = cr * wr - ci * wi
                    ci = cr * wi + ci * wr; cr = t
                }
            }
            len = len shl 1
        }
    }
}
