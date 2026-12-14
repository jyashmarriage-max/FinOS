package com.example.domain.parser

import android.content.Context
import com.example.domain.model.AccountType
import com.example.domain.model.Direction
import com.example.domain.model.MoneyFormatter
import com.example.domain.model.ParsedEvent
import com.example.domain.model.SourceType
import com.example.domain.model.StatementReconciliationStatus
import com.example.domain.model.TransactionKind
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Encrypted PDF statement parser covering all 5 observed layouts (Appendix C1–C5):
 * - C1: Kotak Mahindra Savings Account
 * - C2: Bank of Baroda Savings Account (isolating Term Deposit / FD summary boundary)
 * - C3: ICICI Bank Savings Account (multi-line particulars, ignoring B/F and per-page Total:)
 * - C4: Kotak Cashback+ Credit Card (with bank Category & consolidated Rewards Summary)
 * - C5: BOBCARD RuPay Eterna Credit Card (with explicit row-level Reward Points column & DR/CR)
 */
object StatementPdfParser {
    const val PARSER_VERSION = "pdf-1.0.0"
    private val istZone = TimeZone.getTimeZone("Asia/Kolkata")
    @Volatile
    private var pdfBoxInitialized = false

    enum class StatementLayout {
        KOTAK_SAVINGS,
        BOB_SAVINGS,
        ICICI_SAVINGS,
        KOTAK_CASHBACK_CC,
        BOBCARD_ETERNA_CC,
        UNKNOWN
    }

    data class FixedDepositSummary(
        val accountNumber: String,
        val openDate: String,
        val maturityDate: String,
        val depositAmountPaise: Long,
        val maturityAmountPaise: Long,
        val roiPercent: String
    )

    data class RewardSummaryExtract(
        val openingScaled: Long?,
        val earnedScaled: Long?,
        val redeemedOrExpiredScaled: Long?,
        val closingScaled: Long?
    )

    data class StatementParseResult(
        val layout: StatementLayout,
        val issuer: String,
        val accountType: AccountType,
        val accountSuffix: String?,
        val openingBalancePaise: Long?,
        val closingBalancePaise: Long?,
        val periodStartMs: Long?,
        val periodEndMs: Long?,
        val events: List<ParsedEvent>,
        val fixedDeposits: List<FixedDepositSummary> = emptyList(),
        val rewardSummary: RewardSummaryExtract? = null,
        val balanceContinuous: Boolean = false,
        val reconciliationStatus: StatementReconciliationStatus = StatementReconciliationStatus.PARTIAL,
        val passwordError: Boolean = false,
        val errorMessage: String? = null,
        val diagnostics: List<String> = emptyList()
    )

