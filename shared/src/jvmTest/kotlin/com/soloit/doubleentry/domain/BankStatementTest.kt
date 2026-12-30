package com.soloit.doubleentry.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class BankStatementTest {

    private fun parse(text: String): Pair<StatementTable, StatementColumns> {
        val table = BankStatement.table(text)
        return table to BankStatement.detectColumns(table)
    }

    @Test
    fun swedbankExportWithPreambleQuotedCommasAndRunningBalance() {
        val (table, columns) = parse(
            """
            * Transaktioner Period 2026-09-01 – 2026-09-30 Skapad 2026-10-01 10:15 CEST
            Radnummer,Clearingnummer,Kontonummer,Produkt,Valuta,Bokföringsdag,Transaktionsdag,Valutadag,Referens,Beskrivning,Belopp,Bokfört saldo
            1,8327-9,1234567890,Privatkonto,SEK,2026-09-30,2026-09-29,2026-09-30,"ICA NARA, SODERMALM","ICA NARA, SODERMALM",-245.50,12754.50
            2,8327-9,1234567890,Privatkonto,SEK,2026-09-25,2026-09-25,2026-09-25,LÖN,LÖN,25000.00,13000.00
            3,8327-9,1234567890,Privatkonto,SEK,2026-09-01,2026-09-01,2026-09-01,HYRA,HYRA,-12000.00,-12000.00
            """.trimIndent(),
        )
        assertEquals(StatementColumns(date = 5, text = 9, amount = 10, balance = 11), columns)

        val read = BankStatement.read(table, columns)
        assertEquals(emptyList<Int>(), read.skipped)
        assertEquals(
            listOf(
                StatementLine(0, LocalDate.of(2026, 9, 30), "ICA NARA, SODERMALM", -245_50, 12_754_50),
                StatementLine(1, LocalDate.of(2026, 9, 25), "LÖN", 25_000_00, 13_000_00),
                StatementLine(2, LocalDate.of(2026, 9, 1), "HYRA", -12_000_00, -12_000_00),
            ),
            read.lines,
        )
        // Newest first: the closing balance is on the first row.
        assertEquals(12_754_50L, BankStatement.closingBalance(read.lines))
    }

    @Test
    fun nordeaExportInWindows1252WithDecimalCommasAndPendingRows() {
        val bytes = """
            Bokföringsdag;Belopp;Avsändare;Mottagare;Namn;Rubrik;Saldo;Valuta
            Reserverat;-89,00;;;;Kortköp 261003 Pressbyrån;;SEK
            2026/10/02;-1 245,50;;;;Kortköp 261001 ICA Nära Årsta;8 754,50;SEK
            2026/10/01;10 000,00;;;;Lön;10 000,00;SEK
        """.trimIndent().toByteArray(charset("windows-1252"))

        val (table, columns) = parse(BankStatement.decode(bytes))
        assertEquals(StatementColumns(date = 0, text = 5, amount = 1, balance = 6), columns)

        val read = BankStatement.read(table, columns)
        assertEquals(listOf(0), read.skipped)
        assertEquals(listOf("Kortköp 261001 ICA Nära Årsta", "Lön"), read.lines.map { it.text })
        assertEquals(listOf(-1_245_50L, 10_000_00L), read.lines.map { it.amount })
        assertEquals(LocalDate.of(2026, 10, 2), read.lines.first().date)
        assertEquals(8_754_50L, BankStatement.closingBalance(read.lines))
    }

    @Test
    fun cardExportUsesTheShopAndTheBilledAmount() {
        val (table, columns) = parse(
            """
            Kontohändelser: 2026-09-01 2026-09-30
            Datum;Detaljer;Kortinnehavare;Plats;Transaktionsbelopp;Valuta;Fakturabelopp;Valuta
            2026-09-29;BOOKSHOP;ANNA MARIA EXEMPELSSON;LONDON, GBR;-10;GBP;-127.5;SEK
            2026-09-28;ICA NARA;ANNA MARIA EXEMPELSSON;LUND, SWE;-245.5;SEK;-245.5;SEK
            """.trimIndent(),
        )
        assertEquals(StatementColumns(date = 0, text = 1, amount = 6), columns)
        assertEquals(
            listOf(
                StatementLine(0, LocalDate.of(2026, 9, 29), "BOOKSHOP", -127_50, null),
                StatementLine(1, LocalDate.of(2026, 9, 28), "ICA NARA", -245_50, null),
            ),
            BankStatement.read(table, columns).lines,
        )
    }

    @Test
    fun tabSeparatedDebitAndCreditColumnsWithDayFirstDates() {
        val (table, columns) = parse(
            "Date\tDescription\tDebit\tCredit\tBalance\n" +
                "03/10/2026\tTESCO STORES 1234\t45.20\t\t954.80\n" +
                "01/10/2026\tSALARY ACME LTD\t\t1,000.00\t1,000.00\n",
        )
        assertEquals(StatementColumns(date = 0, text = 1, moneyOut = 2, moneyIn = 3, balance = 4), columns)

        val lines = BankStatement.read(table, columns).lines
        assertEquals(listOf(LocalDate.of(2026, 10, 3), LocalDate.of(2026, 10, 1)), lines.map { it.date })
        assertEquals(listOf(-45_20L, 1_000_00L), lines.map { it.amount })
    }

    @Test
    fun norwegianOutAndInColumns() {
        val (table, columns) = parse(
            """
            Dato;Forklaring;Rentedato;Ut fra konto;Inn på konto
            03.10.2026;REMA 1000;04.10.2026;245,50;
            01.10.2026;Lønn;01.10.2026;;10 000,00
            """.trimIndent(),
        )
        assertEquals(StatementColumns(date = 0, text = 1, moneyOut = 3, moneyIn = 4), columns)
        assertEquals(listOf(-245_50L, 10_000_00L), BankStatement.read(table, columns).lines.map { it.amount })
    }

    @Test
    fun danishOutAndInColumns() {
        val (table, columns) = parse(
            """
            Valørdato;Bogført;Modtager;Hævet;Indsat;Saldo
            04.10.2026;03.10.2026;Netto;245,50;;9.754,50
            01.10.2026;01.10.2026;Løn;;10.000,00;10.000,00
            """.trimIndent(),
        )
        assertEquals(StatementColumns(date = 1, text = 2, moneyOut = 3, moneyIn = 4, balance = 5), columns)
        assertEquals(listOf(-245_50L, 10_000_00L), BankStatement.read(table, columns).lines.map { it.amount })
    }

    @Test
    fun finnishColumnsPreferTheCounterpartyToThePaymentType() {
        val (table, columns) = parse(
            """
            Arvopäivä;Kirjauspäivä;Määrä EUROA;Laji;Selitys;Saaja/Maksaja;Viite;Viesti
            4.10.2026;3.10.2026;-24,50;162;PKORTTIMAKSU;K-Market;;
            1.10.2026;1.10.2026;2000,00;506;TILISIIRTO;Työnantaja Oy;;Palkka
            """.trimIndent(),
        )
        assertEquals(StatementColumns(date = 1, text = 5, amount = 2), columns)
        assertEquals(listOf("K-Market", "Työnantaja Oy"), BankStatement.read(table, columns).lines.map { it.text })
    }

    @Test
    fun finnishOutAndInColumns() {
        val (_, columns) = parse("Pvm;Selite;Otto;Pano;Saldo\n3.10.2026;K-Market;24,50;;975,50\n1.10.2026;Palkka;;1000,00;1000,00\n")
        assertEquals(StatementColumns(date = 0, text = 1, moneyOut = 2, moneyIn = 3, balance = 4), columns)
    }

    private fun amounts(text: String) = parse(text).let { (table, columns) -> BankStatement.read(table, columns).lines.map { it.amount } }

    @Test
    fun debitAndCreditMarkersAfterTheAmountGiveItsSign() {
        val (table, columns) = parse(
            """
            Txn Date,Particulars,Amount,Balance
            01-Oct-2026,SALARY,"1,50,000.00 CR","1,50,000.00 CR"
            03-Oct-2026,UPI GROCER,"1,500.00 DR","1,48,500.00 CR"
            """.trimIndent(),
        )
        assertEquals(StatementColumns(date = 0, text = 1, amount = 2, balance = 3), columns)
        val lines = BankStatement.read(table, columns).lines
        assertEquals(listOf(150_000_00L, -1_500_00L), lines.map { it.amount })
        assertEquals(148_500_00L, BankStatement.closingBalance(lines))
    }

    @Test
    fun markerNotations() {
        assertEquals(-1_500_00L, BankStatement.parseAmount("1,500.00(Dr)", '.'))
        assertEquals(1_500_00L, BankStatement.parseAmount("INR 1,500.00 Cr.", '.'))
        assertEquals(-1_500_00L, BankStatement.parseAmount("1.500,00 DB", ','))
        assertEquals(-1_500_00L, BankStatement.parseAmount("-1,500.00 DR", '.'))
        assertEquals(-500_00L, BankStatement.parseAmount("DR 500", '.'))
        assertEquals(500_00L, BankStatement.parseAmount("500 kr", ','))
    }

    @Test
    fun aMarkerColumnGivesTheSign() {
        val (table, columns) = parse(
            """
            Date,Narration,Amount,Dr/Cr,Balance,Dr/Cr
            03/10/2026,ATM,500.00,DR,"9,500.00",CR
            01/10/2026,SALARY,"10,000.00",CR,"10,000.00",CR
            """.trimIndent(),
        )
        assertEquals(StatementColumns(date = 0, text = 1, amount = 2, balance = 4, direction = 3), columns)
        assertEquals(listOf(-500_00L, 10_000_00L), BankStatement.read(table, columns).lines.map { it.amount })
    }

    @Test
    fun rowsWithoutAMarkerGoTheOtherWayWhenOnlyOneDirectionIsMarked() {
        assertEquals(listOf(-500_00L, 900_00L), amounts("Date,Text,Amount\n2026-10-03,A,500.00 DB\n2026-10-01,B,900.00\n"))
        assertEquals(listOf(-500_00L, 900_00L), amounts("Date,Text,Amount\n2026-10-03,A,500.00\n2026-10-01,B,900.00 CR\n"))
    }

    @Test
    fun rowsWithAnUnclearDirectionAreSkipped() {
        val text = "Date,Text,Amount,Type\n" + (1..8).joinToString("") { "2026-10-0$it,A,5.00,${if (it % 2 == 0) "DR" else "CR"}\n" } + "2026-10-09,B,7.00,HOLD\n"
        val (table, columns) = parse(text)
        assertEquals(3, columns.direction)
        assertEquals(listOf(8), BankStatement.read(table, columns).skipped)
    }

    @Test
    fun signedAmountsKeepTheirSignsNextToATypeColumn() {
        val (table, columns) = parse("Details,Posting Date,Description,Amount\nDEBIT,10/13/2026,Shop,-4.50\nCREDIT,10/01/2026,Pay,12.00\n")
        assertNull(columns.direction)
        assertEquals(listOf(-4_50L, 12_00L), BankStatement.read(table, columns).lines.map { it.amount })
    }

    @Test
    fun indonesianHeadersMarkersAndMonths() {
        val (table, columns) = parse(
            """
            Tanggal;Keterangan;Jumlah;D/K;Saldo
            01 Agu 2026;GAJI;5.000.000,00;K;5.000.000,00
            03 Okt 2026;TARIK TUNAI;500.000,00;D;4.500.000,00
            """.trimIndent(),
        )
        assertEquals(StatementColumns(date = 0, text = 1, amount = 2, balance = 4, direction = 3), columns)
        val lines = BankStatement.read(table, columns).lines
        assertEquals(listOf(LocalDate.of(2026, 8, 1), LocalDate.of(2026, 10, 3)), lines.map { it.date })
        assertEquals(listOf(5_000_000_00L, -500_000_00L), lines.map { it.amount })
    }

    @Test
    fun indianWithdrawalAndDepositColumns() {
        val (_, columns) = parse(
            """
            Date,Narration,Chq./Ref.No.,Value Dt,Withdrawal Amt.,Deposit Amt.,Closing Balance
            01/10/26,SALARY,0001,01/10/26,,"10,000.00","10,000.00"
            03/10/26,UPI,0002,03/10/26,500.00,,"9,500.00"
            """.trimIndent(),
        )
        assertEquals(StatementColumns(date = 0, text = 1, moneyOut = 4, moneyIn = 5, balance = 6), columns)
    }

    @Test
    fun theRunningBalanceDecidesBetweenDayFirstAndMonthFirst() {
        fun dates(rows: String) = parse("Date,Description,Amount,Balance\n$rows").let { (t, c) -> BankStatement.read(t, c).lines.map { it.date } }
        // Oldest first: September 12 comes before October 2, December 9 would not come before February 10.
        assertEquals(
            listOf(LocalDate.of(2026, 9, 12), LocalDate.of(2026, 10, 2)),
            dates("09/12/2026,Pay,100.00,100.00\n10/02/2026,Shop,-30.00,70.00\n"),
        )
        // Both readings fit the order: day first, as without a balance.
        assertEquals(
            listOf(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 3)),
            dates("01/10/2026,Pay,100.00,100.00\n03/10/2026,Shop,-30.00,70.00\n"),
        )
    }

    @Test
    fun monthFirstDatesAreUsedWhenDayFirstDoesNotFit() {
        val (table, columns) = parse("Date,Payee,Amount\n10/13/2026,Coffee,-4.50\n10/01/2026,Refund,12.00\n")
        assertEquals(
            listOf(LocalDate.of(2026, 10, 13), LocalDate.of(2026, 10, 1)),
            BankStatement.read(table, columns).lines.map { it.date },
        )
    }

    @Test
    fun filesWithoutHeadersAreReadFromTheirContent() {
        val (table, columns) = parse("2026-10-03;ICA NARA;-245,50;8 754,50\n2026-10-01;LÖN;9 000,00;9 000,00\n")
        assertEquals(listOf("Column 1", "Column 2", "Column 3", "Column 4"), table.headers)
        assertEquals(StatementColumns(date = 0, text = 1, amount = 2, balance = 3), columns)
        assertEquals(2, BankStatement.read(table, columns).lines.size)
    }

    @Test
    fun reversedSignsFlipAmountsAndBalances() {
        val (table, columns) = parse("Datum,Text,Belopp,Saldo\n2026-10-03,NETFLIX,129.00,129.00\n")
        val line = BankStatement.read(table, columns.copy(reversed = true)).lines.single()
        assertEquals(-129_00L, line.amount)
        assertEquals(-129_00L, line.balance)
    }

    @Test
    fun timesAfterDatesAreIgnored() {
        val (table, columns) = parse(
            "Type,Product,Started Date,Completed Date,Description,Amount,Fee,Currency,State,Balance\n" +
                "CARD_PAYMENT,Current,2026-10-02 18:01:12,2026-10-03 09:14:55,Spotify,-119.00,0.00,SEK,COMPLETED,881.00\n",
        )
        assertEquals(3, columns.date)
        assertEquals(LocalDate.of(2026, 10, 3), BankStatement.read(table, columns).lines.single().date)
    }

    @Test
    fun amountsInEveryCommonNotation() {
        assertEquals(-1_234_56L, BankStatement.parseAmount("-1 234,56 kr", ','))
        assertEquals(-1_234_56L, BankStatement.parseAmount("−1 234,56", ','))
        assertEquals(-12_50L, BankStatement.parseAmount("(12.50)", '.'))
        assertEquals(-12_50L, BankStatement.parseAmount("12,50-", ','))
        assertEquals(1_234_56L, BankStatement.parseAmount("1,234.56", '.'))
        assertEquals(1_234_56L, BankStatement.parseAmount("1.234,56", ','))
        assertEquals(1_000_00L, BankStatement.parseAmount("SEK 1 000", ','))
        assertEquals(12_00L, BankStatement.parseAmount("€12", '.'))
        // Three digits after a separator: the column's decimal separator decides.
        assertEquals(1_234_00L, BankStatement.parseAmount("1,234", '.'))
        assertNull(BankStatement.parseAmount("8327-9", '.'))
        assertNull(BankStatement.parseAmount("2026-10-03", '.'))
        assertNull(BankStatement.parseAmount("Kortköp 231003 ICA", '.'))
        assertNull(BankStatement.parseAmount("", '.'))
    }

    @Test
    fun decimalSeparatorIsDetectedPerColumn() {
        assertEquals(',', BankStatement.decimalSeparator(listOf("1 245,50", "10 000,00")))
        assertEquals('.', BankStatement.decimalSeparator(listOf("45.20", "1,000.00")))
        assertEquals('.', BankStatement.decimalSeparator(listOf("1,000", "2,500")))
        assertEquals(',', BankStatement.decimalSeparator(listOf("1.000", "2.500")))
    }

    @Test
    fun quotedFieldsKeepDelimitersQuotesAndLineBreaks() {
        val records = BankStatement.records("a,\"b,c\",\"say \"\"hi\"\"\"\r\n1,\"two\nlines\",3\n", ',')
        assertEquals(listOf(listOf("a", "b,c", "say \"hi\""), listOf("1", "two\nlines", "3")), records)
    }

    @Test
    fun delimiterIgnoresDecimalCommasAndPreambleLines() {
        assertEquals(';', BankStatement.detectDelimiter("Datum;Text;Belopp\n2026-10-01;A;-1,50\n2026-10-02;B;2,00\n"))
        assertEquals(',', BankStatement.detectDelimiter("Export 2026\nDatum,Text,Belopp\n2026-10-01,A,-1.50\n"))
        assertEquals('\t', BankStatement.detectDelimiter("Date\tText\tAmount\n2026-10-01\tA, B\t-1,50\n"))
    }

    @Test
    fun byteOrderMarksSelectTheEncoding() {
        val text = "Datum;Text\n2026-10-01;Café"
        assertEquals(text, BankStatement.decode(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)))
        assertEquals(text, BankStatement.decode(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray()))
        assertEquals(text, BankStatement.decode(text.toByteArray()))
    }

    @Test
    fun closingBalanceOfOldestFirstFilesAndSingleDayFiles() {
        val day = LocalDate.of(2026, 10, 1)
        val oldestFirst = listOf(
            StatementLine(0, day, "A", 100_00, 100_00),
            StatementLine(1, day.plusDays(1), "B", -30_00, 70_00),
        )
        assertEquals(70_00L, BankStatement.closingBalance(oldestFirst))
        // All on one day: the balances show the order.
        val newestFirst = listOf(StatementLine(0, day, "B", -30_00, 70_00), StatementLine(1, day, "A", 100_00, 100_00))
        assertEquals(70_00L, BankStatement.closingBalance(newestFirst))
        assertNull(BankStatement.closingBalance(listOf(StatementLine(0, day, "A", 1, null))))
    }
}
