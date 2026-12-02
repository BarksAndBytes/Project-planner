package io.github.barksandbytes.workdashboard.export

// Minimal ZIP writer (stored, no compression): enough to build .docx files with no outside library.

private val CRC_TABLE = IntArray(256) { n ->
    var c = n
    repeat(8) { c = if (c and 1 != 0) (0xEDB88320.toInt() xor (c ushr 1)) else c ushr 1 }
    c
}

fun crc32(bytes: ByteArray): Long {
    var c = -1
    for (b in bytes) c = CRC_TABLE[(c xor b.toInt()) and 0xff] xor (c ushr 8)
    return (c xor -1).toLong() and 0xffffffffL
}

private class Buf {
    private var a = ByteArray(1024)
    var size = 0
        private set
    private fun room(n: Int) { if (size + n > a.size) a = a.copyOf(maxOf(a.size * 2, size + n)) }
    fun u16(v: Int) { room(2); a[size++] = v.toByte(); a[size++] = (v ushr 8).toByte() }
    fun u32(v: Long) { room(4); for (i in 0 until 4) a[size++] = (v ushr (8 * i)).toByte() }
    fun bytes(b: ByteArray) { room(b.size); b.copyInto(a, size); size += b.size }
    fun toByteArray() = a.copyOf(size)
}

/** [files]: name to contents. Dates are fixed so the same content gives the same file. */
fun zip(files: List<Pair<String, ByteArray>>, year: Int = 2026, month: Int = 1, day: Int = 1): ByteArray {
    val dosDate = (((year - 1980) shl 9) or (month shl 5) or day) and 0xffff
    val local = Buf()
    val central = Buf()
    for ((nameText, data) in files) {
        val name = nameText.encodeToByteArray()
        val crc = crc32(data)
        val offset = local.size.toLong()
        local.u32(0x04034b50); local.u16(20); local.u16(0x0800); local.u16(0); local.u16(0); local.u16(dosDate)
        local.u32(crc); local.u32(data.size.toLong()); local.u32(data.size.toLong()); local.u16(name.size); local.u16(0)
        local.bytes(name); local.bytes(data)
        central.u32(0x02014b50); central.u16(20); central.u16(20); central.u16(0x0800); central.u16(0); central.u16(0); central.u16(dosDate)
        central.u32(crc); central.u32(data.size.toLong()); central.u32(data.size.toLong()); central.u16(name.size)
        central.u16(0); central.u16(0); central.u16(0); central.u16(0); central.u32(0); central.u32(offset)
        central.bytes(name)
    }
    val out = Buf()
    out.bytes(local.toByteArray())
    out.bytes(central.toByteArray())
    out.u32(0x06054b50); out.u16(0); out.u16(0); out.u16(files.size); out.u16(files.size)
    out.u32(central.size.toLong()); out.u32(local.size.toLong()); out.u16(0)
    return out.toByteArray()
}
