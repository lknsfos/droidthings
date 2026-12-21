package biz.qbsystems.droidthings.core

/**
 * Decoder for single precision fpzip streams (LLNL fpzip, BSD licensed), which Draw Things uses
 * for tensors when "Response Compression" is on. Only precisions above 8 bits are supported;
 * Draw Things writes half floats with 19 bits.
 */
object Fpzip {
    class Result(val nx: Int, val ny: Int, val nz: Int, val nf: Int, val data: FloatArray)

    fun decompress(input: ByteArray, offset: Int = 0, maxValues: Int = 64 * 1024 * 1024): Result {
        var data = FloatArray(0)
        val size = decode(input, offset, maxValues, { data = FloatArray(it) }) { i, v -> data[i] = v }
        return Result(size[0], size[1], size[2], size[3], data)
    }

    /**
     * Hands every value to [sink] in order, so that large images need no array of floats.
     * [begin] gets the number of values first. Returns nx, ny, nz and nf.
     */
    fun decode(
        input: ByteArray, offset: Int, maxValues: Int, begin: (Int) -> Unit, sink: (Int, Float) -> Unit,
    ): IntArray {
        val rc = RangeDecoder(input, offset)
        require(
            rc.bits(8) == 'f'.code && rc.bits(8) == 'p'.code && rc.bits(8) == 'z'.code && rc.bits(8) == 0
        ) { "Not an fpzip stream" }
        require(rc.bits(16) == 0x0110 && rc.bits(8) == 1) { "Unsupported fpzip version" }
        require(rc.bits(1) == 0) { "Double precision fpzip is not supported" }
        val precision = rc.bits(7).let { if (it == 0) 32 else it }
        require(precision in 9..32) { "Unsupported fpzip precision $precision" }
        val nx = rc.bits(32)
        val ny = rc.bits(32)
        val nz = rc.bits(32)
        val nf = rc.bits(32)
        require(nx > 0 && ny > 0 && nz > 0 && nf > 0) { "Bad fpzip dimensions" }
        val total = Math.multiplyExact(Math.multiplyExact(nx.toLong(), ny.toLong()), Math.multiplyExact(nz.toLong(), nf.toLong()))
        require(total <= maxValues) { "fpzip array is too large" }
        begin(total.toInt())
        var position = 0
        repeat(nf) { position = decodeField(rc, sink, position, nx, ny, nz, precision) }
        require(!rc.overrun) { "Truncated fpzip stream" }
        return intArrayOf(nx, ny, nz, nf)
    }

    private fun decodeField(
        rc: RangeDecoder, sink: (Int, Float) -> Unit, start: Int, nx: Int, ny: Int, nz: Int, bits: Int,
    ): Int {
        val shift = 32 - bits
        val model = SymbolModel(2 * bits + 1)
        val dy = nx + 1
        val dz = dy * (ny + 1)
        var mask = dy + dz
        while (mask and (mask + 1) != 0) mask = mask or (mask + 1)
        // Ring buffer that holds the previous plane; samples outside the array read as zero.
        val front = FloatArray(mask + 1)
        var i = 0
        var o = start

        fun zeros(n: Int) = repeat(n) { front[i++ and mask] = 0f }

        zeros(dz)
        for (z in 0 until nz) {
            zeros(dy)
            for (y in 0 until ny) {
                zeros(1)
                for (x in 0 until nx) {
                    val p = front[(i - 1) and mask] - front[(i - dy - dz) and mask] +
                        front[(i - dy) and mask] - front[(i - 1 - dz) and mask] +
                        front[(i - dz) and mask] - front[(i - 1 - dy) and mask] +
                        front[(i - 1 - dy - dz) and mask]
                    val symbol = rc.symbol(model)
                    val a = if (symbol == bits) {
                        Float.fromBits((p.toRawBits() ushr shift) shl shift)
                    } else {
                        val over = symbol < bits
                        val k = if (over) bits - 1 - symbol else symbol - bits - 1
                        val d = (1 shl k) + rc.bits(k)
                        var r = p.toRawBits().inv() ushr shift
                        r = r xor ((-(r ushr (bits - 1))).ushrSafe(shift + 1))
                        r = if (over) r - d else r + d
                        r = r xor ((-(r ushr (bits - 1))).ushrSafe(shift + 1))
                        Float.fromBits(r.inv() shl shift)
                    }
                    sink(o++, a)
                    front[i++ and mask] = a
                }
            }
        }
        return o
    }

    private fun Int.ushrSafe(n: Int) = if (n >= 32) 0 else this ushr n

    private class RangeDecoder(private val input: ByteArray, private var position: Int) {
        private var low = 0
        private var range = -1
        private var code = 0
        // The encoder may leave up to a few bytes of lookahead past the end.
        val overrun get() = position > input.size + 4

        init { read(4) }

        private fun read(n: Int) {
            repeat(n) {
                val b = if (position < input.size) input[position].toInt() and 0xff else 0
                position++
                code = (code shl 8) or b
                low = low shl 8
            }
        }

        fun bits(n: Int): Int =
            if (n > 16) {
                val lower = shift16(16)
                (shift16(n - 16) shl 16) + lower
            } else shift16(n)

        private fun shift16(n: Int): Int {
            range = range ushr n
            val s = Integer.divideUnsigned(code - low, range)
            low += range * s
            normalize()
            return s
        }

        fun symbol(model: SymbolModel): Int {
            range = range ushr SymbolModel.BITS
            val s = model.find(Integer.divideUnsigned(code - low, range))
            low += range * model.cumulative[s]
            range *= model.cumulative[s + 1] - model.cumulative[s]
            model.count(s)
            normalize()
            return s
        }

        private fun normalize() {
            while ((low xor (low + range)) ushr 24 == 0) {
                read(1)
                range = range shl 8
            }
            if (range ushr 16 == 0) {
                read(2)
                range = -low
            }
        }
    }

    /** Quasi-static adaptive frequency model. */
    private class SymbolModel(private val symbols: Int) {
        val cumulative = IntArray(symbols + 1).also { it[symbols] = 1 shl BITS }
        private val frequency = IntArray(symbols)
        private var rescale = (symbols shr 4) or 2
        private var increment = 0
        private var left = 0
        private var more = 0

        init {
            val f = (1 shl BITS) / symbols
            val m = (1 shl BITS) % symbols
            for (i in 0 until symbols) frequency[i] = if (i < m) f + 1 else f
            update()
        }

        fun find(l: Int): Int {
            var s = 0
            var h = symbols
            while (s + 1 < h) {
                val m = (s + h) ushr 1
                if (l < cumulative[m]) h = m else s = m
            }
            return s
        }

        fun count(s: Int) {
            if (left == 0) update()
            left--
            frequency[s] += increment
        }

        private fun update() {
            if (more != 0) {
                left = more
                more = 0
                increment++
                return
            }
            if (rescale != PERIOD) rescale = minOf(rescale * 2, PERIOD)
            var c = cumulative[symbols]
            var missing = c
            for (i in symbols - 1 downTo 0) {
                var f = frequency[i]
                c -= f
                cumulative[i] = c
                f = (f shr 1) or 1
                missing -= f
                frequency[i] = f
            }
            increment = missing / rescale
            more = missing % rescale
            left = rescale - more
        }

        companion object {
            const val BITS = 16
            const val PERIOD = 0x400
        }
    }
}
