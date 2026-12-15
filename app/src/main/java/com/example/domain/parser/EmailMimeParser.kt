package com.example.domain.parser

import com.example.domain.model.AccountType
import com.example.domain.model.Direction
import com.example.domain.model.EmiInstallment
import com.example.domain.model.EmiPlan
import com.example.domain.model.EmiStatus
import com.example.domain.model.MoneyFormatter
import com.example.domain.model.ParsedEvent
import com.example.domain.model.SourceType
import com.example.domain.model.TransactionKind
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Gmail MIME / Base64URL decoder and financial email parser covering Appendix B1–B5:
 * - B1: BOBCARD debit/purchase confirmation
 * - B2: Kotak credit-card debit/purchase (extracts exact body timestamp distinct from arrival)
 * - B3: Kotak credit-card payment received
 * - B4: BOBCARD Pre-EMI confirmation & full multi-row amortization schedule
 * - B5: Unobserved financial emails preserved for review rather than silently discarded
 */
object EmailMimeParser {
    const val PARSER_VERSION = "gmail-1.0.0"
    private val istZone = TimeZone.getTimeZone("Asia/Kolkata")

    private val allowedFinancialDomains = listOf(
        "bobcard.in",
        "kotak.bank.in",
        "kotak.com",
        "icicibank.com",
        "bankofbaroda.co.in",
        "bankofbaroda.com"
    )

    // B1: BOBCARD purchase email
    private val bobCardPurchaseEmailRegex = Regex(
        """(?is)BOBCARD\s*\*\*(\d{4})\s+for\s+a\s+transaction\s+of\s+(?:INR|Rs\.?)\s*([\d,]+(?:\.\d{1,2})?)\s+at\s+(.+?)\s+on\s+(\d{2}-\d{2}-\d{4})\..*?available\s+balance.*?Rs\.?\s*([\d,]+(?:\.\d{1,2})?).*?total\s+outstanding\s+of\s+Rs\.?\s*([\d,]+(?:\.\d{1,2})?)"""
    )

    // B2: Kotak CC purchase email (body date & exact time!)
    private val kotakCcPurchaseEmailRegex = Regex(
        """(?is)(?:INR|Rs\.?)\s*([\d,]+(?:\.\d{1,2})?)\s+spent\s+at\s+(.+?)\s+on\s+(\d{2}/\d{2}/\d{2,4})\s+at\s+(\d{1,2}:\d{2}:\d{2}\s*[AP]M)\s+using\s+your\s+Kotak\s+Credit\s+Card\s+x(\d{3,4}).*?available\s+credit\s+limit\s+is\s+(?:INR|Rs\.?)\s*([\d,]+(?:\.\d{1,2})?)"""
    )

    // B3: Kotak CC payment received email
    private val kotakCcPaymentEmailRegex = Regex(
        """(?is)Thank\s+you\s+for\s+your\s+payment\s+of\s+(?:INR|Rs\.?)\s*([\d,]+(?:\.\d{1,2})?)\s+towards\s+your\s+Kotak\s+Credit\s+Card\s+x(\d{3,4})\s+on\s+(\d{2}-[A-Za-z]{3}-\d{4})\..*?updated\s+available\s+credit\s+limit\s+is\s+(?:INR|Rs\.?)\s*([\d,]+(?:\.\d{1,2})?)"""
    )

    // B4: BOBCARD Pre-EMI confirmation & Amortization schedule
    private val bobCardEmiHeaderRegex = Regex(
        """(?is)purchase\s+of\s+(?:₹|Rs\.?|INR|\?)\s*([\d,]+(?:\.\d{1,2})?)\s+made\s+on\s+your\s+BOBCARD\s*\*\*(\d{4})\s+on\s+(\d{2}-\d{2}-\d{4})\s+at\s+(.+?)\s+has\s+been\s+successfully\s+converted\s+into\s+Equated\s+Monthly\s+Instalments.*?reference\s+number\s+([A-Za-z0-9]+).*?BOBCARD\s*\*\*(\d{4})\s+account"""
    )

    private val emiRowRegex = Regex(
        """(?m)^\s*(\d{1,3})\s*[|\t ]+\s*(\d{2}-\d{2}-\d{4})\s*[|\t ]+\s*([\d,]+(?:\.\d{1,2})?)\s*[|\t ]+\s*([\d,]+(?:\.\d{1,2})?)\s*[|\t ]+\s*([\d,]+(?:\.\d{1,2})?)"""
    )

    /**
     * Decodes Base64URL safely with optional missing padding and whitespace normalization.
     * Treats reported MIME byte size mismatch on text parts as a non-blocking diagnostic warning
     * per PRD §4.2.
     */
    data class DecodedPayload(
        val bytes: ByteArray,
        val text: String,
        val sizeMismatchWarning: String?
    )

