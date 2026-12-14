package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.model.DefaultCategories
import com.example.domain.model.Direction
import com.example.domain.model.FinancialAccount
import com.example.domain.model.LedgerTransaction
import com.example.domain.model.MoneyFormatter
import com.example.domain.model.TransactionKind
import com.example.domain.model.TransactionStatus
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CoralCrimson
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.FinOsMonoStyle
import com.example.ui.theme.LuminousEmerald
import com.example.viewmodel.CategoryPromptState
import com.example.viewmodel.CategoryUpdateScope
import com.example.viewmodel.PendingPdfPasswordRequest

@Composable
fun FinOsGlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    borderColor: Color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
    containerColor: Color = MaterialTheme.colorScheme.surface,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(18.dp)
    val baseModifier = modifier
        .clip(shape)
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)

    Surface(
        modifier = baseModifier,
        shape = shape,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 1.dp
    ) {
        Column(modifier = Modifier.padding(16.dp), content = content)
    }
}

@Composable
fun MaskedMoneyText(
    amountPaise: Long,
    masked: Boolean,
    modifier: Modifier = Modifier,
    showSign: Boolean = false,
    color: Color = MaterialTheme.colorScheme.onSurface,
    fontSizeSp: Float = 16f,
    fontWeight: FontWeight = FontWeight.SemiBold
) {
    Text(
        text = MoneyFormatter.formatInr(amountPaise, showSign = showSign, masked = masked),
        style = FinOsMonoStyle.copy(fontSize = fontSizeSp.sp, fontWeight = fontWeight),
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

@Composable
fun IncomeLockPill(
    isMasked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (isMasked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primaryContainer
    val fg = if (isMasked) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onPrimaryContainer
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = bg,
        border = BorderStroke(1.dp, fg.copy(alpha = 0.35f)),
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag("income_lock_toggle_button")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = if (isMasked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                contentDescription = if (isMasked) "Unlock hidden income and balances" else "Lock income and balances",
                tint = fg,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = if (isMasked) "Income Masked" else "Unlocked",
                style = MaterialTheme.typography.labelLarge,
                color = fg
            )
        }
    }
}

@Composable
fun StatusBadge(
    label: String,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = tint.copy(alpha = 0.14f),
        border = BorderStroke(0.75.dp, tint.copy(alpha = 0.45f)),
        modifier = modifier
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            maxLines = 1
        )
    }
}

