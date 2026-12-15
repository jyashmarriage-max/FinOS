package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.domain.model.LedgerTransaction
import com.example.domain.model.MoneyFormatter
import com.example.domain.model.OwnerProfile
import com.example.ingestion.FinOsNotificationListenerService
import com.example.ingestion.GmailAuthStatus
import com.example.ingestion.GmailSyncService
import com.example.ingestion.LocationCaptureHelper
import com.example.ingestion.SmsInboxScanner
import com.example.ui.components.FinOsGlassCard
import com.example.ui.components.SectionHeaderRow
import com.example.ui.components.StatusBadge
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CoralCrimson
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.LuminousEmerald
import com.example.viewmodel.FinOsUiState
import com.google.android.gms.auth.api.identity.Identity
import kotlinx.coroutines.launch

@Composable
fun MoreScreen(
    state: FinOsUiState,
    onOpenSyncCenter: () -> Unit,
    onOpenReviewQueue: () -> Unit,
    onOpenRewardsHub: () -> Unit,
    onOpenEmiManager: () -> Unit,
    onOpenAskFinOs: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val reviewCount = state.reviewQueueTransactions.size
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("more_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Command & Tools", style = MaterialTheme.typography.headlineMedium)
        }
        item {
            MoreMenuTile(
                title = "Sync Center & Statement PDFs",
                subtitle = "Gmail read-only polling, SMS capture, encrypted PDF upload & diagnostics",
                icon = Icons.Rounded.Sync,
                tint = LuminousEmerald,
                badge = "${state.sources.size} Sources",
                tag = "menu_sync_center",
                onClick = onOpenSyncCenter
            )
        }
        item {
            MoreMenuTile(
                title = "Review Queue",
                subtitle = "Confirm twin transactions, merge duplicates, or resolve suffix-less BOB credits",
                icon = Icons.Rounded.WarningAmber,
                tint = ChampagneGold,
                badge = if (reviewCount > 0) "$reviewCount Pending" else "Clear",
                tag = "menu_review_queue",
                onClick = onOpenReviewQueue
            )
        }
        item {
            MoreMenuTile(
                title = "Card Rewards & Rule Studio",
                subtitle = "Kotak Cashback+ & BOBCARD Eterna estimator, best-card picker & JSON rules",
                icon = Icons.Rounded.CreditCard,
                tint = ChampagneGold,
                badge = "${state.rewardRules.count { it.active }} Active",
                tag = "menu_rewards_hub",
                onClick = onOpenRewardsHub
            )
        }
        item {
            MoreMenuTile(
                title = "EMI Manager & Simulator",
                subtitle = "Amortization schedules, GST estimates, and Cash vs EMI total cost calculator",
                icon = Icons.Rounded.CalendarMonth,
                tint = ElectricCyan,
                badge = "${state.emiPlans.size} Plans",
                tag = "menu_emi_manager",
                onClick = onOpenEmiManager
            )
        }
        item {
            MoreMenuTile(
                title = "Ask FinOS (Gemini AI)",
                subtitle = "Privacy-shielded natural-language queries over your exact ledger",
                icon = Icons.Rounded.AutoAwesome,
                tint = LuminousEmerald,
                badge = "AI Logic",
                tag = "menu_ask_finos",
                onClick = onOpenAskFinOs
            )
        }
        item {
            MoreMenuTile(
                title = "Vault Security & Settings",
                subtitle = "AMOLED/Dark/Light theme, App Lock PIN, Income Masking, Location opt-in",
                icon = Icons.Rounded.Settings,
                tint = ElectricCyan,
                badge = state.profile.themeMode,
                tag = "menu_settings",
                onClick = onOpenSettings
            )
        }
    }
}

