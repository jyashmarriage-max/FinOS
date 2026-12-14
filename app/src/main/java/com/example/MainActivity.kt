package com.example

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.data.auth.GoogleAuthHelper
import com.example.domain.model.LedgerTransaction
import com.example.security.BiometricAuthHelper
import com.example.security.configureAppCheck
import com.example.ui.components.AxioCategoryConfirmationDialog
import com.example.ui.components.PdfPasswordDialog
import com.example.ui.screens.AccountDetailScreen
import com.example.ui.screens.AccountsScreen
import com.example.ui.screens.ActivityScreen
import com.example.ui.screens.AnalyticsScreen
import com.example.ui.screens.AppLockOverlay
import com.example.ui.screens.AskFinOsScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.CardRewardsScreen
import com.example.ui.screens.CategoryDetailScreen
import com.example.ui.screens.EmiManagerScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.MerchantProfileScreen
import com.example.ui.screens.MoreScreen
import com.example.ui.screens.OnboardingFlowScreen
import com.example.ui.screens.ReviewQueueScreen
import com.example.ui.screens.RewardRuleEditorScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SyncCenterScreen
import com.example.ui.screens.TransactionDetailScreen
import com.example.ui.screens.TransactionEditorDialog
import com.example.ui.theme.FinOsTheme
import com.example.ui.theme.FinOsThemeMode
import com.example.viewmodel.FinOsViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth

class MainActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // CRITICAL: Initialize Firebase App Check BEFORE setContent, ViewModels, or Firebase calls
        configureAppCheck(this, intent)
        enableEdgeToEdge()

        setContent {
            FinOsRootApp(
                onUpdateSecureFlag = { secure ->
                    if (secure) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                }
            )
        }
    }
}

private data class TopLevelTab(val route: String, val label: String, val icon: ImageVector)

private val topLevelTabs = listOf(
    TopLevelTab("home", "Home", Icons.Rounded.Home),
    TopLevelTab("activity", "Activity", Icons.AutoMirrored.Rounded.ReceiptLong),
    TopLevelTab("accounts", "Accounts", Icons.Rounded.AccountBalanceWallet),
    TopLevelTab("analytics", "Analytics", Icons.Rounded.Insights),
    TopLevelTab("more", "More", Icons.Rounded.GridView)
)

@Composable
private fun FinOsRootApp(
    onUpdateSecureFlag: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember { CredentialManager.create(context) }

    var currentUser by remember { mutableStateOf<FirebaseUser?>(Firebase.auth.currentUser) }
    var isAuthLoading by remember { mutableStateOf(Firebase.auth.currentUser == null) }
    var isManualSigningIn by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    LaunchedEffect(Unit) {
        if (Firebase.auth.currentUser == null) {
            GoogleAuthHelper.attemptAutoSignIn(
                context = context,
                credentialManager = credentialManager,
                onAuthSuccess = { isAuthLoading = false },
                onUnauthenticated = { isAuthLoading = false },
                scope = scope
            )
        } else {
            isAuthLoading = false
        }
    }

    val user = currentUser
    if (isAuthLoading) {
        FinOsTheme(themeMode = FinOsThemeMode.AMOLED) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
    } else if (user == null) {
        FinOsTheme(themeMode = FinOsThemeMode.AMOLED) {
            AuthScreen(
                isSigningIn = isManualSigningIn,
                errorMessage = authError,
                onGoogleSignInClick = {
                    isManualSigningIn = true
                    authError = null
                    GoogleAuthHelper.onGoogleSignInClicked(
                        context = context,
                        credentialManager = credentialManager,
                        onAuthSuccess = { isManualSigningIn = false },
                        onAuthError = { err ->
                            isManualSigningIn = false
                            authError = err
                        },
                        onAuthCancelled = { isManualSigningIn = false },
                        scope = scope
                    )
                }
            )
        }
    } else {
        key(user.uid) {
            val vm: FinOsViewModel = viewModel(
                key = user.uid,
                factory = viewModelFactory {
                    initializer {
                        FinOsViewModel(
                            appContext = context.applicationContext,
                            userId = user.uid,
                            userDisplayName = user.displayName ?: "Owner",
                            userEmail = user.email
                        )
                    }
                }
            )
            AuthenticatedFinOsShell(
                vm = vm,
                onUpdateSecureFlag = onUpdateSecureFlag,
                onSignOut = {
                    GoogleAuthHelper.signOut(credentialManager, scope)
                }
            )
        }
    }
}