@Composable
fun TransactionRowCard(
    tx: LedgerTransaction,
    accountName: String,
    incomeMasked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hideAmount = incomeMasked && tx.requiresIncomeUnlock
    val amountColor = when {
        tx.kind == TransactionKind.TRANSFER || tx.kind == TransactionKind.CARD_PAYMENT -> ElectricCyan
        tx.direction == Direction.CR -> LuminousEmerald
        else -> MaterialTheme.colorScheme.onSurface
    }
    val statusColor = when (tx.status) {
        TransactionStatus.STATEMENT_VERIFIED -> LuminousEmerald
        TransactionStatus.CORROBORATED -> ElectricCyan
        TransactionStatus.NEEDS_REVIEW -> ChampagneGold
        TransactionStatus.REVERSED -> CoralCrimson
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    FinOsGlassCard(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .testTag("tx_row_${tx.id}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(amountColor.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = when {
                        tx.kind == TransactionKind.TRANSFER || tx.kind == TransactionKind.CARD_PAYMENT -> Icons.Rounded.SwapHoriz
                        tx.direction == Direction.CR -> Icons.Rounded.ArrowDownward
                        else -> Icons.Rounded.ArrowUpward
                    },
                    contentDescription = tx.kind.name,
                    tint = amountColor,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = tx.displayMerchant,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${DefaultCategories.nameFor(tx.categoryId)} • $accountName",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusBadge(
                        label = when (tx.status) {
                            TransactionStatus.STATEMENT_VERIFIED -> "Verified"
                            TransactionStatus.CORROBORATED -> "${tx.sourceCount} Sources"
                            TransactionStatus.NEEDS_REVIEW -> "Review"
                            TransactionStatus.MANUAL -> "Manual"
                            else -> "Pending"
                        },
                        tint = statusColor
                    )
                    val rpScaled = tx.bankConfirmedPointsScaled ?: tx.expectedRewardPointsScaled
                    if (rpScaled != null && rpScaled > 0L) {
                        StatusBadge(
                            label = (if (tx.bankConfirmedPointsScaled != null) "★ " else "~") + MoneyFormatter.formatPoints(rpScaled),
                            tint = ChampagneGold
                        )
                    }
                    if (tx.location != null) {
                        Icon(
                            imageVector = Icons.Rounded.Place,
                            contentDescription = "Has location pin",
                            tint = ElectricCyan,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                MaskedMoneyText(
                    amountPaise = if (tx.direction == Direction.DR) -tx.amountPaise else tx.amountPaise,
                    masked = hideAmount,
                    showSign = true,
                    color = amountColor,
                    fontSizeSp = 15f
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = MoneyFormatter.formatDate(tx.transactionTimeMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun MetallicCreditCard(
    account: FinancialAccount,
    cycleSpendPaise: Long,
    expectedPointsScaled: Long,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isBob = account.institution.contains("BOB", ignoreCase = true)
    val gradient = if (isBob) {
        Brush.linearGradient(listOf(Color(0xFF1F160A), Color(0xFF3A280A), Color(0xFF121822)))
    } else {
        Brush.linearGradient(listOf(Color(0xFF07231C), Color(0xFF0E3D2F), Color(0xFF0C121D)))
    }
    val accent = if (isBob) ChampagneGold else LuminousEmerald

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(gradient)
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .padding(18.dp)
            .testTag("credit_card_${account.id}")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = account.institution.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = accent
                    )
                    Text(
                        text = account.accountName,
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.CreditCard,
                    contentDescription = "Credit card",
                    tint = accent,
                    modifier = Modifier.size(28.dp)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("TRACKED SPEND", style = MaterialTheme.typography.labelSmall, color = Color(0xFF94A3B8))
                    MaskedMoneyText(
                        amountPaise = cycleSpendPaise,
                        masked = false,
                        color = Color.White,
                        fontSizeSp = 19f,
                        fontWeight = FontWeight.Bold
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("EST. REWARDS", style = MaterialTheme.typography.labelSmall, color = Color(0xFF94A3B8))
                    Text(
                        text = MoneyFormatter.formatPoints(expectedPointsScaled),
                        style = FinOsMonoStyle.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold),
                        color = ChampagneGold
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (account.maskedSuffix.isNotBlank()) "•••• ${account.maskedSuffix}" else "Tap to configure suffix & limit",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFFCBD5E1)
                )
                if (account.creditLimitPaise > 0L) {
                    val util = ((cycleSpendPaise.toDouble() / account.creditLimitPaise.toDouble()) * 100.0).toInt().coerceIn(0, 100)
                    StatusBadge(label = "$util% Util", tint = if (util > 70) CoralCrimson else accent)
                } else {
                    StatusBadge(label = account.cardNetwork ?: "Rewards Active", tint = accent)
                }
            }
        }
    }
}

/** Interactive horizontal bar visualization for top categories (tappable drill-down). */
@Composable
fun CategorySpendBarChart(
    items: List<Triple<String, String, Long>>, // (categoryId, categoryName, amountPaise)
    onCategoryClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val total = items.sumOf { it.third }.coerceAtLeast(1L)
    val palette = listOf(LuminousEmerald, ChampagneGold, ElectricCyan, CoralCrimson, Color(0xFFA78BFA))

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items.take(6).forEachIndexed { idx, (catId, name, amt) ->
            val ratio = (amt.toFloat() / total.toFloat()).coerceIn(0.02f, 1f)
            val color = palette[idx % palette.size]
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onCategoryClick(catId) }
                    .padding(vertical = 4.dp)
                    .testTag("chart_cat_$catId")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        text = "${MoneyFormatter.formatInr(amt)} (${(ratio * 100).toInt()}%)",
                        style = MaterialTheme.typography.labelMedium,
                        color = color
                    )
                }
                Spacer(Modifier.height(6.dp))
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                ) {
                    drawRoundRect(
                        color = color.copy(alpha = 0.16f),
                        topLeft = Offset.Zero,
                        size = Size(size.width, size.height),
                        cornerRadius = CornerRadius(12f, 12f)
                    )
                    drawRoundRect(
                        color = color,
                        topLeft = Offset.Zero,
                        size = Size(size.width * ratio, size.height),
                        cornerRadius = CornerRadius(12f, 12f)
                    )
                }
            }
        }
    }
}

/**
 * Axio-style 3-way Category Edit Confirmation Dialog (PRD §8.2):
 * 1. Only this transaction
 * 2. This + future transactions from merchant (Prospective default)
 * 3. Also selected past matching transactions (shows exact checklist — never silently mutates history!)
 */
