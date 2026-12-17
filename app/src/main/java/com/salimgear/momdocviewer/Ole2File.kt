package com.salimgear.momdocviewer

/**
 * Minimal reader for the Microsoft Compound File Binary format (OLE2 / CFB), the container
 * used by `.xls` (BIFF), legacy `.doc` and `.hwp` files.
 *
 * Only what an `.xls` reader needs is implemented: walking the FAT/DIFAT chains, the directory
 * tree and reading a named stream (from the mini stream when it is smaller than the 4 KB
 * cutoff). Every access is bounds-checked, so a damaged file yields `null` instead of a crash.
 */
class Ole2File(private val data: ByteArray) {

    private val sectorSize: Int
    private val miniSectorSize: Int
    private val miniCutoff: Int
    private val fat: IntArray
    private val dirStartSector: Int
    private val miniFatStartSector: Int
    private val miniFatSectorCount: Int
    private val difatStartSector: Int
    private val difatSectorCount: Int
    private val fatSectorCount: Int

    private data class DirEntry(
        val name: String,
        val type: Int,
        val startSector: Int,
        val size: Long
    )

    init {
        require(isCompoundFile(data)) { "OLE2 서명이 없어요" }
        sectorSize = 1 shl u16(0x1E).coerceIn(7, 14)
        miniSectorSize = 1 shl u16(0x20).coerceIn(5, 12)
        fatSectorCount = i32(0x2C)
        dirStartSector = i32(0x30)
        miniCutoff = u32(0x38).let { if (it <= 0L) 4096 else it.toInt() }
        miniFatStartSector = i32(0x3C)
        miniFatSectorCount = i32(0x40)
        difatStartSector = i32(0x44)
        difatSectorCount = i32(0x48)
        fat = buildFat()
    }

    /** Returns the raw bytes of the stream named [name] (case-insensitive), or null. */
    fun stream(name: String): ByteArray? {
        val entries = readDirectory()
        val wanted = name.lowercase()
        val entry = entries.firstOrNull {
            it.type == TYPE_STREAM && it.name.lowercase() == wanted
        } ?: return null
        if (entry.size <= 0L) return ByteArray(0)
        return if (entry.size < miniCutoff) {
            readMiniStream(entries, entry)
        } else {
            readChain(entry.startSector, entry.size.toInt())
        }
    }

    fun exists(name: String): Boolean {
        val wanted = name.lowercase()
        return readDirectory().any { it.type == TYPE_STREAM && it.name.lowercase() == wanted }
    }

    fun streamNames(): List<String> =
        readDirectory().filter { it.type == TYPE_STREAM }.map { it.name }

    // ---------------------------------------------------------------------------------------

    private fun buildFat(): IntArray {
        val maxSectors = (data.size / sectorSize) + 1
        val fatSectorIds = ArrayList<Int>()
        // 109 DIFAT entries live in the header.
        for (i in 0 until 109) {
            val sector = u32(0x4C + i * 4)
            if (sector >= 0xFFFFFFFAL || sector >= maxSectors) continue
            fatSectorIds.add(sector.toInt())
        }
        var next = difatStartSector
        var guard = 0
        while (next in 0 until 0xFFFFFFFA && guard < 4096) {
            val offset = sectorOffset(next)
            if (offset < 0 || offset + sectorSize > data.size) break
            val perSector = sectorSize / 4 - 1
            for (i in 0 until perSector) {
                val sector = u32(offset + i * 4)
                if (sector < 0xFFFFFFFAL && sector < maxSectors) fatSectorIds.add(sector.toInt())
            }
            next = u32(offset + perSector * 4).toInt()
            guard++
        }
        val expected = minOf(maxOf(fatSectorCount, fatSectorIds.size), maxSectors)
        val table = IntArray(expected.coerceAtLeast(1) * (sectorSize / 4))
        var cursor = 0
        for (id in fatSectorIds) {
            val offset = sectorOffset(id)
            if (offset < 0 || offset + sectorSize > data.size) continue
            for (i in 0 until sectorSize / 4) {
                if (cursor < table.size) table[cursor++] = u32(offset + i * 4).toInt()
            }
        }
        return table
    }

