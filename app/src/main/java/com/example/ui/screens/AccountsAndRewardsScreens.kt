package com.example.ui.screens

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.domain.engine.RewardRuleEngine
import com.example.domain.model.AccountType
import com.example.domain.model.DefaultCategories
import com.example.domain.model.FinancialAccount
import com.example.domain.model.MoneyFormatter
import com.example.domain.model.TransactionKind
import com.example.ui.components.AccountIconBadge
import com.example.ui.components.FinOsGlassCard
import com.example.ui.components.MaskedMoneyText
import com.example.ui.components.MetallicCreditCard
import com.example.ui.components.SectionHeaderRow
import com.example.ui.components.StatusBadge
import com.example.ui.components.TransactionRowCard
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CoralCrimson
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.FinOsMonoStyle
import com.example.ui.theme.LuminousEmerald
import com.example.viewmodel.FinOsUiState
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AccountsScreen(
    state: FinOsUiState,
    onOpenAccount: (String) -> Unit,
    onOpenRewardsHub: () -> Unit,
    onSaveAccount: (FinancialAccount) -> Unit
) {
    var showAddDialog by remember { mutableStateOf(false) }

    val savingsAndCash = state.accounts.filter { (it.accountType == AccountType.SAVINGS || it.accountType == AccountType.CASH) && !it.archived }
    val creditCards = state.accounts.filter { it.accountType == AccountType.CREDIT_CARD && !it.archived }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddDialog = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("add_account_fab")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Add Bank Account or Credit Card")
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 84.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                SectionHeaderRow(title = "Credit Cards", actionLabel = "Rewards & Rules", onActionClick = onOpenRewardsHub)
            }
            if (creditCards.isEmpty()) {
                item {
                    FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                        Text("No credit cards configured yet. Tap + to add Kotak Cashback+, BOBCARD Eterna, or any new card.")
                    }
                }
            } else {
                items(creditCards, key = { it.id }) { card ->
                    val cardTx = state.activeTransactions.filter { it.accountId == card.id && it.kind == TransactionKind.EXPENSE }
                    MetallicCreditCard(
                        account = card,
                        cycleSpendPaise = cardTx.sumOf { it.amountPaise },
                        expectedPointsScaled = cardTx.mapNotNull { it.bankConfirmedPointsScaled ?: it.expectedRewardPointsScaled }.sum(),
                        onClick = { onOpenAccount(card.id) }
                    )
                }
            }

            item {
                Spacer(Modifier.height(4.dp))
                SectionHeaderRow(title = "Bank Accounts & Cash")
            }
            items(savingsAndCash, key = { it.id }) { acc ->
                val txCount = state.activeTransactions.count { it.accountId == acc.id }
                FinOsGlassCard(
                    onClick = { onOpenAccount(acc.id) },
                    modifier = Modifier.fillMaxWidth().testTag("account_card_${acc.id}")
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        AccountIconBadge(isCard = false, tint = LuminousEmerald)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(acc.accountName, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${acc.institution} ${if (acc.maskedSuffix.isNotBlank()) "••${acc.maskedSuffix}" else ""} • $txCount tx",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        MaskedMoneyText(
                            amountPaise = acc.balancePaise,
                            masked = state.isIncomeMasked,
                            color = LuminousEmerald,
                            fontSizeSp = 16f
                        )
                    }
                }
            }

            // Strictly isolated Term Deposits / FD Assets (never mixed into expenses!)
            if (state.fixedDeposits.isNotEmpty()) {
                item {
                    SectionHeaderRow(title = "Term Deposits / Fixed Assets (Isolated)")
                }
                items(state.fixedDeposits, key = { it.accountNumber }) { fd ->
                    FinOsGlassCard(
                        borderColor = ElectricCyan.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Savings, contentDescription = null, tint = ElectricCyan)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("BOB FD ••${fd.accountNumber.takeLast(4)}", style = MaterialTheme.typography.titleMedium)
                                Text("Matures ${fd.maturityDate} • ROI ${fd.roiPercent}%", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            MaskedMoneyText(amountPaise = fd.depositAmountPaise, masked = state.isIncomeMasked, color = ElectricCyan)
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        var name by remember { mutableStateOf("") }
        var institution by remember { mutableStateOf("Kotak Mahindra Bank") }
        var suffix by remember { mutableStateOf("") }
        var limitStr by remember { mutableStateOf("") }
        var type by remember { mutableStateOf(AccountType.SAVINGS) }

        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("Add Account / Credit Card") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Account / Card Name") }, singleLine = true)
                    OutlinedTextField(value = institution, onValueChange = { institution = it }, label = { Text("Institution (Kotak, BOB, ICICI, BOBCARD)") }, singleLine = true)
                    OutlinedTextField(value = suffix, onValueChange = { if (it.length <= 4) suffix = it }, label = { Text("Last 4 Digits (optional)") }, singleLine = true)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(AccountType.SAVINGS, AccountType.CREDIT_CARD, AccountType.CASH).forEach { t ->
                            FilterChip(selected = type == t, onClick = { type = t }, label = { Text(t.name.replace('_', ' ')) })
                        }
                    }
                    if (type == AccountType.CREDIT_CARD) {
                        OutlinedTextField(
                            value = limitStr,
                            onValueChange = { limitStr = it },
                            label = { Text("Credit Limit (₹)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val id = "acc_${UUID.randomUUID().toString().take(8)}"
                        val limitPaise = MoneyFormatter.parseAmountToPaise(limitStr) ?: 0L
                        onSaveAccount(
                            FinancialAccount(
                                id = id,
                                userId = state.profile.userId,
                                institution = institution.trim().ifBlank { "Bank" },
                                accountName = name.trim().ifBlank { "Account" },
                                accountType = type,
                                maskedSuffix = suffix.trim(),
                                aliases = if (suffix.isNotBlank()) listOf(suffix.trim()) else emptyList(),
                                creditLimitPaise = limitPaise,
                                availableLimitPaise = limitPaise
                            )
                        )
                        showAddDialog = false
                    },
                    enabled = name.isNotBlank()
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAddDialog = false }) { Text("Cancel") } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountDetailScreen(
    accountId: String,
    state: FinOsUiState,
    onBack: () -> Unit,
    onOpenTransaction: (String) -> Unit,
    onOpenRewardRuleEditor: (String) -> Unit,
    onUpdateAccount: (FinancialAccount) -> Unit
) {
    val account = state.accounts.firstOrNull { it.id == accountId }
    val txs = state.activeTransactions.filter { it.accountId == accountId }
    var showEditLimit by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(account?.accountName ?: "Account") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { innerPadding ->
        if (account == null) return@Scaffold
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text(account.institution.uppercase(), style = MaterialTheme.typography.labelSmall, color = LuminousEmerald)
                    Spacer(Modifier.height(6.dp))
                    MaskedMoneyText(
                        amountPaise = if (account.accountType == AccountType.CREDIT_CARD) txs.filter { it.kind == TransactionKind.EXPENSE }.sumOf { it.amountPaise } else account.balancePaise,
                        masked = account.accountType != AccountType.CREDIT_CARD && state.isIncomeMasked,
                        fontSizeSp = 26f,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showEditLimit = true }) {
                            Text(if (account.accountType == AccountType.CREDIT_CARD) "Edit Suffix / Limit" else "Edit Suffix / Balance")
                        }
                        if (account.accountType == AccountType.CREDIT_CARD) {
                            Button(onClick = { onOpenRewardRuleEditor(account.id) }) {
                                Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Reward Rules")
                            }
                        }
                    }
                }
            }
            items(txs, key = { it.id }) { tx ->
                TransactionRowCard(
                    tx = tx,
                    accountName = account.accountName,
                    incomeMasked = state.isIncomeMasked,
                    onClick = { onOpenTransaction(tx.id) }
                )
            }
        }
    }

    if (showEditLimit && account != null) {
        var suffix by remember { mutableStateOf(account.maskedSuffix) }
        var amountStr by remember {
            val initVal = if (account.accountType == AccountType.CREDIT_CARD) account.creditLimitPaise else account.balancePaise
            mutableStateOf(if (initVal > 0) (initVal / 100).toString() else "")
        }
        AlertDialog(
            onDismissRequest = { showEditLimit = false },
            title = { Text("Configure ${account.accountName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = suffix, onValueChange = { if (it.length <= 4) suffix = it }, label = { Text("Account/Card Last 4 Digits") }, singleLine = true)
                    OutlinedTextField(
                        value = amountStr,
                        onValueChange = { amountStr = it },
                        label = { Text(if (account.accountType == AccountType.CREDIT_CARD) "Credit Limit (₹)" else "Verified Balance (₹)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val paise = MoneyFormatter.parseAmountToPaise(amountStr) ?: 0L
                    val updated = if (account.accountType == AccountType.CREDIT_CARD) {
                        account.copy(maskedSuffix = suffix.trim(), creditLimitPaise = paise, aliases = (account.aliases + suffix.trim()).filter { it.isNotBlank() }.distinct())
                    } else {
                        account.copy(maskedSuffix = suffix.trim(), balancePaise = paise, aliases = (account.aliases + suffix.trim()).filter { it.isNotBlank() }.distinct())
                    }
                    onUpdateAccount(updated)
                    showEditLimit = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showEditLimit = false }) { Text("Cancel") } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CardRewardsScreen(
    state: FinOsUiState,
    onBack: () -> Unit,
    onOpenRuleEditor: (String) -> Unit
) {
    var simAmountStr by remember { mutableStateOf("2500") }
    var simCategory by remember { mutableStateOf("groceries") }
    var simChannel by remember { mutableStateOf("CARD_ONLINE") }

    val activeRules = state.rewardRules.filter { it.active }
    val simAmountPaise = MoneyFormatter.parseAmountToPaise(simAmountStr) ?: 250000L
    val recommendations = remember(simAmountPaise, simCategory, simChannel, activeRules) {
        RewardRuleEngine.compareCardsForPurchase(simAmountPaise, simCategory, simChannel, activeRules)
    }
    val creditCards = state.accounts.filter { it.accountType == AccountType.CREDIT_CARD }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Card Rewards & Optimizer") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Pre-Purchase Best Card Optimizer
            item {
                FinOsGlassCard(
                    borderColor = ChampagneGold.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = ChampagneGold)
                        Text("Best Card Before You Pay", style = MaterialTheme.typography.titleLarge, color = ChampagneGold)
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = simAmountStr,
                        onValueChange = { simAmountStr = it },
                        label = { Text("Planned Spend (₹)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("optimizer_amount_input")
                    )
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("groceries", "food_dining", "shopping", "fuel", "travel", "entertainment").forEach { cat ->
                            FilterChip(
                                selected = simCategory == cat,
                                onClick = { simCategory = cat },
                                label = { Text(DefaultCategories.nameFor(cat)) }
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("CARD_ONLINE", "CARD_POS", "UPI", "INTERNATIONAL").forEach { ch ->
                            FilterChip(selected = simChannel == ch, onClick = { simChannel = ch }, label = { Text(ch) })
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    if (recommendations.isEmpty()) {
                        Text(
                            "No active credit card reward policies yet. Configure a card below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        recommendations.forEachIndexed { idx, rec ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "${if (idx == 0) "★ BEST: " else ""}${rec.cardName}",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (idx == 0) LuminousEmerald else MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(rec.rationale, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                StatusBadge(
                                    label = String.format("%.2f%%", rec.effectiveReturnPercent),
                                    tint = if (idx == 0) LuminousEmerald else ChampagneGold
                                )
                            }
                        }
                    }
                }
            }

            // Per-Card Rule Configuration & Reconciliation Cards
            item {
                SectionHeaderRow(title = "Versioned Card Policies")
            }
            items(creditCards, key = { it.id }) { card ->
                val cardRules = state.rewardRules.filter { it.cardAccountId == card.id }.sortedByDescending { it.effectiveFromMs }
                val activeRule = cardRules.firstOrNull { it.active }
                val cardTxs = state.activeTransactions.filter { it.accountId == card.id }
                val estPts = cardTxs.mapNotNull { it.expectedRewardPointsScaled }.sum()
                val confirmedPts = cardTxs.mapNotNull { it.bankConfirmedPointsScaled }.sum()

                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(card.accountName, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Active Policy: ${activeRule?.versionTag ?: "Unconfigured"} (${cardRules.size} version(s))",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(
                            onClick = { onOpenRuleEditor(card.id) },
                            modifier = Modifier.testTag("edit_rules_${card.id}")
                        ) {
                            Text("Edit Rules")
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("ESTIMATED (LEDGER)", style = MaterialTheme.typography.labelSmall, color = ChampagneGold)
                            Text(MoneyFormatter.formatPoints(estPts), style = FinOsMonoStyle, fontWeight = FontWeight.Bold)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("BANK-CONFIRMED ROWS", style = MaterialTheme.typography.labelSmall, color = LuminousEmerald)
                            Text(MoneyFormatter.formatPoints(confirmedPts), style = FinOsMonoStyle, fontWeight = FontWeight.Bold, color = LuminousEmerald)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RewardRuleEditorScreen(
    cardAccountId: String,
    state: FinOsUiState,
    onBack: () -> Unit,
    onPublishVersion: (cardAccountId: String, cardName: String, versionTag: String, ruleJson: String, sourceRef: String) -> RewardRuleEngine.RuleValidationResult
) {
    val clipboard = LocalClipboardManager.current
    val card = state.accounts.firstOrNull { it.id == cardAccountId }
    val cardName = card?.accountName ?: "Credit Card"
    val history = state.rewardRules.filter { it.cardAccountId == cardAccountId }.sortedByDescending { it.effectiveFromMs }
    val currentActive = history.firstOrNull { it.active }

    var versionTag by remember(currentActive) { mutableStateOf("v2026.${history.size + 1}") }
    var sourceRef by remember(currentActive) { mutableStateOf(currentActive?.sourceReference ?: "Updated official issuer MITC") }
    var ruleJson by remember(currentActive) {
        mutableStateOf(
            currentActive?.ruleJson ?: if (cardName.contains("BOB", true)) {
                RewardRuleEngine.defaultBobCardEternaJson
            } else {
                RewardRuleEngine.defaultKotakCashbackPlusJson
            }
        )
    }
    var validationResult by remember { mutableStateOf<RewardRuleEngine.RuleValidationResult?>(null) }
    var copiedPrompt by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Reward Rules: $cardName") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            FinOsGlassCard(borderColor = LuminousEmerald.copy(alpha = 0.45f), modifier = Modifier.fillMaxWidth()) {
                Text("Immutable Historical Versioning", style = MaterialTheme.typography.titleSmall, color = LuminousEmerald)
                Text(
                    "Publishing a new declarative JSON policy closes the previous version at today's timestamp so past transactions keep their exact historical reward calculations forever. Executable code is rejected.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Copyable PRD §21 AI Rule Generator Prompt
            FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("PRD §21 Card Policy Generator Prompt", style = MaterialTheme.typography.titleSmall, color = ChampagneGold)
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(RewardRuleEngine.reusableRuleGeneratorPrompt))
                            copiedPrompt = true
                        },
                        modifier = Modifier.testTag("copy_rule_prompt_button")
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (copiedPrompt) "Copied!" else "Copy Prompt")
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Paste this prompt into any AI assistant when you get a new credit card or when Kotak/BOBCARD updates its reward T&Cs to produce schema-valid JSON.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            OutlinedTextField(
                value = versionTag,
                onValueChange = { versionTag = it },
                label = { Text("New Immutable Version Tag") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = sourceRef,
                onValueChange = { sourceRef = it },
                label = { Text("Policy Source Reference / MITC Link") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = ruleJson,
                onValueChange = {
                    ruleJson = it
                    validationResult = null
                },
                label = { Text("Declarative Reward Policy JSON") },
                minLines = 10,
                maxLines = 22,
                textStyle = FinOsMonoStyle,
                modifier = Modifier.fillMaxWidth().testTag("reward_rule_json_input")
            )

            validationResult?.let { res ->
                FinOsGlassCard(
                    borderColor = if (res.valid) LuminousEmerald else CoralCrimson,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (res.valid) {
                        Text("Validation Passed! Policy is declarative and safe.", color = LuminousEmerald, style = MaterialTheme.typography.titleSmall)
                    } else {
                        Text("Validation Errors:", color = CoralCrimson, style = MaterialTheme.typography.titleSmall)
                        res.errors.forEach { Text("• $it", color = CoralCrimson, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { validationResult = RewardRuleEngine.validateAndParsePolicy(ruleJson) },
                    modifier = Modifier.weight(1f).height(50.dp)
                ) { Text("Validate JSON") }
                Button(
                    onClick = {
                        val res = onPublishVersion(cardAccountId, cardName, versionTag, ruleJson, sourceRef)
                        validationResult = res
                        if (res.valid) onBack()
                    },
                    modifier = Modifier.weight(1f).height(50.dp).testTag("publish_reward_rule_button")
                ) { Text("Activate Version") }
            }

            if (history.isNotEmpty()) {
                SectionHeaderRow(title = "Policy Version History (${history.size})")
                history.forEach { ver ->
                    FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(ver.versionTag, style = MaterialTheme.typography.titleSmall)
                            StatusBadge(if (ver.active) "ACTIVE" else "HISTORICAL", if (ver.active) LuminousEmerald else ElectricCyan)
                        }
                        Text(
                            "Effective: ${MoneyFormatter.formatDate(ver.effectiveFromMs)} → ${ver.effectiveToMs?.let { MoneyFormatter.formatDate(it) } ?: "Present"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(ver.sourceReference, style = MaterialTheme.typography.labelSmall, color = ChampagneGold)
                    }
                }
            }
        }
    }
}
