package com.soloit.doubleentry.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.soloit.doubleentry.AppContainer
import com.soloit.doubleentry.system.LaunchRequest
import com.soloit.doubleentry.system.LaunchTarget
import com.soloit.doubleentry.ui.recurring.RecurringEditorScreen
import com.soloit.doubleentry.ui.recurring.RecurringListScreen
import com.soloit.doubleentry.ui.accounts.AccountEditorScreen
import com.soloit.doubleentry.ui.accounts.AccountLedgerScreen
import com.soloit.doubleentry.ui.accounts.AccountsScreen
import com.soloit.doubleentry.ui.accounts.StatementImportScreen
import com.soloit.doubleentry.ui.assets.AssetDetailScreen
import com.soloit.doubleentry.ui.assets.AssetEditorScreen
import com.soloit.doubleentry.ui.assets.AssetsScreen
import com.soloit.doubleentry.ui.invoices.InvoiceDetailScreen
import com.soloit.doubleentry.ui.invoices.InvoiceEditorScreen
import com.soloit.doubleentry.ui.invoices.InvoicesScreen
import com.soloit.doubleentry.ui.reports.ReportsScreen
import com.soloit.doubleentry.ui.settings.BalanceSheetSettingsScreen
import com.soloit.doubleentry.ui.settings.CashflowSettingsScreen
import com.soloit.doubleentry.ui.settings.CloudSyncScreen
import com.soloit.doubleentry.ui.settings.DataManagementScreen
import com.soloit.doubleentry.ui.settings.IncomeStatementSettingsScreen
import com.soloit.doubleentry.ui.settings.LedgersScreen
import com.soloit.doubleentry.ui.settings.SyncBanner
import com.soloit.doubleentry.ui.settings.CostPeriodSettingsScreen
import com.soloit.doubleentry.ui.settings.InvoiceSettingsScreen
import com.soloit.doubleentry.ui.settings.SettingsScreen
import com.soloit.doubleentry.ui.transactions.TransactionDetailScreen
import com.soloit.doubleentry.ui.transactions.TransactionEditorScreen
import com.soloit.doubleentry.ui.transactions.TransactionsScreen
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.YearMonth
import kotlin.reflect.KClass

// ---- Routes ---------------------------------------------------------------------------------

@Serializable data object AccountsRoute
@Serializable data object TransactionsRoute
@Serializable data object ReportsRoute
@Serializable data object InvoicesRoute
@Serializable data object AssetsRoute

/** [focusTransactionId]: a transaction in that month to scroll to. */
@Serializable data class AccountLedgerRoute(val accountId: String, val year: Int, val month: Int, val focusTransactionId: String? = null)
@Serializable data class AccountEditorRoute(val accountId: String? = null)
/** Imports the bank statement file at [uri] (a document picked by the user) into [accountId]. */
@Serializable data class StatementImportRoute(val accountId: String, val uri: String)
/** [ledgerMonth]: when opened from an account's ledger, the month the transaction was in then, such as "2026-12". */
@Serializable data class TransactionDetailRoute(val id: String, val ledgerMonth: String? = null)
@Serializable data class InvoiceDetailRoute(val id: String)
@Serializable data class InvoiceEditorRoute(val editId: String? = null)
@Serializable data class AssetDetailRoute(val id: String)
@Serializable data class AssetEditorRoute(val editId: String? = null)
@Serializable data object SettingsRoute
@Serializable data object CloudSyncRoute
@Serializable data object LedgersRoute
@Serializable data object DataManagementRoute
@Serializable data object BalanceSheetSettingsRoute
@Serializable data object IncomeStatementSettingsRoute
@Serializable data object CashflowSettingsRoute
@Serializable data object InvoiceSettingsRoute
@Serializable data object CostPeriodSettingsRoute
@Serializable data object RecurringListRoute
@Serializable data class RecurringEditorRoute(val ruleId: String? = null, val fromTransactionId: String? = null)

private data class TopLevel(val route: Any, val type: KClass<*>, val label: String, val icon: ImageVector, val selectedIcon: ImageVector)

private val topLevel = listOf(
    TopLevel(AccountsRoute, AccountsRoute::class, "Accounts", Icons.Outlined.AccountBalanceWallet, Icons.Rounded.AccountBalanceWallet),
    TopLevel(TransactionsRoute, TransactionsRoute::class, "Activity", Icons.Outlined.SwapHoriz, Icons.Rounded.SwapHoriz),
    TopLevel(ReportsRoute, ReportsRoute::class, "Reports", Icons.Outlined.Insights, Icons.Rounded.Insights),
    TopLevel(InvoicesRoute, InvoicesRoute::class, "Invoices", Icons.AutoMirrored.Outlined.ReceiptLong, Icons.AutoMirrored.Rounded.ReceiptLong),
    TopLevel(AssetsRoute, AssetsRoute::class, "Assets", Icons.Outlined.Inventory2, Icons.Rounded.Inventory2),
)

