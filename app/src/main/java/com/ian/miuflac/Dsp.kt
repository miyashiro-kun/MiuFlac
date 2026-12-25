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
        fun all(f: Double, q: Double, sr: Int): Biquad {
            val w = 2 * PI * f / sr; val c = cos(w); val al = sin(w) / (2 * q)
            return Biquad(1 - al, -2 * c, 1 + al, 1 + al, -2 * c, 1 - al)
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

    private const val MAX_BOOST_DB = 12.0

    /** [progress] receives (stage index, 0..1 within that stage). Stages 1..8 of STAGES. */
    fun process(audio: Audio, amount: Float, target: Double?, follow: Boolean, ceiling: Double, progress: (Int, Float) -> Unit) {
        if (amount <= 0f) { // "Asli": conversion only, lower the gain only if it would clip
            var peak = 0f
            for (a in audio.ch) for (v in a) peak = max(peak, abs(v))
            if (peak > 1f) for (a in audio.ch) for (i in a.indices) a[i] /= peak * 1.0001f
            return
        }
        val sr = audio.rate
        val ch = audio.ch
        val n = ch[0].size

        // measured before any change, for "follow the source"
        val goal = if (follow) loudness(ch, sr) else target
        ch.forEach { declip(it) }
        // exciter only when the top end is cut off, as in low bitrate MP3
        val cut = sr >= 32000 && Analysis.spectrum(audio).let { it[39] < (it[35] + it[36]) / 2 - 30 }

        progress(1, 0f) // headroom: -2.75 dB
        val g = 10f.pow(-2.75f / 20)
        for (a in ch) for (i in a.indices) a[i] *= g

        progress(2, 0f) // sub-bass cleanup
        ch.forEachIndexed { c, a -> steep(a, true, 28.0, sr); progress(2, (c + 1f) / ch.size) }

        progress(3, 0f) // mid/side
        if (ch.size == 2) {
            val (l, r) = ch
            for (i in 0 until n) { val m = (l[i] + r[i]) / 2; r[i] = (l[i] - r[i]) / 2; l[i] = m }
            // Linkwitz-Riley on the side, matching all-pass on the mid: phases stay aligned
            repeat(2) { Biquad.pass(true, 130.0, 0.7071, sr).run(r) }
            Biquad.all(130.0, 0.7071, sr).run(l)
            progress(3, 0.5f)
            // widen only when the side is weak around 4.9 kHz
            val wide = 10 * log10((energy(r, 4900.0, sr) + 1e-12) / (energy(l, 4900.0, sr) + 1e-12))
            val need = ((-6 - wide) / 6).coerceIn(0.0, 1.0)
            Biquad.peak(4900.0, 0.7, 2.0 * amount * need, sr).run(r)
            for (i in 0 until n) { val m = l[i]; val s = r[i]; l[i] = m + s; r[i] = m - s }
        }

        progress(4, 0f) // mud cut + dynamic 4 kHz dip
        // cut mud only when 300 Hz sticks out from its surroundings
        fun level(f: Double) = 10 * log10(ch.sumOf { energy(it, f, sr) } + 1e-12)
        val mud = ((level(300.0) - (level(100.0) + level(1500.0)) / 2 - 1) / 5).coerceIn(0.0, 1.0)
        for (a in ch) Biquad.peak(300.0, 1.2, -2.0 * amount * mud, sr).run(a)
        dynamicDip(ch, sr, amount) { progress(4, it) }

        progress(5, 0f)
        transients(ch, sr, amount) { progress(5, it) }

        progress(6, 0f)
        if (cut) ch.forEachIndexed { c, a -> excite(a, sr, amount) { progress(6, (c + it) / ch.size) } }

        progress(7, 0f) // loudness normalisation
        if (goal != null) normalize(ch, sr, goal, ceiling)

        progress(8, 0f)
        limit(ch, sr, ceiling) { progress(8, it) }
    }

    private fun energy(a: FloatArray, f: Double, sr: Int): Double {
        val band = Biquad.band(f, 1.0, sr)
        var sum = 0.0
        for (v in a) { val y = band.next(v.toDouble()); sum += y * y }
        return sum
    }

    /** Rebuilds flattened peaks (runs of 3..64 samples at the maximum) with a cubic curve. */
    private fun declip(a: FloatArray) {
        var peak = 0f
        for (v in a) peak = max(peak, abs(v))
        if (peak < 0.9f) return
        val edge = 0.985f * peak
        var i = 2
        while (i < a.size - 2) {
            if (abs(a[i]) < edge) { i++; continue }
            var e = i + 1
            while (e < a.size - 2 && abs(a[e]) >= edge && a[e] * a[i] > 0) e++
            if (e - i in 3..64) {
                val len = (e - i + 1).toFloat()
                val p0 = a[i - 1]; val p1 = a[e]
                val m0 = (p0 - a[i - 2]) * len; val m1 = (a[e + 1] - p1) * len
                for (j in i until e) {
                    val t = (j - i + 1) / len; val t2 = t * t; val t3 = t2 * t
                    val y = (2 * t3 - 3 * t2 + 1) * p0 + (t3 - 2 * t2 + t) * m0 +
                        (-2 * t3 + 3 * t2) * p1 + (t3 - t2) * m1
                    if (y * a[j] > 0 && abs(y) > abs(a[j])) a[j] = y.coerceIn(-1.5f * peak, 1.5f * peak)
                }
            }
            i = e
        }
    }

    /** Integrated loudness per ITU-R BS.1770-4 (K-weighting + gating). */
    fun loudness(ch: Array<FloatArray>, sr: Int): Double {
        val n = ch[0].size
        val hop = max(1, sr / 10)
        val hops = n / hop
        val energy = DoubleArray(hops)
        var whole = 0.0
        for (a in ch) {
            var k = tan(PI * 1681.974450955533 / sr)
            var q = 0.7071752369554196
            val vh = 10.0.pow(3.999843853973347 / 20)
            val vb = vh.pow(0.4996667741545416)
            val shelf = Biquad(vh + vb * k / q + k * k, 2 * (k * k - vh), vh - vb * k / q + k * k,
                1 + k / q + k * k, 2 * (k * k - 1), 1 - k / q + k * k)
            k = tan(PI * 38.13547087602444 / sr); q = 0.5003270373238773
            val a0 = 1 + k / q + k * k
            val high = Biquad(a0, -2 * a0, a0, a0, 2 * (k * k - 1), 1 - k / q + k * k)
            for (i in 0 until n) {
                val y = high.next(shelf.next(a[i].toDouble()))
                whole += y * y
                if (i / hop < hops) energy[i / hop] += y * y
            }
        }
        fun lufs(p: Double) = -0.691 + 10 * log10(p + 1e-20)
        // 400 ms blocks with 75% overlap
        val blocks = if (hops < 4) doubleArrayOf(whole / n)
            else DoubleArray(hops - 3) { (energy[it] + energy[it + 1] + energy[it + 2] + energy[it + 3]) / (4.0 * hop) }
        val loud = blocks.filter { lufs(it) > -70 }
        if (loud.isEmpty()) return -70.0
        val gate = lufs(loud.average()) - 10
        return lufs(loud.filter { lufs(it) > gate }.average())
    }

    private fun normalize(ch: Array<FloatArray>, sr: Int, target: Double, ceiling: Double) {
        val now = loudness(ch, sr)
        if (now <= -70.0) return // silence
        // keep peaks at most 3 dB over the limiter ceiling, to preserve dynamics
        val db = minOf(target - now, MAX_BOOST_DB, ceiling + 3 - truePeakDb(ch))
        val g = 10.0.pow(db / 20).toFloat()
        for (a in ch) for (i in a.indices) a[i] *= g
    }

    private fun dynamicDip(ch: Array<FloatArray>, sr: Int, amount: Float, progress: (Float) -> Unit) {
        val bands = Array(ch.size) { Biquad.band(4000.0, 2.0, sr) }
        val att = coef(5.0, sr); val rel = coef(80.0, sr)
        var eb = 0.0; var ef = 0.0
        val x = DoubleArray(ch.size)
        for (i in ch[0].indices) {
            if (i and 0xFFFF == 0) progress(i.toFloat() / ch[0].size)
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
                val k = (1 - 10.0.pow(-db * amount * fade / 20))
                for (c in ch.indices) ch[c][i] = (ch[c][i] - k * x[c]).toFloat()
            }
        }
    }

    private fun transients(ch: Array<FloatArray>, sr: Int, amount: Float, progress: (Float) -> Unit) {
        val fa = coef(1.0, sr); val sa = coef(25.0, sr); val rel = coef(80.0, sr); val sm = coef(1.0, sr)
        val detect = Array(ch.size) { Biquad.pass(true, 150.0, 0.707, sr) } // bass does not trigger
        var fast = 0.0; var slow = 0.0; var gain = 1.0
        for (i in ch[0].indices) {
            if (i and 0xFFFF == 0) progress(i.toFloat() / ch[0].size)
            var p = 0.0
            for (c in ch.indices) p = max(p, abs(detect[c].next(ch[c][i].toDouble())))
            fast = p + (if (p > fast) fa else rel) * (fast - p)
            slow = p + (if (p > slow) sa else rel) * (slow - p)
            val t = ((fast - slow) / (fast + 1e-9)).coerceIn(0.0, 1.0)
            val target = 1 + 0.15 * amount * t // up to +15% at standard
            gain = target + sm * (gain - target)
            for (a in ch) a[i] = (a[i] * gain).toFloat()
        }
    }

    private const val OS = 4
    private const val TAPS = 129          // delay: 128 high-rate samples per up+down pair
    private const val DELAY = 32          // = 128 / OS base-rate samples

    /** Windowed-sinc low-pass at 0.45 x base rate, designed at OS x base rate. */
    private val fir: DoubleArray by lazy {
        val fc = 0.45 / OS
        val h = DoubleArray(TAPS) {
            val t = it - (TAPS - 1) / 2.0
            val sinc = if (t == 0.0) 2 * fc else sin(2 * PI * fc * t) / (PI * t)
            val x = 2 * PI * it / (TAPS - 1)
            sinc * (0.42 - 0.5 * cos(x) + 0.08 * cos(2 * x))
        }
        val sum = h.sum()
        DoubleArray(TAPS) { h[it] / sum }
    }

    private fun excite(a: FloatArray, sr: Int, amount: Float, progress: (Float) -> Unit) {
        val lowCut = Biquad.pass(true, 4000.0, 0.707, sr)
        val highCut = Biquad.pass(false, 8000.0, 0.707, sr)
        val h1 = Biquad.pass(true, 10500.0, 0.5412, sr)
        val h2 = Biquad.pass(true, 10500.0, 1.3066, sr)
        val h = fir
        val inLen = (TAPS + OS - 1) / OS
        val up = DoubleArray(inLen)   // ring of base-rate band samples
        val down = DoubleArray(256)   // ring of saturated high-rate samples
        var w = 0
        val n = a.size
        for (i in 0 until n + DELAY) {
            if (i and 0xFFFF == 0) progress(i.toFloat() / (n + DELAY))
            up[i % inLen] = if (i < n) highCut.next(lowCut.next(a[i].toDouble())) else 0.0
            var y = 0.0
            for (p in 0 until OS) {
                var u = 0.0
                var t = p; var k = 0
                while (t < TAPS && k <= i) { u += h[t] * up[(i - k) % inLen]; t += OS; k++ }
                u *= OS
                down[w and 255] = tanh(3 * u) / 3 + 0.8 * u * u // odd + even harmonics
                if (p == 0) for (j in 0 until TAPS) y += h[j] * down[(w - j) and 255]
                w++
            }
            val v = h2.next(h1.next(y))
            // a[i - DELAY] is no longer needed by the band filter, so it is safe to write
            if (i >= DELAY) a[i - DELAY] = (a[i - DELAY] + 0.25 * amount * v).toFloat()
        }
    }

    private val peakTaps: Array<FloatArray> by lazy {
        Array(3) { p ->
            val h = FloatArray(16) { k ->
                val t = k - 7 - (p + 1) / 4.0
                (sin(PI * t) / (PI * t) * (0.5 + 0.5 * cos(PI * t / 9))).toFloat()
            }
            val sum = h.sum()
            FloatArray(16) { h[it] / sum }
        }
    }

    /** 4x oversampled peak around sample [i]. */
    private fun peakAt(a: FloatArray, i: Int, taps: Array<FloatArray>): Float {
        var peak = abs(a[i])
        for (h in taps) {
            var v = 0f
            for (k in 0 until 16) { val j = i + k - 7; if (j >= 0 && j < a.size) v += a[j] * h[k] }
            peak = max(peak, abs(v))
        }
        return peak
    }

    fun truePeakDb(ch: Array<FloatArray>): Double {
        val taps = peakTaps
        var p = 0f
        for (a in ch) for (i in a.indices) p = max(p, peakAt(a, i, taps))
        return 20 * log10(p + 1e-10)
    }

    /** Offline look-ahead limiter with 4x oversampled peak detection, ceiling -1 dBTP. */
    private fun limit(ch: Array<FloatArray>, sr: Int, ceiling: Double, progress: (Float) -> Unit) {
        // 0.05 dB margin: gain changes can move inter-sample peaks slightly
        val ceil = 10f.pow((ceiling.toFloat() - 0.05f) / 20)
        val taps = peakTaps
        val n = ch[0].size
        val gain = FloatArray(n) { 1f }
        ch.forEachIndexed { c, a ->
            for (i in 0 until n) {
                if (i and 0xFFFF == 0) progress((c + i.toFloat() / n) / ch.size)
                val peak = peakAt(a, i, taps)
                if (peak > ceil) {
                    val need = ceil / peak
                    for (j in i..min(i + 1, n - 1)) gain[j] = min(gain[j], need)
                }
            }
        }
        val rel = coef(60.0, sr).toFloat()
        for (i in 1 until n) gain[i] = min(gain[i], 1 - (1 - gain[i - 1]) * rel)
        val step = 1f / (0.002f * sr)
        for (i in n - 2 downTo 0) gain[i] = min(gain[i], gain[i + 1] + step)
        for (a in ch) for (i in 0 until n) a[i] *= gain[i]
    }
}
