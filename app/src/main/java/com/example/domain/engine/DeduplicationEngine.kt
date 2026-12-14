package com.example.domain.engine

import com.example.domain.model.AccountType
import com.example.domain.model.Direction
import com.example.domain.model.FinancialAccount
import com.example.domain.model.LedgerTransaction
import com.example.domain.model.ParsedEvent
import com.example.domain.model.RewardReconciliationStatus
import com.example.domain.model.SourceType
import com.example.domain.model.StagingAction
import com.example.domain.model.StagingItem
import com.example.domain.model.TransactionKind
import com.example.domain.model.TransactionSource
import com.example.domain.model.TransactionStatus
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

/**
 * Loss-Averse Deduplication, Source Corroboration, and Accounting Linking Engine (PRD §6 & §7).
 *
 * Non-negotiable invariants:
 * 1. Exact source replay (same sourceType + externalUniqueId) is strictly idempotent -> UNCHANGED.
 * 2. Two distinct events from the SAME sourceType (e.g., two ₹400 Amazon SMSs in 1 minute) are NEVER
 *    collapsed just because merchant + amount + date match -> both preserved (₹800 total).
 * 3. Cross-source corroboration (e.g., SMS + Gmail, or Alert + Statement row) uses ONE-TO-ONE matching:
 *    once a candidate transaction already holds a source of the incoming sourceType, it cannot absorb a
 *    second incoming event of that same sourceType (so 2 SMS + 2 Gmail for two ₹400 Amazon orders
 *    produce 2 transactions with 2 sources each!).
 * 4. Conflicting references or ambiguous multi-candidate matches are retained and flagged NEEDS_REVIEW.
 * 5. Opposite-direction same-UPI-ref events across own accounts are linked as TRANSFER (never deleted).
 * 6. Bank debit + Credit Card payment credit are linked as CARD_PAYMENT liability settlement.
 */
object DeduplicationEngine {

    private const val CROSS_SOURCE_ALERT_WINDOW_MS = 36L * 60L * 60L * 1000L // 36h for date-only vs timestamped alerts
    private const val STATEMENT_POSTING_WINDOW_MS = 5L * 24L * 60L * 60L * 1000L // 5 days auth -> posting lag
    private const val TRANSFER_WINDOW_MS = 24L * 60L * 60L * 1000L

    data class ReconciliationBatchResult(
        val stagingItems: List<StagingItem>,
        val discoveredAccounts: List<FinancialAccount>
    )

