package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.domain.model.AccountType
import com.example.domain.model.DefaultCategories
import com.example.domain.model.Direction
import com.example.domain.model.MoneyFormatter
import com.example.domain.model.TransactionKind
import com.example.ui.components.FinOsGlassCard
import com.example.ui.components.IncomeLockPill
import com.example.ui.components.MaskedMoneyText
import com.example.ui.components.MetallicCreditCard
import com.example.ui.components.SectionHeaderRow
import com.example.ui.components.TransactionRowCard
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CoralCrimson
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.FinOsMonoStyle
import com.example.ui.theme.LuminousEmerald
import com.example.viewmodel.FinOsUiState
import java.util.Calendar

@Composable
fun HomeScreen(
    state: FinOsUiState,
    onToggleIncomeLock: () -> Unit,
    onAddManualTx: () -> Unit,
    onUploadPdf: () -> Unit,
    onOpenAskFinOs: () -> Unit,
    onOpenSyncCenter: () -> Unit,
    onOpenReviewQueue: () -> Unit,
    onOpenActivity: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenRewards: () -> Unit,
    onOpenEmiManager: () -> Unit,
    onOpenTransaction: (String) -> Unit,
    onOpenAccount: (String) -> Unit,
    onOpenCategory: (String) -> Unit
) {
    val activeTx = state.activeTransactions
    val monthStartMs = Calendar.getInstance().apply {
        set(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    val monthlyExpensePaise = activeTx
        .filter { it.kind == TransactionKind.EXPENSE && it.direction == Direction.DR && it.transactionTimeMs >= monthStartMs }
        .sumOf { it.amountPaise }
    val allTimeExpensePaise = activeTx
        .filter { it.kind == TransactionKind.EXPENSE && it.direction == Direction.DR }
        .sumOf { it.amountPaise }
    val displayExpensePaise = if (monthlyExpensePaise > 0L) monthlyExpensePaise else allTimeExpensePaise
    val expenseLabel = if (monthlyExpensePaise > 0L) "THIS MONTH SPEND" else "TRACKED SPEND"

    val totalBankBalancePaise = state.accounts
        .filter { it.accountType == AccountType.SAVINGS || it.accountType == AccountType.CASH }
        .sumOf { it.balancePaise }
    val totalFdPaise = state.fixedDeposits.sumOf { it.depositAmountPaise }
    val totalNetLiquidPaise = totalBankBalancePaise + totalFdPaise

    val totalEstPointsScaled = activeTx.mapNotNull { it.bankConfirmedPointsScaled ?: it.expectedRewardPointsScaled }.sum()
    val totalEstValuePaise = activeTx.mapNotNull { it.expectedRewardValuePaise }.sum()
    val accountsById = state.accounts.associateBy { it.id }
    val creditCards = state.accounts.filter { it.accountType == AccountType.CREDIT_CARD && !it.archived }
    val reviewCount = state.reviewQueueTransactions.size

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("home_screen_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Hero Banner + Greeting + Biometric Income Lock Chip
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_finos_hero_1797253606690),
                    contentDescription = "FinOS Obsidian Command Center",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0x8805070A), Color(0xEE05070A))
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "FINOS VAULT",
                                style = MaterialTheme.typography.labelSmall,
                                color = LuminousEmerald
                            )
                            Text(
                                text = "Hello, ${state.profile.displayName}",
                                style = MaterialTheme.typography.headlineMedium,
                                color = Color.White
                            )
                        }
                        IncomeLockPill(
                            isMasked = state.isIncomeMasked,
                            onClick = onToggleIncomeLock
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenAccounts),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Column {
                            Text(
                                text = "PROTECTED NET BALANCE",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF94A3B8)
                            )
                            MaskedMoneyText(
                                amountPaise = totalNetLiquidPaise,
                                masked = state.isIncomeMasked,
                                color = Color.White,
                                fontSizeSp = 28f,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = "${state.accounts.size} Accounts →",
                            style = MaterialTheme.typography.labelLarge,
                            color = LuminousEmerald
                        )
                    }
                }
            }
        }

        // Review Queue Banner if items await owner confirmation
        if (reviewCount > 0) {
            item {
                FinOsGlassCard(
                    onClick = onOpenReviewQueue,
                    borderColor = ChampagneGold.copy(alpha = 0.7f),
                    containerColor = ChampagneGold.copy(alpha = 0.08f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("home_review_queue_banner")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = ChampagneGold)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("$reviewCount item(s) need confirmation", style = MaterialTheme.typography.titleMedium, color = ChampagneGold)
                            Text(
                                "Ambiguous duplicates or suffix-less BOB credits preserved safely — tap to review.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Dual Tappable KPI Strip: Spend + Expected Rewards
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FinOsGlassCard(
                    onClick = onOpenActivity,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("kpi_spend_card")
                ) {
                    Text(expenseLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    MaskedMoneyText(
                        amountPaise = displayExpensePaise,
                        masked = false,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSizeSp = 20f,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text("${activeTx.size} ledger entries", style = MaterialTheme.typography.bodySmall, color = ElectricCyan)
                }

                FinOsGlassCard(
                    onClick = onOpenRewards,
                    borderColor = ChampagneGold.copy(alpha = 0.45f),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("kpi_rewards_card")
                ) {
                    Text("CARD REWARDS", style = MaterialTheme.typography.labelSmall, color = ChampagneGold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = MoneyFormatter.formatPoints(totalEstPointsScaled),
                        style = FinOsMonoStyle.copy(fontSize = 19.sp, fontWeight = FontWeight.Bold),
                        color = ChampagneGold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Est. ${MoneyFormatter.formatInr(totalEstValuePaise)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Quick Actions Bar
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    QuickActionTile("Add Entry", Icons.Rounded.Add, LuminousEmerald, "quick_add_tx", onAddManualTx)
                }
                item {
                    QuickActionTile("PDF Statement", Icons.Rounded.Description, ChampagneGold, "quick_pdf_upload", onUploadPdf)
                }
                item {
                    QuickActionTile("Ask FinOS", Icons.Rounded.AutoAwesome, ElectricCyan, "quick_ask_finos", onOpenAskFinOs)
                }
                item {
                    QuickActionTile("Sync Now", Icons.Rounded.Sync, LuminousEmerald, "quick_sync_now", onOpenSyncCenter)
                }
            }
        }

        // Credit Cards Carousel (Kotak Cashback+ & BOBCARD RuPay Eterna)
        if (creditCards.isNotEmpty()) {
            item {
                SectionHeaderRow(title = "Credit Cards", actionLabel = "Rewards Hub", onActionClick = onOpenRewards)
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(creditCards, key = { it.id }) { card ->
                        val cardTxs = activeTx.filter { it.accountId == card.id && it.kind == TransactionKind.EXPENSE }
                        val spend = cardTxs.sumOf { it.amountPaise }
                        val pts = cardTxs.mapNotNull { it.bankConfirmedPointsScaled ?: it.expectedRewardPointsScaled }.sum()
                        MetallicCreditCard(
                            account = card,
                            cycleSpendPaise = spend,
                            expectedPointsScaled = pts,
                            onClick = { onOpenAccount(card.id) },
                            modifier = Modifier.width(305.dp)
                        )
                    }
                }
            }
        }

        // Budgets Summary
        if (state.budgets.isNotEmpty()) {
            item {
                SectionHeaderRow(title = "Active Budgets")
            }
            items(state.budgets.take(3), key = { it.id }) { budget ->
                val spent = activeTx
                    .filter { it.kind == TransactionKind.EXPENSE && it.categoryId == budget.categoryId && it.transactionTimeMs >= monthStartMs }
                    .sumOf { it.amountPaise }
                val progress = (spent.toFloat() / budget.limitPaise.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
                FinOsGlassCard(
                    onClick = { onOpenCategory(budget.categoryId) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(budget.name, style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${MoneyFormatter.formatInr(spent)} / ${MoneyFormatter.formatInr(budget.limitPaise)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (progress > 0.85f) CoralCrimson else LuminousEmerald
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { progress },
                        color = if (progress > 0.85f) CoralCrimson else LuminousEmerald,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                }
            }
        }

        // Active EMIs Card
        if (state.emiPlans.isNotEmpty()) {
            item {
                FinOsGlassCard(onClick = onOpenEmiManager, modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("Active EMI Obligations", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${state.emiPlans.size} active plan(s) • Principal separated from interest & GST",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            MoneyFormatter.formatInr(state.emiPlans.sumOf { it.regularEmiPaise }) + "/mo",
                            style = MaterialTheme.typography.labelLarge,
                            color = ChampagneGold
                        )
                    }
                }
            }
        }

        // Recent Activity
        item {
            SectionHeaderRow(title = "Recent Activity", actionLabel = "See All", onActionClick = onOpenActivity)
        }
        if (activeTx.isEmpty()) {
            item {
                FinOsGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("Your ledger is cleanly initialized.", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "No sample or fake transactions are seeded. Tap 'Add Entry', upload a Kotak/BOB/ICICI/BOBCARD PDF statement, or sync SMS/Gmail in Sync Center.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(activeTx.take(8), key = { it.id }) { tx ->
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

@Composable
private fun QuickActionTile(
    label: String,
    icon: ImageVector,
    tint: Color,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = tint.copy(alpha = 0.12f),
        modifier = Modifier.testTag(tag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(18.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}
