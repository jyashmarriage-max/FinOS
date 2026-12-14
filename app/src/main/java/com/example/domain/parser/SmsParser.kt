package com.example.domain.parser

import com.example.domain.model.AccountType
import com.example.domain.model.Direction
import com.example.domain.model.MoneyFormatter
import com.example.domain.model.ParsedEvent
import com.example.domain.model.SourceType
import com.example.domain.model.TransactionKind
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Deterministic SMS parser covering all 12 observed Indian banking & credit-card templates
 * (Appendix A1–A12), OTP exclusion (without false-rejecting alerts that carry security warnings),
 * and conservative fallback capture for unrecognized financial alerts.
 */
object SmsParser {
    const val PARSER_VERSION = "sms-1.0.0"

    private val istZone = TimeZone.getTimeZone("Asia/Kolkata")

    private val otpExclusionRegex = Regex(
        """(?i)\b(otp|one[\s-]?time[\s-]?password|verification\s+code|login\s+code|mpin)\b.{0,30}\b\d{4,8}\b|\b\d{4,8}\b.{0,25}\b(is\s+your\s+otp|otp\s+for|one[\s-]?time\s+password)\b"""
    )

    private val financialKeywordRegex = Regex(
        """(?i)\b(debited|credited|spent|transferred|received|payment|declined|due|rs\.?|inr)\b"""
    )

    private val knownIssuerRegex = Regex(
        """(?i)(kotak|icici|bob|baroda|bobcard|upi|credit\s*card|bank)"""
    )

    // A1: ICICI savings credit
    private val iciciCreditRegex = Regex(
        """(?is)Acct\s+XX(\d{3,4})\s+is\s+credited\s+with\s+(?:Rs\.?|INR)\s*([\d,]+(?:\.\d{1,2})?)\s+on\s+(\d{2}-[A-Za-z]{3}-\d{2,4})\s+from\s+(.+?)\.\s*UPI[:\s]*([A-Za-z0-9]+)"""
    )

    // A2: ICICI savings debit
    private val iciciDebitRegex = Regex(
        """(?is)ICICI\s+Bank\s+Acct\s+XX(\d{3,4})\s+debited\s+for\s+(?:Rs\.?|INR)\s*([\d,]+(?:\.\d{1,2})?)\s+on\s+(\d{2}-[A-Za-z]{3}-\d{2,4});\s*(.+?)\s+credited\.\s*UPI[:\s]*([A-Za-z0-9]+)"""
    )

    // A3: Kotak savings debit
    private val kotakDebitRegex = Regex(
        """(?is)Sent\s+(?:Rs\.?|INR)\s*([\d,]+(?:\.\d{1,2})?)\s+from\s+Kotak\s+Bank\s+(?:A/c|AC)\s*X?(\d{3,4})\s+to\s+(.+?)\s+on\s+(\d{2}-\d{2}-\d{2,4})\.\s*UPI\s+Ref[:\s]*([A-Za-z0-9]+)"""
    )

    // A4: Kotak savings credit
    private val kotakCreditRegex = Regex(
        """(?is)Received\s+(?:Rs\.?|INR)\s*([\d,]+(?:\.\d{1,2})?)\s+in\s+your\s+Kotak\s+Bank\s+(?:A/c|AC)\s*X?(\d{3,4})\s+from\s+(.+?)\s+on\s+(\d{2}-\d{2}-\d{2,4})\.?\s*UPI\s+Ref[:\s]*([A-Za-z0-9]+)"""
    )

    // A5: BOB savings debit
    private val bobDebitRegex = Regex(
        """(?is)(?:Rs\.?|INR)\s*([\d,]+(?:\.\d{1,2})?)\s+transferred\s+from\s+A/c\s*\.{0,3}X?(\d{3,4})\s+to[:\s]*(.+?)\.\s*Total\s+Bal[:\s]*(?:Rs\.?|INR)\s*([\d,]+(?:\.\d{1,2})?)(?:CR|DR)?\.\s*Avlbl\s+Amt[:\s]*(?:Rs\.?|INR)\s*([\d,]+(?:\.\d{1,2})?)\s*\((\d{2}-\d{2}-\d{4}\s+\d{2}:\d{2}:\d{2})\)"""
    )