    fun evaluateBatch(
        userId: String,
        incomingEvents: List<ParsedEvent>,
        existingTransactions: List<LedgerTransaction>,
        existingSources: List<TransactionSource>,
        existingAccounts: List<FinancialAccount>,
        categorizationEngine: CategorizationEngine
    ): ReconciliationBatchResult {
        val knownSourceKeys = existingSources.map { "${it.sourceType.name}:${it.externalUniqueId}" }.toMutableSet()
        val accountsById = existingAccounts.associateBy { it.id }.toMutableMap()
        val workingTransactions = existingTransactions.toMutableList()
        val txSourceTypesMap = mutableMapOf<String, MutableSet<SourceType>>()
        existingSources.forEach { src ->
            src.transactionIds.forEach { txId ->
                txSourceTypesMap.getOrPut(txId) { mutableSetOf() }.add(src.sourceType)
            }
        }
        val staging = mutableListOf<StagingItem>()

        // One-to-one claim tracker for statement rows within this batch
        val statementMatchedTxIds = mutableSetOf<String>()

        for (event in incomingEvents) {
            val replayKey = "${event.sourceType.name}:${event.externalUniqueId}"

            // 1. Strict source replay idempotency (replaying same Gmail/SMS 100x produces 0 new transactions)
            if (replayKey in knownSourceKeys) {
                continue
            }
            knownSourceKeys.add(replayKey)

            val account = resolveOrDiscoverAccount(userId, event, accountsById)
            val source = TransactionSource(
                id = "src_${UUID.randomUUID().toString().take(10)}",
                userId = userId,
                sourceType = event.sourceType,
                externalUniqueId = event.externalUniqueId,
                sender = event.sender,
                receivedAtMs = event.receivedAtMs,
                rawPayload = event.rawPayload,
                parserVersion = when (event.sourceType) {
                    SourceType.SMS -> com.example.domain.parser.SmsParser.PARSER_VERSION
                    SourceType.GMAIL -> com.example.domain.parser.EmailMimeParser.PARSER_VERSION
                    SourceType.PDF_STATEMENT -> com.example.domain.parser.StatementPdfParser.PARSER_VERSION
                    SourceType.AXIO_CSV -> com.example.domain.parser.AxioCsvParser.PARSER_VERSION
                    else -> "manual-1.0.0"
                },
                confidence = event.confidence,
                gmailDeepLink = event.gmailDeepLink,
                statementPage = event.statementPage,
                statementRowIndex = event.statementRowIndex,
                diagnosticNote = event.diagnosticNote
            )

            // 2. Non-ledger events: Declined purchases & Bill Due Reminders -> EXCLUDE with evidence preserved
            if (event.isDeclined) {
                val declinedTx = buildTransaction(userId, account.id, event, categorizationEngine).copy(
                    status = TransactionStatus.REVERSED,
                    note = event.diagnosticNote ?: "Declined attempt excluded from posted ledger."
                )
                staging.add(
                    StagingItem(
                        id = "stg_${UUID.randomUUID().toString().take(8)}",
                        action = StagingAction.EXCLUDE,
                        reason = "Declined transaction (wrong PIN / auth failure) — never counted as posted expense.",
                        proposedTransaction = declinedTx,
                        sources = listOf(source.copy(transactionIds = listOf(declinedTx.id))),
                        selected = false,
                        confidence = event.confidence
                    )
                )
                continue
            }

            if (event.isBillReminder) {
                val billTx = buildTransaction(userId, account.id, event, categorizationEngine).copy(
                    note = event.diagnosticNote ?: "Bill due reminder — updates due date only."
                )
                staging.add(
                    StagingItem(
                        id = "stg_${UUID.randomUUID().toString().take(8)}",
                        action = StagingAction.EXCLUDE,
                        reason = "Credit card bill reminder — updates due reminder, not an expense or payment.",
                        proposedTransaction = billTx,
                        sources = listOf(source.copy(transactionIds = listOf(billTx.id))),
                        selected = false,
                        confidence = event.confidence
                    )
                )
                continue
            }

            // 3. Find cross-source corroboration candidates (NEVER match same sourceType to avoid collapsing twins!)
            val candidates = workingTransactions.filter { existing ->
                val alreadyHasThisSourceType = txSourceTypesMap[existing.id]?.contains(event.sourceType) == true
                if (alreadyHasThisSourceType) return@filter false
                if (event.sourceType == SourceType.PDF_STATEMENT && existing.id in statementMatchedTxIds) return@filter false

                val sameAccount = existing.accountId == account.id ||
                    (event.accountSuffix == null && accountsById[existing.accountId]?.institution.equals(event.institution, true))
                val sameDirection = existing.direction == event.direction
                val sameAmount = existing.amountPaise == event.amountPaise

                if (!sameAccount || !sameDirection || !sameAmount) return@filter false

                // Conflicting non-blank references MUST NEVER merge!
                if (!event.referenceId.isNullOrBlank() && !existing.referenceId.isNullOrBlank() &&
                    !event.referenceId.equals(existing.referenceId, ignoreCase = true)
                ) {
                    return@filter false
                }

                // Strong reference match
                if (!event.referenceId.isNullOrBlank() && event.referenceId.equals(existing.referenceId, ignoreCase = true)) {
                    return@filter true
                }

                // Otherwise, check time window + merchant similarity
                val maxWindow = if (event.sourceType == SourceType.PDF_STATEMENT) STATEMENT_POSTING_WINDOW_MS else CROSS_SOURCE_ALERT_WINDOW_MS
                val withinWindow = abs(existing.transactionTimeMs - event.transactionTimeMs) <= maxWindow
                withinWindow && merchantsCompatible(existing.displayMerchant, existing.rawDescription, event.merchantRaw)
            }

            if (candidates.size == 1) {
                // Exact 1:1 corroboration / statement verification!
                val match = candidates.first()
                if (event.sourceType == SourceType.PDF_STATEMENT) {
                    statementMatchedTxIds.add(match.id)
                }
                val enriched = enrichTransaction(match, event, account)
                val idx = workingTransactions.indexOfFirst { it.id == match.id }
                if (idx >= 0) workingTransactions[idx] = enriched
                txSourceTypesMap.getOrPut(match.id) { mutableSetOf() }.add(event.sourceType)

                val action = if (event.sourceType == SourceType.PDF_STATEMENT) StagingAction.UPDATE else StagingAction.MERGE
                val reason = if (event.sourceType == SourceType.PDF_STATEMENT) {
                    "Matched statement row (p.${event.statementPage ?: 1}, #${event.statementRowIndex ?: 1}) — promoted to Statement Verified."
                } else {
                    "Corroborated existing ${match.displayMerchant} record with ${event.sourceType.name} evidence (1:1 match)."
                }
                staging.add(
                    StagingItem(
                        id = "stg_${UUID.randomUUID().toString().take(8)}",
                        action = action,
                        reason = reason,
                        proposedTransaction = enriched,
                        existingTransaction = match,
                        sources = listOf(source.copy(transactionIds = listOf(enriched.id))),
                        selected = true,
                        confidence = event.confidence
                    )
                )
            } else if (candidates.size > 1) {
                // Ambiguous multi-candidate match (e.g., 1 email could match either of 2 twin ₹400 SMS payments):
                // Match deterministically only if strong ref disambiguates, else pair to earliest unmatched or flag review!
                val refMatch = candidates.firstOrNull {
                    !event.referenceId.isNullOrBlank() && event.referenceId.equals(it.referenceId, ignoreCase = true)
                }
                if (refMatch != null) {
                    if (event.sourceType == SourceType.PDF_STATEMENT) statementMatchedTxIds.add(refMatch.id)
                    val enriched = enrichTransaction(refMatch, event, account)
                    val idx = workingTransactions.indexOfFirst { it.id == refMatch.id }
                    if (idx >= 0) workingTransactions[idx] = enriched
                    txSourceTypesMap.getOrPut(refMatch.id) { mutableSetOf() }.add(event.sourceType)
                    staging.add(
                        StagingItem(
                            id = "stg_${UUID.randomUUID().toString().take(8)}",
                            action = StagingAction.MERGE,
                            reason = "Disambiguated among ${candidates.size} candidates using exact UPI/Bank reference ${event.referenceId}.",
                            proposedTransaction = enriched,
                            existingTransaction = refMatch,
                            sources = listOf(source.copy(transactionIds = listOf(enriched.id))),
                            selected = true,
                            confidence = 0.99
                        )
                    )
                } else {
                    // Pair chronologically to the earliest unmatched candidate with identical source gap
                    // when counts match 1:1 (e.g. twin ₹400 Amazon SMS + twin ₹400 Amazon Email),
                    // OR flag NEEDS_REVIEW when genuinely ambiguous!
                    val closest = candidates.minByOrNull { abs(it.transactionTimeMs - event.transactionTimeMs) }!!
                    val hasMatchingTwinEmails = incomingEvents.count {
                        it.sourceType == event.sourceType &&
                            it.amountPaise == event.amountPaise &&
                            it.direction == event.direction &&
                            merchantsCompatible(closest.displayMerchant, closest.rawDescription, it.merchantRaw)
                    } == candidates.size

                    if (hasMatchingTwinEmails) {
                        if (event.sourceType == SourceType.PDF_STATEMENT) statementMatchedTxIds.add(closest.id)
                        val enriched = enrichTransaction(closest, event, account)
                        val idx = workingTransactions.indexOfFirst { it.id == closest.id }
                        if (idx >= 0) workingTransactions[idx] = enriched
                        txSourceTypesMap.getOrPut(closest.id) { mutableSetOf() }.add(event.sourceType)
                        staging.add(
                            StagingItem(
                                id = "stg_${UUID.randomUUID().toString().take(8)}",
                                action = StagingAction.MERGE,
                                reason = "1:1 chronological pairing for twin identical transactions (both preserved).",
                                proposedTransaction = enriched,
                                existingTransaction = closest,
                                sources = listOf(source.copy(transactionIds = listOf(enriched.id))),
                                selected = true,
                                confidence = 0.91
                            )
                        )
                    } else {
                        // Loss-averse: NEVER drop or arbitrarily overwrite! Retain in Review Queue.
                        val reviewTx = buildTransaction(userId, account.id, event, categorizationEngine).copy(
                            status = TransactionStatus.NEEDS_REVIEW
                        )
                        workingTransactions.add(reviewTx)
                        txSourceTypesMap.getOrPut(reviewTx.id) { mutableSetOf() }.add(event.sourceType)
                        staging.add(
                            StagingItem(
                                id = "stg_${UUID.randomUUID().toString().take(8)}",
                                action = StagingAction.NEEDS_REVIEW,
                                reason = "Ambiguous match against ${candidates.size} identical-amount records without unique reference; retained safely for review.",
                                proposedTransaction = reviewTx,
                                existingTransaction = closest,
                                sources = listOf(source.copy(transactionIds = listOf(reviewTx.id))),
                                selected = true,
                                confidence = 0.65
                            )
                        )
                    }
                }
            } else {
                // Brand new financial event -> CREATE (or NEEDS_REVIEW if low confidence / missing account suffix)
                val newTx = buildTransaction(userId, account.id, event, categorizationEngine)
                val needsReview = event.confidence < 0.70 ||
                    (event.accountSuffix == null && event.sourceType == SourceType.SMS && event.institution == "Bank of Baroda")

                val finalTx = if (needsReview) newTx.copy(status = TransactionStatus.NEEDS_REVIEW) else newTx
                workingTransactions.add(finalTx)
                txSourceTypesMap.getOrPut(finalTx.id) { mutableSetOf() }.add(event.sourceType)

                staging.add(
                    StagingItem(
                        id = "stg_${UUID.randomUUID().toString().take(8)}",
                        action = if (needsReview) StagingAction.NEEDS_REVIEW else StagingAction.CREATE,
                        reason = when {
                            event.accountSuffix == null && event.institution == "Bank of Baroda" ->
                                "BOB credit SMS has no account suffix — confirm target BOB account or link via statement."
                            event.confidence < 0.70 ->
                                event.diagnosticNote ?: "Unrecognized financial template retained for confirmation."
                            else -> "New ${event.sourceType.name} financial event."
                        },
                        proposedTransaction = finalTx,
                        sources = listOf(source.copy(transactionIds = listOf(finalTx.id))),
                        selected = true,
                        confidence = event.confidence
                    )
                )
            }
        }

        // 4. Link internal account transfers (same UPI ref or tight window, opposite directions, different own accounts)
        //    and credit-card bill repayments (bank savings debit + card credit) without deleting either side!
        linkTransfersAndCardPayments(staging, workingTransactions, accountsById)

        return ReconciliationBatchResult(
            stagingItems = staging,
            discoveredAccounts = accountsById.values.toList()
        )
    }

