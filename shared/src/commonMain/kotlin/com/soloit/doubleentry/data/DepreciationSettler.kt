package com.soloit.doubleentry.data

import com.soloit.doubleentry.data.local.AppDatabase
import com.soloit.doubleentry.data.local.AssetEntity
import com.soloit.doubleentry.data.local.TransactionEntity
import com.soloit.doubleentry.data.local.nowMicros
import com.soloit.doubleentry.data.local.toDomain
import com.soloit.doubleentry.data.local.withTransaction
import com.soloit.doubleentry.domain.Depreciation
import com.soloit.doubleentry.domain.DeterministicIds
import java.time.LocalDate

/**
 * Makes depreciation postings follow their asset after a sync. Rows sync one by one and the later
 * edit of each wins, so when two devices changed the same asset, or one posted a month before it
 * had downloaded the other's edit, the asset can come from one device and some postings from the
 * other. The asset decides: every device that settles arrives at the same postings.
 */
internal class DepreciationSettler(private val db: AppDatabase) {
    private val transactionDao = db.transactions()
    private val entryDao = db.entries()

    /** Call only when transactions and assets are both downloaded. Returns how many postings changed. */
    suspend fun settle(today: LocalDate): Int = db.withTransaction {
        val assets = db.assets().all()
        if (assets.isEmpty()) return@withTransaction 0
        val accounts = db.accounts().live().mapTo(mutableSetOf()) { it.id }
        val monthEnds = transactionDao.liveOnMonthEnds()
        assets.sumOf { asset ->
            if (asset.deletedAt == null && (asset.debitAccountId !in accounts || asset.creditAccountId !in accounts)) 0 else settle(asset, monthEnds, today)
        }
    }

    private suspend fun settle(entity: AssetEntity, monthEnds: List<TransactionEntity>, today: LocalDate): Int {
        val asset = entity.toDomain()
        val schedule = if (entity.deletedAt != null) {
            emptyList()
        } else {
            Depreciation.schedule(asset.activationDate, asset.cost, asset.usefulLifeMonths).filter { it.amount > 0 }
        }
        var changed = 0

        // Postings are dated on month ends, so the date gives the month and with it the id.
        val scheduled = schedule.mapTo(mutableSetOf()) { it.month }
        for (tx in monthEnds) {
            val month = tx.date.withDayOfMonth(1)
            if (month in scheduled || tx.id != DeterministicIds.writeoffTransactionId(asset.id, month)) continue
            val now = stampAfter(tx)
            transactionDao.upsert(tx.copy(deletedAt = now, updatedAt = now, isDirty = true))
            changed++
        }
        if (entity.deletedAt != null) return changed

        val lastCompleted = Depreciation.lastCompletedMonth(today)
        val due = schedule.filter { it.month <= lastCompleted }
        for (slots in due.chunked(CHUNK)) {
            val expected = slots.associateBy { DeterministicIds.writeoffTransactionId(asset.id, it.month) }
            val ids = expected.keys.toList()
            val existing = transactionDao.byIds(ids).associateBy { it.id }
            val lines = entryDao.allOf(ids).groupBy { it.transactionId }
            for ((id, slot) in expected) {
                val tx = existing[id]
                val date = Depreciation.postingDate(slot.month)
                val canonical = canonicalLines(asset, slot)
                // The text isn't compared: users may change it on a depreciation posting.
                if (tx != null && tx.deletedAt == null && tx.date == date && lines[id].orEmpty().toSet() == canonical.toSet()) continue
                transactionDao.upsert(
                    TransactionEntity(id, date, Depreciation.title(asset.name), Depreciation.description(slot.month), stampAfter(tx)),
                )
                entryDao.replaceOf(id, canonical)
                changed++
            }
        }

        val lastMonth = due.lastOrNull()?.month
        val writtenOff = due.sumOf { it.amount }
        if (entity.lastWrittenOffMonth != lastMonth || entity.amountWrittenOffCents != writtenOff) {
            db.assets().upsert(entity.withProgress(lastMonth, writtenOff))
        }
        return changed
    }

    /** Now, but always later than [tx], whose stamp may come from a device with a fast clock. */
    private fun stampAfter(tx: TransactionEntity?): Long = maxOf(nowMicros(), (tx?.updatedAt ?: 0) + 1)

    private companion object {
        const val CHUNK = 500
    }
}
