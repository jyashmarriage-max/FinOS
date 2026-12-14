package com.example.domain.model

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

enum class AccountType {
    SAVINGS, CREDIT_CARD, CASH, FIXED_DEPOSIT
}

enum class Direction {
    DR, CR
}

enum class TransactionKind {
    EXPENSE,
    INCOME,
    TRANSFER,
    CARD_PAYMENT,
    REFUND,
    REVERSAL,
    CASHBACK_REDEMPTION,
    FEE_TAX,
    EMI_PRINCIPAL,
    EMI_INTEREST,
    FD_MOVEMENT,
    CASH_WITHDRAWAL,
    PROVISIONAL
}

enum class TransactionStatus {
    PENDING,
    CORROBORATED,
    STATEMENT_VERIFIED,
    ADJUSTED,
    REVERSED,
    NEEDS_REVIEW,
    MANUAL
}

enum class SourceType {
    SMS, GMAIL, NOTIFICATION, PDF_STATEMENT, AXIO_CSV, MANUAL
}

enum class RewardReconciliationStatus {
    ESTIMATED,
    BANK_CONFIRMED_ROW,
    CYCLE_RECONCILED,
    VARIANCE_DETECTED,
    NOT_ELIGIBLE
}

enum class StagingAction {
    CREATE, UPDATE, MERGE, EXCLUDE, NEEDS_REVIEW, UNCHANGED
}

enum class EmiStatus {
    ACTIVE, CLOSED, FORECLOSED
}

enum class BudgetPeriod {
    MONTHLY, SALARY_CYCLE, WEEKLY
}

enum class StatementReconciliationStatus {
    RECONCILED, VARIANCE_DETECTED, PARTIAL, FAILED
}

data class OwnerProfile(
    val userId: String = "",
    val displayName: String = "Owner",
    val currency: String = "INR",
    val salaryCycleDay: Int = 1,
    val themeMode: String = "AMOLED",
    val onboardingCompleted: Boolean = false,
    val axioImportCompleted: Boolean = false,
    val incomeLockEnabled: Boolean = true,
    val appLockEnabled: Boolean = false,
    val locationCaptureEnabled: Boolean = false,
    val appLockPinHash: String? = null,
    val incomeRelockSeconds: Int = 120,
    val gmailConnected: Boolean = false,
    val gmailEmail: String? = null
)

data class FinancialAccount(
    val id: String,
    val userId: String,
    val institution: String,
    val accountName: String,
    val accountType: AccountType,
    val maskedSuffix: String,
    val aliases: List<String> = emptyList(),
    val balancePaise: Long = 0L,
    val creditLimitPaise: Long = 0L,
    val availableLimitPaise: Long = 0L,
    val cardVariant: String? = null,
    val cardNetwork: String? = null,
    val billingDay: Int? = null,
    val dueDay: Int? = null,
    val anniversaryDate: String? = null,
    val lastVerifiedBalanceAtMs: Long? = null,
    val archived: Boolean = false
)

data class LocationEvidence(
    val latitude: Double,
    val longitude: Double,
    val label: String,
    val accuracyMeters: Float,
    val capturedAtMs: Long,
    val source: String, // LIVE_ALERT_GPS, MERCHANT_TEXT, MANUAL_PIN
    val confirmed: Boolean = false
)

data class LedgerTransaction(
    val id: String,
    val userId: String,
    val accountId: String,
    val direction: Direction,
    val kind: TransactionKind,
    val amountPaise: Long,
    val currency: String = "INR",
    val transactionTimeMs: Long,
    val postedDateMs: Long? = null,
    val displayMerchant: String,
    val rawDescription: String,
    val channel: String = "UNKNOWN",
    val categoryId: String = "uncategorized",
    val subcategoryId: String? = null,
    val bankCategory: String? = null,
    val mccActual: String? = null,
    val mccInferred: String? = null,
    val mccConfidence: Double? = null,
    val tags: List<String> = emptyList(),
    val note: String? = null,
    val referenceId: String? = null,
    val linkedTransactionId: String? = null,
    val emiPlanId: String? = null,
    val status: TransactionStatus = TransactionStatus.PENDING,
    val sourceCount: Int = 1,
    val expectedRewardPointsScaled: Long? = null, // 100 = 1.00 RP
    val expectedRewardValuePaise: Long? = null,
    val bankConfirmedPointsScaled: Long? = null,
    val rewardRuleVersionId: String? = null,
    val rewardReconciliationStatus: RewardReconciliationStatus = RewardReconciliationStatus.NOT_ELIGIBLE,
    val rewardTraceJson: String? = null,
    val location: LocationEvidence? = null,
    val archived: Boolean = false
) {
    /** Credits, income, refunds, and salary-revealing inflows require biometric reveal when Income Lock is on. */
    val requiresIncomeUnlock: Boolean
        get() = direction == Direction.CR || kind == TransactionKind.INCOME
}