// ---- DI helpers -----------------------------------------------------------------------------

val LocalAppContainer = staticCompositionLocalOf<AppContainer> { error("AppContainer not provided") }

/** Creates (or returns the existing) ViewModel scoped to the current destination. */
@Composable
inline fun <reified VM : ViewModel> appViewModel(key: String? = null, crossinline create: (AppContainer) -> VM): VM {
    val container = LocalAppContainer.current
    return viewModel(key = key, factory = viewModelFactory { initializer { create(container) } })
}

// ---- Root -----------------------------------------------------------------------------------

@Composable
fun DoubleEntryRoot(container: AppContainer, launchRequest: LaunchRequest? = null, onLaunchHandled: () -> Unit = {}) {
    CompositionLocalProvider(LocalAppContainer provides container) {
        val nav = rememberNavController()
        val entry by nav.currentBackStackEntryAsState()
        val destination = entry?.destination
        val showBar = destination == null || topLevel.any { destination.hasRoute(it.type) }
        val snackbar = remember { SnackbarHostState() }
        // Month the Accounts page asked the net worth report to open at, until the report picks it up.
        var netWorthMonth by rememberSaveable { mutableStateOf<String?>(null) }
        val syncStatus by container.sync.status.collectAsStateWithLifecycle()

        // Deletes elsewhere close their screen at once, so the undo snackbar lives here.
        LaunchedEffect(Unit) {
            container.undo.events.collect { event ->
                snackbar.currentSnackbarData?.dismiss()
                launch {
                    val result = snackbar.showSnackbar(event.message, actionLabel = "Undo", duration = SnackbarDuration.Long)
                    if (result == SnackbarResult.ActionPerformed) container.undo.run(event)
                }
            }
        }

        Scaffold(
            contentWindowInsets = WindowInsets(0),
            snackbarHost = { SnackbarHost(snackbar, if (showBar) Modifier else Modifier.navigationBarsPadding().imePadding()) },
            bottomBar = {
                AnimatedVisibility(
                    visible = showBar,
                    enter = slideInVertically { it } + fadeIn(),
                    exit = slideOutVertically { it } + fadeOut(),
                ) {
                    Column {
                        // Sync trouble shows on every tab: unsynced changes are easy to lose track of.
                        AnimatedVisibility(visible = syncStatus.attention != null) {
                            SyncBanner(
                                status = syncStatus,
                                onOpen = { nav.navigate(CloudSyncRoute) },
                                onDismissReplaced = container.sync::dismissReplaced,
                            )
                        }
                        BoxWithConstraints {
                            // The bar has 8dp side padding and 8dp between tabs.
                            val labelStyle = navLabelStyle((maxWidth - 16.dp - 8.dp * (topLevel.size - 1)) / topLevel.size)
                            NavigationBar {
                                topLevel.forEach { item ->
                                    val selected = destination?.hierarchy?.any { it.hasRoute(item.type) } == true
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { nav.navigateTopLevel(item.route) },
                                        icon = { Icon(if (selected) item.selectedIcon else item.icon, contentDescription = null) },
                                        label = { Text(item.label, style = labelStyle, maxLines = 1) },
                                    )
                                }
                            }
                        }
                    }
                }
            },
        ) { padding ->
            NavHost(
                navController = nav,
                startDestination = AccountsRoute,
                modifier = Modifier.padding(padding).consumeWindowInsets(padding),
                enterTransition = { fadeIn(tween(220)) + slideInHorizontally(tween(220)) { it / 16 } },
                exitTransition = { fadeOut(tween(150)) },
                popEnterTransition = { fadeIn(tween(220)) },
                popExitTransition = { fadeOut(tween(150)) + slideOutHorizontally(tween(220)) { it / 16 } },
            ) {
                // Ignore repeated taps that would otherwise pop past the start destination.
                val back: () -> Unit = { if (nav.previousBackStackEntry != null) nav.popBackStack() }
                val settings: () -> Unit = { nav.navigate(SettingsRoute) }

                composable<AccountsRoute> {
                    AccountsScreen(
                        onOpenAccount = { id, month -> nav.navigate(AccountLedgerRoute(id, month.year, month.monthValue)) },
                        onOpenNetWorth = { month ->
                            netWorthMonth = month.toString()
                            nav.navigateTopLevel(ReportsRoute)
                        },
                        onNewAccount = { nav.navigate(AccountEditorRoute()) },
                        onOpenSettings = settings,
                        onRestoreFromCloud = { nav.navigate(CloudSyncRoute) },
                    )
                }
                composable<AccountLedgerRoute> { e ->
                    val route = e.toRoute<AccountLedgerRoute>()
                    AccountLedgerScreen(
                        route = route,
                        onBack = back,
                        onEdit = { nav.navigate(AccountEditorRoute(route.accountId)) },
                        onOpenTransaction = { id, date -> nav.openTransaction(id, ledgerMonth = YearMonth.from(date)) },
                        onNewTransaction = { date -> nav.navigate(TransactionEditorRoute(accountId = route.accountId, date = date.toString())) },
                        onImportStatement = { uri -> nav.navigate(StatementImportRoute(route.accountId, uri.toString())) },
                    )
                }
                composable<AccountEditorRoute> { e -> AccountEditorScreen(e.toRoute<AccountEditorRoute>().accountId, onDone = back) }
                composable<StatementImportRoute> { e ->
                    StatementImportScreen(
                        route = e.toRoute<StatementImportRoute>(),
                        onBack = back,
                        onOpenTransaction = { nav.navigate(TransactionDetailRoute(it)) },
                    )
                }

                composable<TransactionsRoute> {
                    TransactionsScreen(
                        onOpen = { nav.navigate(TransactionDetailRoute(it)) },
                        onNew = { nav.navigate(TransactionEditorRoute()) },
                        onOpenSettings = settings,
                    )
                }
                composable<TransactionDetailRoute> { e ->
                    val id = e.toRoute<TransactionDetailRoute>().id
                    TransactionDetailScreen(
                        transactionId = id,
                        onBack = back,
                        onEdit = { nav.navigate(TransactionEditorRoute(editId = id)) },
                        onDuplicate = { nav.navigate(TransactionEditorRoute(duplicateId = id)) },
                        onRepeat = { nav.navigate(RecurringEditorRoute(fromTransactionId = id)) },
                        onOpenRecurring = { nav.navigate(RecurringEditorRoute(ruleId = it)) },
                        onOpenTransaction = { nav.openTransaction(it) },
                        onOpenInvoice = { nav.openInvoice(it) },
                        onOpenAccount = { accountId, date -> nav.openLedgerOf(accountId, id, YearMonth.from(date)) },
                    )
                }
                composable<TransactionEditorRoute> { e -> TransactionEditorScreen(e.toRoute<TransactionEditorRoute>(), onDone = back) }

                composable<ReportsRoute> {
                    ReportsScreen(
                        onOpenSettings = settings,
                        onOpenBalanceSheetSettings = { nav.navigate(BalanceSheetSettingsRoute) },
                        onOpenIncomeSettings = { nav.navigate(IncomeStatementSettingsRoute) },
                        onOpenCashflowSettings = { nav.navigate(CashflowSettingsRoute) },
                        openNetWorthAt = netWorthMonth?.let(YearMonth::parse),
                        onNetWorthOpened = { netWorthMonth = null },
                    )
                }

                composable<InvoicesRoute> {
                    InvoicesScreen(
                        onOpen = { nav.navigate(InvoiceDetailRoute(it)) },
                        onNew = { nav.navigate(InvoiceEditorRoute()) },
                        onOpenSettings = settings,
                    )
                }
                composable<InvoiceDetailRoute> { e ->
                    val id = e.toRoute<InvoiceDetailRoute>().id
                    InvoiceDetailScreen(
                        invoiceId = id,
                        onBack = back,
                        onEdit = { nav.navigate(InvoiceEditorRoute(id)) },
                        onOpenTransaction = { nav.openTransaction(it) },
                    )
                }
                composable<InvoiceEditorRoute> { e -> InvoiceEditorScreen(e.toRoute<InvoiceEditorRoute>().editId, onDone = back) }

                composable<AssetsRoute> {
                    AssetsScreen(
                        onOpen = { nav.navigate(AssetDetailRoute(it)) },
                        onNew = { nav.navigate(AssetEditorRoute()) },
                        onOpenSettings = settings,
                    )
                }
                composable<AssetDetailRoute> { e ->
                    val id = e.toRoute<AssetDetailRoute>().id
                    AssetDetailScreen(
                        assetId = id,
                        onBack = back,
                        onEdit = { nav.navigate(AssetEditorRoute(id)) },
                        onOpenTransaction = { nav.navigate(TransactionDetailRoute(it)) },
                    )
                }
                composable<AssetEditorRoute> { e -> AssetEditorScreen(e.toRoute<AssetEditorRoute>().editId, onDone = back) }

                composable<SettingsRoute> {
                    SettingsScreen(
                        onBack = back,
                        onCloudSync = { nav.navigate(CloudSyncRoute) },
                        onDataManagement = { nav.navigate(DataManagementRoute) },
                        onBalanceSheet = { nav.navigate(BalanceSheetSettingsRoute) },
                        onIncomeStatement = { nav.navigate(IncomeStatementSettingsRoute) },
                        onCashflow = { nav.navigate(CashflowSettingsRoute) },
                        onInvoices = { nav.navigate(InvoiceSettingsRoute) },
                        onCostPeriods = { nav.navigate(CostPeriodSettingsRoute) },
                        onRecurring = { nav.navigate(RecurringListRoute) },
                    )
                }
                composable<CloudSyncRoute> { CloudSyncScreen(onBack = back, onOpenLedgers = { nav.navigate(LedgersRoute) }) }
                composable<LedgersRoute> { LedgersScreen(onBack = back) }
                composable<DataManagementRoute> { DataManagementScreen(onBack = back) }
                composable<BalanceSheetSettingsRoute> { BalanceSheetSettingsScreen(onBack = back) }
                composable<IncomeStatementSettingsRoute> { IncomeStatementSettingsScreen(onBack = back) }
                composable<CashflowSettingsRoute> { CashflowSettingsScreen(onBack = back) }
                composable<InvoiceSettingsRoute> { InvoiceSettingsScreen(onBack = back) }
                composable<CostPeriodSettingsRoute> { CostPeriodSettingsScreen(onBack = back) }
                composable<RecurringListRoute> {
                    RecurringListScreen(
                        onBack = back,
                        onOpen = { nav.navigate(RecurringEditorRoute(ruleId = it)) },
                        onNew = { nav.navigate(RecurringEditorRoute()) },
                    )
                }
                composable<RecurringEditorRoute> { e -> RecurringEditorScreen(e.toRoute<RecurringEditorRoute>(), onDone = back) }
            }
        }

        // Shortcut, notification and widget taps.
        LaunchedEffect(launchRequest) {
            val request = launchRequest ?: return@LaunchedEffect
            when (request.target) {
                LaunchTarget.NewTransaction -> nav.navigate(TransactionEditorRoute())
                LaunchTarget.NewInvoice -> nav.navigate(InvoiceEditorRoute())
                LaunchTarget.Invoices -> nav.navigateTopLevel(InvoicesRoute)
                LaunchTarget.Invoice -> {
                    nav.navigateTopLevel(InvoicesRoute)
                    request.id?.let { nav.navigate(InvoiceDetailRoute(it)) }
                }
            }
            onLaunchHandled()
        }
    }
}

