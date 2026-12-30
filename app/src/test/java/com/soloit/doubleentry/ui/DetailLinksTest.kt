package com.soloit.doubleentry.ui

import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.composable
import androidx.navigation.createGraph
import androidx.navigation.toRoute
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.YearMonth

/** Following links back and forth between detail screens, starting from an asset. */
@RunWith(RobolectricTestRunner::class)
class DetailLinksTest {
    private val november = YearMonth.of(2026, 11)
    private val december = YearMonth.of(2026, 12)
    private lateinit var nav: NavHostController

    @Before
    fun openAsset() {
        nav = NavHostController(RuntimeEnvironment.getApplication())
        nav.navigatorProvider.addNavigator(ComposeNavigator())
        nav.graph = nav.createGraph(startDestination = AssetsRoute) {
            composable<AssetsRoute> {}
            composable<AssetDetailRoute> {}
            composable<TransactionDetailRoute> {}
            composable<AccountLedgerRoute> {}
            composable<InvoiceDetailRoute> {}
        }
        nav.navigate(AssetDetailRoute("asset"))
    }

    /** What Back would walk through, starting at the current screen. */
    private fun trail(): List<String> = buildList {
        do {
            val entry = nav.currentBackStackEntry!!
            val destination = entry.destination
            add(
                when {
                    destination.hasRoute<TransactionDetailRoute>() -> entry.toRoute<TransactionDetailRoute>().id
                    destination.hasRoute<AccountLedgerRoute>() -> entry.toRoute<AccountLedgerRoute>().run { "$accountId $year-$month" }
                    destination.hasRoute<InvoiceDetailRoute>() -> entry.toRoute<InvoiceDetailRoute>().id
                    destination.hasRoute<AssetDetailRoute>() -> entry.toRoute<AssetDetailRoute>().id
                    else -> "assets"
                },
            )
        } while (nav.previousBackStackEntry != null && nav.popBackStack())
    }

    @Test
    fun theTransactionALedgerWasOpenedFromIsReturnedTo() {
        nav.openTransaction("tx")
        nav.openLedgerOf("cash", "tx", december)
        nav.openTransaction("tx", december)
        assertEquals(listOf("tx", "asset", "assets"), trail())
    }

    @Test
    fun theLedgerATransactionWasOpenedFromIsReturnedTo() {
        nav.openTransaction("tx1")
        nav.openLedgerOf("cash", "tx1", december)
        nav.openTransaction("tx2", december)
        nav.openLedgerOf("cash", "tx2", december)
        assertEquals(listOf("cash 2026-12", "tx1", "asset", "assets"), trail())
    }

    @Test
    fun otherTransactionsAndAccountsAddToTheTrail() {
        nav.openTransaction("tx1")
        nav.openLedgerOf("cash", "tx1", december)
        nav.openTransaction("tx2", december)
        nav.openLedgerOf("rent", "tx2", december)
        assertEquals(listOf("rent 2026-12", "tx2", "cash 2026-12", "tx1", "asset", "assets"), trail())
    }

    @Test
    fun aTransactionMovedToAnotherMonthOpensTheLedgerThere() {
        nav.openTransaction("tx1")
        nav.openLedgerOf("cash", "tx1", december)
        nav.openTransaction("tx2", december)
        nav.openLedgerOf("cash", "tx2", november)
        assertEquals(listOf("cash 2026-11", "tx2", "cash 2026-12", "tx1", "asset", "assets"), trail())
    }

    @Test
    fun aDoubleTapOpensOneScreen() {
        repeat(2) { nav.openTransaction("tx1") }
        repeat(2) { nav.openLedgerOf("cash", "tx1", december) }
        repeat(2) { nav.openTransaction("tx2", december) }
        assertEquals(listOf("tx2", "cash 2026-12", "tx1", "asset", "assets"), trail())
    }

    @Test
    fun aDoubleTapReturnsOnlyOnce() {
        nav.openTransaction("tx1")
        nav.openLedgerOf("cash", "tx1", december)
        nav.openTransaction("tx2", december)
        repeat(2) { nav.openLedgerOf("cash", "tx2", december) }
        repeat(2) { nav.openTransaction("tx1", december) }
        assertEquals(listOf("tx1", "asset", "assets"), trail())
    }

    @Test
    fun anInvoiceAndItsTransactionReturnToEachOther() {
        nav.navigate(InvoiceDetailRoute("invoice"))
        nav.openTransaction("payment")
        nav.openInvoice("invoice")
        assertEquals(listOf("invoice", "asset", "assets"), trail())
    }
}
