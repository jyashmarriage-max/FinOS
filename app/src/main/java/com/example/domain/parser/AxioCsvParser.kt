package com.example.domain.parser

import com.example.domain.model.AccountType
import com.example.domain.model.Direction
import com.example.domain.model.MoneyFormatter
import com.example.domain.model.ParsedEvent
import com.example.domain.model.SourceType
import com.example.domain.model.TransactionKind
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * One-time Axio CSV importer (Appendix D).
 * Dynamically detects the 11-column header ("DATE","TIME","PLACE","AMOUNT","DR/CR","ACCOUNT",
 * "EXPENSE","INCOME","CATEGORY","TAGS","NOTE"), skips leading personal metadata and trailing
 * "POWERED BY axio" footer, handles quoted commas, and respects tri-state EXPENSE/INCOME flags
 * ("Yes", "No", "'-").
 */
object AxioCsvParser {
    const val PARSER_VERSION = "axio-csv-1.0.0"
    private val istZone = TimeZone.getTimeZone("Asia/Kolkata")

    data class AxioParseResult(
        val events: List<ParsedEvent>,
        val skippedRows: Int,
        val headerRowIndex: Int,
        val warnings: List<String>
    )

    fun parse(csvContent: String, sessionId: String): AxioParseResult {
        val lines = csvContent.lines()
        val warnings = mutableListOf<String>()
        var headerIndex = -1

        for (i in lines.indices) {
            val cols = parseCsvLine(lines[i]).map { it.trim().uppercase(Locale.ENGLISH) }
            if (cols.size >= 9 && cols[0] == "DATE" && cols[2] == "PLACE" && cols[3] == "AMOUNT") {
                headerIndex = i
                break
            }
        }

        if (headerIndex == -1) {
            return AxioParseResult(
                events = emptyList(),
                skippedRows = lines.size,
                headerRowIndex = -1,
                warnings = listOf("Could not locate Axio CSV header row (DATE, TIME, PLACE, AMOUNT, DR/CR, ACCOUNT...).")
            )
        }

        val events = mutableListOf<ParsedEvent>()
        var skipped = 0

        for (rowIdx in (headerIndex + 1) until lines.size) {
            val rawLine = lines[rowIdx]
            if (rawLine.isBlank()) continue
            val cols = parseCsvLine(rawLine)
            if (cols.isEmpty()) continue
            val firstCol = cols[0].trim()
            if (firstCol.isEmpty() || firstCol.contains("POWERED BY", ignoreCase = true) || firstCol.startsWith("TOTAL", ignoreCase = true)) {
                skipped++
                continue
            }
            if (cols.size < 6) {
                skipped++
                warnings.add("Row ${rowIdx + 1}: fewer than 6 columns.")
                continue
            }

            val dateStr = cols.getOrElse(0) { "" }.trim()
            val timeStr = cols.getOrElse(1) { "" }.trim()
            val place = cols.getOrElse(2) { "" }.trim().ifEmpty { "Unknown Merchant" }
            val amountStr = cols.getOrElse(3) { "" }.trim()
            val drCr = cols.getOrElse(4) { "" }.trim().uppercase(Locale.ENGLISH)
            val accountLabel = cols.getOrElse(5) { "" }.trim().replace(Regex("\\s+"), " ")
            val expenseFlag = cols.getOrElse(6) { "" }.trim()
            val incomeFlag = cols.getOrElse(7) { "" }.trim()
            val rawCategory = cols.getOrElse(8) { "" }.trim()
            val rawTags = cols.getOrElse(9) { "" }.trim()
            val note = cols.getOrElse(10) { "" }.trim().ifBlank { null }

            val amountPaise = MoneyFormatter.parseAmountToPaise(amountStr)
            if (amountPaise == null || amountPaise <= 0L) {
                skipped++
                warnings.add("Row ${rowIdx + 1}: invalid amount '$amountStr'.")
                continue
            }

            val txTimeMs = parseDateTime(dateStr, timeStr) ?: run {
                skipped++
                warnings.add("Row ${rowIdx + 1}: invalid date '$dateStr $timeStr'.")
                continue
            }

            val direction = if (drCr == "CR") Direction.CR else Direction.DR
            val kind = resolveKind(direction, expenseFlag, incomeFlag, rawCategory)
            val (institution, accountType, suffix) = parseAccountLabel(accountLabel)
            val tags = rawTags.split(",", ";", "#").map { it.trim() }.filter { it.isNotEmpty() }

            events.add(
                ParsedEvent(
                    sourceType = SourceType.AXIO_CSV,
                    externalUniqueId = "axio_${sessionId}_row_${rowIdx + 1}",
                    sender = "Axio CSV Import",
                    receivedAtMs = txTimeMs,
                    rawPayload = rawLine,
                    institution = institution,
                    accountTypeGuess = accountType,
                    accountSuffix = suffix,
                    direction = direction,
                    kind = kind,
                    amountPaise = amountPaise,
                    transactionTimeMs = txTimeMs,
                    merchantRaw = place,
                    channel = if (accountType == AccountType.CREDIT_CARD) "CARD_ONLINE" else "UPI",
                    axioCategory = rawCategory.ifBlank { null },
                    tags = tags,
                    note = note,
                    confidence = 0.92,
                    statementRowIndex = rowIdx + 1,
                    diagnosticNote = "Axio flags: DR/CR=$drCr, EXPENSE=$expenseFlag, INCOME=$incomeFlag, rawCategory=$rawCategory"
                )
            )
        }

        return AxioParseResult(
            events = events,
            skippedRows = skipped,
            headerRowIndex = headerIndex,
            warnings = warnings
        )
    }