@Composable
private fun AuthenticatedFinOsShell(
    vm: FinOsViewModel,
    onUpdateSecureFlag: (Boolean) -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val state by vm.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val navController = rememberNavController()
    val lifecycleOwner = LocalLifecycleOwner.current

    var editingTx by remember { mutableStateOf<LedgerTransaction?>(null) }
    var showManualAddDialog by remember { mutableStateOf(false) }

    // File pickers for Axio CSV and Encrypted Statement PDF
    val axioCsvPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importAxioCsvUri(uri)
    }
    val pdfStatementPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val fileName = resolveFileName(context, uri)
            vm.importStatementPdfUri(uri, fileName)
        }
    }

    // Lifecycle auto-relock on backgrounding (PRD §12.1 & §12.2)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                vm.lockAppIfEnabled()
            } else if (event == Lifecycle.Event.ON_RESUME) {
                vm.checkIncomeTimeout()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(state.profile.incomeLockEnabled, state.profile.appLockEnabled) {
        onUpdateSecureFlag(state.profile.incomeLockEnabled || state.profile.appLockEnabled)
    }

    LaunchedEffect(state.statusBanner) {
        val msg = state.statusBanner
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            vm.clearStatusBanner()
        }
    }

    val themeMode = when (state.profile.themeMode) {
        "LIGHT" -> FinOsThemeMode.LIGHT
        "DARK" -> FinOsThemeMode.DARK
        else -> FinOsThemeMode.AMOLED
    }

    FinOsTheme(themeMode = themeMode) {
        when {
            state.isLoading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }

            !state.appUnlocked -> {
                AppLockOverlay(
                    hasPinConfigured = !state.profile.appLockPinHash.isNullOrBlank(),
                    onBiometricSuccess = { vm.unlockApp() },
                    onVerifyPin = { vm.verifyAppPin(it) }
                )
            }

            !state.profile.onboardingCompleted -> {
                OnboardingFlowScreen(
                    state = state,
                    onStepChange = vm::setOnboardingStep,
                    onPickAxioCsv = { axioCsvPicker.launch(arrayOf("text/csv", "text/comma-separated-values", "text/*", "*/*")) },
                    onScanSms = vm::scanSmsIntoStaging,
                    onSyncGmailToken = vm::syncGmailIntoStaging,
                    onToggleStagingItem = vm::toggleStagingItem,
                    onUpdateStagingItem = vm::updateStagingItem,
                    onUndoStaging = vm::undoStagingEdit,
                    onCommitOnboarding = vm::commitOnboarding
                )
            }

            else -> {
                val backStack by navController.currentBackStackEntryAsState()
                val currentRoute = backStack?.destination?.route
                val showTopNav = currentRoute in topLevelTabs.map { it.route }

                fun handleIncomeLockToggle() {
                    if (state.isIncomeMasked) {
                        if (BiometricAuthHelper.canAuthenticate(context)) {
                            BiometricAuthHelper.authenticate(
                                context = context,
                                title = "Unlock Income & Balances",
                                subtitle = "Verify biometrics to reveal credits, salary & net worth",
                                onSuccess = { vm.unlockIncome() },
                                onFailure = { /* keep masked */ }
                            )
                        } else {
                            vm.unlockIncome()
                        }
                    } else {
                        vm.relockIncome()
                    }
                }

                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val useRail = maxWidth >= 600.dp

                    Row(modifier = Modifier.fillMaxSize()) {
                        if (useRail && showTopNav) {
                            NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                                topLevelTabs.forEach { tab ->
                                    NavigationRailItem(
                                        selected = currentRoute == tab.route,
                                        onClick = {
                                            navController.navigate(tab.route) {
                                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                                launchSingleTop = true
                                                restoreState = true
                                            }
                                        },
                                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                                        label = { Text(tab.label) },
                                        modifier = Modifier.testTag("nav_tab_${tab.route}")
                                    )
                                }
                            }
                        }

                        Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            snackbarHost = { SnackbarHost(snackbarHostState) },
                            bottomBar = {
                                if (!useRail && showTopNav) {
                                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                                        topLevelTabs.forEach { tab ->
                                            NavigationBarItem(
                                                selected = currentRoute == tab.route,
                                                onClick = {
                                                    navController.navigate(tab.route) {
                                                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                                        launchSingleTop = true
                                                        restoreState = true
                                                    }
                                                },
                                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                                label = { Text(tab.label) },
                                                modifier = Modifier.testTag("nav_tab_${tab.route}")
                                            )
                                        }
                                    }
                                }
                            }
                        ) { innerPadding ->
                            NavHost(
                                navController = navController,
                                startDestination = "home",
                                modifier = Modifier.padding(innerPadding)
                            ) {
                                composable("home") {
                                    HomeScreen(
                                        state = state,
                                        onToggleIncomeLock = ::handleIncomeLockToggle,
                                        onAddManualTx = { showManualAddDialog = true },
                                        onUploadPdf = { pdfStatementPicker.launch(arrayOf("application/pdf")) },
                                        onOpenAskFinOs = { navController.navigate("ask_finos") },
                                        onOpenSyncCenter = { navController.navigate("sync_center") },
                                        onOpenReviewQueue = { navController.navigate("review_queue") },
                                        onOpenActivity = { navController.navigate("activity") },
                                        onOpenAccounts = { navController.navigate("accounts") },
                                        onOpenRewards = { navController.navigate("card_rewards") },
                                        onOpenEmiManager = { navController.navigate("emi_manager") },
                                        onOpenTransaction = { id -> navController.navigate("tx/$id") },
                                        onOpenAccount = { id -> navController.navigate("account/$id") },
                                        onOpenCategory = { id -> navController.navigate("category/$id") }
                                    )
                                }

                                composable("activity") {
                                    ActivityScreen(
                                        state = state,
                                        onAddManualTx = { showManualAddDialog = true },
                                        onOpenTransaction = { id -> navController.navigate("tx/$id") }
                                    )
                                }

                                composable("accounts") {
                                    AccountsScreen(
                                        state = state,
                                        onOpenAccount = { id -> navController.navigate("account/$id") },
                                        onOpenRewardsHub = { navController.navigate("card_rewards") },
                                        onSaveAccount = vm::saveAccount
                                    )
                                }

                                composable("analytics") {
                                    AnalyticsScreen(
                                        state = state,
                                        onOpenCategory = { id -> navController.navigate("category/$id") },
                                        onOpenEmiManager = { navController.navigate("emi_manager") },
                                        onSaveBudget = vm::saveBudget,
                                        onSaveGoal = vm::saveGoal
                                    )
                                }

                                composable("more") {
                                    MoreScreen(
                                        state = state,
                                        onOpenSyncCenter = { navController.navigate("sync_center") },
                                        onOpenReviewQueue = { navController.navigate("review_queue") },
                                        onOpenRewardsHub = { navController.navigate("card_rewards") },
                                        onOpenEmiManager = { navController.navigate("emi_manager") },
                                        onOpenAskFinOs = { navController.navigate("ask_finos") },
                                        onOpenSettings = { navController.navigate("settings") }
                                    )
                                }

                                composable(
                                    route = "tx/{txId}",
                                    arguments = listOf(navArgument("txId") { type = NavType.StringType })
                                ) { entry ->
                                    val txId = entry.arguments?.getString("txId").orEmpty()
                                    TransactionDetailScreen(
                                        txId = txId,
                                        state = state,
                                        onBack = { navController.popBackStack() },
                                        onEditTx = { editingTx = it },
                                        onRequestCategoryChange = vm::requestCategoryChange,
                                        onUpdateLocation = vm::updateTransactionLocation,
                                        onArchiveTx = vm::archiveTransaction,
                                        onOpenMerchant = { m -> navController.navigate("merchant/${Uri.encode(m)}") },
                                        onOpenAccount = { id -> navController.navigate("account/$id") },
                                        onOpenCategory = { id -> navController.navigate("category/$id") }
                                    )
                                }

                                composable(
                                    route = "merchant/{merchantName}",
                                    arguments = listOf(navArgument("merchantName") { type = NavType.StringType })
                                ) { entry ->
                                    val merchant = Uri.decode(entry.arguments?.getString("merchantName").orEmpty())
                                    MerchantProfileScreen(
                                        merchantName = merchant,
                                        state = state,
                                        onBack = { navController.popBackStack() },
                                        onOpenTransaction = { id -> navController.navigate("tx/$id") }
                                    )
                                }

                                composable(
                                    route = "category/{categoryId}",
                                    arguments = listOf(navArgument("categoryId") { type = NavType.StringType })
                                ) { entry ->
                                    val catId = entry.arguments?.getString("categoryId").orEmpty()
                                    CategoryDetailScreen(
                                        categoryId = catId,
                                        state = state,
                                        onBack = { navController.popBackStack() },
                                        onOpenTransaction = { id -> navController.navigate("tx/$id") }
                                    )
                                }

                                composable(
                                    route = "account/{accountId}",
                                    arguments = listOf(navArgument("accountId") { type = NavType.StringType })
                                ) { entry ->
                                    val accId = entry.arguments?.getString("accountId").orEmpty()
                                    AccountDetailScreen(
                                        accountId = accId,
                                        state = state,
                                        onBack = { navController.popBackStack() },
                                        onOpenTransaction = { id -> navController.navigate("tx/$id") },
                                        onOpenRewardRuleEditor = { id -> navController.navigate("reward_rule/$id") },
                                        onUpdateAccount = vm::saveAccount
                                    )
                                }

                                composable("card_rewards") {
                                    CardRewardsScreen(
                                        state = state,
                                        onBack = { navController.popBackStack() },
                                        onOpenRuleEditor = { id -> navController.navigate("reward_rule/$id") }
                                    )
                                }

                                composable(
                                    route = "reward_rule/{cardAccountId}",
                                    arguments = listOf(navArgument("cardAccountId") { type = NavType.StringType })
                                ) { entry ->
                                    val cardId = entry.arguments?.getString("cardAccountId").orEmpty()
                                    RewardRuleEditorScreen(
                                        cardAccountId = cardId,
                                        state = state,
                                        onBack = { navController.popBackStack() },
                                        onPublishVersion = vm::publishNewRewardRuleVersion
                                    )
                                }

                                composable("emi_manager") {
                                    EmiManagerScreen(state = state, onBack = { navController.popBackStack() })
                                }

                                composable("ask_finos") {
                                    AskFinOsScreen(
                                        state = state,
                                        onBack = { navController.popBackStack() },
                                        onAskQuestion = vm::askFinOs
                                    )
                                }

                                composable("sync_center") {
                                    SyncCenterScreen(
                                        state = state,
                                        onBack = { navController.popBackStack() },
                                        onTriggerSmsSync = vm::triggerLiveSmsSync,
                                        onTriggerGmailSync = vm::triggerLiveGmailSync,
                                        onTogglePeriodicGmail = vm::togglePeriodicGmailSync,
                                        onPickPdfStatement = { pdfStatementPicker.launch(arrayOf("application/pdf")) },
                                        onDismissFailure = vm::dismissPendingFailure
                                    )
                                }

                                composable("review_queue") {
                                    ReviewQueueScreen(
                                        state = state,
                                        onBack = { navController.popBackStack() },
                                        onConfirmKeepDistinct = vm::resolveReviewConfirmKeep,
                                        onMergeInto = vm::resolveReviewMergeInto,
                                        onReassignAccount = vm::reassignTransactionAccount,
                                        onOpenTransaction = { id -> navController.navigate("tx/$id") }
                                    )
                                }

                                composable("settings") {
                                    SettingsScreen(
                                        state = state,
                                        onBack = { navController.popBackStack() },
                                        onUpdateProfile = vm::updateProfile,
                                        onConfigureAppLock = vm::configureAppLock,
                                        onSignOut = onSignOut
                                    )
                                }
                            }
                        }
                    }
                }

                // Global Modal Dialogs
                if (showManualAddDialog || editingTx != null) {
                    TransactionEditorDialog(
                        accounts = state.accounts,
                        existingTx = editingTx,
                        onDismiss = {
                            showManualAddDialog = false
                            editingTx = null
                        },
                        onSave = { accId, dir, kind, amt, merch, cat, ch, note, tags, existingId ->
                            vm.saveManualTransaction(
                                accountId = accId,
                                direction = dir,
                                kind = kind,
                                amountPaise = amt,
                                merchant = merch,
                                categoryId = cat,
                                channel = ch,
                                note = note,
                                tags = tags,
                                existingTxId = existingId
                            )
                        }
                    )
                }

                state.pendingCategoryPrompt?.let { prompt ->
                    AxioCategoryConfirmationDialog(
                        prompt = prompt,
                        onDismiss = vm::dismissCategoryPrompt,
                        onConfirm = vm::confirmCategoryChange
                    )
                }

                state.pendingPdfPassword?.let { req ->
                    PdfPasswordDialog(
                        request = req,
                        onDismiss = vm::dismissPdfPasswordPrompt,
                        onSubmit = vm::submitPdfPassword
                    )
                }
            }
        }
    }
}

private fun resolveFileName(context: android.content.Context, uri: Uri): String {
    var result = "statement.pdf"
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (nameIdx >= 0 && cursor.moveToFirst()) {
            result = cursor.getString(nameIdx) ?: result
        }
    }
    return result
}
