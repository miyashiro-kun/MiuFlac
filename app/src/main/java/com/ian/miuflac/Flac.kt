package com.ian.miuflac

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import kotlin.math.*

class Tags(val fields: List<Pair<String, String>>, val cover: ByteArray?)

/** Minimal FLAC 16/24-bit encoder: stereo decorrelation, fixed predictors, Rice. */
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

    /** Quantizes [audio] in place to [bits], then writes it. */
    fun write(audio: Audio, os: OutputStream, tags: Tags? = null, bits: Int = 24, progress: (Float) -> Unit = {}) {
        val ch = audio.ch
        val total = ch[0].size
        val scale = (1 shl (bits - 1)).toFloat()
        val random = java.util.Random(1)
        val md5 = java.security.MessageDigest.getInstance("MD5")
        val bytes = ByteArray(bits / 8)
        for (i in 0 until total) for (a in ch) {
            var x = a[i] * scale
            // TPDF dither, only when 16-bit output really loses precision
            if (bits == 16 && x != floor(x)) x += random.nextFloat() - random.nextFloat()
            val v = x.roundToInt().coerceIn(-scale.toInt(), scale.toInt() - 1)
            a[i] = v.toFloat()
            for (b in bytes.indices) bytes[b] = (v shr (8 * b)).toByte()
            md5.update(bytes)
        }
        val head = Bits()
        head.put(0x664C6143, 32)             // fLaC
        val extra = metadata(tags)
        head.put(if (extra.isEmpty()) 0x80L else 0L, 8); head.put(34, 24)  // STREAMINFO
        head.put(BLOCK.toLong(), 16); head.put(BLOCK.toLong(), 16)
        head.put(0, 24); head.put(0, 24)
        head.put(audio.rate.toLong(), 20); head.put(ch.size - 1L, 3); head.put(bits - 1L, 5)
        head.put(total.toLong(), 36)
        for (b in md5.digest()) head.put(b.toLong(), 8)
        head.out.writeTo(os)
        extra.forEachIndexed { i, (type, body) ->
            val h = Bits()
            h.put((if (i == extra.lastIndex) 0x80 else 0) + type.toLong(), 8)
            h.put(body.size.toLong(), 24)
            h.out.writeTo(os)
            os.write(body)
        }

        var start = 0; var frame = 0
        while (start < total) {
            val len = min(BLOCK, total - start)
            progress(start.toFloat() / total)
            var assign = ch.size - 1
            var blocks = ch.map { a -> IntArray(len) { a[start + it].toInt() } }
            var depths = List(ch.size) { bits }
            if (ch.size == 2) {
                val (l, r) = blocks
                val m = IntArray(len) { (l[it] + r[it]) shr 1 }
                val side = IntArray(len) { l[it] - r[it] }
                val el = cost(l); val er = cost(r); val em = cost(m); val es = cost(side)
                val options = longArrayOf(el + er, el + es, es + er, em + es)
                when (options.indices.minByOrNull { options[it] }) {
                    1 -> { assign = 8; blocks = listOf(l, side); depths = listOf(bits, bits + 1) }
                    2 -> { assign = 9; blocks = listOf(side, r); depths = listOf(bits + 1, bits) }
                    3 -> { assign = 10; blocks = listOf(m, side); depths = listOf(bits, bits + 1) }
                }
            }
            val w = Bits()
            w.put(0xFFF8, 16); w.put(7, 4); w.put(0, 4)
            w.put(assign.toLong(), 4); w.put(if (bits == 16) 4L else 6L, 3); w.put(0, 1)
            utf8(w, frame)
            w.put(len - 1L, 16)
            w.put(crc(w.out.toByteArray(), 0x07, 8).toLong(), 8)
            blocks.forEachIndexed { c, s -> subframe(w, s, depths[c]) }
            w.align()
            w.put(crc(w.out.toByteArray(), 0x8005, 16).toLong(), 16)
            w.out.writeTo(os)
            start += len; frame++
        }
    }

    /** Fixed-predictor residual of the given order (successive differences). */
    private fun residual(s: IntArray, order: Int): IntArray {
        var r = s
        repeat(order) { val p = r; r = IntArray(p.size - 1) { p[it + 1] - p[it] } }
        return r
    }

    private fun magnitude(a: IntArray): Long { var sum = 0L; for (v in a) sum += abs(v); return sum }

    private fun cost(s: IntArray) = magnitude(residual(s, min(2, s.size - 1)))

    /** VORBIS_COMMENT (type 4) and PICTURE (type 6) blocks. */
    private fun metadata(tags: Tags?): List<Pair<Int, ByteArray>> {
        if (tags == null) return emptyList()
        val blocks = ArrayList<Pair<Int, ByteArray>>()
        if (tags.fields.isNotEmpty()) {
            val o = ByteArrayOutputStream()
            fun le(v: Int) { for (s in 0..24 step 8) o.write(v ushr s) } // little-endian here
            fun text(t: String) { val b = t.toByteArray(Charsets.UTF_8); le(b.size); o.write(b) }
            text("MiuFlac")
            le(tags.fields.size)
            for ((k, v) in tags.fields) text("$k=$v")
            blocks += 4 to o.toByteArray()
        }
        val pic = tags.cover
        if (pic != null && pic.size > 4 && pic.size < 0xFF0000) { // block length is 24-bit
            val mime = if (pic[0] == 0x89.toByte() && pic[1] == 'P'.code.toByte()) "image/png" else "image/jpeg"
            val o = ByteArrayOutputStream()
            fun be(v: Int) { for (s in 24 downTo 0 step 8) o.write(v ushr s) }
            be(3) // front cover
            be(mime.length); o.write(mime.toByteArray())
            be(0) // description
            repeat(4) { be(0) } // width, height, depth, colours: unknown
            be(pic.size); o.write(pic)
            blocks += 6 to o.toByteArray()
        }
        return blocks
    }

    private fun utf8(w: Bits, v: Int) {
        if (v < 128) { w.put(v.toLong(), 8); return }
        var extra = 1
        while (v >= 1 shl (5 * extra + 6)) extra++
        w.put(((0xFF shl (7 - extra)) or (v shr (6 * extra))).toLong(), 8)
        for (i in extra - 1 downTo 0) w.put((0x80 or ((v shr (6 * i)) and 63)).toLong(), 8)
    }

    private fun subframe(w: Bits, s: IntArray, bits: Int) {
        val order = (0..min(4, s.size - 1)).minByOrNull { magnitude(residual(s, it)) }!!
        val res = residual(s, order)
        val zig = IntArray(res.size) { (res[it] shl 1) xor (res[it] shr 31) }
        var sum = 0L
        for (z in zig) sum += z
        val k = (63 - java.lang.Long.numberOfLeadingZeros(max(1L, sum / zig.size))).coerceAtMost(30)
        w.put((8L + order) shl 1, 8)
        for (i in 0 until order) w.put(s[i].toLong(), bits)
        w.put(1, 2); w.put(0, 4); w.put(k.toLong(), 5)
        for (z in zig) {
            var q = z ushr k
            while (q > 32) { w.put(0, 32); q -= 32 }
            w.put(1, q + 1)
            if (k > 0) w.put(z.toLong(), k)
        }
    }
}
