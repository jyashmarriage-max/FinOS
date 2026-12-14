package com.example.ai

import com.example.domain.model.DefaultCategories
import com.example.domain.model.Direction
import com.example.domain.model.EmiPlan
import com.example.domain.model.FinancialAccount
import com.example.domain.model.LedgerTransaction
import com.example.domain.model.MoneyFormatter
import com.example.domain.model.RewardRuleVersion
import com.example.domain.model.TransactionKind
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout

/**
 * Natural-Language Spend Intelligence powered by Firebase AI Logic (`Firebase.ai`).
 *
 * - Strictly lazy model initialization (never in constructor/init so configureAppCheck runs first).
 * - Uses `gemini-4-hydrogen` (ThinkingLevel.LOW) with automatic split-timeout failover to
 *   `gemini-3.5-flash-lite` (ThinkingLevel.MINIMAL).
 * - Privacy-First Redaction: When Income Lock is active (incomeUnlocked = false), all credit/income
 *   transactions, savings balances, and net-worth numbers are completely redacted before leaving device!
 * - Deterministic accounting stays authoritative: Gemini answers grounded strictly on supplied ledger facts.
 */
class FinOsAiService {

    private val primaryModel: GenerativeModel by lazy {
        Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = generationConfig {
                temperature = 0.2f
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            },
            systemInstruction = content {
                text(SYSTEM_PROMPT)
            }
        )
    }

    private val fallbackModel: GenerativeModel by lazy {
        Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                temperature = 0.2f
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            },
            systemInstruction = content {
                text(SYSTEM_PROMPT)
            }
        )
    }

    sealed interface StreamChunk {
        data class Delta(val accumulatedText: String) : StreamChunk
        data class Complete(val finalText: String, val usedFallback: Boolean) : StreamChunk
        data class Failure(val errorMessage: String) : StreamChunk
    }

    fun askLedgerStream(
        question: String,
        transactions: List<LedgerTransaction>,
        accounts: List<FinancialAccount>,
        emiPlans: List<EmiPlan>,
        rewardRules: List<RewardRuleVersion>,
        incomeUnlocked: Boolean
    ): Flow<StreamChunk> = flow {
        val contextBlock = buildPrivacySafeLedgerContext(
            transactions = transactions,
            accounts = accounts,
            emiPlans = emiPlans,
            rewardRules = rewardRules,
            incomeUnlocked = incomeUnlocked
        )
        val prompt = buildString {
            appendLine("=== FINOS DETERMINISTIC LEDGER SNAPSHOT ===")
            appendLine(contextBlock)
            appendLine("=== OWNER QUESTION ===")
            appendLine(question.trim())
        }

        val buffer = StringBuilder()
        var succeeded = false
        try {
            withTimeout(25_000L) {
                primaryModel.generateContentStream(prompt).collect { chunk ->
                    val piece = chunk.text
                    if (!piece.isNullOrEmpty()) {
                        buffer.append(piece)
                        emit(StreamChunk.Delta(buffer.toString()))
                    }
                }
            }
            if (buffer.isNotEmpty()) {
                succeeded = true
                emit(StreamChunk.Complete(buffer.toString(), usedFallback = false))
            }
        } catch (e: CancellationException) {
            if (e !is TimeoutCancellationException) throw e
        } catch (_: Exception) {
            // Fall through to fast fallback model
        }

        if (!succeeded) {
            buffer.clear()
            try {
                withTimeout(35_000L) {
                    fallbackModel.generateContentStream(prompt).collect { chunk ->
                        val piece = chunk.text
                        if (!piece.isNullOrEmpty()) {
                            buffer.append(piece)
                            emit(StreamChunk.Delta(buffer.toString()))
                        }
                    }
                }
                if (buffer.isNotEmpty()) {
                    emit(StreamChunk.Complete(buffer.toString(), usedFallback = true))
                } else {
                    emit(StreamChunk.Failure("FinOS AI returned an empty response. Please try rephrasing your question."))
                }
            } catch (e: CancellationException) {
                if (e !is TimeoutCancellationException) throw e
                emit(StreamChunk.Failure("AI request timed out. Please check your connection and try again."))
            } catch (e: Exception) {
                emit(StreamChunk.Failure(e.localizedMessage ?: "Unable to reach Gemini right now. Please try again."))
            }
        }
    }

    /**
     * Builds a compact, exact-paise grounded ledger summary.
     * Strictly strips/redacts credits, income, salary, and balances when `incomeUnlocked == false`.
     */
    fun buildPrivacySafeLedgerContext(
        transactions: List<LedgerTransaction>,
        accounts: List<FinancialAccount>,
        emiPlans: List<EmiPlan>,
        rewardRules: List<RewardRuleVersion>,
        incomeUnlocked: Boolean
    ): String {
        val activeTx = transactions.filter { !it.archived }
        val expenseTx = activeTx.filter { it.kind == TransactionKind.EXPENSE && it.direction == Direction.DR }
        val totalExpensePaise = expenseTx.sumOf { it.amountPaise }
        val totalExpectedPoints = activeTx.mapNotNull { it.expectedRewardPointsScaled }.sum()
        val totalConfirmedPoints = activeTx.mapNotNull { it.bankConfirmedPointsScaled }.sum()
        val accountsById = accounts.associateBy { it.id }

        val sb = StringBuilder()
        sb.appendLine("Privacy Mode: ${if (incomeUnlocked) "INCOME_UNLOCKED" else "INCOME_LOCKED (credits/income/balances strictly redacted)"}")
        sb.appendLine("Accounts (${accounts.size}):")
        accounts.forEach { acc ->
            val balDisplay = if (incomeUnlocked) MoneyFormatter.formatInr(acc.balancePaise) else "REDACTED"
            val limDisplay = if (acc.creditLimitPaise > 0L) " | Limit: ${MoneyFormatter.formatInr(acc.creditLimitPaise)}" else ""
            sb.appendLine("- ${acc.accountName} (${acc.accountType.name}, ${acc.institution}) | Balance: $balDisplay$limDisplay")
        }

        sb.appendLine()
        sb.appendLine("Total Tracked Expenses: ${MoneyFormatter.formatInr(totalExpensePaise)} across ${expenseTx.size} purchases")
        if (incomeUnlocked) {
            val incomeTotal = activeTx.filter { it.kind == TransactionKind.INCOME }.sumOf { it.amountPaise }
            sb.appendLine("Total Tracked Income: ${MoneyFormatter.formatInr(incomeTotal)}")
        } else {
            sb.appendLine("Total Tracked Income: REDACTED (ask owner to unlock Income Lock via biometrics)")
        }

        sb.appendLine("Estimated Card Rewards: ${MoneyFormatter.formatPoints(totalExpectedPoints)} | Bank-Confirmed Row Points: ${MoneyFormatter.formatPoints(totalConfirmedPoints)}")

        // Category breakdown (expenses only)
        val byCat = expenseTx.groupBy { it.categoryId }
            .mapValues { (_, list) -> list.sumOf { it.amountPaise } to list.size }
            .entries.sortedByDescending { it.value.first }
        if (byCat.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("Category Spend Breakdown:")
            byCat.take(12).forEach { (catId, stats) ->
                sb.appendLine("- ${DefaultCategories.nameFor(catId)}: ${MoneyFormatter.formatInr(stats.first)} (${stats.second} tx)")
            }
        }

        // Active EMIs
        if (emiPlans.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("Active EMI Plans (${emiPlans.size}):")
            emiPlans.forEach { emi ->
                sb.appendLine("- ${emi.merchant}: Principal ${MoneyFormatter.formatInr(emi.convertedPrincipalPaise)}, EMI ${MoneyFormatter.formatInr(emi.regularEmiPaise)}/mo, Tenure ${emi.tenureMonths}m, Interest ${MoneyFormatter.formatInr(emi.totalInterestPaise)}")
            }
        }

        // Active Reward Rule versions
        val activeRules = rewardRules.filter { it.active }
        if (activeRules.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("Configured Card Reward Policies:")
            activeRules.forEach { r ->
                sb.appendLine("- ${r.cardName} (${r.versionTag}): ${r.sourceReference}")
            }
        }

        // Recent visible transactions (strictly omitting CR/INCOME rows when locked!)
        val visibleRecent = activeTx
            .filter { incomeUnlocked || !it.requiresIncomeUnlock }
            .sortedByDescending { it.transactionTimeMs }
            .take(60)
        sb.appendLine()
        sb.appendLine("Recent Visible Ledger Transactions (${visibleRecent.size}):")
        visibleRecent.forEach { tx ->
            val accName = accountsById[tx.accountId]?.accountName ?: tx.accountId
            val pts = tx.bankConfirmedPointsScaled?.let { " | Confirmed: ${MoneyFormatter.formatPoints(it)}" }
                ?: tx.expectedRewardPointsScaled?.let { " | Est: ${MoneyFormatter.formatPoints(it)}" }
                ?: ""
            sb.appendLine(
                "- [${MoneyFormatter.formatDate(tx.transactionTimeMs)}] ${tx.displayMerchant} | ${MoneyFormatter.formatInr(tx.amountPaise)} (${tx.direction}/${tx.kind}) | Cat: ${DefaultCategories.nameFor(tx.categoryId)} | Acc: $accName | Status: ${tx.status.name}$pts"
            )
        }
        return sb.toString()
    }

    companion object {
        private const val SYSTEM_PROMPT = """
You are FinOS Intelligence, a concise, mathematically exact financial analyst embedded inside the owner's private Indian personal finance tracker.
Rules:
1. Base every number ONLY on the supplied FINOS DETERMINISTIC LEDGER SNAPSHOT. Never invent transactions, balances, or rewards.
2. Always distinguish clearly between Estimated Reward Points and Bank-Confirmed Reward Points.
3. Respect Privacy Mode: if Privacy Mode is INCOME_LOCKED, NEVER speculate about income, salary, credits, or savings balances — politely tell the owner to unlock Income Lock with biometrics if they ask about income or net worth.
4. Keep answers clear, structured, scannable, and use ₹ (INR) with Indian comma grouping.
        """
    }
}
