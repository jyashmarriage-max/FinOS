package com.example.ui.screens

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.domain.model.DefaultCategories
import com.example.domain.model.Direction
import com.example.domain.model.FinancialAccount
import com.example.domain.model.LedgerTransaction
import com.example.domain.model.LocationEvidence
import com.example.domain.model.MoneyFormatter
import com.example.domain.model.TransactionKind
import com.example.domain.model.TransactionStatus
import com.example.ui.components.FinOsGlassCard
import com.example.ui.components.MaskedMoneyText
import com.example.ui.components.StatusBadge
import com.example.ui.components.TransactionRowCard
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CoralCrimson
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.LuminousEmerald
import com.example.viewmodel.FinOsUiState
import org.json.JSONObject

@Composable
fun ActivityScreen(
    state: FinOsUiState,
    onAddManualTx: () -> Unit,
    onOpenTransaction: (String) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("ALL") } // ALL, EXPENSE, CREDIT, VERIFIED, REVIEW
    var selectedAccountId by remember { mutableStateOf<String?>(null) }

    val accountsById = state.accounts.associateBy { it.id }
    val filtered = remember(state.activeTransactions, searchQuery, selectedFilter, selectedAccountId) {
        state.activeTransactions.filter { tx ->
            val matchesQuery = searchQuery.isBlank() ||
                tx.displayMerchant.contains(searchQuery, true) ||
                tx.rawDescription.contains(searchQuery, true) ||
                DefaultCategories.nameFor(tx.categoryId).contains(searchQuery, true) ||
                (tx.referenceId?.contains(searchQuery, true) == true) ||
                (tx.note?.contains(searchQuery, true) == true)
            val matchesFilter = when (selectedFilter) {
                "EXPENSE" -> tx.kind == TransactionKind.EXPENSE && tx.direction == Direction.DR
                "CREDIT" -> tx.direction == Direction.CR
                "VERIFIED" -> tx.status == TransactionStatus.STATEMENT_VERIFIED
                "REVIEW" -> tx.status == TransactionStatus.NEEDS_REVIEW
                else -> true
            }
            val matchesAccount = selectedAccountId == null || tx.accountId == selectedAccountId
            matchesQuery && matchesFilter && matchesAccount
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            FloatingActionButton(
                onClick = onAddManualTx,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("activity_add_tx_fab")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Add manual transaction")
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(12.dp))
            Text("Activity Ledger", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                placeholder = { Text("Search merchant, UPI ref, note, category...") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("activity_search_input")
            )
            Spacer(Modifier.height(10.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val filters = listOf("ALL" to "All", "EXPENSE" to "Expenses", "CREDIT" to "Credits", "VERIFIED" to "Statement Verified", "REVIEW" to "Needs Review")
                items(filters) { (key, label) ->
                    FilterChip(
                        selected = selectedFilter == key,
                        onClick = { selectedFilter = key },
                        label = { Text(label) }
                    )
                }
            }
            if (state.accounts.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 6.dp)
                ) {
                    item {
                        FilterChip(
                            selected = selectedAccountId == null,
                            onClick = { selectedAccountId = null },
                            label = { Text("All Accounts") }
                        )
                    }
                    items(state.accounts, key = { it.id }) { acc ->
                        FilterChip(
                            selected = selectedAccountId == acc.id,
                            onClick = { selectedAccountId = if (selectedAccountId == acc.id) null else acc.id },
                            label = { Text(acc.accountName) }
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (filtered.isEmpty()) {
                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("No matching transactions", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Adjust your filters or tap + to add an entry.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 84.dp)
                ) {
                    items(filtered, key = { it.id }) { tx ->
                        TransactionRowCard(
                            tx = tx,
                            accountName = accountsById[tx.accountId]?.accountName ?: tx.accountId,
                            incomeMasked = state.isIncomeMasked,
                            onClick = { onOpenTransaction(tx.id) }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TransactionDetailScreen(
    txId: String,
    state: FinOsUiState,
    onBack: () -> Unit,
    onEditTx: (LedgerTransaction) -> Unit,
    onRequestCategoryChange: (LedgerTransaction, String) -> Unit,
    onUpdateLocation: (LedgerTransaction, LocationEvidence?) -> Unit,
    onArchiveTx: (LedgerTransaction) -> Unit,
    onOpenMerchant: (String) -> Unit,
    onOpenAccount: (String) -> Unit,
    onOpenCategory: (String) -> Unit
) {
    val context = LocalContext.current
    val tx = state.transactions.firstOrNull { it.id == txId }
    var showCategoryPicker by remember { mutableStateOf(false) }
    var showRewardTrace by remember { mutableStateOf(false) }
    var showLocationEditor by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Transaction Detail") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (tx != null) {
                        IconButton(
                            onClick = { onEditTx(tx) },
                            modifier = Modifier.testTag("tx_detail_edit_button")
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = "Edit transaction")
                        }
                        IconButton(onClick = {
                            onArchiveTx(tx)
                            onBack()
                        }) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Archive transaction", tint = CoralCrimson)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { innerPadding ->
        if (tx == null) {
            Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                Text("Transaction not found.")
            }
            return@Scaffold
        }

        val account = state.accounts.firstOrNull { it.id == tx.accountId }
        val linkedSources = state.sources.filter { tx.id in it.transactionIds }
        val hideAmount = state.isIncomeMasked && tx.requiresIncomeUnlock

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Primary Summary Header
            item {
                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusBadge(label = tx.status.name.replace('_', ' '), tint = LuminousEmerald)
                        StatusBadge(label = tx.kind.name.replace('_', ' '), tint = ElectricCyan)
                    }
                    Spacer(Modifier.height(12.dp))
                    MaskedMoneyText(
                        amountPaise = if (tx.direction == Direction.DR) -tx.amountPaise else tx.amountPaise,
                        masked = hideAmount,
                        showSign = true,
                        fontSizeSp = 30f,
                        fontWeight = FontWeight.Bold,
                        color = if (tx.direction == Direction.CR) LuminousEmerald else MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenMerchant(tx.displayMerchant) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.Storefront, contentDescription = null, tint = ChampagneGold, modifier = Modifier.size(18.dp))
                        Text(tx.displayMerchant, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                        Text("→", color = ChampagneGold)
                    }
                    Text(
                        text = MoneyFormatter.formatDateTime(tx.transactionTimeMs),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Drill-down Accounting & Category Card
            item {
                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("Accounting & Classification", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(10.dp))
                    DetailLinkRow("Account", account?.accountName ?: tx.accountId) { onOpenAccount(tx.accountId) }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                    DetailLinkRow("Category (Tap to drill-down)", DefaultCategories.nameFor(tx.categoryId)) {
                        onOpenCategory(tx.categoryId)
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { showCategoryPicker = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("change_category_button")
                    ) {
                        Text("Change Category (Axio 3-Way Scope)")
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                    DetailMetaRow("Payment Channel", tx.channel)
                    if (!tx.referenceId.isNullOrBlank()) DetailMetaRow("UPI / Bank Ref", tx.referenceId)
                    if (!tx.bankCategory.isNullOrBlank()) DetailMetaRow("Bank Statement Category", tx.bankCategory)
                    if (!tx.note.isNullOrBlank()) DetailMetaRow("Owner Note", tx.note)
                    if (tx.tags.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            tx.tags.forEach { StatusBadge("#$it", ElectricCyan) }
                        }
                    }
                }
            }

            // Credit Card Reward Calculation Breakdown Card (tappable trace!)
            if (tx.expectedRewardPointsScaled != null || tx.bankConfirmedPointsScaled != null) {
                item {
                    FinOsGlassCard(
                        onClick = { showRewardTrace = true },
                        borderColor = ChampagneGold.copy(alpha = 0.55f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("reward_trace_card")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = ChampagneGold)
                                Text("Reward Breakdown", style = MaterialTheme.typography.titleMedium, color = ChampagneGold)
                            }
                            StatusBadge(tx.rewardReconciliationStatus.name.replace('_', ' '), ChampagneGold)
                        }
                        Spacer(Modifier.height(10.dp))
                        tx.expectedRewardPointsScaled?.let {
                            DetailMetaRow("Estimated Points", MoneyFormatter.formatPoints(it))
                        }
                        tx.expectedRewardValuePaise?.let {
                            DetailMetaRow("Estimated Value", MoneyFormatter.formatInr(it))
                        }
                        tx.bankConfirmedPointsScaled?.let {
                            DetailMetaRow("Bank-Confirmed Row Points", MoneyFormatter.formatPoints(it))
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Tap to view full rule-version calculation trace →",
                            style = MaterialTheme.typography.labelSmall,
                            color = ChampagneGold
                        )
                    }
                }
            }

            // Interactive Location Pin Card (PRD §12.4)
            item {
                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Place, contentDescription = null, tint = ElectricCyan)
                            Text("Location Evidence", style = MaterialTheme.typography.titleMedium)
                        }
                        TextButton(onClick = { showLocationEditor = true }) {
                            Text(if (tx.location == null) "Add Pin" else "Edit")
                        }
                    }
                    val loc = tx.location
                    if (loc == null) {
                        Text(
                            "No location attached. Enable opt-in live capture in Settings or tap Add Pin manually.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(loc.label, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Coords: ${String.format("%.5f", loc.latitude)}, ${String.format("%.5f", loc.longitude)} • Source: ${loc.source} • ±${loc.accuracyMeters.toInt()}m",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = {
                                    val geoUri = Uri.parse("geo:${loc.latitude},${loc.longitude}?q=${loc.latitude},${loc.longitude}(${Uri.encode(tx.displayMerchant)})")
                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, geoUri)) }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Open Maps")
                            }
                            TextButton(onClick = { onUpdateLocation(tx, null) }) {
                                Text("Remove", color = CoralCrimson)
                            }
                        }
                    }
                }
            }

            // Immutable Raw Source Evidence & Audit Trail
            item {
                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("Source Provenance (${linkedSources.size})", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    if (linkedSources.isEmpty()) {
                        Text(
                            "Raw description: ${tx.rawDescription}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        linkedSources.forEach { src ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    StatusBadge(src.sourceType.name, ElectricCyan)
                                    Text(
                                        MoneyFormatter.formatDateTime(src.receivedAtMs),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text("Sender: ${src.sender}", style = MaterialTheme.typography.labelMedium)
                                Text(
                                    src.rawPayload,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (!src.gmailDeepLink.isNullOrBlank()) {
                                    TextButton(onClick = {
                                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(src.gmailDeepLink))) }
                                    }) {
                                        Text("Open Original Gmail Message →")
                                    }
                                }
                                if (!src.diagnosticNote.isNullOrBlank()) {
                                    Text(src.diagnosticNote, style = MaterialTheme.typography.labelSmall, color = ChampagneGold)
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                        }
                    }
                }
            }
        }
    }

    // Category Picker -> Triggers Axio 3-Way Confirmation Dialog in MainActivity
    if (showCategoryPicker && tx != null) {
        AlertDialog(
            onDismissRequest = { showCategoryPicker = false },
            title = { Text("Select Category") },
            text = {
                LazyColumn(modifier = Modifier.height(320.dp)) {
                    items(DefaultCategories.all) { cat ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showCategoryPicker = false
                                    onRequestCategoryChange(tx, cat.id)
                                }
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(cat.name, style = MaterialTheme.typography.bodyLarge)
                            if (cat.id == tx.categoryId) StatusBadge("Current", LuminousEmerald)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showCategoryPicker = false }) { Text("Close") } }
        )
    }

    // Reward Trace Modal
    if (showRewardTrace && tx != null) {
        val steps = remember(tx.rewardTraceJson) {
            try {
                val arr = JSONObject(tx.rewardTraceJson ?: "{}").optJSONArray("steps")
                if (arr != null) (0 until arr.length()).map { arr.optString(it) } else emptyList()
            } catch (_: Exception) {
                emptyList()
            }
        }
        AlertDialog(
            onDismissRequest = { showRewardTrace = false },
            title = { Text("Reward Calculation Trace") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Rule Version ID: ${tx.rewardRuleVersionId ?: "Default"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = ChampagneGold
                    )
                    if (steps.isEmpty()) {
                        Text("Detailed calculation steps will appear once evaluated by an active card reward rule.")
                    } else {
                        steps.forEachIndexed { i, step ->
                            Text("${i + 1}. $step", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = { Button(onClick = { showRewardTrace = false }) { Text("Done") } }
        )
    }

    // Manual Location Pin Editor
    if (showLocationEditor && tx != null) {
        var label by remember { mutableStateOf(tx.location?.label ?: tx.displayMerchant) }
        var latStr by remember { mutableStateOf(tx.location?.latitude?.toString() ?: "") }
        var lngStr by remember { mutableStateOf(tx.location?.longitude?.toString() ?: "") }
        AlertDialog(
            onDismissRequest = { showLocationEditor = false },
            title = { Text("Edit Location Pin") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("Place Label") }, singleLine = true)
                    OutlinedTextField(value = latStr, onValueChange = { latStr = it }, label = { Text("Latitude") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                    OutlinedTextField(value = lngStr, onValueChange = { lngStr = it }, label = { Text("Longitude") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val lat = latStr.toDoubleOrNull()
                    val lng = lngStr.toDoubleOrNull()
                    if (lat != null && lng != null) {
                        onUpdateLocation(
                            tx,
                            LocationEvidence(lat, lng, label.ifBlank { tx.displayMerchant }, 10f, System.currentTimeMillis(), "MANUAL_PIN", confirmed = true)
                        )
                    }
                    showLocationEditor = false
                }) { Text("Save Pin") }
            },
            dismissButton = { TextButton(onClick = { showLocationEditor = false }) { Text("Cancel") } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MerchantProfileScreen(
    merchantName: String,
    state: FinOsUiState,
    onBack: () -> Unit,
    onOpenTransaction: (String) -> Unit
) {
    val accountsById = state.accounts.associateBy { it.id }
    val matching = state.activeTransactions.filter { it.displayMerchant.equals(merchantName, true) }
    val totalSpend = matching.filter { it.direction == Direction.DR }.sumOf { it.amountPaise }
    val totalPoints = matching.mapNotNull { it.bankConfirmedPointsScaled ?: it.expectedRewardPointsScaled }.sum()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(merchantName) },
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("MERCHANT LIFETIME SUMMARY", style = MaterialTheme.typography.labelSmall, color = ChampagneGold)
                    Spacer(Modifier.height(6.dp))
                    MaskedMoneyText(amountPaise = totalSpend, masked = false, fontSizeSp = 24f, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${matching.size} transaction(s) • Est. Rewards: ${MoneyFormatter.formatPoints(totalPoints)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            items(matching, key = { it.id }) { tx ->
                TransactionRowCard(
                    tx = tx,
                    accountName = accountsById[tx.accountId]?.accountName ?: tx.accountId,
                    incomeMasked = state.isIncomeMasked,
                    onClick = { onOpenTransaction(tx.id) }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryDetailScreen(
    categoryId: String,
    state: FinOsUiState,
    onBack: () -> Unit,
    onOpenTransaction: (String) -> Unit
) {
    val accountsById = state.accounts.associateBy { it.id }
    val matching = state.activeTransactions.filter { it.categoryId == categoryId }
    val totalSpend = matching.filter { it.direction == Direction.DR }.sumOf { it.amountPaise }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(DefaultCategories.nameFor(categoryId)) },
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("CATEGORY TOTAL", style = MaterialTheme.typography.labelSmall, color = LuminousEmerald)
                    Spacer(Modifier.height(6.dp))
                    MaskedMoneyText(amountPaise = totalSpend, masked = false, fontSizeSp = 24f, fontWeight = FontWeight.Bold)
                    Text("${matching.size} transaction(s)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(matching, key = { it.id }) { tx ->
                TransactionRowCard(
                    tx = tx,
                    accountName = accountsById[tx.accountId]?.accountName ?: tx.accountId,
                    incomeMasked = state.isIncomeMasked,
                    onClick = { onOpenTransaction(tx.id) }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TransactionEditorDialog(
    accounts: List<FinancialAccount>,
    existingTx: LedgerTransaction? = null,
    onDismiss: () -> Unit,
    onSave: (
        accountId: String,
        direction: Direction,
        kind: TransactionKind,
        amountPaise: Long,
        merchant: String,
        categoryId: String,
        channel: String,
        note: String?,
        tags: List<String>,
        existingId: String?
    ) -> Unit
) {
    var merchant by remember { mutableStateOf(existingTx?.displayMerchant.orEmpty()) }
    var amountStr by remember {
        mutableStateOf(
            existingTx?.let { String.format("%.2f", it.amountPaise / 100.0) }.orEmpty()
        )
    }
    var direction by remember { mutableStateOf(existingTx?.direction ?: Direction.DR) }
    var kind by remember { mutableStateOf(existingTx?.kind ?: TransactionKind.EXPENSE) }
    var selectedAccountId by remember { mutableStateOf(existingTx?.accountId ?: accounts.firstOrNull()?.id.orEmpty()) }
    var categoryId by remember { mutableStateOf(existingTx?.categoryId ?: "food_dining") }
    var channel by remember { mutableStateOf(existingTx?.channel ?: "UPI") }
    var note by remember { mutableStateOf(existingTx?.note.orEmpty()) }
    var tagsRaw by remember { mutableStateOf(existingTx?.tags?.joinToString(", ").orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existingTx == null) "Add Transaction" else "Edit Transaction") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = merchant,
                    onValueChange = { merchant = it },
                    label = { Text("Merchant / Payee") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("tx_editor_merchant")
                )
                OutlinedTextField(
                    value = amountStr,
                    onValueChange = { amountStr = it },
                    label = { Text("Amount (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("tx_editor_amount")
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = direction == Direction.DR && kind == TransactionKind.EXPENSE,
                        onClick = { direction = Direction.DR; kind = TransactionKind.EXPENSE },
                        label = { Text("Expense") }
                    )
                    FilterChip(
                        selected = direction == Direction.CR && kind == TransactionKind.INCOME,
                        onClick = { direction = Direction.CR; kind = TransactionKind.INCOME; categoryId = "income_salary" },
                        label = { Text("Income") }
                    )
                    FilterChip(
                        selected = kind == TransactionKind.TRANSFER,
                        onClick = { kind = TransactionKind.TRANSFER; categoryId = "transfer" },
                        label = { Text("Transfer") }
                    )
                    FilterChip(
                        selected = kind == TransactionKind.CARD_PAYMENT,
                        onClick = { kind = TransactionKind.CARD_PAYMENT; categoryId = "card_payment" },
                        label = { Text("Card Bill") }
                    )
                }
                Text("Account", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    accounts.forEach { acc ->
                        FilterChip(
                            selected = selectedAccountId == acc.id,
                            onClick = { selectedAccountId = acc.id },
                            label = { Text(acc.accountName) }
                        )
                    }
                }
                Text("Category", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DefaultCategories.all.take(10).forEach { cat ->
                        FilterChip(
                            selected = categoryId == cat.id,
                            onClick = { categoryId = cat.id },
                            label = { Text(cat.name) }
                        )
                    }
                }
                Text("Channel", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("UPI", "CARD_ONLINE", "CARD_POS", "NETBANKING", "CASH").forEach { ch ->
                        FilterChip(selected = channel == ch, onClick = { channel = ch }, label = { Text(ch) })
                    }
                }
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Note (optional)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = tagsRaw, onValueChange = { tagsRaw = it }, label = { Text("Tags (comma-separated)") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val paise = MoneyFormatter.parseAmountToPaise(amountStr) ?: return@Button
                    val tags = tagsRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                    onSave(
                        selectedAccountId.ifBlank { "acc_cash_wallet" },
                        direction,
                        kind,
                        paise,
                        merchant,
                        categoryId,
                        channel,
                        note,
                        tags,
                        existingTx?.id
                    )
                    onDismiss()
                },
                enabled = merchant.isNotBlank() && (MoneyFormatter.parseAmountToPaise(amountStr) ?: 0L) > 0L,
                modifier = Modifier.testTag("tx_editor_save_button")
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun DetailLinkRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("$value →", style = MaterialTheme.typography.titleSmall, color = LuminousEmerald)
    }
}

@Composable
private fun DetailMetaRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}