    private val base64DecodeTable = IntArray(256) { -1 }.apply {
        for (i in 'A'..'Z') this[i.code] = i - 'A'
        for (i in 'a'..'z') this[i.code] = i - 'a' + 26
        for (i in '0'..'9') this[i.code] = i - '0' + 52
        this['+'.code] = 62
        this['-'.code] = 62
        this['/'.code] = 63
        this['_'.code] = 63
    }

    private fun decodeBase64Bytes(input: String): ByteArray {
        val cleaned = input.replace("\\s".toRegex(), "")
        if (cleaned.isEmpty()) return ByteArray(0)
        val out = ByteArray((cleaned.length * 3) / 4 + 3)
        var outIdx = 0
        var buffer = 0
        var bits = 0
        for (ch in cleaned) {
            if (ch == '=') break
            val code = ch.code
            val value = if (code < 256) base64DecodeTable[code] else -1
            if (value < 0) {
                throw IllegalArgumentException("Illegal base64 character: $ch")
            }
            buffer = (buffer shl 6) or value
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out[outIdx++] = ((buffer shr bits) and 0xFF).toByte()
            }
        }
        return out.copyOf(outIdx)
    }

    fun decodeBase64Url(encoded: String, reportedSizeBytes: Int? = null): DecodedPayload {
        val bytes = decodeBase64Bytes(encoded)
        val text = String(bytes, Charsets.UTF_8)
        val warning = if (reportedSizeBytes != null && reportedSizeBytes > 0 && bytes.size != reportedSizeBytes) {
            "MIME reported size ($reportedSizeBytes B) differed from decoded size (${bytes.size} B); text preserved."
        } else null
        return DecodedPayload(bytes, text, warning)
    }

    fun stripHtmlToPlainText(html: String): String {
        return html
            .replace(Regex("(?is)<(script|style).*?>.*?</\\1>"), " ")
            .replace(Regex("(?i)<br\\s*/?>|</p>|</tr>|</div>|</li>"), "\n")
            .replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&#8377;", "₹")
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    fun isCredibleFinancialSender(sender: String): Boolean {
        val lower = sender.lowercase(Locale.ENGLISH)
        return allowedFinancialDomains.any { lower.contains(it) }
    }

    fun parseEmail(
        messageId: String,
        threadId: String?,
        sender: String,
        subject: String,
        rawBody: String,
        receivedAtMs: Long,
        userId: String = "",
        diagnosticWarning: String? = null
    ): ParsedEvent? {
        val body = if (rawBody.contains("<html", true) || rawBody.contains("<div", true) || rawBody.contains("<td", true)) {
            stripHtmlToPlainText(rawBody)
        } else rawBody.trim()

        if (body.isEmpty() || SmsParser.isActualOtpMessage("$subject\n$body")) return null

        val deepLink = "https://mail.google.com/mail/u/0/#inbox/${threadId ?: messageId}"
        val uniqueId = "gmail_$messageId"

        // B4: BOBCARD Pre-EMI confirmation & Amortization schedule
        bobCardEmiHeaderRegex.find(body)?.let { m ->
            val convertedAmt = MoneyFormatter.parseAmountToPaise(m.groupValues[1]) ?: return null
            val purchaseSuffix = m.groupValues[2]
            val purchaseDateMs = parseDate(m.groupValues[3], "dd-MM-yyyy") ?: receivedAtMs
            val merchant = m.groupValues[4].trim()
            val refNumber = m.groupValues[5].trim()
            val repaymentAlias = m.groupValues[6]

            val annualRatePct = Regex("""(?i)Annual\s+Interest\s+Rate\s*\(%\)\s*([\d.]+)""").find(body)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
            val tenure = Regex("""(?i)Term\s*\(Months\)\s*(\d+)""").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: 3
            val totalInterest = Regex("""(?i)Total\s+Interest\s*\(Rs\.?\)\s*([\d,]+(?:\.\d{1,2})?)""").find(body)?.groupValues?.get(1)?.let { MoneyFormatter.parseAmountToPaise(it) } ?: 0L
            val regularEmi = Regex("""(?i)EMI\s+Amount\s*\(Rs\.?\)\s*([\d,]+(?:\.\d{1,2})?)""").find(body)?.groupValues?.get(1)?.let { MoneyFormatter.parseAmountToPaise(it) } ?: (convertedAmt / tenure.coerceAtLeast(1))
            val processingFee = Regex("""(?i)Processing\s+Fees\s*\(Rs\.?\)\s*([\d,]+(?:\.\d{1,2})?)""").find(body)?.groupValues?.get(1)?.let { MoneyFormatter.parseAmountToPaise(it) } ?: 0L

            val schedule = emiRowRegex.findAll(body).mapNotNull { row ->
                val serial = row.groupValues[1].toIntOrNull() ?: return@mapNotNull null
                val dueMs = parseDate(row.groupValues[2], "dd-MM-yyyy") ?: return@mapNotNull null
                val emiPaise = MoneyFormatter.parseAmountToPaise(row.groupValues[3]) ?: return@mapNotNull null
                val principalPaise = MoneyFormatter.parseAmountToPaise(row.groupValues[4]) ?: return@mapNotNull null
                val interestPaise = MoneyFormatter.parseAmountToPaise(row.groupValues[5]) ?: return@mapNotNull null
                EmiInstallment(serial, dueMs, emiPaise, principalPaise, interestPaise, posted = false)
            }.toList()

            val emiPlan = EmiPlan(
                id = "emi_${UUID.randomUUID().toString().take(8)}",
                userId = userId,
                accountId = "bobcard_$purchaseSuffix",
                merchant = merchant,
                convertedPrincipalPaise = convertedAmt,
                annualInterestRateBps = (annualRatePct * 100).toInt(),
                tenureMonths = tenure,
                totalInterestPaise = totalInterest,
                processingFeePaise = processingFee,
                gstEstimatePaise = ((processingFee + totalInterest) * 18L) / 100L, // Explicitly labeled estimate
                regularEmiPaise = regularEmi,
                conversionDateMs = purchaseDateMs,
                referenceNumber = refNumber,
                repaymentAlias = repaymentAlias,
                status = EmiStatus.ACTIVE,
                schedule = schedule
            )

            return ParsedEvent(
                sourceType = SourceType.GMAIL,
                externalUniqueId = uniqueId,
                sender = sender,
                receivedAtMs = receivedAtMs,
                rawPayload = body,
                institution = "BOBCARD",
                accountTypeGuess = AccountType.CREDIT_CARD,
                accountSuffix = purchaseSuffix,
                direction = Direction.DR,
                kind = TransactionKind.EMI_PRINCIPAL,
                amountPaise = convertedAmt,
                transactionTimeMs = purchaseDateMs,
                merchantRaw = merchant,
                channel = "EMI_CONVERSION",
                referenceId = refNumber,
                emiPlanParsed = emiPlan,
                gmailDeepLink = deepLink,
                confidence = 0.98,
                diagnosticNote = listOfNotNull(
                    diagnosticWarning,
                    "EMI conversion linked to purchase card **$purchaseSuffix (repayment alias **$repaymentAlias). GST is an 18% estimate."
                ).joinToString(" ")
            )
        }

        // B1: BOBCARD debit/purchase confirmation
        bobCardPurchaseEmailRegex.find(body)?.let { m ->
            val suffix = m.groupValues[1]
            val amt = MoneyFormatter.parseAmountToPaise(m.groupValues[2]) ?: return null
            val merchant = m.groupValues[3].trim()
            val txMs = parseDate(m.groupValues[4], "dd-MM-yyyy") ?: receivedAtMs
            val avail = MoneyFormatter.parseAmountToPaise(m.groupValues[5])
            val outstanding = MoneyFormatter.parseAmountToPaise(m.groupValues[6])
            val channel = if (merchant.startsWith("upi-", true)) "UPI" else "CARD_ONLINE"
            return ParsedEvent(
                sourceType = SourceType.GMAIL,
                externalUniqueId = uniqueId,
                sender = sender,
                receivedAtMs = receivedAtMs,
                rawPayload = body,
                institution = "BOBCARD",
                accountTypeGuess = AccountType.CREDIT_CARD,
                accountSuffix = suffix,
                direction = Direction.DR,
                kind = TransactionKind.EXPENSE,
                amountPaise = amt,
                transactionTimeMs = txMs,
                merchantRaw = merchant,
                channel = channel,
                availableLimitPaise = avail,
                outstandingPaise = outstanding,
                gmailDeepLink = deepLink,
                confidence = 0.97,
                diagnosticNote = diagnosticWarning
            )
        }

        // B2: Kotak credit-card debit/purchase (uses exact body timestamp, not email arrival!)
        kotakCcPurchaseEmailRegex.find(body)?.let { m ->
            val amt = MoneyFormatter.parseAmountToPaise(m.groupValues[1]) ?: return null
            val merchant = m.groupValues[2].trim()
            val datePart = m.groupValues[3].trim()
            val timePart = m.groupValues[4].trim()
            val suffix = m.groupValues[5]
            val avail = MoneyFormatter.parseAmountToPaise(m.groupValues[6])
            val txMs = parseDate("$datePart $timePart", "dd/MM/yy hh:mm:ss a", "dd/MM/yyyy hh:mm:ss a") ?: receivedAtMs
            val channel = if (merchant.startsWith("upi", true)) "UPI" else "CARD_ONLINE"
            return ParsedEvent(
                sourceType = SourceType.GMAIL,
                externalUniqueId = uniqueId,
                sender = sender,
                receivedAtMs = receivedAtMs,
                rawPayload = body,
                institution = "Kotak Mahindra Bank",
                accountTypeGuess = AccountType.CREDIT_CARD,
                accountSuffix = suffix,
                direction = Direction.DR,
                kind = TransactionKind.EXPENSE,
                amountPaise = amt,
                transactionTimeMs = txMs,
                merchantRaw = merchant,
                channel = channel,
                availableLimitPaise = avail,
                gmailDeepLink = deepLink,
                confidence = 0.98,
                diagnosticNote = diagnosticWarning
            )
        }

        // B3: Kotak credit-card payment received
        kotakCcPaymentEmailRegex.find(body)?.let { m ->
            val amt = MoneyFormatter.parseAmountToPaise(m.groupValues[1]) ?: return null
            val suffix = m.groupValues[2]
            val txMs = parseDate(m.groupValues[3], "dd-MMM-yyyy") ?: receivedAtMs
            val avail = MoneyFormatter.parseAmountToPaise(m.groupValues[4])
            return ParsedEvent(
                sourceType = SourceType.GMAIL,
                externalUniqueId = uniqueId,
                sender = sender,
                receivedAtMs = receivedAtMs,
                rawPayload = body,
                institution = "Kotak Mahindra Bank",
                accountTypeGuess = AccountType.CREDIT_CARD,
                accountSuffix = suffix,
                direction = Direction.CR,
                kind = TransactionKind.CARD_PAYMENT,
                amountPaise = amt,
                transactionTimeMs = txMs,
                merchantRaw = "Kotak Credit Card Payment",
                channel = "CARD_PAYMENT",
                availableLimitPaise = avail,
                gmailDeepLink = deepLink,
                confidence = 0.98,
                diagnosticNote = diagnosticWarning
            )
        }

        // B5: Unobserved credible financial email -> preserve for review rather than silently dropping!
        if (isCredibleFinancialSender(sender)) {
            val amtMatch = Regex("""(?i)(?:INR|Rs\.?|₹)\s*([\d,]+(?:\.\d{1,2})?)""").find(body)
            val amt = amtMatch?.let { MoneyFormatter.parseAmountToPaise(it.groupValues[1]) } ?: 0L
            if (amt > 0L) {
                val isCredit = Regex("""(?i)\b(payment\s+received|credited|refund|reversal|cashback)\b""").containsMatchIn("$subject $body")
                val kind = when {
                    Regex("""(?i)refund|reversal""").containsMatchIn("$subject $body") -> TransactionKind.REFUND
                    Regex("""(?i)payment\s+received""").containsMatchIn("$subject $body") -> TransactionKind.CARD_PAYMENT
                    else -> TransactionKind.PROVISIONAL
                }
                val inst = when {
                    sender.contains("bobcard", true) -> "BOBCARD"
                    sender.contains("kotak", true) -> "Kotak Mahindra Bank"
                    sender.contains("icici", true) -> "ICICI Bank"
                    sender.contains("baroda", true) -> "Bank of Baroda"
                    else -> "Financial Issuer"
                }
                return ParsedEvent(
                    sourceType = SourceType.GMAIL,
                    externalUniqueId = uniqueId,
                    sender = sender,
                    receivedAtMs = receivedAtMs,
                    rawPayload = body,
                    institution = inst,
                    accountTypeGuess = if (inst == "BOBCARD" || subject.contains("credit card", true)) AccountType.CREDIT_CARD else AccountType.SAVINGS,
                    accountSuffix = Regex("""(?i)(?:\*\*|x|xx|ending\s+)(\d{3,4})""").find("$subject $body")?.groupValues?.get(1),
                    direction = if (isCredit) Direction.CR else Direction.DR,
                    kind = kind,
                    amountPaise = amt,
                    transactionTimeMs = receivedAtMs,
                    merchantRaw = subject.take(120).ifBlank { "Unrecognized Financial Email" },
                    gmailDeepLink = deepLink,
                    confidence = 0.60,
                    diagnosticNote = listOfNotNull(
                        diagnosticWarning,
                        "Unobserved financial email variant preserved for owner review."
                    ).joinToString(" ")
                )
            }
        }

        return null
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
                // try next
            }
        }
        return null
    }
}