data class TransactionSource(
    val id: String,
    val userId: String,
    val sourceType: SourceType,
    val externalUniqueId: String,
    val sender: String,
    val receivedAtMs: Long,
    val rawPayload: String,
    val parserVersion: String,
    val confidence: Double,
    val transactionIds: List<String> = emptyList(),
    val gmailDeepLink: String? = null,
    val statementPage: Int? = null,
    val statementRowIndex: Int? = null,
    val attachmentName: String? = null,
    val diagnosticNote: String? = null
)

data class EmiInstallment(
    val serialNo: Int,
    val dueDateMs: Long,
    val emiPaise: Long,
    val principalPaise: Long,
    val interestPaise: Long,
    val posted: Boolean = false
)

data class EmiPlan(
    val id: String,
    val userId: String,
    val accountId: String,
    val merchant: String,
    val convertedPrincipalPaise: Long,
    val annualInterestRateBps: Int, // e.g., 1599 = 15.99%
    val tenureMonths: Int,
    val totalInterestPaise: Long,
    val processingFeePaise: Long,
    val gstEstimatePaise: Long,
    val regularEmiPaise: Long,
    val conversionDateMs: Long,
    val originalTransactionId: String? = null,
    val referenceNumber: String? = null,
    val repaymentAlias: String? = null,
    val paidInstallments: Int = 0,
    val status: EmiStatus = EmiStatus.ACTIVE,
    val schedule: List<EmiInstallment> = emptyList()
)

data class RewardRuleVersion(
    val id: String,
    val userId: String,
    val cardAccountId: String,
    val cardName: String,
    val versionTag: String,
    val effectiveFromMs: Long,
    val effectiveToMs: Long? = null,
    val active: Boolean = true,
    val ruleJson: String,
    val sourceReference: String
)

data class Budget(
    val id: String,
    val userId: String,
    val name: String,
    val categoryId: String,
    val limitPaise: Long,
    val periodType: BudgetPeriod = BudgetPeriod.MONTHLY,
    val carryoverEnabled: Boolean = false,
    val cycleStartDay: Int = 1
)

data class SavingsGoal(
    val id: String,
    val userId: String,
    val name: String,
    val targetPaise: Long,
    val savedPaise: Long,
    val deadlineMs: Long,
    val note: String? = null
)

data class CategoryRule(
    val id: String,
    val userId: String,
    val merchantPattern: String,
    val categoryId: String,
    val subcategoryId: String? = null,
    val channelFilter: String? = null,
    val priority: Int = 100
)

data class StatementRecord(
    val id: String,
    val userId: String,
    val accountId: String,
    val issuer: String,
    val periodStartMs: Long,
    val periodEndMs: Long,
    val openingBalancePaise: Long,
    val closingBalancePaise: Long,
    val parsedRowCount: Int,
    val verifiedRowCount: Int,
    val reconciliationStatus: StatementReconciliationStatus,
    val rewardOpeningScaled: Long? = null,
    val rewardEarnedScaled: Long? = null,
    val rewardRedeemedExpiredScaled: Long? = null,
    val rewardClosingScaled: Long? = null,
    val estimatedEarnedScaled: Long? = null,
    val variancePointsScaled: Long? = null,
    val fileName: String? = null
)

data class ParsedEvent(
    val sourceType: SourceType,
    val externalUniqueId: String,
    val sender: String,
    val receivedAtMs: Long,
    val rawPayload: String,
    val institution: String,
    val accountTypeGuess: AccountType,
    val accountSuffix: String?,
    val direction: Direction,
    val kind: TransactionKind,
    val amountPaise: Long,
    val currency: String = "INR",
    val transactionTimeMs: Long,
    val postedDateMs: Long? = null,
    val merchantRaw: String,
    val channel: String = "UNKNOWN",
    val referenceId: String? = null,
    val secondaryRefId: String? = null,
    val balanceAfterPaise: Long? = null,
    val availableLimitPaise: Long? = null,
    val outstandingPaise: Long? = null,
    val bankCategory: String? = null,
    val bankRowRewardPointsScaled: Long? = null,
    val axioCategory: String? = null,
    val tags: List<String> = emptyList(),
    val note: String? = null,
    val confidence: Double = 0.9,
    val isBillReminder: Boolean = false,
    val billDueAmountPaise: Long? = null,
    val billDueDateMs: Long? = null,
    val isDeclined: Boolean = false,
    val emiPlanParsed: EmiPlan? = null,
    val statementPage: Int? = null,
    val statementRowIndex: Int? = null,
    val gmailDeepLink: String? = null,
    val diagnosticNote: String? = null
)

data class StagingItem(
    val id: String,
    val action: StagingAction,
    val reason: String,
    val proposedTransaction: LedgerTransaction,
    val existingTransaction: LedgerTransaction? = null,
    val sources: List<TransactionSource> = emptyList(),
    val selected: Boolean = true,
    val confidence: Double = 0.9
)

data class CategoryDefinition(
    val id: String,
    val name: String,
    val iconKey: String,
    val isEssential: Boolean = true
)

