package com.soloit.doubleentry.domain

import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import kotlin.math.floor

/** How Excel stores dates and numbers, which is the same in .xls and .xlsx files. */
internal object ExcelNumbers {

    /** Serial 1 is 1 January 1900 (serial 0 counts from 30 December 1899 once past Lotus' leap day). */
    private val EPOCH_1900: LocalDate = LocalDate.of(1899, 12, 30)
    private val EPOCH_1904: LocalDate = LocalDate.of(1904, 1, 1)
    private val BUILT_IN_DATE_FORMATS = (14..17) + 22 + (27..36) + (50..58)

    fun isBuiltInDateFormat(id: Int): Boolean = id in BUILT_IN_DATE_FORMATS

    /** Has a day or year once quoted text, escapes and [colour]/[locale] sections are removed ("m" alone may mean minutes). */
    fun isDateFormat(code: String): Boolean {
        val bare = code.replace(Regex("\"[^\"]*\"|\\\\.|\\[[^]]*]"), "").lowercase()
        return bare.any { it == 'd' || it == 'y' }
    }

    /** The ISO date of a date cell's serial number. */
    fun date(serial: Double, date1904: Boolean): String {
        val days = floor(serial).toLong()
        // Serial 60 is the 29 February 1900 that Lotus 1-2-3 invented; Excel kept it.
        return if (date1904) EPOCH_1904.plusDays(days).toString() else EPOCH_1900.plusDays(if (days < 61) days + 1 else days).toString()
    }

    /** Binary floating point: 15 significant digits, as Excel shows (123.45000000000001 → 123.45). */
    fun plain(n: BigDecimal): String =
        n.round(MathContext(15)).stripTrailingZeros().let { if (it.signum() == 0) BigDecimal.ZERO else it }.toPlainString()
}