    // A6: BOB savings credit (no account suffix!)
    private val bobCreditRegex = Regex(
        """(?is)BOB\s+UPI\s+User:\s*Your\s+account\s+is\s+credited\s+with\s+(?:INR|Rs\.?)\s*([\d,]+(?:\.\d{1,2})?)\s+on\s+(\d{4}-\d{2}-\d{2}\s+\d{1,2}:\d{2}:\d{2}\s*[AP]M)\s+by\s+UPI\s+Ref\s+No[:\s]*([A-Za-z0-9]+);\s*AvlBal[:\s]*(?:Rs\.?|INR)\s*([\d,]+(?:\.\d{1,2})?)"""
    )

    // A7: Kotak credit card purchase
    private val kotakCcPurchaseRegex = Regex(
        """(?is)(?:INR|Rs\.?)\s*([\d,]+(?:\.\d{1,2})?)\s+spent\s+on\s+Kotak\s+Credit\s+Card\s+x(\d{3,4})\s+on\s+(\d{2}-\d{2}-\d{2,4})\s+at\s+(.+?)\.\s*Avl\s+limit\s+(?:INR|Rs\.?)\s*([\d,]+(?:\.\d{1,2})?)"""
    )

    // A8: Kotak credit card payment
    private val kotakCcPaymentRegex = Regex(
        """(?is)Payment\s+of\s+(?:INR|Rs\.?)\s*([\d,]+(?:\.\d{1,2})?)\s+is\s+credited\s+to\s+your\s+Kotak\s+Bank\s+Credit\s+Card\s+x(\d{3,4})\s+on\s+(\d{2}-[A-Za-z]{3}-\d{4})\s*\.\s*Available\s+Credit\s+limit\s+is\s+(?:INR|Rs\.?)\s*([\d,]+(?:\.\d{1,2})?)"""
    )

    // A9: Kotak credit card bill reminder
    private val kotakCcBillDueRegex = Regex(
        """(?is)Total\s+amount\s+of\s+(?:INR|Rs\.?)\s*([\d,]+(?:\.\d{1,2})?)\s+on\s+your\s+Kotak\s+Credit\s+Card\s+x(\d{3,4})\s+is\s+due\s+by\s+(\d{2}-\d{2}-\d{4})"""
    )

    // A10: BOBCARD purchase
    private val bobCardPurchaseRegex = Regex(
        """(?is)(?:INR|Rs\.?)\s*([\d,]+(?:\.\d{1,2})?)\s+is\s+spent\s+on\s+your\s+BOBCARD\s+ending\s+(\d{4})\s+at\s+(.+?)\s+on\s+(\d{2}-\d{2}-\d{4})\.\s*Available\s+credit\s+limit\s+is\s+(?:Rs\.?|INR)\s*([\d,]+(?:\.\d{1,2})?),\s*Current\s+outstanding\s+is\s+(?:Rs\.?|INR)\s*([\d,]+(?:\.\d{1,2})?)"""
    )

    // A11: BOBCARD payment
    private val bobCardPaymentRegex = Regex(
        """(?is)Payment\s+of\s+(?:Rs\.?|INR)\s*([\d,]+(?:\.\d{1,2})?)\s+received\s+for\s+your\s+BOBCARD\s+ending\s+(\d{4})\s+on\s+(\d{4}-\d{2}-\d{2})"""
    )

    // A12: BOBCARD declined
    private val bobCardDeclinedRegex = Regex(
        """(?is)Your\s+transaction\s+of\s+(?:INR|Rs\.?)\s*([\d,]+(?:\.\d{1,2})?)\s+at\s+(.+?)\s+with\s+BOBCARD\*\*(\d{4})\s+is\s+declined"""
    )

    fun isActualOtpMessage(body: String): Boolean {
        val hasTxVerb = Regex("""(?i)\b(debited|credited|spent|transferred|received|payment\s+of|is\s+declined)\b""").containsMatchIn(body)
        if (hasTxVerb) return false // Legitimate alert that may say "Never share OTP"
        return otpExclusionRegex.containsMatchIn(body)
    }