/**
 * One label style for every tab. With a large font the labels shrink together to the size the
 * longest one fits [tabWidth] at, instead of wrapping or each tab ending up a different size.
 */
@Composable
private fun navLabelStyle(tabWidth: Dp): TextStyle {
    val base = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(tabWidth, base, density) {
        val available = with(density) { tabWidth.roundToPx() }
        fun fits(size: TextUnit) = topLevel.all { measurer.measure(it.label, base.copy(fontSize = size)).size.width <= available }
        var size = base.fontSize
        while (size.value > 6f && !fits(size)) size = (size.value - 0.5f).sp
        base.copy(fontSize = size)
    }
}

private fun NavHostController.navigateTopLevel(route: Any) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

// ---- Links between detail screens -----------------------------------------------------------

// Transactions, account ledgers and invoices link to each other. Following a link back to the screen
// it was reached from returns there, so going back and forth doesn't pile up copies to back out of.

internal fun NavHostController.openTransaction(id: String, ledgerMonth: YearMonth? = null) {
    if (!returnTo<TransactionDetailRoute> { it.id == id }) navigate(TransactionDetailRoute(id, ledgerMonth?.toString()))
}

internal fun NavHostController.openInvoice(id: String) {
    if (!returnTo<InvoiceDetailRoute> { it.id == id }) navigate(InvoiceDetailRoute(id))
}