    private fun readDirectory(): List<DirEntry> {
        val bytes = readChain(dirStartSector, -1) ?: return emptyList()
        val out = ArrayList<DirEntry>()
        val entrySize = 128
        var offset = 0
        while (offset + entrySize <= bytes.size) {
            val type = bytes[offset + 66].toInt() and 0xFF
            val nameLen = readU16(bytes, offset + 64)
            val name = if (nameLen in 2..64) {
                val chars = (nameLen - 2) / 2
                val sb = StringBuilder(chars)
                for (i in 0 until chars) {
                    val code = readU16(bytes, offset + i * 2)
                    if (code == 0) break
                    sb.append(code.toChar())
                }
                sb.toString()
            } else {
                ""
            }
            val start = readU32(bytes, offset + 116).toInt()
            val size = readU32(bytes, offset + 120).toLong() and 0xFFFFFFFFL
            if (type != 0) out.add(DirEntry(name, type, start, size))
            offset += entrySize
        }
        return out
    }

    private fun readMiniStream(entries: List<DirEntry>, entry: DirEntry): ByteArray? {
        val root = entries.firstOrNull { it.type == TYPE_ROOT } ?: return null
        val miniStream = readChain(root.startSector, root.size.toInt()) ?: return null
        val miniFat = readChain(miniFatStartSector, miniFatSectorCount * sectorSize) ?: return null

        val out = ByteArray(entry.size.toInt().coerceAtLeast(0))
        var remaining = out.size
        var outOffset = 0
        var sector = entry.startSector
        var guard = 0
        while (remaining > 0 && sector in 0 until 0xFFFFFFFA && guard < 1_000_000) {
            val srcOffset = sector * miniSectorSize
            if (srcOffset < 0 || srcOffset >= miniStream.size) break
            val copy = minOf(remaining, miniSectorSize, miniStream.size - srcOffset)
            System.arraycopy(miniStream, srcOffset, out, outOffset, copy)
            outOffset += copy
            remaining -= copy
            sector = if (sector * 4 + 4 <= miniFat.size) readU32(miniFat, sector * 4).toInt() else -2
            guard++
        }
        return out
    }

    /** Follows the FAT chain from [start]; [limit] < 0 means "until end of chain". */
    private fun readChain(start: Int, limit: Int): ByteArray? {
        if (start < 0) return null
        val out = java.io.ByteArrayOutputStream(if (limit > 0) limit else sectorSize)
        var sector = start
        var guard = 0
        val maxSectors = fat.size.coerceAtMost(1_000_000)
        while (sector in 0 until maxSectors && guard < 1_000_000) {
            val offset = sectorOffset(sector)
            if (offset < 0 || offset + sectorSize > data.size) break
            var length = sectorSize
            if (limit > 0) length = minOf(length, limit - out.size())
            if (length <= 0) break
            out.write(data, offset, length)
            sector = fat.getOrElse(sector) { -2 }
            guard++
        }
        return out.toByteArray()
    }

    private fun sectorOffset(sector: Int): Int {
        val offset = 512L + sector.toLong() * sectorSize
        if (offset < 0 || offset >= data.size) return -1
        return offset.toInt()
    }

    private fun u16(offset: Int): Int {
        if (offset + 2 > data.size) return 0
        return readU16(data, offset)
    }

    private fun i32(offset: Int): Int {
        val value = u32(offset)
        return if (value > Int.MAX_VALUE) 0 else value.toInt()
    }

    private fun u32(offset: Int): Long {
        if (offset + 4 > data.size) return 0
        return readU32(data, offset)
    }

    companion object {
        private const val TYPE_STREAM = 2
        private const val TYPE_ROOT = 5
        private val SIGNATURE = byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte()
        )

        fun isCompoundFile(head: ByteArray): Boolean {
            if (head.size < SIGNATURE.size) return false
            for (i in SIGNATURE.indices) if (head[i] != SIGNATURE[i]) return false
            return true
        }

        fun isCompoundFile(file: java.io.File): Boolean {
            return try {
                file.inputStream().use { input ->
                    val head = ByteArray(8)
                    var read = 0
                    while (read < 8) {
                        val n = input.read(head, read, 8 - read)
                        if (n < 0) break
                        read += n
                    }
                    isCompoundFile(head)
                }
            } catch (_: Exception) {
                false
            }
        }

        private fun readU16(bytes: ByteArray, offset: Int): Int {
            if (offset + 2 > bytes.size) return 0
            return (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)
        }

        private fun readU32(bytes: ByteArray, offset: Int): Long {
            if (offset + 4 > bytes.size) return 0L
            return (bytes[offset].toLong() and 0xFF) or
                ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
                ((bytes[offset + 2].toLong() and 0xFF) shl 16) or
                ((bytes[offset + 3].toLong() and 0xFF) shl 24)
        }
    }
}
