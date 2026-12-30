package com.soloit.doubleentry.domain

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigDecimal

/**
 * Reads the cells of an old binary Excel workbook's (.xls, Excel 97–2003) first visible sheet, giving
 * the same text as [Xlsx] does for the newer format. Some banks still export these.
 *
 * The file is a small file system ([CompoundFile], MS-CFB) whose "Workbook" stream is a list of
 * records (MS-XLS): workbook-wide ones first, then each sheet's.
 */
object Xls {

    private val SIGNATURE = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())

    /** True for the container old Office files use; [records] fails if it holds something else than a workbook. */
    fun isXls(bytes: ByteArray): Boolean = bytes.size >= SIGNATURE.size && SIGNATURE.indices.all { bytes[it] == SIGNATURE[it] }

    /** The first visible sheet's rows; blank rows are kept, missing cells are empty strings. */
    fun records(bytes: ByteArray): List<List<String>> {
        val stream = CompoundFile(bytes).stream("Workbook") ?: throw IOException("The file has no Excel 97–2003 workbook.")
        val workbook = Workbook(stream)
        val sheet = workbook.sheetOffset ?: throw IOException("The workbook has no visible sheet.")
        return Sheet(workbook).read(stream, sheet)
    }

    /** Calls [onRecord] with the type and data of each record of the block starting at [offset], until its end. */
    private fun forEachRecord(stream: ByteArray, offset: Int, onRecord: (Int, ByteArray) -> Unit) {
        var position = offset
        var depth = 0
        while (position + 4 <= stream.size) {
            val type = stream.u16(position)
            val end = position + 4 + stream.u16(position + 2)
            if (end > stream.size) throw IOException("The workbook is cut short.")
            // Charts embedded in a sheet are blocks of their own.
            if (type == BOF) depth++
            if (depth <= 1) onRecord(type, stream.copyOfRange(position + 4, end))
            if (type == EOF && --depth <= 0) return
            position = end
        }
    }

    private class Workbook(stream: ByteArray) {
        /** Where the first visible worksheet's records start. */
        var sheetOffset: Int? = null
            private set
        var date1904 = false
            private set
        var strings: List<String> = emptyList()
            private set
        private val cellFormats = mutableListOf<Int>()
        private val customFormats = mutableMapOf<Int, Boolean>()

        init {
            val stringTable = mutableListOf<ByteArray>()
            var previous = 0
            forEachRecord(stream, 0) { type, data ->
                when (type) {
                    BOF -> if (data.u16(0) != BIFF8) throw IOException("The workbook is older than Excel 97.")
                    FILEPASS -> throw IOException("The workbook is password protected.")
                    DATEMODE -> date1904 = data.u16(0) == 1
                    BOUNDSHEET -> {
                        val visible = data[4].toInt() and 3 == 0
                        val worksheet = data[5].toInt() == 0
                        if (visible && worksheet && sheetOffset == null) sheetOffset = data.i32(0)
                    }
                    FORMAT -> customFormats[data.u16(0)] = ExcelNumbers.isDateFormat(text(data, 2))
                    XF -> cellFormats += data.u16(2)
                    SST -> stringTable += data
                    CONTINUE -> if (previous == SST) stringTable += data
                }
                if (type != CONTINUE) previous = type
            }
            if (stringTable.isNotEmpty()) strings = StringTable(stringTable).read()
        }

        fun number(value: Double, style: Int): String {
            val format = cellFormats.getOrNull(style) ?: 0
            val isDate = customFormats[format] ?: ExcelNumbers.isBuiltInDateFormat(format)
            return if (isDate) ExcelNumbers.date(value, date1904) else ExcelNumbers.plain(BigDecimal(value))
        }
    }

    private class Sheet(private val workbook: Workbook) {
        private val rows = mutableListOf<MutableList<String>>()

        /** The formula cell whose text result comes in the STRING record after it. */
        private var pending: Pair<Int, Int>? = null

        fun read(stream: ByteArray, offset: Int): List<List<String>> {
            forEachRecord(stream, offset, ::record)
            return rows
        }

        private fun record(type: Int, data: ByteArray) {
            when (type) {
                LABELSST -> put(data, workbook.strings.getOrNull(data.i32(6)).orEmpty())
                LABEL, RSTRING -> put(data, text(data, 6))
                NUMBER -> put(data, workbook.number(data.f64(6), data.u16(4)))
                RK -> put(data, workbook.number(rk(data.i32(6)), data.u16(4)))
                MULRK -> for (i in 0 until (data.size - 6) / 6) {
                    put(data.u16(0), data.u16(2) + i, workbook.number(rk(data.i32(6 + i * 6)), data.u16(4 + i * 6)))
                }
                BOOLERR -> put(data, if (data[7].toInt() == 0) boolean(data[6]) else "")
                FORMULA -> formula(data)
                STRING -> pending?.let { (row, column) -> put(row, column, text(data, 0)) }.also { pending = null }
            }
        }

        /** The cached result: a number, or a marker (0xFFFF at the end) for the other types. */
        private fun formula(data: ByteArray) {
            pending = null
            if (data.u16(12) != 0xFFFF) return put(data, workbook.number(data.f64(6), data.u16(4)))
            when (data[6].toInt()) {
                0 -> pending = data.u16(0) to data.u16(2)
                1 -> put(data, boolean(data[8]))
            }
        }

        private fun boolean(value: Byte) = if (value.toInt() == 1) "TRUE" else "FALSE"

        private fun put(cell: ByteArray, value: String) = put(cell.u16(0), cell.u16(2), value)

        private fun put(row: Int, column: Int, value: String) {
            while (rows.size <= row) rows += mutableListOf<String>()
            val cells = rows[row]
            while (cells.size <= column) cells += ""
            cells[column] = value
        }

        /** A number packed in 32 bits: an integer or the top of a double, optionally in hundredths. */
        private fun rk(packed: Int): Double {
            val value = if (packed and 2 != 0) (packed shr 2).toDouble() else Double.fromBits((packed and 3.inv()).toLong() shl 32)
            return if (packed and 1 != 0) value / 100 else value
        }
    }

    /** The workbook's shared strings. The table spans several records, which can split a string anywhere. */
    private class StringTable(private val parts: List<ByteArray>) {
        private var part = 0
        private var position = 0

        fun read(): List<String> {
            skip(4)
            val count = i32()
            val strings = mutableListOf<String>()
            while (strings.size < count && hasMore()) strings += string()
            return strings
        }

        private fun string(): String {
            val length = u16()
            val flags = u8()
            val formattingRuns = if (flags and RICH != 0) u16() else 0
            val phoneticBytes = if (flags and PHONETIC != 0) i32() else 0
            var wide = flags and WIDE != 0
            val text = StringBuilder()
            repeat(length) {
                if (position == parts[part].size) {
                    // A string split between records restates its character size in the next one.
                    if (!hasMore()) throw IOException("The workbook's texts are cut short.")
                    wide = u8() and WIDE != 0
                }
                text.append((if (wide) u16() else u8()).toChar())
            }
            skip(formattingRuns * 4)
            skip(phoneticBytes)
            return text.toString()
        }

        /** Moves on to the next record at the end of one; false at the end of the table. */
        private fun hasMore(): Boolean {
            while (position == parts[part].size) {
                if (part == parts.lastIndex) return false
                part++
                position = 0
            }
            return true
        }

        private fun u8(): Int {
            if (!hasMore()) throw IOException("The workbook's texts are cut short.")
            return parts[part].u8(position++)
        }

        private fun u16(): Int = u8() or (u8() shl 8)

        private fun i32(): Int = u16() or (u16() shl 16)

        private fun skip(bytes: Int) {
            repeat(bytes) { u8() }
        }
    }

    /** A string stored in one piece: its length, a flag for the character size, and the characters. */
    private fun text(data: ByteArray, offset: Int): String {
        val length = data.u16(offset)
        val start = offset + 3
        return if (data.u8(offset + 2) and WIDE != 0) {
            String(data, start, length * 2, Charsets.UTF_16LE)
        } else {
            String(data, start, length, Charsets.ISO_8859_1)
        }
    }

    /** The container's streams are chains of sectors; those under a size limit live in smaller sectors inside the root's stream. */
    private class CompoundFile(private val bytes: ByteArray) {
        private val sectorShift = bytes.u16(30).also { if (it != 9 && it != 12) throw IOException("Unknown sector size.") }
        private val sectorSize = 1 shl sectorShift
        private val miniStreamLimit = bytes.i32(56)
        private val next = sectorTable()
        private val directory = chain(bytes.i32(48))
        private val miniNext by lazy { chain(bytes.i32(60)).let { t -> IntArray(t.size / 4) { t.i32(it * 4) } } }
        private val miniStream by lazy { chain(directory.i32(START)) }

        fun stream(name: String): ByteArray? {
            for (entry in 0..directory.size - ENTRY_SIZE step ENTRY_SIZE) {
                if (directory.u8(entry + TYPE) != STREAM) continue
                val nameBytes = directory.u16(entry + NAME_LENGTH).coerceIn(2, 64) - 2
                if (!String(directory, entry, nameBytes, Charsets.UTF_16LE).equals(name, ignoreCase = true)) continue
                val start = directory.i32(entry + START)
                val size = directory.i32(entry + SIZE)
                val data = if (size < miniStreamLimit) chain(start, miniStream, miniNext, MINI_SECTOR_SIZE, 0) else chain(start)
                if (size !in 0..data.size) throw IOException("The workbook is cut short.")
                return data.copyOf(size)
            }
            return null
        }

        /** Which sector follows each sector. The header lists the first 109 sectors of this table, further sectors the rest. */
        private fun sectorTable(): IntArray {
            val table = ByteArrayOutputStream()
            var left = bytes.i32(44)
            var list = 76
            var entries = 109
            var nextList = bytes.i32(68)
            while (left > 0) {
                for (i in 0 until minOf(left, entries)) table.write(bytes, sectorOffset(bytes.i32(list + i * 4)), sectorSize)
                left -= entries
                if (left <= 0) break
                list = sectorOffset(nextList)
                entries = sectorSize / 4 - 1
                nextList = bytes.i32(list + entries * 4)
                if (table.size() > bytes.size) throw IOException("The workbook is damaged.")
            }
            return table.toByteArray().let { t -> IntArray(t.size / 4) { t.i32(it * 4) } }
        }

        private fun sectorOffset(sector: Int): Int {
            if (sector < 0 || sector >= bytes.size / sectorSize) throw IOException("The workbook is damaged.")
            return (sector + 1) * sectorSize
        }

        private fun chain(start: Int): ByteArray = chain(start, bytes, next, sectorSize, sectorSize)

        private fun chain(start: Int, source: ByteArray, next: IntArray, size: Int, offset: Int): ByteArray {
            val out = ByteArrayOutputStream()
            var sector = start
            while (sector >= 0) {
                val from = offset + sector.toLong() * size
                // A chain longer than the file goes in circles.
                if (sector >= next.size || from >= source.size || out.size() > source.size) throw IOException("The workbook is damaged.")
                // Some writers leave the last sector short.
                out.write(source, from.toInt(), minOf(size, source.size - from.toInt()))
                sector = next[sector]
            }
            return out.toByteArray()
        }

        private companion object {
            const val MINI_SECTOR_SIZE = 64

            // Directory entries: the name, then fields at fixed offsets.
            const val ENTRY_SIZE = 128
            const val NAME_LENGTH = 64
            const val TYPE = 66
            const val START = 116
            const val SIZE = 120
            const val STREAM = 2
        }
    }

    private fun ByteArray.u8(offset: Int): Int = this[offset].toInt() and 0xFF

    private fun ByteArray.u16(offset: Int): Int = u8(offset) or (u8(offset + 1) shl 8)

    private fun ByteArray.i32(offset: Int): Int = u16(offset) or (u16(offset + 2) shl 16)

    private fun ByteArray.f64(offset: Int): Double =
        Double.fromBits((i32(offset).toLong() and 0xFFFFFFFFL) or (i32(offset + 4).toLong() shl 32))

    private const val BIFF8 = 0x0600

    // Record types
    private const val FORMULA = 0x0006
    private const val EOF = 0x000A
    private const val DATEMODE = 0x0022
    private const val FILEPASS = 0x002F
    private const val CONTINUE = 0x003C
    private const val BOUNDSHEET = 0x0085
    private const val MULRK = 0x00BD
    private const val RSTRING = 0x00D6
    private const val XF = 0x00E0
    private const val SST = 0x00FC
    private const val LABELSST = 0x00FD
    private const val NUMBER = 0x0203
    private const val LABEL = 0x0204
    private const val BOOLERR = 0x0205
    private const val STRING = 0x0207
    private const val RK = 0x027E
    private const val FORMAT = 0x041E
    private const val BOF = 0x0809

    // String flags
    private const val WIDE = 1
    private const val PHONETIC = 4
    private const val RICH = 8
}
