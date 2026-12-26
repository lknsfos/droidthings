package biz.qbsystems.droidthings.core

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * Writes the .ckpt files of Draw Things, which are SQLite databases with one table. It needs no database engine, so it
 * is the same on Android and the desktop, and it keeps no more than one tensor in memory.
 * The format is described on https://www.sqlite.org/fileformat2.html.
 */
internal class TensorFile(file: File) : Closeable {
    private val output = RandomAccessFile(file, "rw").apply { setLength(0) }
    private var pages = 1

    /** The page of the table that is being filled, and those that are full with their last row. */
    private val leaf = Page(TABLE_LEAF)
    private val leaves = mutableListOf<Pair<Int, Long>>()
    private val names = LinkedHashMap<String, Long>()

    fun write(name: String, tensor: HalfTensor) {
        val row = names.size + 1L
        require(names.put(name, row) == null) { "$name is there already" }
        require(tensor.shape.size <= MAX_DIMENSIONS && name.length <= MAX_NAME)
        val dimensions = ByteBuffer.allocate(4 * MAX_DIMENSIONS)
        for (size in tensor.shape) dimensions.putInt(Integer.reverseBytes(size))
        val data = ByteArray(tensor.data.size * 2)
        for (i in tensor.data.indices) {
            data[2 * i] = tensor.data[i].toByte()
            data[2 * i + 1] = (tensor.data[i].toInt() shr 8).toByte()
        }
        // The ones are for the memory of the CPU and for the order of the dimensions.
        val payload = record(name, 1, 1, HALF_FLOAT, dimensions.array(), data)
        val cell = ByteArrayOutputStream()
        cell.write(varint(payload.size.toLong()))
        cell.write(varint(row))
        val local = localSize(payload.size)
        cell.write(payload, 0, local)
        if (local < payload.size) cell.write(int(overflow(payload, local)))
        if (!leaf.fits(cell.size())) flush(row - 1)
        leaf.add(cell.toByteArray())
    }

    private fun flush(lastRow: Long) {
        leaves += append(leaf.bytes()) to lastRow
        leaf.clear()
    }

    /** How much of a row stays on the page of the table. The rest goes to pages of its own. */
    private fun localSize(size: Int): Int {
        if (size <= PAGE - 35) return size
        val least = (PAGE - 12) * 32 / 255 - 23
        val local = least + (size - least) % (PAGE - 4)
        return if (local <= PAGE - 35) local else least
    }

    private fun overflow(payload: ByteArray, from: Int): Int {
        val first = pages + 1
        var at = from
        val page = ByteArray(PAGE)
        while (at < payload.size) {
            val count = minOf(PAGE - 4, payload.size - at)
            page.fill(0)
            int(if (at + count < payload.size) pages + 2 else 0).copyInto(page)
            payload.copyInto(page, 4, at, at + count)
            append(page)
            at += count
        }
        return first
    }

    private fun append(page: ByteArray): Int {
        output.seek(pages.toLong() * PAGE)
        output.write(page)
        return ++pages
    }

    /** Without this the file is not a database yet. */
    fun finish() {
        flush(names.size.toLong())
        val table = tableRoot(leaves)
        val index = indexRoot()
        val schema = Page(TABLE_LEAF, HEADER)
        for ((row, item) in listOf(
            record("table", "tensors", "tensors", table, CREATE), record("index", "sqlite_autoindex_tensors_1", "tensors", index, null),
        ).withIndex()) schema.add(varint(item.size.toLong()) + varint(row + 1L) + item)
        val first = schema.bytes()
        header().copyInto(first)
        output.seek(0)
        output.write(first)
        output.fd.sync()
    }

    /** Each page points to those below it, with the last row on each. */
    private fun tableRoot(below: List<Pair<Int, Long>>): Int {
        var level = below
        while (level.size > 1) {
            // A page has room for more than this. Two at least, so that none is left alone on a page.
            val groups = level.chunked(FANOUT).toMutableList()
            if (groups.last().size == 1) {
                val previous = groups[groups.size - 2]
                groups[groups.size - 1] = listOf(previous.last()) + groups.last()
                groups[groups.size - 2] = previous.dropLast(1)
            }
            level = groups.map { group ->
                val page = Page(TABLE_INNER, right = group.last().first)
                for ((child, row) in group.dropLast(1)) page.add(int(child) + varint(row))
                append(page.bytes()) to group.last().second
            }
        }
        return level.single().first
    }

    private class Key(val payload: ByteArray, val left: Int)

