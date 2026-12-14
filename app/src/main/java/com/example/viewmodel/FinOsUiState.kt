package com.example.viewmodel

import com.example.data.local.PendingIngestionFailureEntity
import com.example.data.local.SyncDiagnosticEntity
import com.example.domain.model.Budget
import com.example.domain.model.CategoryRule
import com.example.domain.model.EmiPlan
import com.example.domain.model.FinancialAccount
import com.example.domain.model.LedgerTransaction
import com.example.domain.model.OwnerProfile
import com.example.domain.model.RewardRuleVersion
import com.example.domain.model.SavingsGoal
import com.example.domain.model.StagingItem
import com.example.domain.model.StatementRecord
import com.example.domain.model.TransactionSource
import com.example.domain.parser.StatementPdfParser

enum class CategoryUpdateScope {
    ONLY_THIS,
    THIS_AND_FUTURE,
    ALSO_PAST_SELECTED
}

data class CategoryPromptState(
    val transaction: LedgerTransaction,
    val newCategoryId: String,
    val matchingHistorical: List<LedgerTransaction>
)

data class PendingPdfPasswordRequest(
    val fileName: String,
    val pdfBytes: ByteArray,
    val errorHint: String? = null
)

data class AiChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val isStreaming: Boolean = false,
    val usedFallback: Boolean = false,
    val error: String? = null,
    val privacyRedacted: Boolean = true
)

data class FinOsUiState(
    val isLoading: Boolean = true,
    val syncError: String? = null,
    val statusBanner: String? = null,
    val profile: OwnerProfile = OwnerProfile(),
    val accounts: List<FinancialAccount> = emptyList(),
    val transactions: List<LedgerTransaction> = emptyList(),
    val sources: List<TransactionSource> = emptyList(),
    val rewardRules: List<RewardRuleVersion> = emptyList(),
    val emiPlans: List<EmiPlan> = emptyList(),
    val budgets: List<Budget> = emptyList(),
    val goals: List<SavingsGoal> = emptyList(),
    val categoryRules: List<CategoryRule> = emptyList(),
    val statements: List<StatementRecord> = emptyList(),
    val fixedDeposits: List<StatementPdfParser.FixedDepositSummary> = emptyList(),
    val syncDiagnostics: List<SyncDiagnosticEntity> = emptyList(),
    val pendingFailures: List<PendingIngestionFailureEntity> = emptyList(),
    val appUnlocked: Boolean = true,
    val incomeUnlocked: Boolean = false,
    val incomeUnlockedAtMs: Long = 0L,
    val isBusy: Boolean = false,
    val onboardingStep: Int = 0,
    val stagingItems: List<StagingItem> = emptyList(),
    val stagingDiscoveredAccounts: List<FinancialAccount> = emptyList(),
    val canUndoStaging: Boolean = false,
    val axioCsvImportedInSession: Boolean = false,
    val pendingCategoryPrompt: CategoryPromptState? = null,
    val pendingPdfPassword: PendingPdfPasswordRequest? = null,
    val aiMessages: List<AiChatMessage> = emptyList(),
    val aiGenerating: Boolean = false,
    val periodicGmailSyncEnabled: Boolean = false
) {
    val activeTransactions: List<LedgerTransaction>
        get() = transactions.filter { !it.archived }.sortedByDescending { it.transactionTimeMs }

    val reviewQueueTransactions: List<LedgerTransaction>
        get() = activeTransactions.filter { it.status == com.example.domain.model.TransactionStatus.NEEDS_REVIEW }

    val isIncomeMasked: Boolean
        get() = profile.incomeLockEnabled && !incomeUnlocked
}
