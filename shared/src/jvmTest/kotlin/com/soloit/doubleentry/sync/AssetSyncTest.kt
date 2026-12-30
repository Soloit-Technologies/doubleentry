package com.soloit.doubleentry.sync

import com.soloit.doubleentry.data.WriteoffChanges
import com.soloit.doubleentry.domain.AccountType
import com.soloit.doubleentry.domain.Asset
import com.soloit.doubleentry.testing.FakePostgrest
import com.soloit.doubleentry.testing.MemoryTokenStore
import com.soloit.doubleentry.testing.TestLedger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** Editing an asset, and the depreciation that follows from it, on two devices sharing a ledger. */
class AssetSyncTest {
    private val server = FakePostgrest()
    private val a = Device("a")
    private val b = Device("b")

    /** November is the last completed month on [december], December on [january]. */
    private val december = LocalDate.of(2026, 12, 30)
    private val january = LocalDate.of(2027, 1, 2)

    private var today = december

    private inner class Device(name: String) {
        val t = TestLedger(name)
        private val prefs = SyncPreferences(t.stores, MemoryTokenStore()).apply { userId = "user-1"; ledgerId = "ledger-1" }
        private val engine = SyncEngine(t.db, SupabaseApi(SupabaseConfig("https://project.supabase.co", "anon", true), server.client), prefs, today = { today })
        private val auth = AccessTokenProvider { "token" }

        suspend fun sync() {
            engine.pullAll(auth)
            engine.pushAll(auth)
        }

        suspend fun asset(): Asset? = t.assets.assets.first().singleOrNull()

        /** Month to amount of every live depreciation posting, whichever schedule it belongs to. */
        suspend fun postings(): Map<String, Long> = t.ledger.getTransactions()
            .filter { it.title.startsWith("Depreciation") }
            .associate { it.date.toString().take(7) to it.totalDebits }

        suspend fun edit(
            today: LocalDate,
            name: String? = null,
            cost: Long? = null,
            activation: LocalDate? = null,
            months: Int? = null,
        ): WriteoffChanges {
            val old = asset()!!
            return t.assets.updateAsset(
                old.id, name ?: old.name, cost ?: old.cost, activation ?: old.activationDate, months ?: old.usefulLifeMonths,
                old.debitAccountId, old.creditAccountId, today,
            )
        }
    }

    @After
    fun tearDown() {
        a.t.close()
        b.t.close()
    }

    /** 24 000.00 over 24 months from 1 July 2026: 1 000.00 a month, Jul-Nov posted, on both devices. */
    private suspend fun sharedAsset() {
        val expense = a.t.account(7830, "Depreciation", AccountType.Expense)
        val equipment = a.t.account(1220, "Equipment", AccountType.Asset)
        a.t.assets.createAsset("Laptop", 24_000_00, LocalDate.of(2026, 7, 1), 24, expense.id, equipment.id)
        a.t.assets.processWriteoffs(december)
        a.sync()
        b.sync()
        assertEquals(5, b.postings().size)
    }

    private suspend fun settle() = repeat(2) {
        a.sync()
        b.sync()
    }

    private suspend fun assertSame(expected: Map<String, Long>) {
        assertEquals(expected, a.postings().toSortedMap())
        assertEquals(expected, b.postings().toSortedMap())
        for (device in listOf(a, b)) assertEquals(expected.values.sum(), device.asset()!!.amountWrittenOff)
        val columns = { asset: Asset? -> asset!!.copy(lastWrittenOffMonth = null) }
        assertEquals(columns(a.asset()), columns(b.asset()))
    }

    private fun months(vararg months: String, amount: Long) = months.associateWith { amount }.toSortedMap()