    fun extractPagesFromPdf(
        context: Context,
        inputStream: InputStream,
        password: String? = null
    ): Result<List<String>> {
        return try {
            if (!pdfBoxInitialized) {
                PDFBoxResourceLoader.init(context.applicationContext)
                pdfBoxInitialized = true
            }
            val bytes = inputStream.readBytes()
            val document = if (password.isNullOrEmpty()) {
                PDDocument.load(bytes)
            } else {
                PDDocument.load(bytes, password)
            }
            document.use { doc ->
                val pages = mutableListOf<String>()
                val stripper = PDFTextStripper().apply {
                    sortByPosition = true
                }
                for (page in 1..doc.numberOfPages) {
                    stripper.startPage = page
                    stripper.endPage = page
                    pages.add(stripper.getText(doc))
                }
                Result.success(pages)
            }
        } catch (e: InvalidPasswordException) {
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Pure-text entry point enabling both PDFBox extraction and direct synthetic fixture testing. */
    fun parseExtractedPages(
        pages: List<String>,
        fileName: String,
        statementUniqueId: String
    ): StatementParseResult {
        if (pages.isEmpty()) {
            return StatementParseResult(
                layout = StatementLayout.UNKNOWN,
                issuer = "Unknown",
                accountType = AccountType.SAVINGS,
                accountSuffix = null,
                openingBalancePaise = null,
                closingBalancePaise = null,
                periodStartMs = null,
                periodEndMs = null,
                events = emptyList(),
                reconciliationStatus = StatementReconciliationStatus.FAILED,
                errorMessage = "Statement PDF contained no extractable text."
            )
        }

        val combined = pages.joinToString("\n---PAGE---\n")
        val layout = detectLayout(combined)

        return when (layout) {
            StatementLayout.KOTAK_SAVINGS -> parseKotakSavings(pages, fileName, statementUniqueId)
            StatementLayout.BOB_SAVINGS -> parseBobSavings(pages, fileName, statementUniqueId)
            StatementLayout.ICICI_SAVINGS -> parseIciciSavings(pages, fileName, statementUniqueId)
            StatementLayout.KOTAK_CASHBACK_CC -> parseKotakCashbackCc(pages, fileName, statementUniqueId)
            StatementLayout.BOBCARD_ETERNA_CC -> parseBobCardEternaCc(pages, fileName, statementUniqueId)
            StatementLayout.UNKNOWN -> StatementParseResult(
                layout = StatementLayout.UNKNOWN,
                issuer = "Unknown",
                accountType = AccountType.SAVINGS,
                accountSuffix = null,
                openingBalancePaise = null,
                closingBalancePaise = null,
                periodStartMs = null,
                periodEndMs = null,
                events = emptyList(),
                reconciliationStatus = StatementReconciliationStatus.FAILED,
                errorMessage = "Unsupported statement layout — preserved for manual review."
            )
        }
    }

    fun detectLayout(text: String): StatementLayout {
        val upper = text.uppercase(Locale.ENGLISH)
        return when {
            upper.contains("CASHBACK+ CREDIT CARD") || upper.contains("KOTAK") && upper.contains("TOTAL AMOUNT DUE") ->
                StatementLayout.KOTAK_CASHBACK_CC
            upper.contains("RUPAY ETERNA") || (upper.contains("BOBCARD") && upper.contains("BONUS/REWARD POINTS SUMMARY")) ->
                StatementLayout.BOBCARD_ETERNA_CC
            upper.contains("SAVINGS ACCOUNT TRANSACTIONS") && upper.contains("WITHDRAWAL (DR.)") ->
                StatementLayout.KOTAK_SAVINGS
            upper.contains("BANK OF BARODA") || upper.contains("SUMMARY OF TERM DEPOSITS") || upper.contains("WITHDRAWAL (DR)") && upper.contains("NARRATION") ->
                StatementLayout.BOB_SAVINGS
            upper.contains("STATEMENT OF TRANSACTIONS IN SAVINGS ACCOUNT") && upper.contains("PARTICULARS") && upper.contains("WITHDRAWALS") ->
                StatementLayout.ICICI_SAVINGS
            else -> StatementLayout.UNKNOWN
        }
    }

    // C1: Kotak Savings Account
    private fun parseKotakSavings(pages: List<String>, fileName: String, uniquePrefix: String): StatementParseResult {
        val full = pages.joinToString("\n")
        val suffix = Regex("""(?i)Account\s+No\.?[:\s]*[X*]*(\d{3,4})""").find(full)?.groupValues?.get(1)
        val events = mutableListOf<ParsedEvent>()
        var opening: Long? = null
        var running: Long? = null
        var continuous = true
        var rowCounter = 0

        val rowRegex = Regex("""^\s*(\d+)\s+(\d{2}\s+[A-Za-z]{3}\s+\d{4})\s+(.+?)\s+(UPI-[A-Za-z0-9-]+|[A-Za-z0-9/-]{4,})\s+([\d,]+\.\d{2})\s+([\d,]+\.\d{2})\s*$""")
        val openingRegex = Regex("""(?i)Opening\s+Balance.*?([\d,]+\.\d{2})""")

        for ((pageIdx, pageText) in pages.withIndex()) {
            if (pageText.contains("End of Statement", true) && pageIdx > 1) break
            val lines = pageText.lines()
            for (line in lines) {
                if (opening == null) {
                    openingRegex.find(line)?.let {
                        opening = MoneyFormatter.parseAmountToPaise(it.groupValues[1])
                        running = opening
                    }
                }
                if (line.contains("Account Summary", true) || line.contains("End of Statement", true)) break

                val m = rowRegex.find(line) ?: continue
                rowCounter++
                val txMs = parseDate(m.groupValues[2], "dd MMM yyyy") ?: continue
                val desc = m.groupValues[3].trim()
                val chqRef = m.groupValues[4].trim()
                val amount = MoneyFormatter.parseAmountToPaise(m.groupValues[5]) ?: continue
                val balanceAfter = MoneyFormatter.parseAmountToPaise(m.groupValues[6]) ?: continue

                val direction = if (running != null) {
                    when {
                        balanceAfter == running!! - amount -> Direction.DR
                        balanceAfter == running!! + amount -> Direction.CR
                        else -> {
                            continuous = false
                            if (balanceAfter < running!!) Direction.DR else Direction.CR
                        }
                    }
                } else Direction.DR
                running = balanceAfter

                val embeddedUpiRef = Regex("""UPI/[^/]+/[^/]+/(\d{9,18})""").find(desc)?.groupValues?.get(1)
                events.add(
                    ParsedEvent(
                        sourceType = SourceType.PDF_STATEMENT,
                        externalUniqueId = "${uniquePrefix}_kotak_sa_p${pageIdx + 1}_r$rowCounter",
                        sender = "Kotak Savings Statement ($fileName)",
                        receivedAtMs = txMs,
                        rawPayload = line.trim(),
                        institution = "Kotak Mahindra Bank",
                        accountTypeGuess = AccountType.SAVINGS,
                        accountSuffix = suffix,
                        direction = direction,
                        kind = if (direction == Direction.DR) TransactionKind.EXPENSE else TransactionKind.PROVISIONAL,
                        amountPaise = amount,
                        transactionTimeMs = txMs,
                        postedDateMs = txMs,
                        merchantRaw = extractUpiCounterparty(desc),
                        channel = if (desc.contains("UPI", true)) "UPI" else "NETBANKING",
                        referenceId = embeddedUpiRef ?: chqRef,
                        secondaryRefId = chqRef,
                        balanceAfterPaise = balanceAfter,
                        statementPage = pageIdx + 1,
                        statementRowIndex = rowCounter,
                        confidence = 0.99
                    )
                )
            }
        }

        val status = if (events.isNotEmpty() && continuous && opening != null) {
            StatementReconciliationStatus.RECONCILED
        } else StatementReconciliationStatus.PARTIAL

        return StatementParseResult(
            layout = StatementLayout.KOTAK_SAVINGS,
            issuer = "Kotak Mahindra Bank",
            accountType = AccountType.SAVINGS,
            accountSuffix = suffix,
            openingBalancePaise = opening,
            closingBalancePaise = running,
            periodStartMs = events.minOfOrNull { it.transactionTimeMs },
            periodEndMs = events.maxOfOrNull { it.transactionTimeMs },
            events = events,
            balanceContinuous = continuous && opening != null,
            reconciliationStatus = status
        )
    }

    // C2: Bank of Baroda Savings Account (strict FD boundary isolation!)
    private fun parseBobSavings(pages: List<String>, fileName: String, uniquePrefix: String): StatementParseResult {
        val full = pages.joinToString("\n")
        val suffix = Regex("""(?i)Savings\s+Account\s+\w*?(\d{4})\b""").find(full)?.groupValues?.get(1)
        val events = mutableListOf<ParsedEvent>()
        val fds = mutableListOf<FixedDepositSummary>()
        var opening: Long? = null
        var closing: Long? = null
        var running: Long? = null
        var continuous = true
        var rowCounter = 0

        val rowRegex = Regex("""^\s*(\d{2}-\d{2}-\d{4})\s+(.+?)\s+([\d,]+\.\d{2})\s+([\d,]+\.\d{2})\s*(?:Cr|Dr)?\s*$""", RegexOption.IGNORE_CASE)
        val fdRegex = Regex("""^\s*(\d{8,16})\s+(\d{2}-\d{2}-\d{4})\s+(\d{2}-\d{2}-\d{4})\s+.+?\s+([\d.]+)\s+.+?\s+([\d,]+\.\d{2})\s+([\d,]+\.\d{2})""")

        var inFdSection = false
        for ((pageIdx, pageText) in pages.withIndex()) {
            for (rawLine in pageText.lines()) {
                val line = rawLine.trim()
                if (line.contains("Summary of Term Deposits", true) || line.contains("FIXED DEPOSIT", true)) {
                    inFdSection = true
                    continue
                }
                if (inFdSection) {
                    fdRegex.find(line)?.let { fm ->
                        fds.add(
                            FixedDepositSummary(
                                accountNumber = fm.groupValues[1],
                                openDate = fm.groupValues[2],
                                maturityDate = fm.groupValues[3],
                                roiPercent = fm.groupValues[4],
                                depositAmountPaise = MoneyFormatter.parseAmountToPaise(fm.groupValues[5]) ?: 0L,
                                maturityAmountPaise = MoneyFormatter.parseAmountToPaise(fm.groupValues[6]) ?: 0L
                            )
                        )
                    }
                    continue
                }
                if (line.contains("Opening Balance", true)) {
                    val amt = Regex("""([\d,]+\.\d{2})""").find(line)?.groupValues?.get(1)
                    opening = amt?.let { MoneyFormatter.parseAmountToPaise(it) }
                    running = opening
                    continue
                }
                if (line.contains("Closing Balance", true)) {
                    val amt = Regex("""([\d,]+\.\d{2})""").find(line)?.groupValues?.get(1)
                    closing = amt?.let { MoneyFormatter.parseAmountToPaise(it) }
                    continue
                }

                val m = rowRegex.find(line) ?: continue
                rowCounter++
                val txMs = parseDate(m.groupValues[1], "dd-MM-yyyy") ?: continue
                val narration = m.groupValues[2].trim()
                val amount = MoneyFormatter.parseAmountToPaise(m.groupValues[3]) ?: continue
                val balanceAfter = MoneyFormatter.parseAmountToPaise(m.groupValues[4]) ?: continue

                val direction = if (running != null) {
                    when {
                        balanceAfter == running!! - amount -> Direction.DR
                        balanceAfter == running!! + amount -> Direction.CR
                        else -> {
                            continuous = false
                            if (balanceAfter < running!!) Direction.DR else Direction.CR
                        }
                    }
                } else Direction.CR
                running = balanceAfter

                val isInterest = narration.contains("Int.Pd", true)
                val upiRef = Regex("""UPI/(\d{9,18})/""").find(narration)?.groupValues?.get(1)
                events.add(
                    ParsedEvent(
                        sourceType = SourceType.PDF_STATEMENT,
                        externalUniqueId = "${uniquePrefix}_bob_sa_p${pageIdx + 1}_r$rowCounter",
                        sender = "BOB Savings Statement ($fileName)",
                        receivedAtMs = txMs,
                        rawPayload = line,
                        institution = "Bank of Baroda",
                        accountTypeGuess = AccountType.SAVINGS,
                        accountSuffix = suffix,
                        direction = direction,
                        kind = when {
                            isInterest -> TransactionKind.INCOME
                            narration.startsWith("TO TRANSFER", true) -> TransactionKind.PROVISIONAL
                            direction == Direction.DR -> TransactionKind.EXPENSE
                            else -> TransactionKind.PROVISIONAL
                        },
                        amountPaise = amount,
                        transactionTimeMs = txMs,
                        postedDateMs = txMs,
                        merchantRaw = if (isInterest) "BOB Savings Interest" else extractUpiCounterparty(narration),
                        channel = if (narration.contains("UPI", true)) "UPI" else "NETBANKING",
                        referenceId = upiRef,
                        balanceAfterPaise = balanceAfter,
                        statementPage = pageIdx + 1,
                        statementRowIndex = rowCounter,
                        confidence = 0.99
                    )
                )
            }
        }

        val closingMatches = closing == null || running == closing
        val status = if (events.isNotEmpty() && continuous && closingMatches && opening != null) {
            StatementReconciliationStatus.RECONCILED
        } else StatementReconciliationStatus.PARTIAL

        return StatementParseResult(
            layout = StatementLayout.BOB_SAVINGS,
            issuer = "Bank of Baroda",
            accountType = AccountType.SAVINGS,
            accountSuffix = suffix,
            openingBalancePaise = opening,
            closingBalancePaise = closing ?: running,
            periodStartMs = events.minOfOrNull { it.transactionTimeMs },
            periodEndMs = events.maxOfOrNull { it.transactionTimeMs },
            events = events,
            fixedDeposits = fds,
            balanceContinuous = continuous && closingMatches && opening != null,
            reconciliationStatus = status
        )
    }

    // C3: ICICI Savings Account (multi-line particulars, ignores B/F and per-page Total:)
    private fun parseIciciSavings(pages: List<String>, fileName: String, uniquePrefix: String): StatementParseResult {
        val full = pages.joinToString("\n")
        val suffix = Regex("""(?i)Savings\s+Account\s+X+(\d{3,4})""").find(full)?.groupValues?.get(1)
        val events = mutableListOf<ParsedEvent>()
        var opening: Long? = null
        var running: Long? = null
        var continuous = true
        var rowCounter = 0

        val dateStartRegex = Regex("""^(\d{2}-\d{2}-\d{4})\s+(.*)$""")
        val amountsTailRegex = Regex("""([\d,]+\.\d{2})\s+([\d,]+\.\d{2})\s*$""")

        for ((pageIdx, pageText) in pages.withIndex()) {
            val lines = pageText.lines()
            var i = 0
            while (i < lines.size) {
                val line = lines[i].trim()
                if (line.startsWith("Other information related", true)) break
                if (line.startsWith("Total:", true) || line.startsWith("DATE ", true)) {
                    i++
                    continue
                }
                if (line.contains("B/F")) {
                    val bal = Regex("""([\d,]+\.\d{2})\s*$""").find(line)?.groupValues?.get(1)
                    if (opening == null && bal != null) {
                        opening = MoneyFormatter.parseAmountToPaise(bal)
                        running = opening
                    }
                    i++
                    continue
                }
                val dateMatch = dateStartRegex.find(line)
                if (dateMatch != null) {
                    val dateStr = dateMatch.groupValues[1]
                    val buffer = StringBuilder(dateMatch.groupValues[2])
                    var j = i + 1
                    while (j < lines.size) {
                        val next = lines[j].trim()
                        if (next.isEmpty() || dateStartRegex.containsMatchIn(next) ||
                            next.startsWith("Total:", true) || next.startsWith("Other information", true)
                        ) break
                        buffer.append(" ").append(next)
                        j++
                    }
                    val combinedRow = buffer.toString().trim()
                    val tailMatch = amountsTailRegex.find(combinedRow)
                    if (tailMatch != null) {
                        val amount = MoneyFormatter.parseAmountToPaise(tailMatch.groupValues[1])
                        val balanceAfter = MoneyFormatter.parseAmountToPaise(tailMatch.groupValues[2])
                        val txMs = parseDate(dateStr, "dd-MM-yyyy")
                        if (amount != null && balanceAfter != null && txMs != null) {
                            rowCounter++
                            val desc = combinedRow.removeRange(tailMatch.range).trim()
                            val direction = if (running != null) {
                                when {
                                    balanceAfter == running!! - amount -> Direction.DR
                                    balanceAfter == running!! + amount -> Direction.CR
                                    else -> {
                                        continuous = false
                                        if (balanceAfter < running!!) Direction.DR else Direction.CR
                                    }
                                }
                            } else Direction.DR
                            running = balanceAfter

                            val upiRef = Regex("""/(\d{10,16})/""").find(desc)?.groupValues?.get(1)
                            events.add(
                                ParsedEvent(
                                    sourceType = SourceType.PDF_STATEMENT,
                                    externalUniqueId = "${uniquePrefix}_icici_sa_p${pageIdx + 1}_r$rowCounter",
                                    sender = "ICICI Savings Statement ($fileName)",
                                    receivedAtMs = txMs,
                                    rawPayload = "$dateStr $combinedRow",
                                    institution = "ICICI Bank",
                                    accountTypeGuess = AccountType.SAVINGS,
                                    accountSuffix = suffix,
                                    direction = direction,
                                    kind = if (direction == Direction.DR) TransactionKind.EXPENSE else TransactionKind.PROVISIONAL,
                                    amountPaise = amount,
                                    transactionTimeMs = txMs,
                                    postedDateMs = txMs,
                                    merchantRaw = extractUpiCounterparty(desc),
                                    channel = if (desc.contains("UPI", true)) "UPI" else "NETBANKING",
                                    referenceId = upiRef,
                                    balanceAfterPaise = balanceAfter,
                                    statementPage = pageIdx + 1,
                                    statementRowIndex = rowCounter,
                                    confidence = 0.98
                                )
                            )
                        }
                    }
                    i = j
                } else {
                    i++
                }
            }
        }

        val status = if (events.isNotEmpty() && continuous && opening != null) {
            StatementReconciliationStatus.RECONCILED
        } else StatementReconciliationStatus.PARTIAL

        return StatementParseResult(
            layout = StatementLayout.ICICI_SAVINGS,
            issuer = "ICICI Bank",
            accountType = AccountType.SAVINGS,
            accountSuffix = suffix,
            openingBalancePaise = opening,
            closingBalancePaise = running,
            periodStartMs = events.minOfOrNull { it.transactionTimeMs },
            periodEndMs = events.maxOfOrNull { it.transactionTimeMs },
            events = events,
            balanceContinuous = continuous && opening != null,
            reconciliationStatus = status
        )
    }

    // C4: Kotak Cashback+ Credit Card (with Bank Category & Consolidated Rewards Summary)
    private fun parseKotakCashbackCc(pages: List<String>, fileName: String, uniquePrefix: String): StatementParseResult {
        val full = pages.joinToString("\n")
        val suffix = Regex("""(?i)Cashback\+\s+Credit\s+Card\s+X(\d{3,4})""").find(full)?.groupValues?.get(1)
        val events = mutableListOf<ParsedEvent>()
        var rowCounter = 0

        // Extract consolidated reward summary (5 numbers: opening, earned, redeemed, expired, available)
        val rewardNumbers = Regex("""(?is)Rewards\s+Summary.*?Points\s+available\s+([\d,]+)\s+([\d,]+)\s+([\d,]+)\s+([\d,]+)\s+([\d,]+)""")
            .find(full)
        val rewardSummary = rewardNumbers?.let { m ->
            RewardSummaryExtract(
                openingScaled = (m.groupValues[1].replace(",", "").toLongOrNull() ?: 0L) * 100L,
                earnedScaled = (m.groupValues[2].replace(",", "").toLongOrNull() ?: 0L) * 100L,
                redeemedOrExpiredScaled = ((m.groupValues[3].replace(",", "").toLongOrNull() ?: 0L) +
                    (m.groupValues[4].replace(",", "").toLongOrNull() ?: 0L)) * 100L,
                closingScaled = (m.groupValues[5].replace(",", "").toLongOrNull() ?: 0L) * 100L
            )
        }

        val knownKotakCategories = listOf(
            "Apparels", "Restaurants", "Grocery", "Automotive", "Fuel", "Entertainment", "Hardware", "Medical", "Travel", "Shopping"
        )
        val txRowRegex = Regex("""^(\d{2}-[A-Za-z]{3}-\d{4})\s+(.+?)\s+([\d,]+\.\d{2})(\s+Cr)?\s*$""", RegexOption.IGNORE_CASE)

        for ((pageIdx, pageText) in pages.withIndex()) {
            if (pageText.contains("Most Important Terms and Conditions", true)) break
            for (rawLine in pageText.lines()) {
                val line = rawLine.trim()
                if (line.startsWith("Total Purchases", true)) continue
                val m = txRowRegex.find(line) ?: continue
                rowCounter++
                val txMs = parseDate(m.groupValues[1], "dd-MMM-yyyy") ?: continue
                val middle = m.groupValues[2].trim()
                val amount = MoneyFormatter.parseAmountToPaise(m.groupValues[3]) ?: continue
                val isCr = m.groupValues[4].isNotBlank()

                var bankCategory: String? = null
                var desc = middle
                for (cat in knownKotakCategories) {
                    if (middle.endsWith(" $cat", ignoreCase = true)) {
                        bankCategory = cat
                        desc = middle.dropLast(cat.length).trim()
                        break
                    }
                }

                val isFuelWaiver = desc.contains("FUEL SURCHARGE WAIVER", true)
                val isPayment = isCr && (desc.startsWith("DP", true) || desc.contains("PAYMENT", true))
                val kind = when {
                    isFuelWaiver -> TransactionKind.CASHBACK_REDEMPTION
                    isPayment -> TransactionKind.CARD_PAYMENT
                    isCr -> TransactionKind.REFUND
                    else -> TransactionKind.EXPENSE
                }
                val upiRef = Regex("""UPI-K-([A-Za-z0-9]+)-""").find(desc)?.groupValues?.get(1)
                val merchantClean = Regex("""UPI-K-[A-Za-z0-9]+-(.+)""").find(desc)?.groupValues?.get(1)?.trim() ?: desc

                events.add(
                    ParsedEvent(
                        sourceType = SourceType.PDF_STATEMENT,
                        externalUniqueId = "${uniquePrefix}_kotak_cc_p${pageIdx + 1}_r$rowCounter",
                        sender = "Kotak Cashback+ Statement ($fileName)",
                        receivedAtMs = txMs,
                        rawPayload = line,
                        institution = "Kotak Mahindra Bank",
                        accountTypeGuess = AccountType.CREDIT_CARD,
                        accountSuffix = suffix,
                        direction = if (isCr) Direction.CR else Direction.DR,
                        kind = kind,
                        amountPaise = amount,
                        transactionTimeMs = txMs,
                        postedDateMs = txMs,
                        merchantRaw = merchantClean,
                        channel = if (desc.startsWith("UPI-K-", true)) "UPI" else "CARD_POS",
                        referenceId = upiRef,
                        bankCategory = bankCategory,
                        bankRowRewardPointsScaled = null, // Kotak exposes consolidated summary only
                        statementPage = pageIdx + 1,
                        statementRowIndex = rowCounter,
                        confidence = 0.99
                    )
                )
            }
        }

        return StatementParseResult(
            layout = StatementLayout.KOTAK_CASHBACK_CC,
            issuer = "Kotak Mahindra Bank",
            accountType = AccountType.CREDIT_CARD,
            accountSuffix = suffix,
            openingBalancePaise = null,
            closingBalancePaise = null,
            periodStartMs = events.minOfOrNull { it.transactionTimeMs },
            periodEndMs = events.maxOfOrNull { it.transactionTimeMs },
            events = events,
            rewardSummary = rewardSummary,
            balanceContinuous = events.isNotEmpty(),
            reconciliationStatus = if (events.isNotEmpty()) StatementReconciliationStatus.RECONCILED else StatementReconciliationStatus.PARTIAL
        )
    }

    // C5: BOBCARD RuPay Eterna Credit Card (with explicit row-level Reward Points column!)
    private fun parseBobCardEternaCc(pages: List<String>, fileName: String, uniquePrefix: String): StatementParseResult {
        val full = pages.joinToString("\n")
        val suffix = Regex("""(?i)PRIMARY\s+CARD\s*-\s*(\d{4})""").find(full)?.groupValues?.get(1)
            ?: Regex("""(?i)Card\s+No.*?(\d{4})\b""").find(full)?.groupValues?.get(1)
        val events = mutableListOf<ParsedEvent>()
        var rowCounter = 0

        val rewardMatch = Regex("""(?is)Bonus/Reward\s+Points\s+Summary.*?Closing\s+Balance\s+([\d,]+)\s+([\d,]+)\s+([\d,]+)\s+([\d,]+)""").find(full)
        val rewardSummary = rewardMatch?.let { m ->
            RewardSummaryExtract(
                openingScaled = (m.groupValues[1].replace(",", "").toLongOrNull() ?: 0L) * 100L,
                earnedScaled = (m.groupValues[2].replace(",", "").toLongOrNull() ?: 0L) * 100L,
                redeemedOrExpiredScaled = (m.groupValues[3].replace(",", "").toLongOrNull() ?: 0L) * 100L,
                closingScaled = (m.groupValues[4].replace(",", "").toLongOrNull() ?: 0L) * 100L
            )
        }

        // Date | [Ref] | Particulars | [Reward Points] | Currency | Source Amt | Billed Amt DR/CR
        val rowRegex = Regex("""^(\d{2}/\d{2}/\d{4})\s+(.+?)\s+([A-Z]{3})\s+([\d,]+\.\d{2})\s+([\d,]+\.\d{2})\s+(DR|CR)\s*$""", RegexOption.IGNORE_CASE)

        for ((pageIdx, pageText) in pages.withIndex()) {
            if (pageText.contains("TERMS AND CONDITIONS", true) && pageIdx > 0) break
            for (rawLine in pageText.lines()) {
                val line = rawLine.trim()
                val m = rowRegex.find(line) ?: continue
                rowCounter++
                val txMs = parseDate(m.groupValues[1], "dd/MM/yyyy") ?: continue
                var middle = m.groupValues[2].trim()
                val currency = m.groupValues[3].uppercase(Locale.ENGLISH)
                val billedAmount = MoneyFormatter.parseAmountToPaise(m.groupValues[5]) ?: continue
                val dirStr = m.groupValues[6].uppercase(Locale.ENGLISH)
                val direction = if (dirStr == "CR") Direction.CR else Direction.DR

                // Optional leading Ref No (e.g., R123456, T98765, H54321)
                var refNo: String? = null
                val leadRef = Regex("""^([A-Z][A-Z0-9]{4,})\s+(.+)$""").find(middle)
                if (leadRef != null && !middle.startsWith("BBPS-PAYMENT", true) && !middle.startsWith("REWARD POINTS", true)) {
                    refNo = leadRef.groupValues[1]
                    middle = leadRef.groupValues[2].trim()
                }

                // Optional trailing integer Reward Points column (preserve explicit 0 vs blank null!)
                var rowPointsScaled: Long? = null
                val trailPts = Regex("""^(.+?)\s+(\d{1,6})$""").find(middle)
                if (trailPts != null && direction == Direction.DR) {
                    val candidatePts = trailPts.groupValues[2].toLongOrNull()
                    if (candidatePts != null) {
                        rowPointsScaled = candidatePts * 100L
                        middle = trailPts.groupValues[1].trim()
                    }
                }

                val kind = when {
                    middle.contains("BBPS-PAYMENT", true) || (direction == Direction.CR && middle.contains("PAYMENT", true)) ->
                        TransactionKind.CARD_PAYMENT
                    middle.contains("REWARD POINTS CREDIT", true) ->
                        TransactionKind.CASHBACK_REDEMPTION
                    direction == Direction.CR -> TransactionKind.REFUND
                    else -> TransactionKind.EXPENSE
                }

                events.add(
                    ParsedEvent(
                        sourceType = SourceType.PDF_STATEMENT,
                        externalUniqueId = "${uniquePrefix}_bobcard_cc_p${pageIdx + 1}_r$rowCounter",
                        sender = "BOBCARD Eterna Statement ($fileName)",
                        receivedAtMs = txMs,
                        rawPayload = line,
                        institution = "BOBCARD",
                        accountTypeGuess = AccountType.CREDIT_CARD,
                        accountSuffix = suffix,
                        direction = direction,
                        kind = kind,
                        amountPaise = billedAmount,
                        currency = currency,
                        transactionTimeMs = txMs,
                        postedDateMs = txMs,
                        merchantRaw = middle,
                        channel = if (currency != "INR") "INTERNATIONAL" else "CARD_POS",
                        referenceId = refNo,
                        bankRowRewardPointsScaled = rowPointsScaled,
                        statementPage = pageIdx + 1,
                        statementRowIndex = rowCounter,
                        confidence = 0.99
                    )
                )
            }
        }

        return StatementParseResult(
            layout = StatementLayout.BOBCARD_ETERNA_CC,
            issuer = "BOBCARD",
            accountType = AccountType.CREDIT_CARD,
            accountSuffix = suffix,
            openingBalancePaise = null,
            closingBalancePaise = null,
            periodStartMs = events.minOfOrNull { it.transactionTimeMs },
            periodEndMs = events.maxOfOrNull { it.transactionTimeMs },
            events = events,
            rewardSummary = rewardSummary,
            balanceContinuous = events.isNotEmpty(),
            reconciliationStatus = if (events.isNotEmpty()) StatementReconciliationStatus.RECONCILED else StatementReconciliationStatus.PARTIAL
        )
    }

    private fun extractUpiCounterparty(desc: String): String {
        val parts = desc.split("/")
        return when {
            parts.size >= 2 && parts[0].equals("UPI", true) && parts[1].length >= 2 -> parts[1].trim()
            desc.startsWith("BY ", true) -> desc.removePrefix("BY ").trim()
            else -> desc.take(80).trim()
        }
    }

    private fun parseDate(raw: String, vararg patterns: String): Long? {
        for (p in patterns) {
            try {
                val sdf = SimpleDateFormat(p, Locale.ENGLISH).apply {
                    timeZone = istZone
                    isLenient = false
                }
                return sdf.parse(raw.trim())?.time
            } catch (_: Exception) {
                // next
            }
        }
        return null
    }
}