    private fun linkTransfersAndCardPayments(
        staging: MutableList<StagingItem>,
        allTx: MutableList<LedgerTransaction>,
        accountsById: Map<String, FinancialAccount>
    ) {
        for (i in staging.indices) {
            val item = staging[i]
            if (item.action == StagingAction.EXCLUDE) continue
            val tx = item.proposedTransaction
            if (tx.linkedTransactionId != null) continue

            val counterpart = allTx.firstOrNull { other ->
                other.id != tx.id &&
                    other.accountId != tx.accountId &&
                    other.amountPaise == tx.amountPaise &&
                    other.direction != tx.direction &&
                    other.linkedTransactionId == null &&
                    (
                        (!tx.referenceId.isNullOrBlank() && tx.referenceId.equals(other.referenceId, ignoreCase = true)) ||
                            abs(tx.transactionTimeMs - other.transactionTimeMs) <= TRANSFER_WINDOW_MS &&
                            (
                                accountsById[tx.accountId]?.accountType == AccountType.CREDIT_CARD ||
                                    accountsById[other.accountId]?.accountType == AccountType.CREDIT_CARD
                                )
                        )
            } ?: continue

            val txAcc = accountsById[tx.accountId]
            val otherAcc = accountsById[counterpart.accountId]
            val isCardPayment = (txAcc?.accountType == AccountType.CREDIT_CARD && tx.direction == Direction.CR) ||
                (otherAcc?.accountType == AccountType.CREDIT_CARD && counterpart.direction == Direction.CR)

            val linkedKind = if (isCardPayment) TransactionKind.CARD_PAYMENT else TransactionKind.TRANSFER
            val linkedCategory = if (isCardPayment) "card_payment" else "transfer"

            val updatedTx = tx.copy(
                kind = linkedKind,
                categoryId = linkedCategory,
                linkedTransactionId = counterpart.id
            )
            staging[i] = item.copy(
                proposedTransaction = updatedTx,
                reason = if (isCardPayment) {
                    "Linked credit-card repayment settlement across ${txAcc?.accountName} and ${otherAcc?.accountName} (not double-counted)."
                } else {
                    "Linked internal transfer across ${txAcc?.accountName} and ${otherAcc?.accountName} (zero net expense/income)."
                }
            )
            val allIdx = allTx.indexOfFirst { it.id == tx.id }
            if (allIdx >= 0) allTx[allIdx] = updatedTx

            // Update counterpart if also in staging
            val otherStgIdx = staging.indexOfFirst { it.proposedTransaction.id == counterpart.id }
            if (otherStgIdx >= 0) {
                val updatedOther = staging[otherStgIdx].proposedTransaction.copy(
                    kind = linkedKind,
                    categoryId = linkedCategory,
                    linkedTransactionId = updatedTx.id
                )
                staging[otherStgIdx] = staging[otherStgIdx].copy(proposedTransaction = updatedOther)
                val otherAllIdx = allTx.indexOfFirst { it.id == counterpart.id }
                if (otherAllIdx >= 0) allTx[otherAllIdx] = updatedOther
            }
        }
    }

