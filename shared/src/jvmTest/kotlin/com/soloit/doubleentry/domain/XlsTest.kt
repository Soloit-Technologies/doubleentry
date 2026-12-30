package com.soloit.doubleentry.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate

class XlsTest {

    private fun bytes(size: Int, fill: ByteBuffer.() -> Unit): ByteArray =
        ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(fill).let { it.array().copyOf(it.position()) }

    private fun shorts(vararg values: Int) = bytes(values.size * 2) { values.forEach { putShort(it.toShort()) } }

    private fun record(type: Int, data: ByteArray = ByteArray(0)) = shorts(type, data.size) + data

    /** Length, character size flag, characters. */
    private fun string(text: String, wide: Boolean = false) =
        shorts(text.length) + (if (wide) 1 else 0).toByte() + text.toByteArray(if (wide) Charsets.UTF_16LE else Charsets.ISO_8859_1)

    private fun bof(type: Int, version: Int = 0x600) = record(0x809, shorts(version, type, 0, 0, 0, 0, 0, 0))
    private val eof = record(0x0A)

    private fun text(row: Int, column: Int, index: Int) = record(0xFD, shorts(row, column, 0, index, 0))
    private fun number(row: Int, column: Int, style: Int, value: Double) =
        record(0x203, shorts(row, column, style) + bytes(8) { putDouble(value) })
    private fun rk(row: Int, column: Int, style: Int, packed: Int) =
        record(0x27E, shorts(row, column, style) + bytes(4) { putInt(packed) })

    private val strings = listOf("Kontoutdrag", "Datum", "Text", "Belopp", "Saldo")

    /** A string table whose last string, "ICA Nära 東", is split between two records and changes character size there. */
    private val stringTable: ByteArray = run {
        // "Lön" also carries a formatting run and phonetic data, which are not part of the text.
        val rich = shorts(3) + 12.toByte() + shorts(1, 2, 0) + "Lön".toByteArray(Charsets.ISO_8859_1) + shorts(0, 1) + byteArrayOf(9, 9)
        val head = shorts(7, 0, 7, 0) + strings.map { string(it) }.reduce(ByteArray::plus) + rich
        val start = shorts(10) + 0.toByte() + "ICA ".toByteArray()
        record(0xFC, head + start) + record(0x3C, byteArrayOf(1) + "Nära 東".toByteArray(Charsets.UTF_16LE))
    }

    private fun workbook(sheet: ByteArray, date1904: Boolean = false, version: Int = 0x600, extra: ByteArray = ByteArray(0)): ByteArray {
        val hidden = bof(0x10) + record(0x204, shorts(0, 0, 0) + string("hidden")) + eof
        fun globals(hiddenAt: Int, sheetAt: Int): ByteArray {
            fun boundSheet(offset: Int, state: Int, name: String) =
                record(0x85, bytes(4) { putInt(offset) } + byteArrayOf(state.toByte(), 0, name.length.toByte(), 0) + name.toByteArray())
            return bof(5, version) + extra + record(0x22, shorts(if (date1904) 1 else 0)) +
                record(0x41E, shorts(164) + string("yyyy\\-mm\\-dd")) +
                record(0x41E, shorts(165) + string("#,##0.00 \"dkr\"", wide = true)) +
                listOf(0, 164, 165, 14).map { record(0xE0, shorts(0, it, 0, 0, 0, 0, 0, 0, 0, 0)) }.reduce(ByteArray::plus) +
                boundSheet(hiddenAt, 1, "Hidden") + boundSheet(sheetAt, 0, "Konto") + stringTable + eof
        }
        val size = globals(0, 0).size
        return globals(size, size + hidden.size) + hidden + bof(0x10) + sheet + eof
    }