    @Test
    fun anEditReplicatesWithItsPostings() = runBlocking<Unit> {
        sharedAsset()
        a.edit(december, name = "Work laptop", cost = 48_000_00, activation = LocalDate.of(2026, 9, 1))
        settle()
        assertEquals("Work laptop", b.asset()!!.name)
        assertSame(months("2026-09", "2026-10", "2026-11", amount = 2_000_00))

        b.edit(december, activation = LocalDate.of(2026, 7, 1), cost = 24_000_00)
        settle()
        assertSame(months("2026-07", "2026-08", "2026-09", "2026-10", "2026-11", amount = 1_000_00))
    }

    @Test
    fun postingANewMonthDoesNotUndoAnEditTheDeviceHasNotSeen() = runBlocking<Unit> {
        sharedAsset()
        a.edit(december, cost = 48_000_00)
        a.sync()
        today = january
        // B comes back in January and posts December before it has downloaded A's edit.
        b.t.assets.processWriteoffs(january)
        b.sync()
        settle()
        a.t.assets.processWriteoffs(january)
        b.t.assets.processWriteoffs(january)
        settle()
        assertEquals(48_000_00L, a.asset()!!.cost)
        assertSame(months("2026-07", "2026-08", "2026-09", "2026-10", "2026-11", "2026-12", amount = 2_000_00))
    }

    @Test
    fun aMonthPostedAfterTheAssetWasShortenedIsRemoved() = runBlocking<Unit> {
        sharedAsset()
        a.edit(december, cost = 3_000_00, months = 3)
        a.sync()
        today = january
        b.t.assets.processWriteoffs(january)
        b.sync()
        settle()
        assertSame(months("2026-07", "2026-08", "2026-09", amount = 1_000_00))
    }

    @Test
    fun whenBothEditTheLaterAssetDecidesEveryPosting() = runBlocking<Unit> {
        for (firstOnline in listOf(a, b)) {
            if (a.asset() == null) sharedAsset()
            // Both offline: A deletes July and August and adds none; B, later, changes only the life
            // of the asset so that the monthly amount stays the same.
            a.edit(december, activation = LocalDate.of(2026, 9, 1))
            b.edit(december, cost = 25_000_00, activation = LocalDate.of(2026, 7, 1), months = 25)
            firstOnline.sync()
            settle()
            assertSame(months("2026-07", "2026-08", "2026-09", "2026-10", "2026-11", amount = 1_000_00))

            // The other way around: A adds May and June, B's later edit doesn't have them.
            a.edit(december, activation = LocalDate.of(2026, 5, 1))
            b.edit(december, cost = 24_000_00, months = 24)
            firstOnline.sync()
            settle()
            assertSame(months("2026-07", "2026-08", "2026-09", "2026-10", "2026-11", amount = 1_000_00))
        }
    }

    @Test
    fun textChangedOnAPostingSurvivesSync() = runBlocking<Unit> {
        sharedAsset()
        val id = a.t.assets.getWriteoffTransactions(a.asset()!!.id).first().id
        a.t.ledger.updateTransactionText(id, "Depreciation, see note", "Checked")
        settle()
        for (device in listOf(a, b)) assertEquals("Depreciation, see note", device.t.ledger.getTransaction(id)!!.title)
    }

    @Test
    fun syncStopsUploadingOnceSettled() = runBlocking<Unit> {
        sharedAsset()
        a.edit(december, cost = 48_000_00)
        b.edit(december, months = 12)
        settle()
        val writes = server.writes.values.sum()
        settle()
        assertEquals(writes, server.writes.values.sum())
    }

    @Test
    fun postingANewMonthDoesNotBringBackADeletedAsset() = runBlocking<Unit> {
        sharedAsset()
        a.t.assets.deleteAsset(a.asset()!!.id)
        a.sync()
        today = january
        b.t.assets.processWriteoffs(january)
        b.sync()
        settle()
        assertNull(a.asset())
        assertNull(b.asset())
        assertEquals(emptyMap<String, Long>(), a.postings())
        assertEquals(emptyMap<String, Long>(), b.postings())
    }
}
