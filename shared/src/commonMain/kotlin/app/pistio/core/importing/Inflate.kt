package app.pistio.core.importing

/**
 * Small, dependency-free raw DEFLATE (RFC 1951) decoder modelled on zlib's `puff`.
 * Lets the shared code read ZIP containers such as Ski Tracks `.skiz` files on every platform.
 */
object Inflate {
    class InflateException(message: String) : Exception(message)

    fun decompress(input: ByteArray, expectedSize: Int = 0): ByteArray {
        val s = State(input, expectedSize)
        do {
            val last = s.bits(1)
            when (s.bits(2)) {
                0 -> s.stored()
                1 -> s.codes(Fixed.lit, Fixed.dist)
                2 -> s.dynamic()
                else -> throw InflateException("invalid block type")
            }
        } while (last == 0)
        return s.out.copyOf(s.outLen)
    }

    private class Huffman(lengths: IntArray) {
        val count = IntArray(16)
        val symbol = IntArray(lengths.size)

        init {
            for (l in lengths) count[l]++
            if (count[0] != lengths.size) {
                var left = 1
                for (len in 1 until 16) {
                    left = (left shl 1) - count[len]
                    if (left < 0) throw InflateException("over-subscribed code lengths")
                }
                val offs = IntArray(16)
                for (len in 1 until 15) offs[len + 1] = offs[len] + count[len]
                for (sym in lengths.indices) {
                    val l = lengths[sym]
                    if (l != 0) symbol[offs[l]++] = sym
                }
            }
        }
    }

    private object Fixed {
        val lit = Huffman(IntArray(288) { i -> when { i < 144 -> 8; i < 256 -> 9; i < 280 -> 7; else -> 8 } })
        val dist = Huffman(IntArray(30) { 5 })
    }

    private val LBASE = intArrayOf(3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31,
        35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258)
    private val LEXT = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2,
        3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
    private val DBASE = intArrayOf(1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193,
        257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577)
    private val DEXT = intArrayOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6,
        7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13)
    private val ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)

    private class State(val input: ByteArray, expected: Int) {
        var pos = 0
        var bitbuf = 0
        var bitcnt = 0
        var out = ByteArray(maxOf(expected, 1024))
        var outLen = 0

        fun put(b: Byte) {
            if (outLen == out.size) out = out.copyOf(out.size * 2)
            out[outLen++] = b
        }

        fun bits(need: Int): Int {
            var v = bitbuf
            while (bitcnt < need) {
                if (pos >= input.size) throw InflateException("truncated input")
                v = v or ((input[pos++].toInt() and 0xff) shl bitcnt)
                bitcnt += 8
            }
            bitbuf = v ushr need
            bitcnt -= need
            return v and ((1 shl need) - 1)
        }

        fun stored() {
            bitbuf = 0
            bitcnt = 0
            if (pos + 4 > input.size) throw InflateException("truncated input")
            val len = (input[pos].toInt() and 0xff) or ((input[pos + 1].toInt() and 0xff) shl 8)
            val nlen = (input[pos + 2].toInt() and 0xff) or ((input[pos + 3].toInt() and 0xff) shl 8)
            pos += 4
            if (len != (nlen.inv() and 0xffff)) throw InflateException("stored block length mismatch")
            if (pos + len > input.size) throw InflateException("truncated input")
            for (i in 0 until len) put(input[pos + i])
            pos += len
        }

        fun decode(h: Huffman): Int {
            var code = 0
            var first = 0
            var index = 0
            for (len in 1 until 16) {
                code = code or bits(1)
                val count = h.count[len]
                if (code - count < first) return h.symbol[index + (code - first)]
                index += count
                first = (first + count) shl 1
                code = code shl 1
            }
            throw InflateException("invalid code")
        }

        fun codes(lencode: Huffman, distcode: Huffman) {
            while (true) {
                var symbol = decode(lencode)
                when {
                    symbol < 256 -> put(symbol.toByte())
                    symbol == 256 -> return
                    else -> {
                        symbol -= 257
                        if (symbol >= 29) throw InflateException("invalid length symbol")
                        val len = LBASE[symbol] + bits(LEXT[symbol])
                        val dsym = decode(distcode)
                        if (dsym >= 30) throw InflateException("invalid distance symbol")
                        val dist = DBASE[dsym] + bits(DEXT[dsym])
                        if (dist > outLen) throw InflateException("distance too far back")
                        val start = outLen - dist
                        for (i in 0 until len) put(out[start + i])
                    }
                }
            }
        }

        fun dynamic() {
            val nlen = bits(5) + 257
            val ndist = bits(5) + 1
            val ncode = bits(4) + 4
            if (nlen > 286 || ndist > 30) throw InflateException("bad counts")
            val lengths = IntArray(19)
            for (i in 0 until ncode) lengths[ORDER[i]] = bits(3)
            val lencode = Huffman(lengths)
            val all = IntArray(nlen + ndist)
            var index = 0
            while (index < nlen + ndist) {
                val sym = decode(lencode)
                if (sym < 16) {
                    all[index++] = sym
                } else {
                    var len = 0
                    val rep = when (sym) {
                        16 -> {
                            if (index == 0) throw InflateException("repeat with no previous length")
                            len = all[index - 1]
                            3 + bits(2)
                        }
                        17 -> 3 + bits(3)
                        else -> 11 + bits(7)
                    }
                    if (index + rep > nlen + ndist) throw InflateException("too many lengths")
                    repeat(rep) { all[index++] = len }
                }
            }
            if (all[256] == 0) throw InflateException("no end-of-block code")
            codes(Huffman(all.copyOfRange(0, nlen)), Huffman(all.copyOfRange(nlen, nlen + ndist)))
        }
    }
}