    fun parse(sender: String, body: String, receivedAtMs: Long, smsId: String? = null): ParsedEvent? {
        val trimmed = body.trim()
        if (trimmed.isEmpty() || isActualOtpMessage(trimmed)) return null

        val uniqueId = smsId ?: "sms_${sha256("$sender|$receivedAtMs|$trimmed").take(24)}"

        // A12: BOBCARD declined purchase (do NOT create posted expense!)
        bobCardDeclinedRegex.find(trimmed)?.let { m ->
            val amt = MoneyFormatter.parseAmountToPaise(m.groupValues[1]) ?: return null
            val merchant = m.groupValues[2].trim()
            val suffix = m.groupValues[3]
            return ParsedEvent(
                sourceType = SourceType.SMS,
                externalUniqueId = uniqueId,
                sender = sender,
                receivedAtMs = receivedAtMs,
                rawPayload = trimmed,
                institution = "BOBCARD",
                accountTypeGuess = AccountType.CREDIT_CARD,
                accountSuffix = suffix,
                direction = Direction.DR,
                kind = TransactionKind.PROVISIONAL,
                amountPaise = amt,
                transactionTimeMs = receivedAtMs,
                merchantRaw = merchant,
                channel = "CARD_POS",
                isDeclined = true,
                confidence = 0.98,
                diagnosticNote = "Declined transaction (wrong PIN/auth failure) — excluded from posted ledger."
            )
        }

        // A9: Kotak CC bill reminder (NOT a transaction!)
        kotakCcBillDueRegex.find(trimmed)?.let { m ->
            val dueAmt = MoneyFormatter.parseAmountToPaise(m.groupValues[1]) ?: return null
            val suffix = m.groupValues[2]
            val dueMs = parseDate(m.groupValues[3], "dd-MM-yyyy") ?: receivedAtMs
            return ParsedEvent(
                sourceType = SourceType.SMS,
                externalUniqueId = uniqueId,
                sender = sender,
                receivedAtMs = receivedAtMs,
                rawPayload = trimmed,
                institution = "Kotak Mahindra Bank",
                accountTypeGuess = AccountType.CREDIT_CARD,
                accountSuffix = suffix,
                direction = Direction.DR,
                kind = TransactionKind.PROVISIONAL,
                amountPaise = dueAmt,
                transactionTimeMs = receivedAtMs,
                merchantRaw = "Kotak Credit Card Bill Due",
                isBillReminder = true,
                billDueAmountPaise = dueAmt,
                billDueDateMs = dueMs,
                confidence = 0.98,
                diagnosticNote = "Bill due reminder — updates due date/amount only, not a ledger expense."
            )
        }

        // A1: ICICI savings credit
        iciciCreditRegex.find(trimmed)?.let { m ->
            val suffix = m.groupValues[1]
            val amt = MoneyFormatter.parseAmountToPaise(m.groupValues[2]) ?: return null
            val txMs = parseDate(m.groupValues[3], "dd-MMM-yy", "dd-MMM-yyyy") ?: receivedAtMs
            val counterparty = m.groupValues[4].trim()
            val upiRef = m.groupValues[5].trim()
            return ParsedEvent(
                sourceType = SourceType.SMS,
                externalUniqueId = uniqueId,
                sender = sender,
                receivedAtMs = receivedAtMs,
                rawPayload = trimmed,
                institution = "ICICI Bank",
                accountTypeGuess = AccountType.SAVINGS,
                accountSuffix = suffix,
                direction = Direction.CR,
                kind = TransactionKind.PROVISIONAL, // Could be income, refund, or internal transfer
                amountPaise = amt,
                transactionTimeMs = txMs,
                merchantRaw = counterparty,
                channel = "UPI",
                referenceId = upiRef,
                confidence = 0.96
            )
        }

        // A2: ICICI savings debit
        iciciDebitRegex.find(trimmed)?.let { m ->
            val suffix = m.groupValues[1]
            val amt = MoneyFormatter.parseAmountToPaise(m.groupValues[2]) ?: return null
            val txMs = parseDate(m.groupValues[3], "dd-MMM-yy", "dd-MMM-yyyy") ?: receivedAtMs
            val payee = m.groupValues[4].trim()
            val upiRef = m.groupValues[5].trim()
            return ParsedEvent(
                sourceType = SourceType.SMS,
                externalUniqueId = uniqueId,
                sender = sender,
                receivedAtMs = receivedAtMs,
                rawPayload = trimmed,
                institution = "ICICI Bank",
                accountTypeGuess = AccountType.SAVINGS,
                accountSuffix = suffix,
                direction = Direction.DR,
                kind = TransactionKind.EXPENSE,
                amountPaise = amt,
                transactionTimeMs = txMs,
                merchantRaw = payee,
                channel = "UPI",
                referenceId = upiRef,
                confidence = 0.96
            )
        }

        // A3: Kotak savings debit
        kotakDebitRegex.find(trimmed)?.let { m ->
            val amt = MoneyFormatter.parseAmountToPaise(m.groupValues[1]) ?: return null
            val suffix = m.groupValues[2]
            val payee = m.groupValues[3].trim()
            val txMs = parseDate(m.groupValues[4], "dd-MM-yy", "dd-MM-yyyy") ?: receivedAtMs
            val upiRef = m.groupValues[5].trim()
            return ParsedEvent(
                sourceType = SourceType.SMS,
                externalUniqueId = uniqueId,
                sender = sender,
                receivedAtMs = receivedAtMs,
                rawPayload = trimmed,
                institution = "Kotak Mahindra Bank",
                accountTypeGuess = AccountType.SAVINGS,
                accountSuffix = suffix,
                direction = Direction.DR,
                kind = TransactionKind.EXPENSE,
                amountPaise = amt,
                transactionTimeMs = txMs,
                merchantRaw = payee,
                channel = "UPI",
                referenceId = upiRef,
                confidence = 0.96
            )
        }

        // A4: Kotak savings credit
        kotakCreditRegex.find(trimmed)?.let { m ->
            val amt = MoneyFormatter.parseAmountToPaise(m.groupValues[1]) ?: return null
            val suffix = m.groupValues[2]
            val from = m.groupValues[3].trim()
            val txMs = parseDate(m.groupValues[4], "dd-MM-yy", "dd-MM-yyyy") ?: receivedAtMs
            val upiRef = m.groupValues[5].trim()
            return ParsedEvent(
                sourceType = SourceType.SMS,
                externalUniqueId = uniqueId,
                sender = sender,
                receivedAtMs = receivedAtMs,
                rawPayload = trimmed,
                institution = "Kotak Mahindra Bank",
                accountTypeGuess = AccountType.SAVINGS,
                accountSuffix = suffix,
                direction = Direction.CR,
                kind = TransactionKind.PROVISIONAL,
                amountPaise = amt,
                transactionTimeMs = txMs,
                merchantRaw = from,
                channel = "UPI",
                referenceId = upiRef,
                confidence = 0.96
            )
        }

        // A5: BOB savings debit
        bobDebitRegex.find(trimmed)?.let { m ->
            val amt = MoneyFormatter.parseAmountToPaise(m.groupValues[1]) ?: return null
            val suffix = m.groupValues[2]
            val narration = m.groupValues[3].trim()
            val balance = MoneyFormatter.parseAmountToPaise(m.groupValues[4])
            val txMs = parseDate(m.groupValues[6], "dd-MM-yyyy HH:mm:ss") ?: receivedAtMs
            val isGenericTransfer = narration.startsWith("TO TRANSFER", ignoreCase = true)
            return ParsedEvent(
                sourceType = SourceType.SMS,
                externalUniqueId = uniqueId,
                sender = sender,
                receivedAtMs = receivedAtMs,
                rawPayload = trimmed,
                institution = "Bank of Baroda",
                accountTypeGuess = AccountType.SAVINGS,
                accountSuffix = suffix,
                direction = Direction.DR,
                kind = if (isGenericTransfer) TransactionKind.PROVISIONAL else TransactionKind.EXPENSE,
                amountPaise = amt,
                transactionTimeMs = txMs,
                merchantRaw = narration,
                channel = "NETBANKING",
                balanceAfterPaise = balance,
                confidence = 0.94,
                diagnosticNote = if (isGenericTransfer) "Generic BOB transfer narration — confirm expense vs transfer/FD." else null
            )
        }

        // A6: BOB savings credit (NO account suffix — do NOT fabricate suffix!)
        bobCreditRegex.find(trimmed)?.let { m ->
            val amt = MoneyFormatter.parseAmountToPaise(m.groupValues[1]) ?: return null
            val txMs = parseDate(m.groupValues[2], "yyyy-MM-dd hh:mm:ss a") ?: receivedAtMs
            val upiRef = m.groupValues[3].trim()
            val bal = MoneyFormatter.parseAmountToPaise(m.groupValues[4])
            return ParsedEvent(
                sourceType = SourceType.SMS,
                externalUniqueId = uniqueId,
                sender = sender,
                receivedAtMs = receivedAtMs,
                rawPayload = trimmed,
                institution = "Bank of Baroda",
                accountTypeGuess = AccountType.SAVINGS,
                accountSuffix = null, // Deliberately null per PRD §15 A6
                direction = Direction.CR,
                kind = TransactionKind.PROVISIONAL,
                amountPaise = amt,
                transactionTimeMs = txMs,
                merchantRaw = "BOB UPI Credit",
                channel = "UPI",
                referenceId = upiRef,
                balanceAfterPaise = bal,
                confidence = 0.88,
                diagnosticNote = "BOB UPI credit SMS omits account suffix; resolve via statement UPI reference or owner confirmation."
            )
        }

        // A7: Kotak CC purchase
        kotakCcPurchaseRegex.find(trimmed)?.let { m ->
            val amt = MoneyFormatter.parseAmountToPaise(m.groupValues[1]) ?: return null
            val suffix = m.groupValues[2]
            val txMs = parseDate(m.groupValues[3], "dd-MM-yy", "dd-MM-yyyy") ?: receivedAtMs
            val merchant = m.groupValues[4].trim()
            val availLimit = MoneyFormatter.parseAmountToPaise(m.groupValues[5])
            val channel = inferCardChannel(merchant)
            return ParsedEvent(
                sourceType = SourceType.SMS,
                externalUniqueId = uniqueId,
                sender = sender,
                receivedAtMs = receivedAtMs,
                rawPayload = trimmed,
                institution = "Kotak Mahindra Bank",
                accountTypeGuess = AccountType.CREDIT_CARD,
                accountSuffix = suffix,
                direction = Direction.DR,
                kind = TransactionKind.EXPENSE,
                amountPaise = amt,
                transactionTimeMs = txMs,
                merchantRaw = merchant,
                channel = channel,
                availableLimitPaise = availLimit,
                confidence = 0.95
            )
        }

        // A8: Kotak CC payment
        kotakCcPaymentRegex.find(trimmed)?.let { m ->
            val amt = MoneyFormatter.parseAmountToPaise(m.groupValues[1]) ?: return null
            val suffix = m.groupValues[2]
            val txMs = parseDate(m.groupValues[3], "dd-MMM-yyyy") ?: receivedAtMs
            val availLimit = MoneyFormatter.parseAmountToPaise(m.groupValues[4])
            return ParsedEvent(
                sourceType = SourceType.SMS,
                externalUniqueId = uniqueId,
                sender = sender,
                receivedAtMs = receivedAtMs,
                rawPayload = trimmed,
                institution = "Kotak Mahindra Bank",
                accountTypeGuess = AccountType.CREDIT_CARD,
                accountSuffix = suffix,
                direction = Direction.CR,
                kind = TransactionKind.CARD_PAYMENT,
                amountPaise = amt,
                transactionTimeMs = txMs,
                merchantRaw = "Kotak Credit Card Payment",
                channel = "CARD_PAYMENT",
                availableLimitPaise = availLimit,
                confidence = 0.97
            )
        }

        // A10: BOBCARD purchase
        bobCardPurchaseRegex.find(trimmed)?.let { m ->
            val amt = MoneyFormatter.parseAmountToPaise(m.groupValues[1]) ?: return null
            val suffix = m.groupValues[2]
            val merchant = m.groupValues[3].trim()
            val txMs = parseDate(m.groupValues[4], "dd-MM-yyyy") ?: receivedAtMs
            val availLimit = MoneyFormatter.parseAmountToPaise(m.groupValues[5])
            val outstanding = MoneyFormatter.parseAmountToPaise(m.groupValues[6])
            val channel = inferCardChannel(merchant)
            return ParsedEvent(
                sourceType = SourceType.SMS,
                externalUniqueId = uniqueId,
                sender = sender,
                receivedAtMs = receivedAtMs,
                rawPayload = trimmed,
                institution = "BOBCARD",
                accountTypeGuess = AccountType.CREDIT_CARD,
                accountSuffix = suffix,
                direction = Direction.DR,
                kind = TransactionKind.EXPENSE,
                amountPaise = amt,
                transactionTimeMs = txMs,
                merchantRaw = merchant,
                channel = channel,
                availableLimitPaise = availLimit,
                outstandingPaise = outstanding,
                confidence = 0.96
            )
        }

        // A11: BOBCARD payment
        bobCardPaymentRegex.find(trimmed)?.let { m ->
            val amt = MoneyFormatter.parseAmountToPaise(m.groupValues[1]) ?: return null
            val suffix = m.groupValues[2]
            val txMs = parseDate(m.groupValues[3], "yyyy-MM-dd") ?: receivedAtMs
            return ParsedEvent(
                sourceType = SourceType.SMS,
                externalUniqueId = uniqueId,
                sender = sender,
                receivedAtMs = receivedAtMs,
                rawPayload = trimmed,
                institution = "BOBCARD",
                accountTypeGuess = AccountType.CREDIT_CARD,
                accountSuffix = suffix,
                direction = Direction.CR,
                kind = TransactionKind.CARD_PAYMENT,
                amountPaise = amt,
                transactionTimeMs = txMs,
                merchantRaw = "BOBCARD Payment Received",
                channel = "CARD_PAYMENT",
                confidence = 0.97
            )
        }

        // Fallback: Credible unknown financial SMS -> preserve in Review Queue rather than silently discarding!
        if (knownIssuerRegex.containsMatchIn("$sender $trimmed") && financialKeywordRegex.containsMatchIn(trimmed)) {
            val genericAmtRegex = Regex("""(?i)(?:INR|Rs\.?|₹)\s*([\d,]+(?:\.\d{1,2})?)""")
            val amtMatch = genericAmtRegex.find(trimmed)
            val amt = amtMatch?.let { MoneyFormatter.parseAmountToPaise(it.groupValues[1]) } ?: 0L
            if (amt > 0L) {
                val isCredit = Regex("""(?i)\b(credited|received|refund|cashback)\b""").containsMatchIn(trimmed)
                return ParsedEvent(
                    sourceType = SourceType.SMS,
                    externalUniqueId = uniqueId,
                    sender = sender,
                    receivedAtMs = receivedAtMs,
                    rawPayload = trimmed,
                    institution = detectInstitution("$sender $trimmed"),
                    accountTypeGuess = if (trimmed.contains("credit card", true) || trimmed.contains("bobcard", true)) AccountType.CREDIT_CARD else AccountType.SAVINGS,
                    accountSuffix = Regex("""(?i)(?:xx|x|\*\*|ending\s+)(\d{3,4})""").find(trimmed)?.groupValues?.get(1),
                    direction = if (isCredit) Direction.CR else Direction.DR,
                    kind = TransactionKind.PROVISIONAL,
                    amountPaise = amt,
                    transactionTimeMs = receivedAtMs,
                    merchantRaw = "Unrecognized Financial Alert ($sender)",
                    channel = if (trimmed.contains("upi", true)) "UPI" else "UNKNOWN",
                    confidence = 0.55,
                    diagnosticNote = "Unrecognized financial template preserved for manual review."
                )
            }
        }

        return null
    }

