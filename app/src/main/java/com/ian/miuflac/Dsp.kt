package com.ian.miuflac

import kotlin.math.*

private class Biquad(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
    private val c0 = b0 / a0; private val c1 = b1 / a0; private val c2 = b2 / a0
    private val d1 = a1 / a0; private val d2 = a2 / a0
    private var z1 = 0.0; private var z2 = 0.0
    fun next(x: Double): Double {
        val y = c0 * x + z1
        z1 = c1 * x - d1 * y + z2
        z2 = c2 * x - d2 * y
        return y
    }
    fun run(a: FloatArray) { for (i in a.indices) a[i] = next(a[i].toDouble()).toFloat() }

    companion object {
        fun pass(high: Boolean, f: Double, q: Double, sr: Int): Biquad {
            val w = 2 * PI * f / sr; val c = cos(w); val al = sin(w) / (2 * q)
            val k = if (high) 1 + c else 1 - c
            return Biquad(k / 2, if (high) -k else k, k / 2, 1 + al, -2 * c, 1 - al)
        }
        fun peak(f: Double, q: Double, db: Double, sr: Int): Biquad {
            val w = 2 * PI * f / sr; val al = sin(w) / (2 * q); val g = 10.0.pow(db / 40)
            return Biquad(1 + al * g, -2 * cos(w), 1 - al * g, 1 + al / g, -2 * cos(w), 1 - al / g)
        }
        fun band(f: Double, q: Double, sr: Int): Biquad {
            val w = 2 * PI * f / sr; val al = sin(w) / (2 * q)
            return Biquad(al, 0.0, -al, 1 + al, -2 * cos(w), 1 - al)
        }
    }
}

object Dsp {
    private fun coef(ms: Double, sr: Int) = exp(-1.0 / (ms * 0.001 * sr))
    /** 24 dB/oct Butterworth. */
    private fun steep(a: FloatArray, high: Boolean, f: Double, sr: Int) {
        for (q in doubleArrayOf(0.5412, 1.3066)) Biquad.pass(high, f, q, sr).run(a)
    }

    fun process(audio: Audio, stage: (Int) -> Unit) {
        val sr = audio.rate
        val ch = audio.ch
        val n = ch[0].size

        stage(2) // headroom: -2.75 dB
        val g = 10f.pow(-2.75f / 20)
        for (a in ch) for (i in a.indices) a[i] *= g

        stage(3) // sub-bass cleanup
        for (a in ch) steep(a, true, 28.0, sr)

        stage(4) // mid/side
        if (ch.size == 2) {
            val (l, r) = ch
            for (i in 0 until n) { val m = (l[i] + r[i]) / 2; r[i] = (l[i] - r[i]) / 2; l[i] = m }
            steep(r, true, 130.0, sr)
            Biquad.peak(4900.0, 0.7, 2.0, sr).run(r)
            for (i in 0 until n) { val m = l[i]; val s = r[i]; l[i] = m + s; r[i] = m - s }
        }

        stage(5) // mud cut + dynamic 4 kHz dip
        for (a in ch) Biquad.peak(300.0, 1.2, -2.0, sr).run(a)
        dynamicDip(ch, sr)

        stage(6)
        transients(ch, sr)

        stage(7)
        if (sr >= 32000) for (a in ch) excite(a, sr)

        stage(8)
        limit(ch, sr)
    }

    private fun dynamicDip(ch: Array<FloatArray>, sr: Int) {
        val bands = Array(ch.size) { Biquad.band(4000.0, 2.0, sr) }
        val att = coef(5.0, sr); val rel = coef(80.0, sr)
        var eb = 0.0; var ef = 0.0
        val x = DoubleArray(ch.size)
        for (i in ch[0].indices) {
            var pb = 0.0; var pf = 0.0
            for (c in ch.indices) {
                x[c] = bands[c].next(ch[c][i].toDouble())
                pb = max(pb, abs(x[c])); pf = max(pf, abs(ch[c][i].toDouble()))
            }
            eb = pb + (if (pb > eb) att else rel) * (eb - pb)
            ef = pf + (if (pf > ef) att else rel) * (ef - pf)
            // 0 dB when the band is quiet; -1 to -2 dB when it sticks out
            val ratio = eb / (ef + 1e-9)
            if (ratio > 0.2 && eb > 0.01) {
                val db = 1.0 + ((ratio - 0.2) / 0.3).coerceAtMost(1.0)
                val fade = ((ratio - 0.2) / 0.05).coerceAtMost(1.0)
                val k = (1 - 10.0.pow(-db * fade / 20))
                for (c in ch.indices) ch[c][i] = (ch[c][i] - k * x[c]).toFloat()
            }
        }
    }

    private fun transients(ch: Array<FloatArray>, sr: Int) {
        val fa = coef(1.0, sr); val sa = coef(25.0, sr); val rel = coef(80.0, sr); val sm = coef(1.0, sr)
        var fast = 0.0; var slow = 0.0; var gain = 1.0
        for (i in ch[0].indices) {
            var p = 0.0
            for (a in ch) p = max(p, abs(a[i].toDouble()))
            fast = p + (if (p > fast) fa else rel) * (fast - p)
            slow = p + (if (p > slow) sa else rel) * (slow - p)
            val t = ((fast - slow) / (fast + 1e-9)).coerceIn(0.0, 1.0)
            val target = 1 + 0.15 * t // up to +15%
            gain = target + sm * (gain - target)
            for (a in ch) a[i] = (a[i] * gain).toFloat()
        }
    }

    private fun excite(a: FloatArray, sr: Int) {
        val lowCut = Biquad.pass(true, 4000.0, 0.707, sr)
        val highCut = Biquad.pass(false, 8000.0, 0.707, sr)
        val h1 = Biquad.pass(true, 10500.0, 0.5412, sr)
        val h2 = Biquad.pass(true, 10500.0, 1.3066, sr)
        for (i in a.indices) {
            val b = highCut.next(lowCut.next(a[i].toDouble()))
            val sat = tanh(3 * b) / 3 + 0.8 * b * b // odd + even harmonics
            a[i] = (a[i] + 0.25 * h2.next(h1.next(sat))).toFloat()
        }
    }

    /** Offline look-ahead limiter with 4x oversampled peak detection. */
    private fun limit(ch: Array<FloatArray>, sr: Int) {
        val ceil = 10f.pow(-0.5f / 20)
        val taps = Array(3) { p ->
            val h = FloatArray(16) { k ->
                val t = k - 7 - (p + 1) / 4.0
                (sin(PI * t) / (PI * t) * (0.5 + 0.5 * cos(PI * t / 9))).toFloat()
            }
            val sum = h.sum()
            FloatArray(16) { h[it] / sum }
        }
        val n = ch[0].size
        val gain = FloatArray(n) { 1f }
        for (a in ch) for (i in 0 until n) {
            var peak = abs(a[i])
            for (h in taps) {
                var v = 0f
                for (k in 0 until 16) { val j = i + k - 7; if (j >= 0 && j < n) v += a[j] * h[k] }
                peak = max(peak, abs(v))
            }
            if (peak > ceil) {
                val need = ceil / peak
                for (j in i..min(i + 1, n - 1)) gain[j] = min(gain[j], need)
            }
        }
        val rel = coef(60.0, sr).toFloat()
        for (i in 1 until n) gain[i] = min(gain[i], 1 - (1 - gain[i - 1]) * rel)
        val step = 1f / (0.002f * sr)
        for (i in n - 2 downTo 0) gain[i] = min(gain[i], gain[i + 1] + step)
        for (a in ch) for (i in 0 until n) a[i] *= gain[i]
    }
}