object DefaultCategories {
    val all = listOf(
        CategoryDefinition("food_dining", "Food & Dining", "restaurant", true),
        CategoryDefinition("groceries", "Groceries", "shopping_cart", true),
        CategoryDefinition("fuel", "Fuel", "local_gas_station", true),
        CategoryDefinition("shopping", "Shopping", "shopping_bag", false),
        CategoryDefinition("travel", "Travel & Transit", "flight", false),
        CategoryDefinition("entertainment", "Entertainment & OTT", "movie", false),
        CategoryDefinition("bills_utilities", "Bills & Utilities", "bolt", true),
        CategoryDefinition("health_medical", "Health & Medical", "medical_services", true),
        CategoryDefinition("education", "Education", "school", true),
        CategoryDefinition("rent_housing", "Rent & Housing", "home", true),
        CategoryDefinition("income_salary", "Salary & Income", "payments", true),
        CategoryDefinition("interest", "Interest & Dividends", "trending_up", true),
        CategoryDefinition("transfer", "Internal Transfer", "swap_horiz", true),
        CategoryDefinition("card_payment", "Card Bill Payment", "credit_card", true),
        CategoryDefinition("emi", "EMI & Loans", "calendar_month", true),
        CategoryDefinition("investment_fd", "Investments & FD", "savings", true),
        CategoryDefinition("fees_charges", "Fees & Surcharges", "receipt_long", true),
        CategoryDefinition("refund_cashback", "Refunds & Cashback", "redeem", true),
        CategoryDefinition("uncategorized", "Uncategorized", "help_outline", false)
    )

    fun nameFor(id: String): String = all.firstOrNull { it.id == id }?.name
        ?: id.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/**
 * Exact Indian Rupee formatting using integer paise (no floating-point accounting drift).
 */
object MoneyFormatter {
    private val istZone = TimeZone.getTimeZone("Asia/Kolkata")

    fun formatInr(paise: Long, showSign: Boolean = false, masked: Boolean = false): String {
        if (masked) return "₹****"
        val negative = paise < 0
        val absPaise = abs(paise)
        val rupees = absPaise / 100
        val remPaise = absPaise % 100
        val formattedInt = formatIndianGrouping(rupees)
        val prefix = when {
            negative -> "-₹"
            showSign && paise > 0 -> "+₹"
            else -> "₹"
        }
        return if (remPaise == 0L) {
            "$prefix$formattedInt"
        } else {
            "$prefix$formattedInt.${remPaise.toString().padStart(2, '0')}"
        }
    }

    fun formatIndianGrouping(number: Long): String {
        val str = number.toString()
        if (str.length <= 3) return str
        val lastThree = str.takeLast(3)
        val rest = str.dropLast(3)
        val grouped = rest.reversed().chunked(2).joinToString(",").reversed()
        return "$grouped,$lastThree"
    }

    fun formatPoints(pointsScaled: Long): String {
        val whole = pointsScaled / 100
        val frac = abs(pointsScaled % 100)
        return if (frac == 0L) {
            "${formatIndianGrouping(whole)} RP"
        } else {
            "${formatIndianGrouping(whole)}.${frac.toString().padStart(2, '0')} RP"
        }
    }

    fun parseAmountToPaise(raw: String): Long? {
        val cleaned = raw
            .replace("INR", "", ignoreCase = true)
            .replace("Rs.", "", ignoreCase = true)
            .replace("Rs", "", ignoreCase = true)
            .replace("₹", "")
            .replace("?", "")
            .replace(",", "")
            .replace("CR", "", ignoreCase = true)
            .replace("DR", "", ignoreCase = true)
            .trim()
        if (cleaned.isEmpty()) return null
        val negative = cleaned.startsWith("-")
        val unsigned = cleaned.removePrefix("-").removePrefix("+")
        val parts = unsigned.split(".")
        if (parts.size > 2) return null
        val rupees = parts[0].toLongOrNull() ?: return null
        val paise = when {
            parts.size == 1 -> 0L
            parts[1].isEmpty() -> 0L
            parts[1].length == 1 -> (parts[1].toLongOrNull() ?: return null) * 10L
            else -> parts[1].take(2).toLongOrNull() ?: return null
        }
        val total = rupees * 100L + paise
        return if (negative) -total else total
    }

    fun formatDateTime(epochMs: Long): String {
        val sdf = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.ENGLISH)
        sdf.timeZone = istZone
        return sdf.format(Date(epochMs))
    }

    fun formatDate(epochMs: Long): String {
        val sdf = SimpleDateFormat("dd MMM yyyy", Locale.ENGLISH)
        sdf.timeZone = istZone
        return sdf.format(Date(epochMs))
    }

    fun formatMonthYear(epochMs: Long): String {
        val sdf = SimpleDateFormat("MMM yyyy", Locale.ENGLISH)
        sdf.timeZone = istZone
        return sdf.format(Date(epochMs))
    }
}
