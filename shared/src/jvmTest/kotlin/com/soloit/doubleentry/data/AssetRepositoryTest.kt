package com.soloit.doubleentry.data

import com.soloit.doubleentry.domain.Account
import com.soloit.doubleentry.domain.AccountType
import com.soloit.doubleentry.domain.Asset
import com.soloit.doubleentry.domain.DeterministicIds
import com.soloit.doubleentry.domain.EntryType
import com.soloit.doubleentry.domain.LedgerException
import com.soloit.doubleentry.testing.TestLedger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AssetRepositoryTest {
    private val t = TestLedger()

    /** Jan–Nov 2026 are completed months, so eleven write-offs are due. */
    private val today = LocalDate.of(2026, 12, 10)
    private val january = LocalDate.of(2026, 1, 1)
    private lateinit var depreciation: Account
    private lateinit var equipment: Account

    @After
    fun tearDown() = t.close()

    /** 12 000.00 over 12 months from 1 January: 1 000.00 a month, Jan–Nov posted. */
    private suspend fun laptop(): Asset {
        depreciation = t.account(7830, "Depreciation", AccountType.Expense)
        equipment = t.account(1220, "Equipment", AccountType.Asset)
        val asset = t.assets.createAsset("Laptop", 12_000_00, january, 12, depreciation.id, equipment.id)
        t.assets.processWriteoffs(today)
        return t.assets.getAsset(asset.id)!!
    }

    private suspend fun update(
        asset: Asset,
        name: String = asset.name,
        cost: Long = asset.cost,
        activation: LocalDate = asset.activationDate,
        months: Int = asset.usefulLifeMonths,
        debit: String = asset.debitAccountId,
        credit: String = asset.creditAccountId,
    ): WriteoffChanges = t.assets.updateAsset(asset.id, name, cost, activation, months, debit, credit, today)

    private suspend fun preview(asset: Asset, cost: Long = asset.cost, activation: LocalDate = asset.activationDate, months: Int = asset.usefulLifeMonths) =
        t.assets.previewUpdate(asset.id, asset.name, cost, activation, months, asset.debitAccountId, asset.creditAccountId, today)

    @Test
    fun changingTheCostRewritesEveryPastPosting() = runBlocking<Unit> {
        val asset = laptop()
        assertEquals(11, t.assets.getWriteoffTransactions(asset.id).size)

        val changes = update(asset, cost = 24_000_00)

        assertEquals(WriteoffChanges(changed = 11, added = 0, removed = 0), changes)
        val writeoffs = t.assets.getWriteoffTransactions(asset.id)
        assertEquals(List(11) { 2_000_00L }, writeoffs.map { it.totalDebits })
        val updated = t.assets.getAsset(asset.id)!!
        assertEquals(22_000_00L, updated.amountWrittenOff)
        assertEquals(LocalDate.of(2026, 11, 1), updated.lastWrittenOffMonth)
        assertEquals(22_000_00L, t.ledger.getBalances(today)[depreciation.id])
    }

    @Test
    fun changingAccountsMovesThePastPostingsToTheNewAccounts() = runBlocking<Unit> {
        val asset = laptop()
        val otherExpense = t.account(7840, "Depreciation, furniture", AccountType.Expense)
        val furniture = t.account(1230, "Furniture", AccountType.Asset)

        update(asset, debit = otherExpense.id, credit = furniture.id)

        val balances = t.ledger.getBalances(today)
        assertEquals(0L, balances[depreciation.id] ?: 0L)
        assertEquals(0L, balances[equipment.id] ?: 0L)
        assertEquals(11_000_00L, balances[otherExpense.id])
        assertEquals(-11_000_00L, balances[furniture.id])
        // Same posting and line ids, so other devices update them in place.
        val tx = t.assets.getWriteoffTransactions(asset.id).last()
        assertEquals(DeterministicIds.writeoffTransactionId(asset.id, january), tx.id)
        assertEquals(DeterministicIds.writeoffEntryId(tx.id, EntryType.Debit), tx.entries.single { it.type == EntryType.Debit }.id)
    }

    @Test
    fun aLaterActivationDateDeletesMonthsBeforeIt() = runBlocking<Unit> {
        val asset = laptop()

        val changes = update(asset, activation = LocalDate.of(2026, 7, 1))

        assertEquals(WriteoffChanges(changed = 0, added = 0, removed = 6), changes)
        val months = t.assets.getWriteoffTransactions(asset.id).map { it.date.monthValue }
        assertEquals(listOf(11, 10, 9, 8, 7), months)
        assertNull(t.ledger.getTransaction(DeterministicIds.writeoffTransactionId(asset.id, january)))
        assertEquals(5_000_00L, t.assets.getAsset(asset.id)!!.amountWrittenOff)
    }

    @Test
    fun anEarlierActivationDatePostsTheMissingMonths() = runBlocking<Unit> {
        val asset = laptop()

        val changes = update(asset, activation = LocalDate.of(2025, 11, 1), months = 24)

        // 500.00 a month now: the existing eleven change and Nov–Dec 2025 are added.
        assertEquals(WriteoffChanges(changed = 11, added = 2, removed = 0), changes)
        assertEquals(13, t.assets.getWriteoffTransactions(asset.id).size)
        assertEquals(6_500_00L, t.assets.getAsset(asset.id)!!.amountWrittenOff)
    }

    @Test
    fun aShorterLifeEndsTheScheduleEarlier() = runBlocking<Unit> {
        val asset = laptop()

        val changes = update(asset, months = 6)

        // 2 000.00 a month, fully written off in June; Jul–Nov are deleted.
        assertEquals(WriteoffChanges(changed = 6, added = 0, removed = 5), changes)
        val updated = t.assets.getAsset(asset.id)!!
        assertEquals(12_000_00L, updated.amountWrittenOff)
        assertEquals(LocalDate.of(2026, 6, 1), updated.lastWrittenOffMonth)
        assertEquals(0L, t.assets.reconcileWriteoffs(today).toLong())
    }

    @Test
    fun renamingRetitlesThePostings() = runBlocking<Unit> {
        val asset = laptop()

        val changes = update(asset, name = "Work laptop")

        assertEquals(11, changes.changed)
        assertTrue(t.assets.getWriteoffTransactions(asset.id).all { it.title == "Depreciation: Work laptop" })
    }

    @Test
    fun previewReportsTheChangesWithoutWritingAnything() = runBlocking<Unit> {
        val asset = laptop()

        assertEquals(WriteoffChanges(changed = 6, added = 0, removed = 5), preview(asset, months = 6))
        assertEquals(WriteoffChanges(0, 0, 0), preview(asset))

        assertEquals(asset, t.assets.getAsset(asset.id))
        assertEquals(List(11) { 1_000_00L }, t.assets.getWriteoffTransactions(asset.id).map { it.totalDebits })
    }

    @Test
    fun savingTheOldValuesAgainRestoresTheOriginalPostings() = runBlocking<Unit> {
        val asset = laptop()
        val before = t.assets.getWriteoffTransactions(asset.id).map { Triple(it.id, it.date, it.totalDebits) }

        update(asset, activation = LocalDate.of(2026, 7, 1), months = 3)
        update(asset)

        assertEquals(before, t.assets.getWriteoffTransactions(asset.id).map { Triple(it.id, it.date, it.totalDebits) })
        assertEquals(asset, t.assets.getAsset(asset.id)!!)
    }

    @Test
    fun reconcileCorrectsAPostingThatDiffersFromTheSchedule() = runBlocking<Unit> {
        val asset = laptop()
        // As if a device that had not yet seen an edit posted the month with stale values.
        val txId = DeterministicIds.writeoffTransactionId(asset.id, january)
        val stale = t.ledger.getTransaction(txId)!!
        t.db.entries().replaceOf(txId, t.db.entries().allOf(listOf(txId)).map { it.copy(amountCents = 1L) })
        assertEquals(1L, t.ledger.getTransaction(txId)!!.totalDebits)

        assertEquals(1, t.assets.reconcileWriteoffs(today))

        assertEquals(stale.totalDebits, t.ledger.getTransaction(txId)!!.totalDebits)
    }

    @Test
    fun invalidEditsAreRejectedAndChangeNothing() = runBlocking<Unit> {
        val asset = laptop()

        assertThrows(LedgerException::class.java) { runBlocking { update(asset, months = 0) } }
        assertThrows(LedgerException::class.java) { runBlocking { update(asset, credit = asset.debitAccountId) } }
        val removed = t.account(1240, "Old", AccountType.Asset)
        t.ledger.deleteAccount(removed.id)
        assertThrows(LedgerException::class.java) { runBlocking { update(asset, credit = removed.id) } }
        assertEquals(asset, t.assets.getAsset(asset.id))
    }
}
