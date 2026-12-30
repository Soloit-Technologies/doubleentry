package com.soloit.doubleentry.data

import com.soloit.doubleentry.domain.AccountType
import com.soloit.doubleentry.domain.StatementColumns
import com.soloit.doubleentry.platform.KeyValueStores
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode { System, Light, Dark }

data class Appearance(
    val themeMode: ThemeMode = ThemeMode.System,
    /** Material You wallpaper colors (Android 12+) instead of the emerald brand palette. */
    val dynamicColor: Boolean = false,
)

/**
 * How account screens sign the amounts of liability accounts. Only the display
 * changes: the ledger, reports and reconciliations keep balances on each account's normal side.
 */
data class AmountSigns(
    /** Card purchases and new debt show as negative, repayments as positive. */
    val liabilitiesAsMoneyOut: Boolean = true,
) {
    /** Turns an amount on [type]'s normal side into the one shown, and back again. */
    fun shown(type: AccountType, amount: Long): Long =
        if (type == AccountType.Liability && liabilitiesAsMoneyOut) -amount else amount
}

data class ReminderPrefs(
    val enabled: Boolean = false,
    /** Remind about unpaid invoices due within this many days (overdue ones are always included). */
    val daysBefore: Int = 3,
)

/** Device-local preferences (not synced): appearance, amount signs, invoice reminders, the app lock and statement import columns. */
class AppPreferences(stores: KeyValueStores) {
    private val prefs = stores.open("appearance")
    private val device = stores.open("device")
    private val statements = stores.open("statementImport")

    private val _appearance = MutableStateFlow(read())
    val appearance: StateFlow<Appearance> = _appearance.asStateFlow()

    private val _amountSigns = MutableStateFlow(AmountSigns(prefs.getBoolean("liabilitiesAsMoneyOut", true)))
    val amountSigns: StateFlow<AmountSigns> = _amountSigns.asStateFlow()

    private val _reminders = MutableStateFlow(
        ReminderPrefs(device.getBoolean("remindersEnabled", false), device.getInt("reminderDaysBefore", 3)),
    )
    val reminders: StateFlow<ReminderPrefs> = _reminders.asStateFlow()

    private val _appLock = MutableStateFlow(device.getBoolean("appLock", false))

    /** Require the screen lock or a fingerprint to open the app. */
    val appLock: StateFlow<Boolean> = _appLock.asStateFlow()

    fun setThemeMode(mode: ThemeMode) = update { it.copy(themeMode = mode) }

    fun setDynamicColor(enabled: Boolean) = update { it.copy(dynamicColor = enabled) }

    fun setAmountSigns(value: AmountSigns) {
        prefs.edit { putBoolean("liabilitiesAsMoneyOut", value.liabilitiesAsMoneyOut) }
        _amountSigns.value = value
    }

    fun setReminders(value: ReminderPrefs) {
        device.edit {
            putBoolean("remindersEnabled", value.enabled)
            putInt("reminderDaysBefore", value.daysBefore)
        }
        _reminders.value = value
    }

    fun setAppLock(enabled: Boolean) {
        device.edit { putBoolean("appLock", enabled) }
        _appLock.value = enabled
    }

    /**
     * The columns last used to import a statement into [accountId], if that file had the same header [signature].
     * Choices saved before the app knew debit/credit markers take the marker column from [detected].
     */
    fun statementColumns(accountId: String, signature: String, detected: StatementColumns): StatementColumns? {
        if (statements.getString("$accountId.signature") != signature) return null
        val v = statements.getString("$accountId.columns")?.split(',') ?: return null
        if (v.size !in 7..8) return null
        fun index(i: Int) = v[i].toIntOrNull()
        val saved = StatementColumns(index(0), index(1), index(2), index(3), index(4), index(5), v[6] == "1")
        return when {
            v.size == 8 -> saved.copy(direction = index(7))
            // The markers give the signs, so signs reversed to make up for them no longer apply.
            detected.direction != null && detected.amount == saved.amount -> saved.copy(reversed = false, direction = detected.direction)
            else -> saved
        }
    }

    fun setStatementColumns(accountId: String, signature: String, columns: StatementColumns) {
        val v = with(columns) { listOf(date, text, amount, moneyOut, moneyIn, balance).joinToString(",") { it?.toString().orEmpty() } }
        statements.edit {
            putString("$accountId.signature", signature)
            putString("$accountId.columns", "$v,${if (columns.reversed) 1 else 0},${columns.direction ?: ""}")
        }
    }

    private fun update(transform: (Appearance) -> Appearance) {
        val next = transform(_appearance.value)
        prefs.edit {
            putString("themeMode", next.themeMode.name)
            putBoolean("dynamicColor", next.dynamicColor)
        }
        _appearance.value = next
    }

    private fun read() = Appearance(
        themeMode = runCatching { ThemeMode.valueOf(prefs.getString("themeMode") ?: "") }.getOrDefault(ThemeMode.System),
        dynamicColor = prefs.getBoolean("dynamicColor", false),
    )
}
