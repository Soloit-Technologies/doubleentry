package com.soloit.doubleentry.data

import com.soloit.doubleentry.domain.Account
import com.soloit.doubleentry.domain.AccountType
import com.soloit.doubleentry.domain.Entry
import com.soloit.doubleentry.domain.EntryType
import com.soloit.doubleentry.domain.Transaction
import com.soloit.doubleentry.platform.MemoryKeyValueStores
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class AmountSignsTest {
    private val card = Account("card", 2890, "Credit card", AccountType.Liability)
    private val groceries = Account("groceries", 5410, "Groceries", AccountType.Expense)
    private val bank = Account("bank", 1930, "Bank", AccountType.Asset)

    private fun tx(vararg entries: Entry) = Transaction("t", LocalDate.of(2026, 10, 1), "", "", entries.toList())

    private val purchase = tx(Entry("1", groceries, 250_00, EntryType.Debit), Entry("2", card, 250_00, EntryType.Credit))
    private val repayment = tx(Entry("3", card, 250_00, EntryType.Debit), Entry("4", bank, 250_00, EntryType.Credit))

    @Test
    fun cardPurchasesAreNegativeByDefaultAndSpendingStaysPositive() {
        val signs = AmountSigns()
        assertEquals(-250_00L, signs.shown(card.type, purchase.signedAmountFor(card)))
        assertEquals(250_00L, signs.shown(card.type, repayment.signedAmountFor(card)))
        assertEquals(250_00L, signs.shown(groceries.type, purchase.signedAmountFor(groceries)))
    }

    @Test
    fun switchedOffCardsKeepTheirNormalSide() {
        val signs = AmountSigns(liabilitiesAsMoneyOut = false)
        assertEquals(250_00L, signs.shown(card.type, purchase.signedAmountFor(card)))
    }

    @Test
    fun otherAccountTypesKeepTheirNormalSide() {
        val signs = AmountSigns()
        for (type in listOf(AccountType.Asset, AccountType.Equity, AccountType.Revenue, AccountType.Expense)) assertEquals(100L, signs.shown(type, 100L))
    }

    @Test
    fun convertingTwiceGivesBackTheStoredAmount() {
        val signs = AmountSigns()
        assertEquals(-12_34L, signs.shown(card.type, signs.shown(card.type, -12_34L)))
    }

    @Test
    fun choiceIsRememberedOnTheDevice() {
        val stores = MemoryKeyValueStores()
        assertEquals(AmountSigns(), AppPreferences(stores).amountSigns.value)
        AppPreferences(stores).setAmountSigns(AmountSigns(liabilitiesAsMoneyOut = false))
        assertEquals(AmountSigns(liabilitiesAsMoneyOut = false), AppPreferences(stores).amountSigns.value)
    }
}