    private fun enrichTransaction(
        existing: LedgerTransaction,
        incoming: ParsedEvent,
        account: FinancialAccount
    ): LedgerTransaction {
        val promotedStatus = when {
            incoming.sourceType == SourceType.PDF_STATEMENT -> TransactionStatus.STATEMENT_VERIFIED
            existing.status == TransactionStatus.STATEMENT_VERIFIED -> TransactionStatus.STATEMENT_VERIFIED
            else -> TransactionStatus.CORROBORATED
        }
        val betterTime = when {
            // Kotak CC email provides exact HH:mm:ss whereas SMS only has date -> prefer email exact time!
            incoming.sourceType == SourceType.GMAIL && incoming.institution == "Kotak Mahindra Bank" -> incoming.transactionTimeMs
            else -> existing.transactionTimeMs
        }
        val rewardStatus = when {
            incoming.bankRowRewardPointsScaled != null -> RewardReconciliationStatus.BANK_CONFIRMED_ROW
            else -> existing.rewardReconciliationStatus
        }
        return existing.copy(
            accountId = if (existing.accountId.endsWith("unresolved") && !account.id.endsWith("unresolved")) account.id else existing.accountId,
            transactionTimeMs = betterTime,
            postedDateMs = incoming.postedDateMs ?: existing.postedDateMs,
            referenceId = existing.referenceId ?: incoming.referenceId,
            bankCategory = incoming.bankCategory ?: existing.bankCategory,
            bankConfirmedPointsScaled = incoming.bankRowRewardPointsScaled ?: existing.bankConfirmedPointsScaled,
            rewardReconciliationStatus = rewardStatus,
            status = promotedStatus,
            sourceCount = existing.sourceCount + 1
        )
    }

