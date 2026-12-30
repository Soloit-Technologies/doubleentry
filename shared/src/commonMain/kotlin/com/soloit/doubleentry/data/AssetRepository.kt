package com.soloit.doubleentry.data

import com.soloit.doubleentry.data.local.AppDatabase
import com.soloit.doubleentry.data.local.AssetEntity
import com.soloit.doubleentry.data.local.EntryEntity
import com.soloit.doubleentry.data.local.TransactionEntity
import com.soloit.doubleentry.data.local.nowMicros
import com.soloit.doubleentry.data.local.toDomain
import com.soloit.doubleentry.data.local.withTransaction
import com.soloit.doubleentry.domain.Asset
import com.soloit.doubleentry.domain.Depreciation
import com.soloit.doubleentry.domain.DeterministicIds
import com.soloit.doubleentry.domain.DraftLine
import com.soloit.doubleentry.domain.EntryType
import com.soloit.doubleentry.domain.LedgerException
import com.soloit.doubleentry.domain.Transaction
import com.soloit.doubleentry.domain.TransactionDraft
import com.soloit.doubleentry.domain.newId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate

/**
 * Capital assets and their automatic monthly depreciation postings. Posting ids are derived from
 * (asset, month) so devices that process the same month independently converge on one posting.
 */
class AssetRepository(
    private val db: AppDatabase,
    private val ledger: LedgerRepository,
    private val sync: SyncTrigger,
) {
    private val assetDao = db.assets()
    private val accountDao = db.accounts()
    private val transactionDao = db.transactions()
    private val entryDao = db.entries()
    private val writeoffLock = Mutex()

    val assets: Flow<List<Asset>> = assetDao.observeLive().map { list -> list.map { it.toDomain() } }

    suspend fun getAsset(id: String): Asset? = assetDao.liveById(id)?.toDomain()

    suspend fun createAsset(
        name: String,
        cost: Long,
        activationDate: LocalDate,
        usefulLifeMonths: Int,
        debitAccountId: String,
        creditAccountId: String,
    ): Asset {
        validate(name, cost, usefulLifeMonths, debitAccountId, creditAccountId)
        val entity = db.withTransaction {
            requireLiveAccounts(debitAccountId, creditAccountId)
            AssetEntity(
                id = newId(),
                name = name.trim(),
                costCents = cost,
                activationDate = activationDate,
                usefulLifeMonths = usefulLifeMonths,
                debitAccountId = debitAccountId,
                creditAccountId = creditAccountId,
                lastWrittenOffMonth = null,
                amountWrittenOffCents = 0,
                updatedAt = nowMicros(),
            ).also { assetDao.upsert(it) }
        }
        sync.requestSync()
        return entity.toDomain()
    }

    /**
     * What saving these values for asset [id] would do to its posted depreciation, for the
     * confirmation shown before [updateAsset]. Nothing is written.
     */
    suspend fun previewUpdate(
        id: String,
        name: String,
        cost: Long,
        activationDate: LocalDate,
        usefulLifeMonths: Int,
        debitAccountId: String,
        creditAccountId: String,
        today: LocalDate = LocalDate.now(),
    ): WriteoffChanges {
        validate(name, cost, usefulLifeMonths, debitAccountId, creditAccountId)
        return db.withTransaction {
            val entity = assetDao.liveById(id) ?: throw LedgerException("Asset not found.")
            val updated = entity.edited(name, cost, activationDate, usefulLifeMonths, debitAccountId, creditAccountId, now = entity.updatedAt)
            planRewrite(entity.toDomain(), updated.toDomain(), today).changes
        }
    }

    /**
     * Changes an asset and rewrites its depreciation to match, past months included: postings that
     * differ are corrected, months now due are posted and months no longer in the schedule are
     * deleted. Returns what changed.
     */
    suspend fun updateAsset(
        id: String,
        name: String,
        cost: Long,
        activationDate: LocalDate,
        usefulLifeMonths: Int,
        debitAccountId: String,
        creditAccountId: String,
        today: LocalDate = LocalDate.now(),
    ): WriteoffChanges {
        validate(name, cost, usefulLifeMonths, debitAccountId, creditAccountId)
        val changes = writeoffLock.withLock {
            db.withTransaction {
                requireLiveAccounts(debitAccountId, creditAccountId)
                val entity = assetDao.liveById(id) ?: throw LedgerException("Asset not found.")
                val now = nowMicros()
                val edited = entity.edited(name, cost, activationDate, usefulLifeMonths, debitAccountId, creditAccountId, now)
                val asset = edited.toDomain()
                val plan = planRewrite(entity.toDomain(), asset, today)
                for (txId in plan.removed) ledger.softDeleteTransaction(txId, now)
                for (slot in plan.due) ensurePosting(asset, slot)
                assetDao.upsert(
                    edited.copy(
                        lastWrittenOffMonth = plan.due.lastOrNull()?.month,
                        amountWrittenOffCents = plan.due.sumOf { it.amount },
                    ),
                )
                plan.changes
            }
        }
        sync.requestSync()
        return changes
    }

    /**
     * Deletes the asset together with its depreciation postings.
     * Returns the deletion stamp for [LedgerRepository.restoreDeleted].
     */
    suspend fun deleteAsset(id: String): Long {
        val now = nowMicros()
        db.withTransaction {
            val asset = assetDao.liveById(id) ?: throw LedgerException("Asset not found.")
            for (tx in writeoffTransactionEntities(asset.toDomain())) ledger.softDeleteTransaction(tx, now)
            assetDao.upsert(asset.copy(deletedAt = now, updatedAt = now, isDirty = true))
        }
        sync.requestSync()
        return now
    }

    /**
     * Posts every missing monthly write-off up to the most recent fully completed month.
     * Returns the number of rows changed (postings created or revived, assets advanced).
     */
    suspend fun processWriteoffs(today: LocalDate = LocalDate.now()): Int = writeoffLock.withLock {
        var changed = 0
        db.withTransaction {
            val lastCompleted = Depreciation.lastCompletedMonth(today)
            val accounts = accountDao.live().map { it.id }.toSet()
            for (entity in assetDao.live()) {
                if (entity.amountWrittenOffCents >= entity.costCents) continue
                if (entity.debitAccountId !in accounts || entity.creditAccountId !in accounts) continue

                val asset = entity.toDomain()
                val schedule = Depreciation.schedule(asset.activationDate, asset.cost, asset.usefulLifeMonths)
                val pending = schedule.filter { slot ->
                    (asset.lastWrittenOffMonth == null || slot.month > asset.lastWrittenOffMonth) && slot.month <= lastCompleted
                }
                var lastMonth = asset.lastWrittenOffMonth
                var written = asset.amountWrittenOff
                for (slot in pending) {
                    if (slot.amount <= 0) continue
                    if (ensurePosting(asset, slot)) changed++
                    lastMonth = slot.month
                    written += slot.amount
                }
                if (lastMonth != asset.lastWrittenOffMonth) {
                    assetDao.upsert(entity.withProgress(lastMonth, written))
                    changed++
                }
            }
        }
        if (changed > 0) sync.requestSync()
        changed
    }

    /**
     * Repairs depreciation: every due month gets exactly one live posting that matches the asset
     * (deleted ones are revived, missing ones re-created, stale ones corrected) and each asset's
     * totals are reconciled. Returns the number of postings revived, created or corrected.
     */
    suspend fun reconcileWriteoffs(today: LocalDate = LocalDate.now()): Int = writeoffLock.withLock {
        var repaired = 0
        var assetsChanged = false
        db.withTransaction {
            val lastCompleted = Depreciation.lastCompletedMonth(today)
            val accounts = accountDao.live().map { it.id }.toSet()
            for (entity in assetDao.live()) {
                if (entity.debitAccountId !in accounts || entity.creditAccountId !in accounts) continue
                val asset = entity.toDomain()
                var lastLive: LocalDate? = null
                var liveTotal = 0L
                for (slot in Depreciation.schedule(asset.activationDate, asset.cost, asset.usefulLifeMonths)) {
                    if (slot.month > lastCompleted) break
                    if (slot.amount <= 0) continue
                    if (ensurePosting(asset, slot)) repaired++
                    lastLive = slot.month
                    liveTotal += slot.amount
                }
                if (entity.lastWrittenOffMonth != lastLive || entity.amountWrittenOffCents != liveTotal) {
                    assetDao.upsert(entity.withProgress(lastLive, liveTotal))
                    assetsChanged = true
                }
            }
        }
        if (repaired > 0 || assetsChanged) sync.requestSync()
        repaired
    }

    /** Live depreciation postings of an asset, newest first. */
    suspend fun getWriteoffTransactions(assetId: String): List<Transaction> {
        val asset = getAsset(assetId) ?: return emptyList()
        return writeoffTransactionEntities(asset)
            .mapNotNull { ledger.getTransaction(it) }
            .sortedByDescending { it.date }
    }

    suspend fun isDepreciationTransaction(transactionId: String): Boolean = ledger.isDepreciationTransaction(transactionId)

    private suspend fun writeoffTransactionEntities(asset: Asset): Set<String> {
        return Depreciation.writeoffIds(asset).chunked(500)
            .flatMap { transactionDao.byIds(it) }
            .filter { it.deletedAt == null }
            .mapTo(mutableSetOf()) { it.id }
    }

    /**
     * Creates, revives or corrects the canonical posting for one schedule slot, so that it matches
     * the asset as it is now. Returns true when it changed anything.
     */
    private suspend fun ensurePosting(asset: Asset, slot: Depreciation.Slot): Boolean {
        val txId = DeterministicIds.writeoffTransactionId(asset.id, slot.month)
        val existing = transactionDao.byId(txId)
        if (existing == null) {
            ledger.insertTransaction(
                TransactionDraft(
                    id = txId,
                    date = Depreciation.postingDate(slot.month),
                    title = Depreciation.title(asset.name),
                    description = Depreciation.description(slot.month),
                    lines = canonicalLines(asset, slot).map { DraftLine(it.accountId, it.amountCents, EntryType.entries[it.entryType], id = it.id) },
                ),
            )
            return true
        }
        if (existing.deletedAt == null && isCanonical(existing, asset, slot)) return false
        // Revive or correct in place: re-inserting would collide on the primary key.
        transactionDao.upsert(
            existing.copy(
                date = Depreciation.postingDate(slot.month),
                title = Depreciation.title(asset.name),
                description = Depreciation.description(slot.month),
                deletedAt = null,
                updatedAt = nowMicros(),
                isDirty = true,
            ),
        )
        entryDao.replaceOf(txId, canonicalLines(asset, slot))
        return true
    }

    private suspend fun isCanonical(existing: TransactionEntity, asset: Asset, slot: Depreciation.Slot): Boolean =
        existing.date == Depreciation.postingDate(slot.month) &&
            existing.title == Depreciation.title(asset.name) &&
            existing.description == Depreciation.description(slot.month) &&
            entryDao.allOf(listOf(existing.id)).toSet() == canonicalLines(asset, slot).toSet()

    private class Rewrite(val due: List<Depreciation.Slot>, val removed: Set<String>, val changes: WriteoffChanges)

    /** How the live postings of [old] have to change for [updated]'s schedule, up to the last completed month. */
    private suspend fun planRewrite(old: Asset, updated: Asset, today: LocalDate): Rewrite {
        val lastCompleted = Depreciation.lastCompletedMonth(today)
        val due = Depreciation.schedule(updated.activationDate, updated.cost, updated.usefulLifeMonths)
            .filter { it.amount > 0 && it.month <= lastCompleted }
        val dueIds = due.map { DeterministicIds.writeoffTransactionId(updated.id, it.month) }.toSet()
        val live = writeoffTransactionEntities(old)
        val removed = live - dueIds
        var changed = 0
        var added = 0
        for (slot in due) {
            val existing = transactionDao.byId(DeterministicIds.writeoffTransactionId(updated.id, slot.month))?.takeIf { it.deletedAt == null }
            when {
                existing == null -> added++
                !isCanonical(existing, updated, slot) -> changed++
            }
        }
        return Rewrite(due, removed, WriteoffChanges(changed = changed, added = added, removed = removed.size))
    }

    private fun validate(name: String, cost: Long, usefulLifeMonths: Int, debitAccountId: String, creditAccountId: String) {
        if (name.isBlank()) throw LedgerException("Asset name is required.")
        if (cost <= 0) throw LedgerException("Cost must be a positive amount.")
        if (usefulLifeMonths <= 0) throw LedgerException("Useful life (months) must be positive.")
        if (debitAccountId == creditAccountId) throw LedgerException("Debit and credit accounts must differ.")
    }

    private suspend fun requireLiveAccounts(debitAccountId: String, creditAccountId: String) {
        if (accountDao.byId(debitAccountId)?.deletedAt != null) throw LedgerException("The debit account no longer exists.")
        if (accountDao.byId(creditAccountId)?.deletedAt != null) throw LedgerException("The credit account no longer exists.")
        if (accountDao.byIds(listOf(debitAccountId, creditAccountId)).size != 2) throw LedgerException("Select both accounts.")
    }

    private fun AssetEntity.edited(
        name: String,
        cost: Long,
        activationDate: LocalDate,
        usefulLifeMonths: Int,
        debitAccountId: String,
        creditAccountId: String,
        now: Long,
    ) = copy(
        name = name.trim(),
        costCents = cost,
        activationDate = activationDate,
        usefulLifeMonths = usefulLifeMonths,
        debitAccountId = debitAccountId,
        creditAccountId = creditAccountId,
        updatedAt = now,
        isDirty = true,
    )
}

