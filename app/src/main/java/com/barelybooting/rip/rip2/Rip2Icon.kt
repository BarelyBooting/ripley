package com.barelybooting.rip.rip2

import com.barelybooting.rip.data.RipFiles

/** An icon as palette numbers 0 to 15. The rules are those of cpp/standin/ripley_user_files_impl.h. */
internal class Rip2Icon(val w: Int, val h: Int, val px: ByteArray) {
    companion object {
        /** The file name a board means: capitals, and .ICN when it gave no extension. Null when it is not a DOS name. */
        fun key(raw: String): String? {
            val s = raw.map { c -> (c.code and 255).toChar().let { if (it in 'a'..'z') it - 32 else it } }.joinToString("")
            return RipFiles.cleanName(if ('.' in s) s else "$s.ICN")
        }

        /** Two words with the size less one, then four bit planes a row, highest first, then up to two unused bytes. */
        fun parse(d: ByteArray): Rip2Icon? {
            if (d.size < 8) return null
            fun u8(i: Int) = d[i].toInt() and 255
            val w = (u8(0) or (u8(1) shl 8)) + 1
            val h = (u8(2) or (u8(3) shl 8)) + 1
            if (w > 640 || h > 350) return null
            val stride = (w + 7) / 8
            if (d.size - (4 + stride * 4 * h) !in 0..2) return null
            val px = ByteArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                val at = 4 + stride * 4 * y + (x shr 3)
                val bit = 7 - (x and 7)
                var c = 0
                for (plane in 0..3) c = c * 2 + ((u8(at + plane * stride) shr bit) and 1)
                px[y * w + x] = c.toByte()
            }
            return Rip2Icon(w, h, px)
        }
    }
}