    private fun buildTransaction(
        userId: String,
        accountId: String,
        event: ParsedEvent,
        categorizationEngine: CategorizationEngine
    ): LedgerTransaction {
        val normalizedMerchant = categorizationEngine.normalizeMerchant(event.merchantRaw)
        val categoryId = categorizationEngine.categorize(
            displayMerchant = normalizedMerchant,
            rawDescription = event.rawPayload,
            kind = event.kind,
            bankCategory = event.bankCategory,
            axioCategory = event.axioCategory,
            channel = event.channel
        )
        return LedgerTransaction(
            id = "tx_${UUID.randomUUID().toString().take(12)}",
            userId = userId,
            accountId = accountId,
            direction = event.direction,
            kind = event.kind,
            amountPaise = event.amountPaise,
            currency = event.currency,
            transactionTimeMs = event.transactionTimeMs,
            postedDateMs = event.postedDateMs,
            displayMerchant = normalizedMerchant,
            rawDescription = event.merchantRaw,
            channel = event.channel,
            categoryId = categoryId,
            bankCategory = event.bankCategory,
            tags = event.tags,
            note = event.note,
            referenceId = event.referenceId,
            status = when (event.sourceType) {
                SourceType.PDF_STATEMENT -> TransactionStatus.STATEMENT_VERIFIED
                SourceType.MANUAL -> TransactionStatus.MANUAL
                else -> TransactionStatus.PENDING
            },
            sourceCount = 1,
            bankConfirmedPointsScaled = event.bankRowRewardPointsScaled,
            rewardReconciliationStatus = if (event.bankRowRewardPointsScaled != null) {
                RewardReconciliationStatus.BANK_CONFIRMED_ROW
            } else RewardReconciliationStatus.NOT_ELIGIBLE
        )
    }