    /** Wraps the workbook in a compound file, in the small sectors inside the root's stream when it is under 4096 bytes. */
    private fun file(workbook: ByteArray, streamName: String = "Workbook"): ByteArray {
        val mini = workbook.size < 4096
        val sectors = (workbook.size + 511) / 512
        val miniSectors = (workbook.size + 63) / 64
        fun table(vararg chains: Pair<Int, Int>) = bytes(512) {
            repeat(128) { putInt(-1) }
            chains.forEach { (first, count) -> for (i in 0 until count) putInt((first + i) * 4, if (i == count - 1) -2 else first + i + 1) }
        }
        fun entry(name: String, type: Int, start: Int, size: Int) = bytes(128) {
            put(name.toByteArray(Charsets.UTF_16LE))
            putShort(64, ((name.length + 1) * 2).toShort())
            put(66, type.toByte())
            putInt(116, start)
            putInt(120, size)
            position(128)
        }
        val header = bytes(512) {
            put(byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte()))
            putShort(30, 9)
            putShort(32, 6)
            putInt(44, 1) // One sector (0) holds the sector table
            putInt(48, 1) // The directory's sector
            putInt(56, 4096)
            putInt(60, if (mini) 2 else -2)
            putInt(68, -2)
            for (i in 0 until 109) putInt(76 + i * 4, if (i == 0) 0 else -1)
            position(512)
        }
        val directory = entry("Root Entry", 5, if (mini) 3 else -2, if (mini) miniSectors * 64 else 0) +
            entry(streamName, 2, if (mini) 0 else 3, workbook.size) + ByteArray(256)
        return header + table(0 to 1, 1 to 1, 2 to 1, 3 to sectors) + directory + table(0 to miniSectors) + workbook.copyOf(sectors * 512)
    }

    private val statement = text(0, 0, 0) +
        text(2, 0, 1) + text(2, 1, 2) + text(2, 3, 3) + text(2, 4, 4) +
        // A chart between the cells, whose records are not the sheet's
        bof(0x20) + number(3, 0, 0, 999.0) + eof +
        number(3, 0, 1, 46298.0) + text(3, 1, 6) +
        // -245.5 as hundredths and 12754 as an integer, two cells in one record
        record(0xBD, shorts(3, 3, 2) + bytes(4) { putInt((-24550 shl 2) or 3) } + shorts(2) + bytes(4) { putInt((12754 shl 2) or 2) } + shorts(4)) +
        number(4, 0, 3, 46291.75) + text(4, 1, 5) +
        record(0x06, shorts(4, 3, 2) + bytes(8) { putDouble(25000.100000000002) } + ByteArray(8)) +
        rk(4, 4, 0, (13000.0.toRawBits() ushr 32).toInt())

    private val expected = listOf(
        listOf("Kontoutdrag"),
        emptyList(),
        listOf("Datum", "Text", "", "Belopp", "Saldo"),
        listOf("2026-10-03", "ICA Nära 東", "", "-245.5", "12754"),
        listOf("2026-09-26", "Lön", "", "25000.1", "13000"),
    )

    @Test
    fun readsTheFirstVisibleSheetWithDatesNumbersAndStrings() {
        val bytes = file(workbook(statement))
        assertTrue(Xls.isXls(bytes))
        assertEquals(expected, Xls.records(bytes))
    }

    @Test
    fun readsWorkbooksStoredInFullSizeSectors() {
        val filler = record(0x1C, ByteArray(5000))
        assertEquals(expected, Xls.records(file(workbook(filler + statement))))
    }

    @Test
    fun bankStatementImportsAnOldWorkbookLikeACsvFile() {
        val table = BankStatement.table(file(workbook(statement)))
        val columns = BankStatement.detectColumns(table)
        assertEquals(StatementColumns(date = 0, text = 1, amount = 3, balance = 4), columns)
        assertEquals(
            listOf(
                StatementLine(0, LocalDate.of(2026, 10, 3), "ICA Nära 東", -245_50, 12_754_00),
                StatementLine(1, LocalDate.of(2026, 9, 26), "Lön", 25_000_10, 13_000_00),
            ),
            BankStatement.read(table, columns).lines,
        )
    }

    @Test
    fun readsFormulaResultsAndBooleans() {
        fun formula(column: Int, type: Int, value: Int) = record(0x06, shorts(0, column, 0, type, value, 0, 0xFFFF) + ByteArray(8))
        val sheet = formula(0, 0, 0) + record(0x207, string("Köp")) + formula(1, 1, 1) + formula(2, 2, 7) +
            record(0x205, shorts(0, 3, 0) + byteArrayOf(0, 0)) + record(0x205, shorts(0, 4, 0) + byteArrayOf(7, 1))
        assertEquals(listOf(listOf("Köp", "TRUE", "", "FALSE", "")), Xls.records(file(workbook(sheet))))
    }

    @Test
    fun datesHonourThe1904System() {
        assertEquals(listOf(listOf("2026-10-03")), Xls.records(file(workbook(number(0, 0, 3, 44836.0), date1904 = true))))
    }

    @Test
    fun rejectsFilesItCannotRead() {
        val good = file(workbook(statement))
        val unreadable = listOf(
            file(workbook(statement), streamName = "WordDocument"),
            file(workbook(statement, version = 0x500)),
            file(workbook(statement, extra = record(0x2F, ByteArray(54)))),
            // The directory's sector chain points back at itself
            good.copyOf().also { it[512 + 4] = 1; it[512 + 5] = 0; it[512 + 6] = 0; it[512 + 7] = 0 },
        )
        unreadable.forEach { assertThrows(IOException::class.java) { Xls.records(it) } }
    }

    @Test
    fun otherFilesAreNotOldWorkbooks() {
        assertFalse(Xls.isXls("Datum;Text;Belopp".toByteArray()))
        assertFalse(Xls.isXls(byteArrayOf(0x50, 0x4B, 3, 4, 0, 0, 0, 0)))
    }
}