@Composable
fun AxioCategoryConfirmationDialog(
    prompt: CategoryPromptState,
    onDismiss: () -> Unit,
    onConfirm: (CategoryUpdateScope, Set<String>) -> Unit
) {
    var selectedScope by remember(prompt) { mutableStateOf(CategoryUpdateScope.THIS_AND_FUTURE) }
    var selectedPastIds by remember(prompt) {
        mutableStateOf(prompt.matchingHistorical.map { it.id }.toSet())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = LuminousEmerald) },
        title = { Text("Update Category Scope") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Changing '${prompt.transaction.displayMerchant}' to ${DefaultCategories.nameFor(prompt.newCategoryId)}.",
                    style = MaterialTheme.typography.bodyMedium
                )
                ScopeRadioOption(
                    selected = selectedScope == CategoryUpdateScope.ONLY_THIS,
                    title = "Only this transaction",
                    subtitle = "No rule learned; history untouched.",
                    onClick = { selectedScope = CategoryUpdateScope.ONLY_THIS }
                )
                ScopeRadioOption(
                    selected = selectedScope == CategoryUpdateScope.THIS_AND_FUTURE,
                    title = "This & future transactions (Recommended)",
                    subtitle = "Saves merchant rule prospectively; past records stay intact.",
                    onClick = { selectedScope = CategoryUpdateScope.THIS_AND_FUTURE }
                )
                if (prompt.matchingHistorical.isNotEmpty()) {
                    ScopeRadioOption(
                        selected = selectedScope == CategoryUpdateScope.ALSO_PAST_SELECTED,
                        title = "Also update ${prompt.matchingHistorical.size} matching past transactions",
                        subtitle = "Review & toggle exact past records below:",
                        onClick = { selectedScope = CategoryUpdateScope.ALSO_PAST_SELECTED }
                    )
                    if (selectedScope == CategoryUpdateScope.ALSO_PAST_SELECTED) {
                        LazyColumn(modifier = Modifier.heightIn(max = 160.dp)) {
                            items(prompt.matchingHistorical, key = { it.id }) { pastTx ->
                                val checked = pastTx.id in selectedPastIds
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selectedPastIds = if (checked) selectedPastIds - pastTx.id else selectedPastIds + pastTx.id
                                        }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { isChecked ->
                                            selectedPastIds = if (isChecked) selectedPastIds + pastTx.id else selectedPastIds - pastTx.id
                                        }
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${MoneyFormatter.formatDate(pastTx.transactionTimeMs)} • ${MoneyFormatter.formatInr(pastTx.amountPaise)}",
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                        Text(
                                            text = "Current: ${DefaultCategories.nameFor(pastTx.categoryId)}",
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
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selectedScope, selectedPastIds) },
                modifier = Modifier.testTag("confirm_category_scope_button")
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun ScopeRadioOption(
    selected: Boolean,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun PdfPasswordDialog(
    request: PendingPdfPasswordRequest,
    onDismiss: () -> Unit,
    onSubmit: (String, Boolean) -> Unit
) {
    var password by remember(request) { mutableStateOf("") }
    var saveToVault by remember(request) { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Lock, contentDescription = null, tint = ChampagneGold) },
        title = { Text("Decrypt Statement PDF") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Enter the bank statement password for '${request.fileName}'. Decryption happens strictly on-device.",
                    style = MaterialTheme.typography.bodyMedium
                )
                if (!request.errorHint.isNullOrBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = CoralCrimson, modifier = Modifier.size(16.dp))
                        Text(request.errorHint, style = MaterialTheme.typography.bodySmall, color = CoralCrimson)
                    }
                }
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("PDF Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pdf_password_input")
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { saveToVault = !saveToVault }
                ) {
                    Checkbox(checked = saveToVault, onCheckedChange = { saveToVault = it })
                    Text(
                        text = "Save encrypted in Android Keystore for future statements",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(password, saveToVault) },
                enabled = password.isNotBlank(),
                modifier = Modifier.testTag("pdf_password_submit_button")
            ) {
                Text("Unlock & Parse")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun SectionHeaderRow(
    title: String,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )
        if (actionLabel != null && onActionClick != null) {
            TextButton(onClick = onActionClick) {
                Text(actionLabel, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
fun AccountIconBadge(isCard: Boolean, tint: Color) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(tint.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (isCard) Icons.Rounded.CreditCard else Icons.Rounded.AccountBalance,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
fun VerifiedCheckInline(label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = LuminousEmerald, modifier = Modifier.size(14.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = LuminousEmerald)
    }
}