@Composable
private fun MoreMenuTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    tint: Color,
    badge: String,
    tag: String,
    onClick: () -> Unit
) {
    FinOsGlassCard(onClick = onClick, modifier = Modifier.fillMaxWidth().testTag(tag)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp))
            StatusBadge(badge, tint)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncCenterScreen(
    state: FinOsUiState,
    onBack: () -> Unit,
    onTriggerSmsSync: () -> Unit,
    onTriggerGmailSync: (String) -> Unit,
    onTogglePeriodicGmail: (Boolean) -> Unit,
    onPickPdfStatement: () -> Unit,
    onDismissFailure: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var gmailError by remember { mutableStateOf<String?>(null) }
    var notifEnabled by remember { mutableStateOf(FinOsNotificationListenerService.isEnabled(context)) }
    var smsGranted by remember { mutableStateOf(SmsInboxScanner.hasReadSmsPermission(context)) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        notifEnabled = FinOsNotificationListenerService.isEnabled(context)
        smsGranted = SmsInboxScanner.hasReadSmsPermission(context)
    }

    val smsPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.READ_SMS] == true
        smsGranted = granted
        if (granted) onTriggerSmsSync()
    }

    val gmailConsentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            try {
                val authRes = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(res.data)
                authRes.accessToken?.let { onTriggerGmailSync(it) }
            } catch (e: Exception) {
                gmailError = e.localizedMessage
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Sync Center") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (state.isBusy) {
                item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
            }

            // Encrypted PDF Statement Uploader
            item {
                FinOsGlassCard(borderColor = ChampagneGold.copy(alpha = 0.55f), modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.Description, contentDescription = null, tint = ChampagneGold)
                        Text("Encrypted Bank & Card PDF Statements", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Supports Kotak Savings, BOB Savings (+ FD isolation), ICICI Savings, Kotak Cashback+ CC (consolidated rewards), and BOBCARD Eterna CC (row-level reward points).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = onPickPdfStatement,
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("sync_upload_pdf_button")
                    ) {
                        Text("Upload Statement PDF")
                    }
                }
            }

            // Read-Only Gmail Sync
            item {
                val instantReady = notifEnabled || smsGranted
                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Email, contentDescription = null, tint = ElectricCyan)
                            Text("On-Device Gmail Sync", style = MaterialTheme.typography.titleMedium)
                        }
                        StatusBadge(
                            label = if (instantReady) "Instant Trigger Ready" else "Enable Listener",
                            tint = if (instantReady) LuminousEmerald else ChampagneGold
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Fetches verified banking & card alerts (Kotak, BOB, ICICI, BOBCARD). Automatically refreshes the moment a payment email, SMS, or bank/UPI notification arrives—capturing a fresh GPS pin if enabled.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Fallback 15-min background sync", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = state.periodicGmailSyncEnabled, onCheckedChange = onTogglePeriodicGmail)
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                when (val auth = GmailSyncService.requestGmailAuthorization(context)) {
                                    is GmailAuthStatus.Authorized -> onTriggerGmailSync(auth.accessToken)
                                    is GmailAuthStatus.NeedsConsent -> gmailConsentLauncher.launch(
                                        IntentSenderRequest.Builder(auth.pendingIntent.intentSender).build()
                                    )
                                    is GmailAuthStatus.Error -> gmailError = auth.message
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("sync_gmail_now_button")
                    ) { Text("Sync Gmail Alerts Now") }
                    if (!gmailError.isNullOrBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(gmailError!!, style = MaterialTheme.typography.bodySmall, color = CoralCrimson)
                    }
                }
            }

            // SMS & Notification Capture
            item {
                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.Sms, contentDescription = null, tint = LuminousEmerald)
                        Text("Real-Time Payment Triggers (SMS & Notifications)", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Listening to SMS alerts plus Gmail, Kotak, BOB, ICICI, and UPI notifications triggers instant Gmail sync & live GPS tagging on every payment.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            if (SmsInboxScanner.hasReadSmsPermission(context)) {
                                onTriggerSmsSync()
                            } else {
                                smsPermLauncher.launch(arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS))
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("sync_sms_now_button")
                    ) { Text(if (smsGranted) "Scan SMS Inbox Now (Live SMS Active)" else "Grant SMS & Scan Inbox") }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("enable_notification_listener_button")
                    ) {
                        Icon(Icons.Rounded.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (notifEnabled) "Notification Listener Active (Instant Gmail + GPS)" else "Enable Notification Listener (Recommended)")
                    }
                }
            }

            // Diagnostics & Parsed Statements History
            item {
                SectionHeaderRow(title = "Ingestion Diagnostics")
            }
            item {
                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "Total Preserved Raw Sources: ${state.sources.size} | Unique Ledger Records: ${state.activeTransactions.size} | Statements Verified: ${state.statements.size}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    state.syncDiagnostics.forEach { d ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "${d.sourceKey}: ${d.safeDiagnosticMessage} (${MoneyFormatter.formatDateTime(d.lastSyncAtMs)})",
                            style = MaterialTheme.typography.labelSmall,
                            color = LuminousEmerald
                        )
                    }
                }
            }

            if (state.pendingFailures.isNotEmpty()) {
                item { SectionHeaderRow(title = "Retry / Failure Queue (${state.pendingFailures.size})") }
                items(state.pendingFailures, key = { it.externalUniqueId }) { fail ->
                    FinOsGlassCard(borderColor = CoralCrimson.copy(alpha = 0.6f), modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${fail.sourceType} • ${fail.sender}", style = MaterialTheme.typography.titleSmall)
                                Text(fail.safeErrorCode, style = MaterialTheme.typography.bodySmall, color = CoralCrimson)
                            }
                            TextButton(onClick = { onDismissFailure(fail.externalUniqueId) }) { Text("Dismiss") }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReviewQueueScreen(
    state: FinOsUiState,
    onBack: () -> Unit,
    onConfirmKeepDistinct: (LedgerTransaction) -> Unit,
    onMergeInto: (LedgerTransaction, LedgerTransaction) -> Unit,
    onReassignAccount: (LedgerTransaction, String) -> Unit,
    onOpenTransaction: (String) -> Unit
) {
    val queue = state.reviewQueueTransactions
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Review Queue (${queue.size})") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { innerPadding ->
        if (queue.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(innerPadding).padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Review Queue Clear", style = MaterialTheme.typography.headlineMedium, color = LuminousEmerald)
                Spacer(Modifier.height(6.dp))
                Text(
                    "All ingested alerts, duplicates, and BOB suffix-less credits are resolved.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(innerPadding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(queue, key = { it.id }) { tx ->
                    val possiblePrimary = state.activeTransactions.firstOrNull {
                        it.id != tx.id && it.amountPaise == tx.amountPaise && it.direction == tx.direction && it.status != com.example.domain.model.TransactionStatus.NEEDS_REVIEW
                    }
                    FinOsGlassCard(onClick = { onOpenTransaction(tx.id) }, borderColor = ChampagneGold.copy(alpha = 0.6f), modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(tx.displayMerchant, style = MaterialTheme.typography.titleMedium)
                            Text(MoneyFormatter.formatInr(tx.amountPaise), style = MaterialTheme.typography.titleSmall, color = ChampagneGold)
                        }
                        Text(MoneyFormatter.formatDateTime(tx.transactionTimeMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (tx.accountId.endsWith("unresolved")) {
                            Spacer(Modifier.height(8.dp))
                            Text("Select target account for suffix-less alert:", style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                state.accounts.filter { !it.id.endsWith("unresolved") }.forEach { acc ->
                                    FilterChip(
                                        selected = false,
                                        onClick = { onReassignAccount(tx, acc.id) },
                                        label = { Text(acc.accountName) }
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onConfirmKeepDistinct(tx) }, modifier = Modifier.weight(1f)) {
                                Text("Keep Both / Valid")
                            }
                            if (possiblePrimary != null) {
                                OutlinedButton(onClick = { onMergeInto(tx, possiblePrimary) }, modifier = Modifier.weight(1f)) {
                                    Text("Merge Duplicate")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    state: FinOsUiState,
    onBack: () -> Unit,
    onUpdateProfile: ((OwnerProfile) -> OwnerProfile) -> Unit,
    onConfigureAppLock: (Boolean, String?) -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    var showPinDialog by remember { mutableStateOf(false) }
    var hasForegroundLoc by remember { mutableStateOf(LocationCaptureHelper.hasLocationPermission(context)) }
    var hasBackgroundLoc by remember { mutableStateOf(LocationCaptureHelper.hasBackgroundLocationPermission(context)) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hasForegroundLoc = LocationCaptureHelper.hasLocationPermission(context)
        hasBackgroundLoc = LocationCaptureHelper.hasBackgroundLocationPermission(context)
    }

    val locPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        hasForegroundLoc = granted
        hasBackgroundLoc = LocationCaptureHelper.hasBackgroundLocationPermission(context)
        onUpdateProfile { it.copy(locationCaptureEnabled = granted) }
    }

    val bgLocPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasBackgroundLoc = granted || LocationCaptureHelper.hasBackgroundLocationPermission(context)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Vault Security & Settings") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Theme Mode Switcher
            item {
                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("Appearance Mode", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("AMOLED" to "AMOLED Obsidian", "DARK" to "Slate Dark", "LIGHT" to "Editorial Light").forEach { (key, label) ->
                            FilterChip(
                                selected = state.profile.themeMode == key,
                                onClick = { onUpdateProfile { it.copy(themeMode = key) } },
                                label = { Text(label) },
                                modifier = Modifier.testTag("theme_mode_$key")
                            )
                        }
                    }
                }
            }

            // Dual-Layer Security Controls
            item {
                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("Security & Biometric Privacy", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Biometric Income Masking", style = MaterialTheme.typography.titleSmall)
                            Text("Hide credits, salary, net worth & balances behind ₹****.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = state.profile.incomeLockEnabled,
                            onCheckedChange = { enabled -> onUpdateProfile { it.copy(incomeLockEnabled = enabled) } }
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Built-In App Vault Lock", style = MaterialTheme.typography.titleSmall)
                            Text("Require biometrics or Vault PIN when reopening FinOS.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = state.profile.appLockEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled && state.profile.appLockPinHash == null) {
                                    showPinDialog = true
                                } else {
                                    onConfigureAppLock(enabled, null)
                                }
                            }
                        )
                    }
                    if (state.profile.appLockEnabled) {
                        TextButton(onClick = { showPinDialog = true }) { Text("Change Fallback Vault PIN") }
                    }
                }
            }

            // Opt-in Live Location Tagging (Foreground + Android 10+ Background GPS)
            item {
                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Opt-In Live Transaction Location", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Actively captures a fresh GPS fix (≤ 2 min old) the instant a payment SMS, Gmail, or UPI notification arrives. Never tags historical emails.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = state.profile.locationCaptureEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled && !LocationCaptureHelper.hasLocationPermission(context)) {
                                    locPermLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                                } else {
                                    onUpdateProfile { it.copy(locationCaptureEnabled = enabled) }
                                }
                            },
                            modifier = Modifier.testTag("toggle_live_location")
                        )
                    }
                    if (state.profile.locationCaptureEnabled && hasForegroundLoc) {
                        Spacer(Modifier.height(10.dp))
                        if (hasBackgroundLoc) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.MyLocation, contentDescription = null, tint = LuminousEmerald, modifier = Modifier.size(16.dp))
                                StatusBadge("Background GPS Active (All The Time)", LuminousEmerald)
                            }
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            Text(
                                "For accurate GPS tagging when a payment SMS or email arrives while FinOS is in the background, grant \"Allow all the time\" location access.",
                                style = MaterialTheme.typography.bodySmall,
                                color = ChampagneGold
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { bgLocPermLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) },
                                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("grant_background_location_button")
                            ) {
                                Icon(Icons.Rounded.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Enable Background GPS (Allow All The Time)")
                            }
                        }
                    }
                }
            }

            // Sign Out
            item {
                OutlinedButton(
                    onClick = onSignOut,
                    modifier = Modifier.fillMaxWidth().height(50.dp).testTag("sign_out_button")
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, tint = CoralCrimson)
                    Spacer(Modifier.width(8.dp))
                    Text("Sign Out of FinOS Cloud Vault", color = CoralCrimson)
                }
            }
        }
    }

    if (showPinDialog) {
        var pin by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPinDialog = false },
            title = { Text("Set Vault Fallback PIN") },
            text = {
                OutlinedTextField(
                    value = pin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) pin = it },
                    label = { Text("4–6 Digit PIN") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onConfigureAppLock(true, pin)
                        showPinDialog = false
                    },
                    enabled = pin.length >= 4
                ) { Text("Enable Lock") }
            },
            dismissButton = { TextButton(onClick = { showPinDialog = false }) { Text("Cancel") } }
        )
    }
}