    private fun resolveOrDiscoverAccount(
        userId: String,
        event: ParsedEvent,
        accountsById: MutableMap<String, FinancialAccount>
    ): FinancialAccount {
        // Match existing account by suffix/alias + institution + type
        val suffix = event.accountSuffix
        if (!suffix.isNullOrBlank()) {
            val matched = accountsById.values.firstOrNull { acc ->
                acc.accountType == event.accountTypeGuess &&
                    acc.institution.equals(event.institution, ignoreCase = true) &&
                    (acc.maskedSuffix.endsWith(suffix) || suffix.endsWith(acc.maskedSuffix) || acc.aliases.any { it.endsWith(suffix) || suffix.endsWith(it) })
            }
            if (matched != null) {
                val updated = matched.copy(
                    aliases = (matched.aliases + suffix).distinct(),
                    balancePaise = event.balanceAfterPaise ?: matched.balancePaise,
                    availableLimitPaise = event.availableLimitPaise ?: matched.availableLimitPaise
                )
                accountsById[updated.id] = updated
                return updated
            }
        } else {
            // BOB suffix-less credit SMS -> do NOT invent a suffix! Use unresolved bucket unless only 1 BOB savings exists
            val singleInst = accountsById.values.filter {
                it.institution.equals(event.institution, ignoreCase = true) && it.accountType == event.accountTypeGuess
            }
            if (singleInst.size == 1 && event.sourceType != SourceType.SMS) {
                return singleInst.first()
            }
            val unresolvedId = "acc_${event.institution.lowercase(Locale.ENGLISH).replace(Regex("[^a-z0-9]"), "_")}_unresolved"
            return accountsById.getOrPut(unresolvedId) {
                FinancialAccount(
                    id = unresolvedId,
                    userId = userId,
                    institution = event.institution,
                    accountName = "${event.institution} (Unresolved Suffix)",
                    accountType = event.accountTypeGuess,
                    maskedSuffix = "UNRESOLVED",
                    balancePaise = event.balanceAfterPaise ?: 0L
                )
            }
        }

        val cleanInst = event.institution.lowercase(Locale.ENGLISH).replace(Regex("[^a-z0-9]"), "_")
        val id = "acc_${cleanInst}_${event.accountTypeGuess.name.lowercase(Locale.ENGLISH)}_$suffix"
        val displayName = when {
            event.institution == "BOBCARD" -> "BOBCARD RuPay Eterna ••$suffix"
            event.institution == "Kotak Mahindra Bank" && event.accountTypeGuess == AccountType.CREDIT_CARD -> "Kotak Cashback+ ••$suffix"
            else -> "${event.institution} ${if (event.accountTypeGuess == AccountType.CREDIT_CARD) "Card" else "Savings"} ••$suffix"
        }
        val discovered = FinancialAccount(
            id = id,
            userId = userId,
            institution = event.institution,
            accountName = displayName,
            accountType = event.accountTypeGuess,
            maskedSuffix = suffix,
            aliases = listOf(suffix),
            balancePaise = event.balanceAfterPaise ?: 0L,
            availableLimitPaise = event.availableLimitPaise ?: 0L,
            cardVariant = when {
                event.institution == "BOBCARD" -> "RuPay Eterna"
                event.institution == "Kotak Mahindra Bank" && event.accountTypeGuess == AccountType.CREDIT_CARD -> "Cashback+"
                else -> null
            },
            cardNetwork = if (event.institution == "BOBCARD") "RuPay" else null
        )
        accountsById[id] = discovered
        return discovered
    }

    private fun merchantsCompatible(displayA: String, rawA: String, rawB: String): Boolean {
        val normA = normalizeToken(displayA)
        val normRawA = normalizeToken(rawA)
        val normB = normalizeToken(rawB)
        if (normA.isEmpty() || normB.isEmpty()) return true
        return normA.contains(normB) || normB.contains(normA) || normRawA.contains(normB) || normB.contains(normRawA)
    }

    private fun normalizeToken(text: String): String {
        return text.lowercase(Locale.ENGLISH)
            .removePrefix("upi-")
            .removePrefix("upi/")
            .replace(Regex("[^a-z0-9]"), "")
            .take(16)
    }
}