/** Opens the ledger of [accountId] at [transactionId], the transaction being viewed, which is dated in [month]. */
internal fun NavHostController.openLedgerOf(accountId: String, transactionId: String, month: YearMonth) {
    // The second tap of a double tap comes when the ledger is already open.
    if (!currentBackStackEntry.shows<TransactionDetailRoute> { it.id == transactionId }) return
    // A ledger the transaction has since been moved out of doesn't list it any more, so it isn't returned to.
    val listed = currentBackStackEntry.shows<TransactionDetailRoute> { it.ledgerMonth == month.toString() }
    if (!listed || !returnTo<AccountLedgerRoute> { it.accountId == accountId }) {
        navigate(AccountLedgerRoute(accountId, month.year, month.monthValue, focusTransactionId = transactionId))
    }
}

/** Goes back if the screen beneath is a [T] that [matches]. Returns whether such a screen is now open, or already was. */
private inline fun <reified T : Any> NavHostController.returnTo(matches: (T) -> Boolean): Boolean =
    currentBackStackEntry.shows(matches) || (previousBackStackEntry.shows(matches) && popBackStack())

private inline fun <reified T : Any> NavBackStackEntry?.shows(matches: (T) -> Boolean): Boolean =
    this != null && destination.hasRoute<T>() && matches(toRoute<T>())