/**
 * How far the asset is written off. This follows from the asset and the date, so it isn't an edit
 * and keeps the edit time: otherwise a device posting a new month would overwrite an edit (or
 * deletion) made on another device that it hasn't downloaded yet.
 */
internal fun AssetEntity.withProgress(lastMonth: LocalDate?, writtenOff: Long) =
    copy(lastWrittenOffMonth = lastMonth, amountWrittenOffCents = writtenOff, isDirty = true)

/** The lines of the depreciation posting for one schedule slot of [asset]. */
internal fun canonicalLines(asset: Asset, slot: Depreciation.Slot): List<EntryEntity> {
    val txId = DeterministicIds.writeoffTransactionId(asset.id, slot.month)
    return listOf(
        EntryEntity(DeterministicIds.writeoffEntryId(txId, EntryType.Debit), txId, asset.debitAccountId, slot.amount, EntryType.Debit.ordinal),
        EntryEntity(DeterministicIds.writeoffEntryId(txId, EntryType.Credit), txId, asset.creditAccountId, slot.amount, EntryType.Credit.ordinal),
    )
}

/** How many depreciation postings an asset edit corrects, adds and deletes. */
data class WriteoffChanges(val changed: Int, val added: Int, val removed: Int) {
    val total: Int get() = changed + added + removed
}
