package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.auth.AuthScreen
import com.example.auth.signOutUser
import com.example.data.ai.AccountingAiService
import com.example.data.firestore.AccountingRepository
import com.example.data.model.CurrencyOption
import com.example.data.model.TransactionItem
import com.example.data.model.UiState
import com.example.ui.components.EditorLaunchMode
import com.example.ui.components.SettingsDialog
import com.example.ui.components.TransactionEditorSheet
import com.example.ui.screens.AdvisorScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LedgerScreen
import com.example.ui.screens.ReportsScreen
import com.example.ui.viewmodel.AccountingViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

enum class AppTab(
    val labelAr: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
) {
    HOME("الرئيسية", Icons.Filled.Home, Icons.Outlined.Home, "nav_home"),
    LEDGER("القيود", Icons.Filled.ReceiptLong, Icons.Outlined.ReceiptLong, "nav_ledger"),
    ADVISOR("المستشار", Icons.Filled.AutoAwesome, Icons.Outlined.AutoAwesome, "nav_advisor"),
    REPORTS("التقارير", Icons.Filled.Analytics, Icons.Outlined.Analytics, "nav_reports")
}

@Composable
fun SmartAccountingApp() {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(onAuthSuccess = { currentUser = Firebase.auth.currentUser })
    } else {
        key(user.uid) {
            AuthenticatedAccountingShell(
                currentUserId = user.uid,
                userDisplayName = user.displayName.orEmpty(),
                userEmail = user.email
            )
        }
    }
}