    private fun resolveKind(
        direction: Direction,
        expenseFlag: String,
        incomeFlag: String,
        rawCategory: String
    ): TransactionKind {
        val cat = rawCategory.uppercase(Locale.ENGLISH)
        val isExpenseYes = expenseFlag.equals("Yes", ignoreCase = true)
        val isExpenseNo = expenseFlag.equals("No", ignoreCase = true)
        val isIncomeYes = incomeFlag.equals("Yes", ignoreCase = true)
        val isIncomeNo = incomeFlag.equals("No", ignoreCase = true)

        return when {
            cat.contains("TRANSFER") -> TransactionKind.TRANSFER
            cat.contains("BILL PAYMENT") && isExpenseNo -> TransactionKind.CARD_PAYMENT
            cat.contains("REFUND") -> TransactionKind.REFUND
            cat.contains("CASHBACK") -> TransactionKind.CASHBACK_REDEMPTION
            direction == Direction.DR && isExpenseYes -> TransactionKind.EXPENSE
            direction == Direction.DR && isExpenseNo -> TransactionKind.TRANSFER
            direction == Direction.CR && isIncomeYes -> TransactionKind.INCOME
            direction == Direction.CR && isIncomeNo -> TransactionKind.PROVISIONAL
            direction == Direction.DR -> TransactionKind.EXPENSE
            else -> TransactionKind.PROVISIONAL
        }
    }

    private fun parseAccountLabel(label: String): Triple<String, AccountType, String?> {
        val lower = label.lowercase(Locale.ENGLISH)
        val suffix = Regex("""(\d{3,4})$""").find(label)?.groupValues?.get(1)
        val isCard = lower.contains("credit") || lower.contains("card") || lower.contains("eterna") || lower.contains("cashback")
        val institution = when {
            lower.contains("bob") && isCard -> "BOBCARD"
            lower.contains("bob") || lower.contains("baroda") -> "Bank of Baroda"
            lower.contains("kotak") -> "Kotak Mahindra Bank"
            lower.contains("icici") -> "ICICI Bank"
            lower.contains("cash") -> "Cash Wallet"
            else -> label.ifBlank { "Manual Account" }
        }
        val type = when {
            isCard -> AccountType.CREDIT_CARD
            lower.contains("cash") -> AccountType.CASH
            else -> AccountType.SAVINGS
        }
        return Triple(institution, type, suffix)
    }

    private fun parseDateTime(dateStr: String, timeStr: String): Long? {
        val combined = "$dateStr $timeStr".trim()
        val patterns = listOf(
            "yyyy-MM-dd hh:mm a",
            "yyyy-MM-dd HH:mm",
            "dd-MM-yyyy hh:mm a",
            "yyyy-MM-dd"
        )
        for (p in patterns) {
            try {
                val sdf = SimpleDateFormat(p, Locale.ENGLISH).apply {
                    timeZone = istZone
                    isLenient = false
                }
                return sdf.parse(if (p == "yyyy-MM-dd") dateStr else combined)?.time
            } catch (_: Exception) {
                // try next
            }
        }
        return null
    }

    /** RFC-4180 compliant CSV line parser supporting quoted commas and escaped double-quotes. */
    fun parseCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        current.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == ',' && !inQuotes -> {
                    result.add(current.toString())
                    current.clear()
                }
                else -> current.append(ch)
            }
            i++
        }
        result.add(current.toString())
        return result
    }
}
