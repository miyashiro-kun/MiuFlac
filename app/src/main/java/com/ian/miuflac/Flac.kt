package com.ian.miuflac

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import kotlin.math.*

/** Minimal lossless 24-bit FLAC encoder: fixed predictors + Rice coding. */
object Flac {
    private const val BLOCK = 4096

    private class Bits {
        val out = ByteArrayOutputStream()
        private var acc = 0L; private var n = 0
        fun put(v: Long, bits: Int) {
            acc = (acc shl bits) or (v and ((1L shl bits) - 1)); n += bits
            while (n >= 8) { n -= 8; out.write((acc shr n).toInt()) }
        }
        fun align() { if (n > 0) put(0, 8 - n) }
    }

    private fun crc(d: ByteArray, poly: Int, width: Int): Int {
        var c = 0
        for (b in d) {
            c = c xor ((b.toInt() and 255) shl (width - 8))
            repeat(8) { c = if (c and (1 shl (width - 1)) != 0) (c shl 1) xor poly else c shl 1 }
            c = c and ((1 shl width) - 1)
        }
        return c
    }

    fun write(audio: Audio, os: OutputStream, progress: (Float) -> Unit = {}) {
        val ch = audio.ch
        val total = ch[0].size
        val head = Bits()
        head.put(0x664C6143, 32)             // fLaC
        head.put(0x80, 8); head.put(34, 24)  // STREAMINFO, last block
        head.put(BLOCK.toLong(), 16); head.put(BLOCK.toLong(), 16)
        head.put(0, 24); head.put(0, 24)
        head.put(audio.rate.toLong(), 20); head.put(ch.size - 1L, 3); head.put(23, 5)
        head.put(total.toLong(), 36)
        repeat(4) { head.put(0, 32) }      // MD5 not set
        head.out.writeTo(os)

        var start = 0; var frame = 0
        while (start < total) {
            val len = min(BLOCK, total - start)
            progress(start.toFloat() / total)
            val w = Bits()
            w.put(0xFFF8, 16); w.put(7, 4); w.put(0, 4)
            w.put(ch.size - 1L, 4); w.put(6, 3); w.put(0, 1)
            utf8(w, frame)
            w.put(len - 1L, 16)
            w.put(crc(w.out.toByteArray(), 0x07, 8).toLong(), 8)
            for (a in ch) subframe(w, IntArray(len) {
                (a[start + it] * 8388608f).roundToInt().coerceIn(-8388608, 8388607)
            })
            w.align()
            w.put(crc(w.out.toByteArray(), 0x8005, 16).toLong(), 16)
            w.out.writeTo(os)
            start += len; frame++
        }
    }

    private fun utf8(w: Bits, v: Int) {
        if (v < 128) { w.put(v.toLong(), 8); return }
        var extra = 1
        while (v >= 1 shl (5 * extra + 6)) extra++
        w.put(((0xFF shl (7 - extra)) or (v shr (6 * extra))).toLong(), 8)
        for (i in extra - 1 downTo 0) w.put((0x80 or ((v shr (6 * i)) and 63)).toLong(), 8)
    }

    private fun subframe(w: Bits, s: IntArray) {
        val order = min(2, s.size - 1)
        val res = IntArray(s.size - order) {
            val i = it + order
            when (order) { 2 -> s[i] - 2 * s[i - 1] + s[i - 2]; 1 -> s[i] - s[i - 1]; else -> s[i] }
        }
        val zig = IntArray(res.size) { (res[it] shl 1) xor (res[it] shr 31) }
        var sum = 0L
        for (z in zig) sum += z
        val k = (63 - java.lang.Long.numberOfLeadingZeros(max(1L, sum / zig.size))).coerceAtMost(30)
        w.put((8L + order) shl 1, 8)
        for (i in 0 until order) w.put(s[i].toLong(), 24)
        w.put(1, 2); w.put(0, 4); w.put(k.toLong(), 5)
        for (z in zig) {
            var q = z ushr k
            while (q > 32) { w.put(0, 32); q -= 32 }
            w.put(1, q + 1)
            if (k > 0) w.put(z.toLong(), k)
        }
    }
}
