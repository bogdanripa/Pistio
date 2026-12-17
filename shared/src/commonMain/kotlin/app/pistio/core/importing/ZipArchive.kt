package app.pistio.core.importing

/** Minimal read-only ZIP reader (stored and deflated entries) using the central directory. */
class ZipArchive(private val bytes: ByteArray) {
    class Entry internal constructor(
        val path: String,
        internal val method: Int,
        internal val compressedSize: Int,
        internal val uncompressedSize: Int,
        internal val localHeaderOffset: Int,
    ) {
        val fileName: String get() = path.substringAfterLast('/')
    }

    class ZipException(message: String) : Exception(message)

    val entries: List<Entry>

    init {
        if (bytes.size < 22) throw ZipException("not a zip")
        var eocd = -1
        val lowest = maxOf(0, bytes.size - 22 - 65_535)
        var i = bytes.size - 22
        while (i >= lowest) {
            if (u32(i) == 0x06054b50L) { eocd = i; break }
            i--
        }
        if (eocd < 0) throw ZipException("not a zip")
        val count = u16(eocd + 10)
        var p = u32(eocd + 16).toInt()
        val list = ArrayList<Entry>(count)
        repeat(count) {
            if (p + 46 > bytes.size || u32(p) != 0x02014b50L) throw ZipException("corrupt central directory")
            val nameLen = u16(p + 28)
            val extraLen = u16(p + 30)
            val commentLen = u16(p + 32)
            if (p + 46 + nameLen > bytes.size) throw ZipException("corrupt central directory")
            list += Entry(
                path = bytes.decodeToString(p + 46, p + 46 + nameLen),
                method = u16(p + 10),
                compressedSize = u32(p + 20).toInt(),
                uncompressedSize = u32(p + 24).toInt(),
                localHeaderOffset = u32(p + 42).toInt(),
            )
            p += 46 + nameLen + extraLen + commentLen
        }
        entries = list
    }

    /** Finds an entry by file name, case-insensitive, ignoring folders. */
    fun entry(named: String): Entry? = entries.firstOrNull { it.fileName.equals(named, ignoreCase = true) }

    fun extract(entry: Entry): ByteArray {
        val p = entry.localHeaderOffset
        if (p + 30 > bytes.size || u32(p) != 0x04034b50L) throw ZipException("corrupt local header")
        val start = p + 30 + u16(p + 26) + u16(p + 28)
        val end = start + entry.compressedSize
        if (end > bytes.size) throw ZipException("entry runs past end of file")
        val raw = bytes.copyOfRange(start, end)
        return when (entry.method) {
            0 -> raw
            8 -> Inflate.decompress(raw, entry.uncompressedSize)
            else -> throw ZipException("unsupported compression method ${entry.method}")
        }
    }

    private fun u16(i: Int): Int = (bytes[i].toInt() and 0xff) or ((bytes[i + 1].toInt() and 0xff) shl 8)
    private fun u32(i: Int): Long = u16(i).toLong() or (u16(i + 2).toLong() shl 16)

    companion object {
        fun isZip(data: ByteArray): Boolean =
            data.size >= 4 && data[0] == 0x50.toByte() && data[1] == 0x4b.toByte() &&
                data[2] == 0x03.toByte() && data[3] == 0x04.toByte()
    }
}
