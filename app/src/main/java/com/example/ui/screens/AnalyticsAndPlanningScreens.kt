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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.domain.engine.EmiAccountingEngine
import com.example.domain.model.Budget
import com.example.domain.model.DefaultCategories
import com.example.domain.model.Direction
import com.example.domain.model.MoneyFormatter
import com.example.domain.model.SavingsGoal
import com.example.domain.model.TransactionKind
import com.example.ui.components.CategorySpendBarChart
import com.example.ui.components.FinOsGlassCard
import com.example.ui.components.MaskedMoneyText
import com.example.ui.components.SectionHeaderRow
import com.example.ui.components.StatusBadge
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CoralCrimson
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.LuminousEmerald
import com.example.viewmodel.FinOsUiState
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnalyticsScreen(
    state: FinOsUiState,
    onOpenCategory: (String) -> Unit,
    onOpenEmiManager: () -> Unit,
    onSaveBudget: (Budget) -> Unit,
    onSaveGoal: (SavingsGoal) -> Unit
) {
    var showAddBudget by remember { mutableStateOf(false) }
    var showAddGoal by remember { mutableStateOf(false) }

    val activeTx = state.activeTransactions
    val expenseTx = activeTx.filter { it.kind == TransactionKind.EXPENSE && it.direction == Direction.DR }
    val totalExpense = expenseTx.sumOf { it.amountPaise }
    val totalIncome = activeTx.filter { it.kind == TransactionKind.INCOME }.sumOf { it.amountPaise }
    val netSavings = totalIncome - totalExpense

    val byCategory = remember(expenseTx) {
        expenseTx.groupBy { it.categoryId }
            .map { (catId, list) -> Triple(catId, DefaultCategories.nameFor(catId), list.sumOf { it.amountPaise }) }
            .sortedByDescending { it.third }
    }

    val byChannel = remember(expenseTx) {
        expenseTx.groupBy { it.channel }
            .mapValues { (_, list) -> list.sumOf { it.amountPaise } }
            .entries.sortedByDescending { it.value }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("analytics_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text("Analytics & Planning", style = MaterialTheme.typography.headlineMedium)
        }

        // Cashflow Summary (Income & Net Savings strictly masked when Income Lock is active!)
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FinOsGlassCard(modifier = Modifier.weight(1f)) {
                    Text("INCOME", style = MaterialTheme.typography.labelSmall, color = LuminousEmerald)
                    Spacer(Modifier.height(4.dp))
                    MaskedMoneyText(amountPaise = totalIncome, masked = state.isIncomeMasked, color = LuminousEmerald, fontSizeSp = 18f)
                }
                FinOsGlassCard(modifier = Modifier.weight(1f)) {
                    Text("EXPENSE", style = MaterialTheme.typography.labelSmall, color = CoralCrimson)
                    Spacer(Modifier.height(4.dp))
                    MaskedMoneyText(amountPaise = totalExpense, masked = false, color = CoralCrimson, fontSizeSp = 18f)
                }
                FinOsGlassCard(modifier = Modifier.weight(1f)) {
                    Text("NET", style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
                    Spacer(Modifier.height(4.dp))
                    MaskedMoneyText(amountPaise = netSavings, masked = state.isIncomeMasked, color = ElectricCyan, fontSizeSp = 18f)
                }
            }
        }

        // Tappable Category Spend Breakdown Chart
        item {
            FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("Spend by Category (Tap to drill-down)", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                if (byCategory.isEmpty()) {
                    Text("No expenses recorded yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    CategorySpendBarChart(items = byCategory, onCategoryClick = onOpenCategory)
                }
            }
        }

        // Payment Channel Split
        if (byChannel.isNotEmpty()) {
            item {
                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("Spend by Payment Channel", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(10.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        byChannel.forEach { (channel, amt) ->
                            StatusBadge("$channel: ${MoneyFormatter.formatInr(amt)}", ElectricCyan)
                        }
                    }
                }
            }
        }

        // Budgets Section
        item {
            SectionHeaderRow(title = "Budgets", actionLabel = "+ Add", onActionClick = { showAddBudget = true })
        }
        if (state.budgets.isEmpty()) {
            item {
                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("No category budgets created yet. Tap '+ Add' to track monthly or salary-cycle spending limits.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            items(state.budgets, key = { it.id }) { budget ->
                val spent = expenseTx.filter { it.categoryId == budget.categoryId }.sumOf { it.amountPaise }
                val progress = (spent.toFloat() / budget.limitPaise.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
                val remaining = (budget.limitPaise - spent).coerceAtLeast(0L)
                FinOsGlassCard(onClick = { onOpenCategory(budget.categoryId) }, modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(budget.name, style = MaterialTheme.typography.titleSmall)
                        Text("${MoneyFormatter.formatInr(spent)} / ${MoneyFormatter.formatInr(budget.limitPaise)}", style = MaterialTheme.typography.labelMedium)
                    }
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { progress },
                        color = if (progress > 0.85f) CoralCrimson else LuminousEmerald,
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp))
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("Safe to spend: ${MoneyFormatter.formatInr(remaining)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        // Savings Goals Section
        item {
            SectionHeaderRow(title = "Savings Goals", actionLabel = "+ Add", onActionClick = { showAddGoal = true })
        }
        if (state.goals.isEmpty()) {
            item {
                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("Create savings targets for emergency fund, travel, or annual milestones.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            items(state.goals, key = { it.id }) { goal ->
                val pct = (goal.savedPaise.toFloat() / goal.targetPaise.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(goal.name, style = MaterialTheme.typography.titleSmall)
                        MaskedMoneyText(amountPaise = goal.savedPaise, masked = state.isIncomeMasked, color = LuminousEmerald, fontSizeSp = 14f)
                    }
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { pct },
                        color = ChampagneGold,
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp))
                    )
                    Spacer(Modifier.height(4.dp))
                    Text("Target: ${MoneyFormatter.formatInr(goal.targetPaise)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        item {
            OutlinedButton(onClick = onOpenEmiManager, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Text("Open EMI Manager & Cash vs EMI Simulator →")
            }
        }
    }

    if (showAddBudget) {
        var name by remember { mutableStateOf("") }
        var catId by remember { mutableStateOf("food_dining") }
        var limitStr by remember { mutableStateOf("10000") }
        AlertDialog(
            onDismissRequest = { showAddBudget = false },
            title = { Text("Create Budget") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Budget Name") }, singleLine = true)
                    OutlinedTextField(value = limitStr, onValueChange = { limitStr = it }, label = { Text("Limit (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DefaultCategories.all.take(8).forEach { cat ->
                            FilterChip(selected = catId == cat.id, onClick = { catId = cat.id; if (name.isBlank()) name = cat.name }, label = { Text(cat.name) })
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val paise = MoneyFormatter.parseAmountToPaise(limitStr) ?: return@Button
                    onSaveBudget(Budget("bud_${UUID.randomUUID().toString().take(8)}", state.profile.userId, name.ifBlank { DefaultCategories.nameFor(catId) }, catId, paise))
                    showAddBudget = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAddBudget = false }) { Text("Cancel") } }
        )
    }

    if (showAddGoal) {
        var name by remember { mutableStateOf("") }
        var targetStr by remember { mutableStateOf("100000") }
        var savedStr by remember { mutableStateOf("0") }
        AlertDialog(
            onDismissRequest = { showAddGoal = false },
            title = { Text("Create Savings Goal") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Goal Name") }, singleLine = true)
                    OutlinedTextField(value = targetStr, onValueChange = { targetStr = it }, label = { Text("Target (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                    OutlinedTextField(value = savedStr, onValueChange = { savedStr = it }, label = { Text("Saved So Far (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val target = MoneyFormatter.parseAmountToPaise(targetStr) ?: return@Button
                    val saved = MoneyFormatter.parseAmountToPaise(savedStr) ?: 0L
                    val deadline = System.currentTimeMillis() + 180L * 24L * 60L * 60L * 1000L
                    onSaveGoal(SavingsGoal("goal_${UUID.randomUUID().toString().take(8)}", state.profile.userId, name.ifBlank { "Goal" }, target, saved, deadline))
                    showAddGoal = false
                }, enabled = name.isNotBlank()) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAddGoal = false }) { Text("Cancel") } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmiManagerScreen(
    state: FinOsUiState,
    onBack: () -> Unit
) {
    var principalStr by remember { mutableStateOf("20000") }
    var rateStr by remember { mutableStateOf("15.99") }
    var tenureStr by remember { mutableStateOf("6") }
    var feeStr by remember { mutableStateOf("250") }

    val sim = remember(principalStr, rateStr, tenureStr, feeStr) {
        val p = MoneyFormatter.parseAmountToPaise(principalStr) ?: 2000000L
        val r = rateStr.toDoubleOrNull() ?: 15.99
        val m = tenureStr.toIntOrNull()?.coerceIn(1, 60) ?: 6
        val f = MoneyFormatter.parseAmountToPaise(feeStr) ?: 0L
        EmiAccountingEngine.simulateEmi(p, r, m, f)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("EMI Manager & Simulator") },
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
            item {
                SectionHeaderRow(title = "Active EMI Plans (${state.emiPlans.size})")
            }
            if (state.emiPlans.isEmpty()) {
                item {
                    FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "No active EMI plans parsed yet. BOBCARD Pre-EMI confirmation emails automatically create linked amortization schedules without double-counting principal as expense.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(state.emiPlans, key = { it.id }) { plan ->
                    val validation = remember(plan) { EmiAccountingEngine.validatePlan(plan) }
                    FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(plan.merchant, style = MaterialTheme.typography.titleMedium)
                            StatusBadge(if (validation.valid) "Verified" else "Check Schedule", if (validation.valid) LuminousEmerald else ChampagneGold)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Principal: ${MoneyFormatter.formatInr(plan.convertedPrincipalPaise)} • EMI: ${MoneyFormatter.formatInr(plan.regularEmiPaise)} × ${plan.tenureMonths}m",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            "Interest: ${MoneyFormatter.formatInr(plan.totalInterestPaise)} • Fee: ${MoneyFormatter.formatInr(plan.processingFeePaise)} • Est. 18% GST: ${MoneyFormatter.formatInr(plan.gstEstimatePaise)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = ChampagneGold
                        )
                    }
                }
            }

            // EMI vs Cash Simulator
            item {
                FinOsGlassCard(borderColor = ElectricCyan.copy(alpha = 0.5f), modifier = Modifier.fillMaxWidth()) {
                    Text("EMI vs Cash Cost Simulator", style = MaterialTheme.typography.titleLarge, color = ElectricCyan)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = principalStr, onValueChange = { principalStr = it }, label = { Text("Purchase (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f), singleLine = true)
                        OutlinedTextField(value = rateStr, onValueChange = { rateStr = it }, label = { Text("Rate (% p.a.)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f), singleLine = true)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = tenureStr, onValueChange = { tenureStr = it }, label = { Text("Months") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f), singleLine = true)
                        OutlinedTextField(value = feeStr, onValueChange = { feeStr = it }, label = { Text("Proc. Fee (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f), singleLine = true)
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Monthly EMI: ${MoneyFormatter.formatInr(sim.monthlyEmiPaise)}", style = MaterialTheme.typography.titleMedium, color = LuminousEmerald)
                    Text("Total Interest: ${MoneyFormatter.formatInr(sim.totalInterestPaise)} | Est. 18% GST: ${MoneyFormatter.formatInr(sim.estimatedGstPaise)}", style = MaterialTheme.typography.bodySmall)
                    Text("Extra Financing Cost vs Paying Cash: +${MoneyFormatter.formatInr(sim.extraCostOverCashPaise)}", style = MaterialTheme.typography.titleSmall, color = CoralCrimson)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AskFinOsScreen(
    state: FinOsUiState,
    onBack: () -> Unit,
    onAskQuestion: (String) -> Unit
) {
    var input by remember { mutableStateOf("") }
    val quickPrompts = listOf(
        "Break down my top expense categories",
        "Which credit card earned me more rewards?",
        "Summarize my Kotak vs BOBCARD spending",
        "Spot any duplicate or review-queue alerts"
    )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = LuminousEmerald)
                        Text("Ask FinOS")
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            if (state.isIncomeMasked) {
                FinOsGlassCard(
                    borderColor = ChampagneGold.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Lock, contentDescription = null, tint = ChampagneGold, modifier = Modifier.size(16.dp))
                        Text(
                            "Privacy Shield Active: Income, credits & balances are redacted from Gemini queries until Income Lock is unlocked.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ChampagneGold
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            if (state.aiMessages.isEmpty()) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Ask grounded questions about your exact ledger:", style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        quickPrompts.forEach { q ->
                            SuggestionChip(
                                onClick = { onAskQuestion(q) },
                                label = { Text(q) }
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(state.aiMessages, key = { it.id }) { msg ->
                        FinOsGlassCard(
                            containerColor = if (msg.isUser) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f) else MaterialTheme.colorScheme.surface,
                            borderColor = if (msg.error != null) CoralCrimson else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (msg.isUser) "You" else "FinOS Intelligence",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (msg.isUser) LuminousEmerald else ElectricCyan
                            )
                            Spacer(Modifier.height(4.dp))
                            if (msg.error != null) {
                                Text(msg.error, style = MaterialTheme.typography.bodyMedium, color = CoralCrimson)
                            } else if (msg.isStreaming && msg.text.isBlank()) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Text("Analyzing ledger...", style = MaterialTheme.typography.bodySmall)
                                }
                            } else {
                                Text(msg.text, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("Ask about spend, rewards, EMIs...") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f).testTag("ask_finos_input")
                )
                IconButton(
                    onClick = {
                        if (input.isNotBlank()) {
                            onAskQuestion(input)
                            input = ""
                        }
                    },
                    enabled = !state.aiGenerating && input.isNotBlank(),
                    modifier = Modifier.size(48.dp).testTag("ask_finos_send_button")
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Send question", tint = LuminousEmerald)
                }
            }
        }
    }
}
