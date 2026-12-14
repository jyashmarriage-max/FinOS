package com.example.ui.screens

import android.Manifest
import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.DefaultCategories
import com.example.domain.model.MoneyFormatter
import com.example.domain.model.StagingAction
import com.example.domain.model.StagingItem
import com.example.ingestion.GmailAuthStatus
import com.example.ingestion.GmailSyncService
import com.example.ingestion.SmsInboxScanner
import com.example.security.BiometricAuthHelper
import com.example.ui.components.FinOsGlassCard
import com.example.ui.components.StatusBadge
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CoralCrimson
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.LuminousEmerald
import com.example.viewmodel.FinOsUiState
import com.google.android.gms.auth.api.identity.Identity
import kotlinx.coroutines.launch

@Composable
fun AuthScreen(
    isSigningIn: Boolean,
    errorMessage: String?,
    onGoogleSignInClick: () -> Unit
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_onboarding_vault_1797253608906),
                    contentDescription = "FinOS Encrypted Financial Vault",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .clip(RoundedCornerShape(24.dp))
                )
                Text(
                    text = stringResource(R.string.auth_title),
                    style = MaterialTheme.typography.displayLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Private Personal Financial Operating System for Kotak, BOB, ICICI, BOBCARD Eterna & Kotak Cashback+.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FeatureBullet("Zero-trust cloud vault synced to your private Google account")
                        FeatureBullet("Loss-averse deduplication across SMS, Gmail, PDF & Axio CSV")
                        FeatureBullet("Biometric income masking & versioned credit-card reward engine")
                    }
                }
                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = CoralCrimson,
                        textAlign = TextAlign.Center
                    )
                }
                Button(
                    onClick = onGoogleSignInClick,
                    enabled = !isSigningIn,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("google_sign_in_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    if (isSigningIn) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("Authenticating...")
                    } else {
                        Text(
                            text = stringResource(R.string.auth_google_button),
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FeatureBullet(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = LuminousEmerald, modifier = Modifier.size(16.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun AppLockOverlay(
    hasPinConfigured: Boolean,
    onBiometricSuccess: () -> Unit,
    onVerifyPin: (String) -> Boolean
) {
    val context = LocalContext.current
    var pinInput by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.widthIn(max = 420.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = "Vault Locked",
                tint = ChampagneGold,
                modifier = Modifier.size(56.dp)
            )
            Text(stringResource(R.string.app_lock_title), style = MaterialTheme.typography.headlineLarge)
            Text(
                stringResource(R.string.app_lock_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (BiometricAuthHelper.canAuthenticate(context)) {
                Button(
                    onClick = {
                        BiometricAuthHelper.authenticate(
                            context = context,
                            title = "Unlock FinOS Vault",
                            subtitle = "Verify biometrics to access your financial ledger",
                            onSuccess = onBiometricSuccess,
                            onFailure = { errorMsg = it }
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("unlock_biometric_button")
                ) {
                    Icon(Icons.Rounded.Fingerprint, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Unlock with Biometrics")
                }
            }
            if (hasPinConfigured) {
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) pinInput = it },
                    label = { Text("Vault PIN") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vault_pin_input")
                )
                OutlinedButton(
                    onClick = {
                        if (!onVerifyPin(pinInput)) {
                            errorMsg = "Incorrect PIN. Try again."
                            pinInput = ""
                        }
                    },
                    enabled = pinInput.length >= 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("unlock_pin_button")
                ) {
                    Text("Unlock with PIN")
                }
            }
            if (!errorMsg.isNullOrBlank()) {
                Text(errorMsg!!, color = CoralCrimson, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingFlowScreen(
    state: FinOsUiState,
    onStepChange: (Int) -> Unit,
    onPickAxioCsv: () -> Unit,
    onScanSms: () -> Unit,
    onSyncGmailToken: (String) -> Unit,
    onToggleStagingItem: (String) -> Unit,
    onUpdateStagingItem: (String, String, String, StagingAction) -> Unit,
    onUndoStaging: () -> Unit,
    onCommitOnboarding: (String, Int, Boolean, Boolean, String?, Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var displayName by remember { mutableStateOf(state.profile.displayName) }
    var salaryCycleDay by remember { mutableStateOf(state.profile.salaryCycleDay.toString()) }
    var incomeLockEnabled by remember { mutableStateOf(true) }
    var appLockEnabled by remember { mutableStateOf(false) }
    var vaultPin by remember { mutableStateOf("") }
    var includeStarterShells by remember { mutableStateOf(true) }
    var gmailStatusMsg by remember { mutableStateOf<String?>(null) }
    var selectedActionFilter by remember { mutableStateOf<StagingAction?>(null) }
    var editingStagingItem by remember { mutableStateOf<StagingItem?>(null) }

    val smsPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants[Manifest.permission.READ_SMS] == true) {
            onScanSms()
        }
    }

    val gmailConsentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            try {
                val authRes = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(res.data)
                val token = authRes.accessToken
                if (!token.isNullOrBlank()) {
                    onSyncGmailToken(token)
                }
            } catch (e: Exception) {
                gmailStatusMsg = e.localizedMessage
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
            // Stepper Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "FinOS Setup (${state.onboardingStep + 1}/4)",
                    style = MaterialTheme.typography.headlineMedium
                )
                StatusBadge(
                    label = when (state.onboardingStep) {
                        0 -> "Vault & Privacy"
                        1 -> "Axio Import"
                        2 -> "SMS & Gmail"
                        else -> "Staging Review"
                    },
                    tint = LuminousEmerald
                )
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { (state.onboardingStep + 1) / 4f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(4.dp))
            )
            Spacer(Modifier.height(16.dp))

            if (state.isBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
            }

            // Step content
            Box(modifier = Modifier.weight(1f)) {
                when (state.onboardingStep) {
                    0 -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            "Configure your private ledger identity, salary cycle, and dual-layer privacy lock.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = displayName,
                            onValueChange = { displayName = it },
                            label = { Text("Owner Display Name") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("onboarding_name_input")
                        )
                        OutlinedTextField(
                            value = salaryCycleDay,
                            onValueChange = { if (it.all(Char::isDigit) && it.length <= 2) salaryCycleDay = it },
                            label = { Text("Salary Cycle Start Day (1–28)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Biometric Income Masking", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Masks all credits, salary, balances & net worth as ₹**** until unlocked.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(checked = incomeLockEnabled, onCheckedChange = { incomeLockEnabled = it })
                            }
                            Spacer(Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Built-in App Vault Lock", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Require biometrics or PIN whenever returning to FinOS.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(checked = appLockEnabled, onCheckedChange = { appLockEnabled = it })
                            }
                            if (appLockEnabled) {
                                Spacer(Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = vaultPin,
                                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) vaultPin = it },
                                    label = { Text("Fallback 4–6 Digit Vault PIN") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Pre-create Kotak, BOB, ICICI & Card Shells", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Empty ₹0 account containers + provisional reward rule baselines (no fake transactions).",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(checked = includeStarterShells, onCheckedChange = { includeStarterShells = it })
                            }
                        }
                    }

                    1 -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Rounded.UploadFile, contentDescription = null, tint = ChampagneGold, modifier = Modifier.size(36.dp))
                            Spacer(Modifier.height(10.dp))
                            Text("One-Time Axio CSV History Import", style = MaterialTheme.typography.titleLarge)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Upload your Axio export CSV once to migrate historical expenses, income, categories, tags, and notes. FinOS automatically skips personal metadata headers and the 'POWERED BY axio' footer, handles quoted commas, and stages every row for review before writing.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(14.dp))
                            Button(
                                onClick = onPickAxioCsv,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("onboarding_pick_axio_csv_button")
                            ) {
                                Text("Select Axio CSV File")
                            }
                            if (state.axioCsvImportedInSession) {
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    "Staged ${state.stagingItems.size} items ready for review in Step 4.",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = LuminousEmerald
                                )
                            }
                        }
                        Text(
                            "You can skip this step if you prefer starting fresh or importing via SMS, Gmail, and PDF statements.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    2 -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Icons.Rounded.Sms, contentDescription = null, tint = LuminousEmerald)
                                Text("Scan Banking & Card SMS Alerts", style = MaterialTheme.typography.titleMedium)
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Parses Kotak, ICICI, BOB, and BOBCARD transaction SMS with strict OTP exclusion and loss-averse deduplication.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(12.dp))
                            OutlinedButton(
                                onClick = {
                                    if (SmsInboxScanner.hasReadSmsPermission(context)) {
                                        onScanSms()
                                    } else {
                                        smsPermLauncher.launch(arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS))
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("onboarding_scan_sms_button")
                            ) {
                                Text("Scan Historical SMS")
                            }
                        }

                        FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Icons.Rounded.Email, contentDescription = null, tint = ElectricCyan)
                                Text("Connect Read-Only Gmail Alerts", style = MaterialTheme.typography.titleMedium)
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Uses strict gmail.readonly scope to capture real-time Kotak Cashback+ & BOBCARD Eterna purchase, payment, and Pre-EMI emails.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(12.dp))
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        when (val auth = GmailSyncService.requestGmailAuthorization(context)) {
                                            is GmailAuthStatus.Authorized -> onSyncGmailToken(auth.accessToken)
                                            is GmailAuthStatus.NeedsConsent -> gmailConsentLauncher.launch(
                                                IntentSenderRequest.Builder(auth.pendingIntent.intentSender).build()
                                            )
                                            is GmailAuthStatus.Error -> gmailStatusMsg = auth.message
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("onboarding_connect_gmail_button")
                            ) {
                                Text("Authorize Read-Only Gmail")
                            }
                            if (!gmailStatusMsg.isNullOrBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(gmailStatusMsg!!, style = MaterialTheme.typography.bodySmall, color = ChampagneGold)
                            }
                        }
                    }

                    else -> {
                        // Step 4: Interactive Staging Preview (PRD §5.2 — every count opens exact filterable diff!)
                        val countsByAction = state.stagingItems.groupingBy { it.action }.eachCount()
                        val filtered = if (selectedActionFilter == null) {
                            state.stagingItems
                        } else {
                            state.stagingItems.filter { it.action == selectedActionFilter }
                        }

                        Column(modifier = Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Staging Preview (${state.stagingItems.count { it.selected }} selected)",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                if (state.canUndoStaging) {
                                    TextButton(onClick = onUndoStaging) {
                                        Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "Undo", modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Undo")
                                    }
                                }
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                FilterChip(
                                    selected = selectedActionFilter == null,
                                    onClick = { selectedActionFilter = null },
                                    label = { Text("All (${state.stagingItems.size})") }
                                )
                                StagingAction.entries.filter { (countsByAction[it] ?: 0) > 0 }.forEach { action ->
                                    FilterChip(
                                        selected = selectedActionFilter == action,
                                        onClick = { selectedActionFilter = if (selectedActionFilter == action) null else action },
                                        label = { Text("${action.name} (${countsByAction[action]})") }
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            if (filtered.isEmpty()) {
                                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        "No staged transactions yet. Tap 'Launch FinOS Vault' to start with a clean zero-transaction ledger and add or sync transactions anytime.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                LazyColumn(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    contentPadding = PaddingValues(bottom = 12.dp)
                                ) {
                                    items(filtered, key = { it.id }) { item ->
                                        FinOsGlassCard(
                                            onClick = { editingStagingItem = item },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Checkbox(
                                                    checked = item.selected,
                                                    onCheckedChange = { onToggleStagingItem(item.id) }
                                                )
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween
                                                    ) {
                                                        Text(item.proposedTransaction.displayMerchant, style = MaterialTheme.typography.titleSmall)
                                                        Text(
                                                            MoneyFormatter.formatInr(item.proposedTransaction.amountPaise),
                                                            style = MaterialTheme.typography.labelLarge,
                                                            color = LuminousEmerald
                                                        )
                                                    }
                                                    Text(
                                                        "${DefaultCategories.nameFor(item.proposedTransaction.categoryId)} • ${item.action.name}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = ChampagneGold
                                                    )
                                                    Text(
                                                        item.reason,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (state.onboardingStep > 0) {
                    OutlinedButton(
                        onClick = { onStepChange(state.onboardingStep - 1) },
                        modifier = Modifier.height(50.dp)
                    ) {
                        Text("Back")
                    }
                } else {
                    Spacer(Modifier.width(1.dp))
                }

                if (state.onboardingStep < 3) {
                    Button(
                        onClick = { onStepChange(state.onboardingStep + 1) },
                        modifier = Modifier
                            .height(50.dp)
                            .testTag("onboarding_next_button")
                    ) {
                        Text("Continue")
                    }
                } else {
                    Button(
                        onClick = {
                            onCommitOnboarding(
                                displayName,
                                salaryCycleDay.toIntOrNull() ?: 1,
                                incomeLockEnabled,
                                appLockEnabled,
                                vaultPin.takeIf { it.length >= 4 },
                                includeStarterShells
                            )
                        },
                        enabled = !state.isBusy,
                        modifier = Modifier
                            .height(50.dp)
                            .testTag("onboarding_commit_button")
                    ) {
                        Text("Launch FinOS Vault", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    editingStagingItem?.let { item ->
        var editMerchant by remember(item) { mutableStateOf(item.proposedTransaction.displayMerchant) }
        var editCategory by remember(item) { mutableStateOf(item.proposedTransaction.categoryId) }
        var editAction by remember(item) { mutableStateOf(item.action) }

        AlertDialog(
            onDismissRequest = { editingStagingItem = null },
            title = { Text("Edit Staged Item") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = editMerchant,
                        onValueChange = { editMerchant = it },
                        label = { Text("Merchant") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Action", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(StagingAction.CREATE, StagingAction.MERGE, StagingAction.EXCLUDE, StagingAction.NEEDS_REVIEW).forEach { act ->
                            FilterChip(
                                selected = editAction == act,
                                onClick = { editAction = act },
                                label = { Text(act.name) }
                            )
                        }
                    }
                    Text("Category", style = MaterialTheme.typography.labelLarge)
                    LazyColumn(modifier = Modifier.height(140.dp)) {
                        items(DefaultCategories.all) { cat ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { editCategory = cat.id }
                                    .padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(cat.name, style = MaterialTheme.typography.bodyMedium)
                                if (editCategory == cat.id) {
                                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = LuminousEmerald, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    onUpdateStagingItem(item.id, editMerchant, editCategory, editAction)
                    editingStagingItem = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editingStagingItem = null }) { Text("Cancel") }
            }
        )
    }
}