    private fun inferCardChannel(merchant: String): String {
        val lower = merchant.lowercase(Locale.ENGLISH)
        return when {
            lower.startsWith("upi-") || lower.startsWith("upi/") || lower.contains("upi-") -> "UPI"
            listOf("amazon", "flipkart", "swiggy", "zomato", "blinkit", "zepto", "bigbasket", "bookmyshow", "netflix", "makemytrip", "uber", "irctc", "myntra")
                .any { lower.contains(it) } -> "CARD_ONLINE"
            else -> "CARD_POS"
        }
    }

    private fun detectInstitution(text: String): String {
        val lower = text.lowercase(Locale.ENGLISH)
        return when {
            lower.contains("bobcard") -> "BOBCARD"
            lower.contains("kotak") -> "Kotak Mahindra Bank"
            lower.contains("icici") -> "ICICI Bank"
            lower.contains("baroda") || lower.contains("bob") -> "Bank of Baroda"
            else -> "Unknown Bank"
        }
    }

    private fun parseDate(raw: String, vararg patterns: String): Long? {
        for (pattern in patterns) {
            try {
                val sdf = SimpleDateFormat(pattern, Locale.ENGLISH).apply {
                    timeZone = istZone
                    isLenient = false
                }
                return sdf.parse(raw.trim())?.time
            } catch (_: Exception) {
                // try next pattern
            }
        }
        return null
    }

    fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
