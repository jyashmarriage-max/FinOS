package com.example.domain.engine

import com.example.domain.model.CategoryRule
import com.example.domain.model.LedgerTransaction
import com.example.domain.model.TransactionKind
import java.util.Locale

/**
 * Smart Merchant Normalization & Priority-Cascade Categorization Engine (PRD §8).
 * Priority: Explicit user override > Custom CategoryRules > Learned merchant preference >
 * Built-in Indian merchant dictionary > Bank statement category > Axio CSV mapping > Uncategorized.
 *
 * Prospective-only learning by default: historical transactions are NEVER changed without
 * showing the exact affected list in the Axio-style 3-way popup and obtaining explicit confirmation.
 */
class CategorizationEngine(
    private val customRules: List<CategoryRule> = emptyList()
) {
    private val merchantNormalizationMap = mapOf(
        "flipkartinternetpvtltd" to "Flipkart",
        "flipkart" to "Flipkart",
        "amazonpay" to "Amazon",
        "amazon" to "Amazon",
        "swiggy" to "Swiggy",
        "zomato" to "Zomato",
        "blinkit" to "Blinkit",
        "zepto" to "Zepto",
        "bigbasket" to "BigBasket",
        "bookmyshow" to "BookMyShow",
        "uber" to "Uber",
        "ola" to "Ola",
        "irctc" to "IRCTC",
        "makemytrip" to "MakeMyTrip",
        "netflix" to "Netflix",
        "hotstar" to "JioHotstar",
        "spotify" to "Spotify",
        "croma" to "Croma",
        "natural juice" to "Natural Juice",
        "indian oil" to "IndianOil Fuel",
        "bharat petroleum" to "Bharat Petroleum",
        "hpcl" to "HPCL Fuel",
        "shell" to "Shell Fuel",
        "apollo" to "Apollo Pharmacy"
    )

    private val builtInMerchantCategoryMap = mapOf(
        "amazon" to "shopping",
        "flipkart" to "shopping",
        "myntra" to "shopping",
        "croma" to "shopping",
        "swiggy" to "food_dining",
        "zomato" to "food_dining",
        "natural juice" to "food_dining",
        "starbucks" to "food_dining",
        "dominos" to "food_dining",
        "blinkit" to "groceries",
        "zepto" to "groceries",
        "bigbasket" to "groceries",
        "dmart" to "groceries",
        "indianoil" to "fuel",
        "indian oil" to "fuel",
        "bharat petroleum" to "fuel",
        "hpcl" to "fuel",
        "bpcl" to "fuel",
        "iocl" to "fuel",
        "petroleum" to "fuel",
        "shell" to "fuel",
        "bookmyshow" to "entertainment",
        "pvr" to "entertainment",
        "inox" to "entertainment",
        "netflix" to "entertainment",
        "spotify" to "entertainment",
        "hotstar" to "entertainment",
        "uber" to "travel",
        "ola" to "travel",
        "irctc" to "travel",
        "indigo" to "travel",
        "makemytrip" to "travel",
        "hotel" to "travel",
        "jio" to "bills_utilities",
        "airtel" to "bills_utilities",
        "bescom" to "bills_utilities",
        "electricity" to "bills_utilities",
        "apollo" to "health_medical",
        "pharmeasy" to "health_medical",
        "1mg" to "health_medical"
    )

    fun normalizeMerchant(raw: String): String {
        val cleaned = raw.trim()
            .removePrefix("UPI-").removePrefix("upi-")
            .removePrefix("UPI/").removePrefix("upi/")
            .replace(Regex("\\s+"), " ")
            .trim()
        val compact = cleaned.lowercase(Locale.ENGLISH).replace(" ", "")
        for ((key, pretty) in merchantNormalizationMap) {
            if (compact.contains(key.replace(" ", ""))) return pretty
        }
        return cleaned.ifEmpty { "Unknown Merchant" }
            .split(" ")
            .joinToString(" ") { word ->
                if (word.length <= 2) word.uppercase(Locale.ENGLISH)
                else word.lowercase(Locale.ENGLISH).replaceFirstChar { it.uppercase(Locale.ENGLISH) }
            }
            .take(80)
    }

    fun categorize(
        displayMerchant: String,
        rawDescription: String,
        kind: TransactionKind,
        bankCategory: String? = null,
        axioCategory: String? = null,
        channel: String = "UNKNOWN"
    ): String {
        // 1. Accounting kind overrides
        when (kind) {
            TransactionKind.TRANSFER -> return "transfer"
            TransactionKind.CARD_PAYMENT -> return "card_payment"
            TransactionKind.INCOME -> return if (rawDescription.contains("Int.Pd", true) || displayMerchant.contains("Interest", true)) "interest" else "income_salary"
            TransactionKind.REFUND, TransactionKind.CASHBACK_REDEMPTION -> return "refund_cashback"
            TransactionKind.FEE_TAX -> return "fees_charges"
            TransactionKind.EMI_PRINCIPAL, TransactionKind.EMI_INTEREST -> return "emi"
            TransactionKind.FD_MOVEMENT -> return "investment_fd"
            else -> {}
        }

        // 2. Owner custom / learned rules sorted by descending priority
        val haystack = "$displayMerchant $rawDescription".lowercase(Locale.ENGLISH)
        val matchedRule = customRules
            .sortedByDescending { it.priority }
            .firstOrNull { rule ->
                val patternMatch = haystack.contains(rule.merchantPattern.lowercase(Locale.ENGLISH))
                val chanMatch = rule.channelFilter.isNullOrBlank() || rule.channelFilter.equals(channel, true)
                patternMatch && chanMatch
            }
        if (matchedRule != null) return matchedRule.categoryId

        // 3. Preserve Axio imported category cleanly
        if (!axioCategory.isNullOrBlank()) {
            mapAxioCategory(axioCategory)?.let { return it }
        }

        // 4. Built-in Indian merchant dictionary
        for ((kw, catId) in builtInMerchantCategoryMap) {
            if (haystack.contains(kw)) return catId
        }

        // 5. Bank statement category mapping (separate from personal override)
        if (!bankCategory.isNullOrBlank()) {
            mapBankCategory(bankCategory)?.let { return it }
        }

        return "uncategorized"
    }

    /** Finds historical matching transactions for the Axio-style 3-way confirmation dialog. */
    fun findMatchingHistoricalTransactions(
        targetTx: LedgerTransaction,
        allTransactions: List<LedgerTransaction>
    ): List<LedgerTransaction> {
        val key = targetTx.displayMerchant.lowercase(Locale.ENGLISH).trim()
        return allTransactions.filter { other ->
            other.id != targetTx.id &&
                !other.archived &&
                other.displayMerchant.lowercase(Locale.ENGLISH).trim() == key &&
                other.categoryId != targetTx.categoryId
        }
    }

    private fun mapAxioCategory(raw: String): String? {
        return when (raw.uppercase(Locale.ENGLISH).trim()) {
            "FOOD & DRINKS", "FOOD", "DINING" -> "food_dining"
            "GROCERIES", "GROCERY" -> "groceries"
            "FUEL", "PETROL" -> "fuel"
            "SHOPPING" -> "shopping"
            "TRAVEL", "TRANSPORT" -> "travel"
            "ENTERTAINMENT" -> "entertainment"
            "BILL PAYMENT", "BILLS", "UTILITIES" -> "bills_utilities"
            "HEALTH", "MEDICAL" -> "health_medical"
            "EDUCATION" -> "education"
            "RENT" -> "rent_housing"
            "TRANSFER" -> "transfer"
            "CREDIT", "INCOME", "SALARY" -> "income_salary"
            "EMI" -> "emi"
            "UNKNOWN" -> "uncategorized"
            else -> null
        }
    }

    private fun mapBankCategory(bankCategory: String): String? {
        return when (bankCategory.lowercase(Locale.ENGLISH).trim()) {
            "restaurants", "dining" -> "food_dining"
            "grocery", "supermarket" -> "groceries"
            "fuel", "automotive" -> "fuel"
            "apparels", "hardware", "retail" -> "shopping"
            "entertainment" -> "entertainment"
            "medical" -> "health_medical"
            "travel" -> "travel"
            else -> null
        }
    }
}