@Composable
private fun AuthenticatedAccountingShell(
    currentUserId: String,
    userDisplayName: String,
    userEmail: String?
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: AccountingViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                AccountingViewModel(
                    repository = AccountingRepository(db),
                    aiService = AccountingAiService(),
                    currentUserId = currentUserId,
                    initialDisplayName = userDisplayName
                )
            }
        }
    )

    val settingsState by viewModel.userSettingsState.collectAsStateWithLifecycle()
    val transactionsState by viewModel.transactionsState.collectAsStateWithLifecycle()
    val chatMessagesState by viewModel.chatMessagesState.collectAsStateWithLifecycle()
    val selectedPeriod by viewModel.selectedPeriod.collectAsStateWithLifecycle()
    val periodSummary by viewModel.periodSummary.collectAsStateWithLifecycle()
    val parseDraftState by viewModel.parseDraftState.collectAsStateWithLifecycle()
    val reportAiState by viewModel.reportAiState.collectAsStateWithLifecycle()
    val advisorStreamingState by viewModel.advisorStreamingState.collectAsStateWithLifecycle()
    val isSaving by viewModel.isSaving.collectAsStateWithLifecycle()

    val settings = (settingsState as? UiState.Success)?.data
    val currency = settings?.currencyOption ?: CurrencyOption.SAR
    val transactionCount = (transactionsState as? UiState.Success)?.data?.size ?: 0

    var currentTab by remember { mutableStateOf(AppTab.HOME) }
    var showEditor by remember { mutableStateOf(false) }
    var editingTransaction by remember { mutableStateOf<TransactionItem?>(null) }
    var editorLaunchMode by remember { mutableStateOf(EditorLaunchMode.MANUAL) }
    var showSettings by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(viewModel) {
        viewModel.snackbarMessage.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    // System back on secondary tabs returns cleanly to Home
    BackHandler(enabled = currentTab != AppTab.HOME) {
        currentTab = AppTab.HOME
    }

    val openNewEditor: (EditorLaunchMode) -> Unit = { mode ->
        editingTransaction = null
        editorLaunchMode = mode
        viewModel.resetParseDraftState()
        showEditor = true
    }

    val openEditEditor: (TransactionItem) -> Unit = { item ->
        editingTransaction = item
        editorLaunchMode = EditorLaunchMode.MANUAL
        viewModel.resetParseDraftState()
        showEditor = true
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = {
                if (currentTab == AppTab.HOME || currentTab == AppTab.LEDGER) {
                    FloatingActionButton(
                        onClick = { openNewEditor(EditorLaunchMode.MANUAL) },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.testTag("add_transaction_fab")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "إضافة قيد جديد")
                    }
                }
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(windowInsets = WindowInsets.navigationBars) {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.labelAr
                                    )
                                },
                                label = { Text(tab.labelAr) },
                                modifier = Modifier.testTag(tab.tag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        modifier = Modifier
                            .fillMaxHeight()
                            .windowInsetsPadding(WindowInsets.navigationBars)
                    ) {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.labelAr
                                    )
                                },
                                label = { Text(tab.labelAr) },
                                modifier = Modifier.testTag(tab.tag)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 760.dp)
                    ) {
                        when (currentTab) {
                            AppTab.HOME -> HomeScreen(
                                settings = settings,
                                transactionsState = transactionsState,
                                selectedPeriod = selectedPeriod,
                                summary = periodSummary,
                                onSelectPeriod = viewModel::selectPeriod,
                                onOpenSettings = { showSettings = true },
                                onOpenManualAdd = { openNewEditor(EditorLaunchMode.MANUAL) },
                                onOpenSmartTextAdd = { openNewEditor(EditorLaunchMode.AI_TEXT) },
                                onOpenReceiptScan = { openNewEditor(EditorLaunchMode.AI_RECEIPT) },
                                onOpenAdvisor = { currentTab = AppTab.ADVISOR },
                                onOpenAllTransactions = { currentTab = AppTab.LEDGER },
                                onEditTransaction = openEditEditor
                            )
                            AppTab.LEDGER -> LedgerScreen(
                                transactionsState = transactionsState,
                                currency = currency,
                                onAddClick = { openNewEditor(EditorLaunchMode.MANUAL) },
                                onEditTransaction = openEditEditor,
                                onDeleteTransaction = viewModel::deleteTransaction
                            )
                            AppTab.ADVISOR -> AdvisorScreen(
                                messagesState = chatMessagesState,
                                streamingState = advisorStreamingState,
                                transactionCount = transactionCount,
                                onSendMessage = viewModel::sendAdvisorMessage,
                                onClearChat = viewModel::clearChatHistory,
                                onDismissError = viewModel::clearAdvisorError
                            )
                            AppTab.REPORTS -> ReportsScreen(
                                currency = currency,
                                selectedPeriod = selectedPeriod,
                                summary = periodSummary,
                                aiReportState = reportAiState,
                                onSelectPeriod = viewModel::selectPeriod,
                                onGenerateAiReport = viewModel::generateAiReport
                            )
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        TransactionEditorSheet(
            existing = editingTransaction,
            launchMode = editorLaunchMode,
            currency = currency,
            parseDraftState = parseDraftState,
            isSaving = isSaving,
            onParseText = viewModel::parseFromArabicText,
            onParseReceiptBitmap = viewModel::parseFromReceiptBitmap,
            onResetParseState = viewModel::resetParseDraftState,
            onSave = { existingId, title, amount, tax, type, cat, pm, party, inv, notes, source, dateMillis ->
                viewModel.saveTransaction(
                    existingId = existingId,
                    title = title,
                    amount = amount,
                    taxAmount = tax,
                    type = type,
                    category = cat,
                    paymentMethod = pm,
                    partyName = party,
                    invoiceNumber = inv,
                    notes = notes,
                    entrySource = source,
                    transactionDateMillis = dateMillis,
                    onSaved = { showEditor = false }
                )
            },
            onDelete = { id ->
                viewModel.deleteTransaction(id)
                showEditor = false
            },
            onDismiss = { showEditor = false }
        )
    }

    if (showSettings) {
        SettingsDialog(
            settings = settings,
            userEmail = userEmail,
            isSaving = isSaving,
            onDismiss = { showSettings = false },
            onSave = { name, curr, business, budget ->
                viewModel.saveSettings(name, curr, business, budget) {
                    showSettings = false
                }
            },
            onSignOut = {
                showSettings = false
                signOutUser(credentialManager, scope)
            }
        )
    }
}