    /** The names in their order. Unlike in the table, a name on an upper page is not repeated below. */
    private fun indexRoot(): Int {
        val inOrder = Comparator<ByteArray> { a, b ->
            a.indices.firstOrNull { it >= b.size || a[it] != b[it] }?.let { if (it >= b.size) 1 else (a[it].toInt() and 0xff) - (b[it].toInt() and 0xff) }
                ?: (a.size - b.size)
        }
        var keys = names.entries.map { it.key.encodeToByteArray() to it }.sortedWith(compareBy(inOrder) { it.first }).map { (_, entry) ->
            record(entry.key, entry.value.toInt()).let { Key(varint(it.size.toLong()) + it, 0) }
        }
        var right = 0
        while (true) {
            val inner = right != 0
            val upper = mutableListOf<Key>()
            var at = 0
            while (true) {
                val page = Page(if (inner) INDEX_INNER else INDEX_LEAF)
                var end = at
                fun cell(key: Key) = if (inner) int(key.left) + key.payload else key.payload
                while (end < keys.size && page.fits(cell(keys[end]).size)) page.add(cell(keys[end++]))
                // The next name goes up. If it is the last one, nothing would be left for the page after it.
                if (end == keys.size - 1) {
                    page.removeLast()
                    end--
                }
                page.right = if (end < keys.size) keys[end].left else right
                val number = append(page.bytes())
                if (end == keys.size) {
                    right = number
                    break
                }
                upper += Key(keys[end].payload, number)
                at = end + 1
            }
            if (upper.isEmpty()) return right
            keys = upper
        }
    }

    private fun header(): ByteArray = ByteBuffer.allocate(HEADER).apply {
        put("SQLite format 3\u0000".encodeToByteArray())
        putShort(PAGE.toShort())
        put(byteArrayOf(1, 1, 0, 64, 32, 32))
        putInt(1) // how often it was changed
        putInt(pages)
        putInt(0)
        putInt(0)
        putInt(1) // version of the schema
        putInt(4) // format of the schema
        putInt(0)
        putInt(0)
        putInt(1) // UTF-8
        position(92)
        putInt(1) // the change that the size belongs to
        putInt(3_045_000) // version of SQLite
    }.array()

    override fun close() = output.close()

    private class Page(private val kind: Int, private val start: Int = 0, var right: Int = 0) {
        private val cells = mutableListOf<ByteArray>()
        private var used = 0
        private val head = if (kind == TABLE_INNER || kind == INDEX_INNER) 12 else 8

        fun fits(size: Int) = start + head + used + size + 2 <= PAGE

        fun add(cell: ByteArray) {
            check(fits(cell.size))
            cells += cell
            used += cell.size + 2
        }

        fun removeLast() {
            used -= cells.removeAt(cells.size - 1).size + 2
        }

        fun clear() {
            cells.clear()
            used = 0
        }

        fun bytes(): ByteArray {
            val page = ByteBuffer.allocate(PAGE)
            var end = PAGE
            page.position(start + head)
            for (cell in cells) {
                end -= cell.size
                cell.copyInto(page.array(), end)
                page.putShort(end.toShort())
            }
            page.put(start, kind.toByte())
            page.putShort(start + 3, cells.size.toShort())
            page.putShort(start + 5, end.toShort())
            if (head == 12) page.putInt(start + 8, right)
            return page.array()
        }
    }

    private companion object {
        const val PAGE = 16384
        const val HEADER = 100
        const val FANOUT = 1000
        const val MAX_DIMENSIONS = 12

        /** Longer ones would need more than one page in the index. */
        const val MAX_NAME = 1000
        const val HALF_FLOAT = 0x20000
        const val INDEX_INNER = 2
        const val TABLE_INNER = 5
        const val INDEX_LEAF = 10
        const val TABLE_LEAF = 13
        const val CREATE = "CREATE TABLE tensors (name TEXT, type INTEGER, format INTEGER, datatype INTEGER, dim BLOB, data BLOB, PRIMARY KEY (name))"

        fun int(value: Int): ByteArray = ByteBuffer.allocate(4).putInt(value).array()

        fun varint(value: Long): ByteArray {
            var left = value
            val bytes = mutableListOf((left and 0x7f).toByte())
            left = left ushr 7
            while (left != 0L) {
                bytes += ((left and 0x7f) or 0x80).toByte()
                left = left ushr 7
            }
            return bytes.reversed().toByteArray()
        }

        fun record(vararg values: Any?): ByteArray {
            val types = ByteArrayOutputStream()
            val parts = values.map { value ->
                val (type, bytes) = when (value) {
                    null -> 0L to ByteArray(0)
                    is Int -> 4L to int(value)
                    is String -> value.encodeToByteArray().let { it.size * 2L + 13 to it }
                    is ByteArray -> value.size * 2L + 12 to value
                    else -> throw IllegalArgumentException()
                }
                types.write(varint(type))
                bytes
            }
            // Counts itself. It never needs two bytes with so few values.
            val result = ByteArray(1 + types.size() + parts.sumOf { it.size })
            result[0] = (1 + types.size()).also { check(it < 128) }.toByte()
            types.toByteArray().copyInto(result, 1)
            var at = 1 + types.size()
            for (part in parts) {
                part.copyInto(result, at)
                at += part.size
            }
            return result
        }
    }
}
