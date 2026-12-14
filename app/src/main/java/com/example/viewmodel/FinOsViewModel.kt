package com.example.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.FinOsAiService
import com.example.data.local.FinOsDatabase
import com.example.data.local.LocalTransactionEntity
import com.example.data.local.SyncDiagnosticEntity
import com.example.data.remote.FinOsFirestoreRepository
import com.example.domain.engine.CategorizationEngine
import com.example.domain.engine.DeduplicationEngine
import com.example.domain.engine.RewardRuleEngine
import com.example.domain.model.AccountType
import com.example.domain.model.Budget
import com.example.domain.model.CategoryRule
import com.example.domain.model.Direction
import com.example.domain.model.EmiPlan
import com.example.domain.model.FinancialAccount
import com.example.domain.model.LedgerTransaction
import com.example.domain.model.LocationEvidence
import com.example.domain.model.MoneyFormatter
import com.example.domain.model.OwnerProfile
import com.example.domain.model.ParsedEvent
import com.example.domain.model.RewardReconciliationStatus
import com.example.domain.model.RewardRuleVersion
import com.example.domain.model.SavingsGoal
import com.example.domain.model.SourceType
import com.example.domain.model.StagingAction
import com.example.domain.model.StagingItem
import com.example.domain.model.StatementReconciliationStatus
import com.example.domain.model.StatementRecord
import com.example.domain.model.TransactionKind
import com.example.domain.model.TransactionSource
import com.example.domain.model.TransactionStatus
import com.example.domain.parser.AxioCsvParser
import com.example.domain.parser.StatementPdfParser
import com.example.ingestion.GmailSyncService
import com.example.ingestion.SmsInboxScanner
import com.example.security.BiometricAuthHelper
import com.example.security.EncryptedStatementVault
import com.google.firebase.firestore.FirebaseFirestoreException
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.util.UUID

class FinOsViewModel(
    private val appContext: Context,
    val userId: String,
    private val userDisplayName: String,
    private val userEmail: String?
) : ViewModel() {

    private val repo = FinOsFirestoreRepository(appContext)
    private val localDao = FinOsDatabase.getInstance(appContext).finOsDao()
    private val aiService = FinOsAiService()

    private val _uiState = MutableStateFlow(
        FinOsUiState(
            profile = OwnerProfile(
                userId = userId,
                displayName = userDisplayName.ifBlank { "Owner" },
                gmailEmail = userEmail
            )
        )
    )
    val uiState: StateFlow<FinOsUiState> = _uiState.asStateFlow()

    private val stagingUndoHistory = ArrayDeque<List<StagingItem>>()
    private var aiJob: Job? = null
    private var initialAppLockChecked = false

    init {
        observeCloudAndLocalData()
    }

    private fun observeCloudAndLocalData() {
        viewModelScope.launch {
            val coreFlow = combine(
                repo.observeProfile(userId),
                repo.observeAccounts(userId),
                repo.observeTransactions(userId),
                repo.observeSources(userId),
                repo.observeRewardRules(userId)
            ) { profile, accounts, txs, sources, rules ->
                CoreSnapshot(profile, accounts, txs, sources, rules)
            }

            val planningFlow = combine(
                repo.observeEmiPlans(userId),
                repo.observeBudgets(userId),
                repo.observeGoals(userId),
                repo.observeCategoryRules(userId),
                repo.observeStatements(userId)
            ) { emis, budgets, goals, catRules, stmts ->
                PlanningSnapshot(emis, budgets, goals, catRules, stmts)
            }

            val localFlow = combine(
                localDao.observeSyncDiagnostics(),
                localDao.observePendingFailures()
            ) { diags, fails -> diags to fails }

            combine(coreFlow, planningFlow, localFlow) { core, planning, local ->
                Triple(core, planning, local)
            }
                .catch { e ->
                    val firestoreError = generateSequence(e) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && e is CancellationException) throw e
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            syncError = firestoreError?.localizedMessage ?: e.localizedMessage ?: "Cloud sync interrupted."
                        )
                    }
                }
                .collect { (core, planning, local) ->
                    val effectiveProfile = core.profile ?: OwnerProfile(
                        userId = userId,
                        displayName = userDisplayName.ifBlank { "Owner" },
                        gmailEmail = userEmail
                    )
                    if (!initialAppLockChecked && core.profile != null) {
                        initialAppLockChecked = true
                        _uiState.update {
                            it.copy(appUnlocked = !effectiveProfile.appLockEnabled)
                        }
                    }
                    _uiState.update { state ->
                        state.copy(
                            isLoading = false,
                            syncError = null,
                            profile = effectiveProfile,
                            accounts = core.accounts,
                            transactions = core.transactions,
                            sources = core.sources,
                            rewardRules = core.rewardRules,
                            emiPlans = planning.emiPlans,
                            budgets = planning.budgets,
                            goals = planning.goals,
                            categoryRules = planning.categoryRules,
                            statements = planning.statements,
                            syncDiagnostics = local.first,
                            pendingFailures = local.second
                        )
                    }
                    mirrorTransactionsLocally(core.transactions)
                }
        }
    }

    private fun mirrorTransactionsLocally(transactions: List<LedgerTransaction>) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val entities = transactions.map { tx ->
                    LocalTransactionEntity(
                        id = tx.id,
                        userId = userId,
                        accountId = tx.accountId,
                        direction = tx.direction.name,
                        kind = tx.kind.name,
                        amountPaise = tx.amountPaise,
                        currency = tx.currency,
                        transactionTimeMs = tx.transactionTimeMs,
                        displayMerchant = tx.displayMerchant,
                        rawDescription = tx.rawDescription,
                        channel = tx.channel,
                        categoryId = tx.categoryId,
                        status = tx.status.name,
                        referenceId = tx.referenceId,
                        expectedRewardPointsScaled = tx.expectedRewardPointsScaled,
                        expectedRewardValuePaise = tx.expectedRewardValuePaise,
                        bankConfirmedPointsScaled = tx.bankConfirmedPointsScaled
                    )
                }
                localDao.upsertTransactions(entities)
            } catch (_: Exception) {
                // Best-effort offline mirror
            }
        }
    }

    // --- Privacy, App Lock & Income Masking ---

    fun unlockApp() {
        _uiState.update { it.copy(appUnlocked = true) }
    }

    fun verifyAppPin(pin: String): Boolean {
        val storedHash = _uiState.value.profile.appLockPinHash ?: return false
        val candidate = BiometricAuthHelper.hashPin(pin, userId)
        val ok = candidate == storedHash
        if (ok) _uiState.update { it.copy(appUnlocked = true) }
        return ok
    }

    fun lockAppIfEnabled() {
        val profile = _uiState.value.profile
        _uiState.update {
            it.copy(
                appUnlocked = !profile.appLockEnabled,
                incomeUnlocked = if (profile.incomeLockEnabled) false else it.incomeUnlocked
            )
        }
    }

    fun unlockIncome() {
        _uiState.update {
            it.copy(incomeUnlocked = true, incomeUnlockedAtMs = System.currentTimeMillis())
        }
    }

    fun relockIncome() {
        _uiState.update { it.copy(incomeUnlocked = false, incomeUnlockedAtMs = 0L) }
    }

    fun checkIncomeTimeout() {
        val state = _uiState.value
        val secs = state.profile.incomeRelockSeconds
        if (state.incomeUnlocked && secs > 0) {
            val elapsedMs = System.currentTimeMillis() - state.incomeUnlockedAtMs
            if (elapsedMs > secs * 1000L) {
                relockIncome()
            }
        }
    }

    // --- Profile & Settings ---

    fun updateProfile(transform: (OwnerProfile) -> OwnerProfile) {
        val updated = transform(_uiState.value.profile).copy(userId = userId)
        viewModelScope.launch {
            repo.upsertProfile(updated).onFailure { err ->
                setStatusBanner("Could not save settings: ${err.localizedMessage}")
            }
        }
    }

    fun configureAppLock(enabled: Boolean, newPin: String?) {
        val pinHash = if (!newPin.isNullOrBlank()) {
            BiometricAuthHelper.hashPin(newPin, userId)
        } else {
            _uiState.value.profile.appLockPinHash
        }
        updateProfile { it.copy(appLockEnabled = enabled, appLockPinHash = pinHash) }
        if (!enabled) _uiState.update { it.copy(appUnlocked = true) }
    }

    fun clearStatusBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    private fun setStatusBanner(msg: String) {
        _uiState.update { it.copy(statusBanner = msg) }
    }

    // --- Resumable Staged Onboarding & Ingestion ---

    fun setOnboardingStep(step: Int) {
        _uiState.update { it.copy(onboardingStep = step.coerceIn(0, 3)) }
    }

    fun importAxioCsvUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            try {
                val text = withContext(Dispatchers.IO) {
                    appContext.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                }
                if (text.isBlank()) {
                    setStatusBanner("Selected CSV file was empty.")
                } else {
                    stageEventsFromAxioCsv(text)
                }
            } catch (e: Exception) {
                setStatusBanner("Failed to read Axio CSV: ${e.localizedMessage}")
            } finally {
                _uiState.update { it.copy(isBusy = false) }
            }
        }
    }

    fun stageEventsFromAxioCsv(csvText: String) {
        val parsed = AxioCsvParser.parse(csvText, sessionId = UUID.randomUUID().toString().take(8))
        if (parsed.events.isEmpty()) {
            setStatusBanner(parsed.warnings.firstOrNull() ?: "No transactions found in Axio CSV.")
            return
        }
        mergeEventsIntoStaging(parsed.events)
        _uiState.update { it.copy(axioCsvImportedInSession = true) }
        setStatusBanner("Staged ${parsed.events.size} Axio CSV rows for review (${parsed.skippedRows} non-transaction/footer rows skipped).")
    }

    fun scanSmsIntoStaging() {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val events = withContext(Dispatchers.IO) { SmsInboxScanner.scanInbox(appContext) }
            if (events.isEmpty()) {
                setStatusBanner("No matching Kotak/BOB/ICICI/BOBCARD SMS alerts found in inbox.")
            } else {
                mergeEventsIntoStaging(events)
                setStatusBanner("Discovered ${events.size} banking/card SMS alerts — staged for review.")
            }
            _uiState.update { it.copy(isBusy = false) }
        }
    }

    fun syncGmailIntoStaging(accessToken: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val summary = GmailSyncService.fetchFinancialMessages(accessToken, userId)
            if (summary.errorMessage != null) {
                setStatusBanner("Gmail sync error: ${summary.errorMessage}")
            } else if (summary.parsedEvents.isEmpty()) {
                setStatusBanner("Scanned ${summary.fetchedMessages} financial emails; no new alerts parsed.")
            } else {
                mergeEventsIntoStaging(summary.parsedEvents)
                updateProfile { it.copy(gmailConnected = true) }
                setStatusBanner("Staged ${summary.parsedEvents.size} alerts from ${summary.fetchedMessages} financial emails.")
            }
            _uiState.update { it.copy(isBusy = false) }
        }
    }

    private fun mergeEventsIntoStaging(incomingEvents: List<ParsedEvent>) {
        val state = _uiState.value
        val existingTx = state.transactions + state.stagingItems.map { it.proposedTransaction }
        val existingSrc = state.sources + state.stagingItems.flatMap { it.sources }
        val existingAcc = (state.accounts + state.stagingDiscoveredAccounts).distinctBy { it.id }

        val batch = DeduplicationEngine.evaluateBatch(
            userId = userId,
            incomingEvents = incomingEvents,
            existingTransactions = existingTx,
            existingSources = existingSrc,
            existingAccounts = existingAcc,
            categorizationEngine = CategorizationEngine(state.categoryRules)
        )

        pushStagingUndo()
        _uiState.update {
            it.copy(
                stagingItems = it.stagingItems + batch.stagingItems,
                stagingDiscoveredAccounts = batch.discoveredAccounts,
                canUndoStaging = stagingUndoHistory.isNotEmpty()
            )
        }
    }

    fun toggleStagingItem(itemId: String) {
        pushStagingUndo()
        _uiState.update { state ->
            state.copy(
                stagingItems = state.stagingItems.map { item ->
                    if (item.id == itemId) item.copy(selected = !item.selected) else item
                },
                canUndoStaging = stagingUndoHistory.isNotEmpty()
            )
        }
    }

    fun updateStagingItem(itemId: String, merchant: String, categoryId: String, action: StagingAction) {
        pushStagingUndo()
        _uiState.update { state ->
            state.copy(
                stagingItems = state.stagingItems.map { item ->
                    if (item.id == itemId) {
                        item.copy(
                            action = action,
                            selected = action != StagingAction.EXCLUDE,
                            proposedTransaction = item.proposedTransaction.copy(
                                displayMerchant = merchant.trim().ifBlank { item.proposedTransaction.displayMerchant },
                                categoryId = categoryId
                            )
                        )
                    } else item
                },
                canUndoStaging = stagingUndoHistory.isNotEmpty()
            )
        }
    }

    fun undoStagingEdit() {
        val previous = stagingUndoHistory.removeLastOrNull() ?: return
        _uiState.update {
            it.copy(
                stagingItems = previous,
                canUndoStaging = stagingUndoHistory.isNotEmpty()
            )
        }
    }

    private fun pushStagingUndo() {
        if (stagingUndoHistory.size >= 15) stagingUndoHistory.removeFirst()
        stagingUndoHistory.addLast(_uiState.value.stagingItems)
    }

    fun commitOnboarding(
        displayName: String,
        salaryCycleDay: Int,
        incomeLockEnabled: Boolean,
        appLockEnabled: Boolean,
        vaultPin: String?,
        includeStarterAccountShells: Boolean
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            try {
                val state = _uiState.value
                val accountsToSave = mutableMapOf<String, FinancialAccount>()
                state.stagingDiscoveredAccounts.forEach { accountsToSave[it.id] = it }

                if (includeStarterAccountShells) {
                    defaultInstitutionShells().forEach { shell ->
                        if (accountsToSave.values.none { it.institution == shell.institution && it.accountType == shell.accountType }) {
                            accountsToSave[shell.id] = shell
                        }
                    }
                }

                accountsToSave.values.forEach { repo.saveAccount(it) }

                // Seed baseline immutable declarative reward rule versions for credit cards (zero fake transactions!)
                val now = System.currentTimeMillis()
                val existingRules = state.rewardRules.toMutableList()
                accountsToSave.values.filter { it.accountType == AccountType.CREDIT_CARD }.forEach { card ->
                    if (existingRules.none { it.cardAccountId == card.id }) {
                        val isBob = card.institution.contains("BOB", true)
                        val rule = RewardRuleVersion(
                            id = "rule_${card.id}_v1",
                            userId = userId,
                            cardAccountId = card.id,
                            cardName = card.accountName,
                            versionTag = "v2026.1-provisional",
                            effectiveFromMs = 1L, // Effective from ledger start so historical imported card spends compute cleanly
                            active = true,
                            ruleJson = if (isBob) RewardRuleEngine.defaultBobCardEternaJson else RewardRuleEngine.defaultKotakCashbackPlusJson,
                            sourceReference = if (isBob) "BOBCARD RuPay Eterna Baseline Terms" else "Kotak Cashback+ Baseline MITC"
                        )
                        repo.createRewardRuleVersion(rule)
                        existingRules.add(rule)
                    }
                }

                // Commit selected staging items + immutable raw sources
                val capUsageByCard = mutableMapOf<String, Long>()
                var committedTxCount = 0
                var committedSrcCount = 0

                for (item in state.stagingItems.filter { it.selected && it.action != StagingAction.EXCLUDE }) {
                    var tx = item.proposedTransaction
                    val acc = accountsToSave[tx.accountId] ?: state.accounts.firstOrNull { it.id == tx.accountId }
                    if (acc?.accountType == AccountType.CREDIT_CARD) {
                        val rule = RewardRuleEngine.resolveEffectiveRule(existingRules, acc.id, tx.transactionTimeMs)
                        if (rule != null) {
                            val priorCap = capUsageByCard[acc.id] ?: 0L
                            val calc = RewardRuleEngine.calculateForTransaction(tx, rule, priorCap)
                            capUsageByCard[acc.id] = priorCap + calc.capConsumedScaled
                            tx = tx.copy(
                                expectedRewardPointsScaled = calc.expectedPointsScaled,
                                expectedRewardValuePaise = calc.expectedValuePaise,
                                rewardRuleVersionId = calc.ruleVersionId,
                                rewardReconciliationStatus = calc.status,
                                rewardTraceJson = calc.traceJson
                            )
                        }
                    }
                    repo.saveTransaction(tx)
                    committedTxCount++
                    item.sources.forEach { src ->
                        repo.saveSource(src)
                        committedSrcCount++
                    }
                }

                val pinHash = if (appLockEnabled && !vaultPin.isNullOrBlank()) {
                    BiometricAuthHelper.hashPin(vaultPin, userId)
                } else state.profile.appLockPinHash

                val finalProfile = state.profile.copy(
                    userId = userId,
                    displayName = displayName.trim().ifBlank { "Owner" },
                    salaryCycleDay = salaryCycleDay.coerceIn(1, 28),
                    incomeLockEnabled = incomeLockEnabled,
                    appLockEnabled = appLockEnabled,
                    appLockPinHash = pinHash,
                    onboardingCompleted = true,
                    axioImportCompleted = state.profile.axioImportCompleted || state.axioCsvImportedInSession
                )
                repo.upsertProfile(finalProfile)

                stagingUndoHistory.clear()
                _uiState.update {
                    it.copy(
                        stagingItems = emptyList(),
                        stagingDiscoveredAccounts = emptyList(),
                        canUndoStaging = false,
                        appUnlocked = true,
                        incomeUnlocked = !incomeLockEnabled,
                        statusBanner = if (committedTxCount > 0) {
                            "FinOS Vault ready: committed $committedTxCount transactions ($committedSrcCount raw sources)."
                        } else {
                            "FinOS Vault ready. Add transactions, connect Gmail/SMS, or upload PDF statements anytime."
                        }
                    )
                }
            } catch (e: Exception) {
                setStatusBanner("Onboarding commit failed: ${e.localizedMessage}")
            } finally {
                _uiState.update { it.copy(isBusy = false) }
            }
        }
    }

    // --- Live Ingestion & PDF Statements ---

    fun triggerLiveSmsSync() {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val events = withContext(Dispatchers.IO) { SmsInboxScanner.scanInbox(appContext) }
            val resultMsg = commitIncomingEvents(events, "SMS")
            setStatusBanner(resultMsg)
            _uiState.update { it.copy(isBusy = false) }
        }
    }

    fun triggerLiveGmailSync(accessToken: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val summary = GmailSyncService.fetchFinancialMessages(accessToken, userId)
            if (summary.errorMessage != null) {
                setStatusBanner("Gmail sync failed: ${summary.errorMessage}")
            } else {
                val msg = commitIncomingEvents(summary.parsedEvents, "GMAIL")
                updateProfile { it.copy(gmailConnected = true) }
                setStatusBanner("Gmail (${summary.fetchedMessages} msgs): $msg")
            }
            _uiState.update { it.copy(isBusy = false) }
        }
    }

    fun togglePeriodicGmailSync(enabled: Boolean) {
        GmailSyncService.schedulePeriodicSync(appContext, enabled)
        _uiState.update { it.copy(periodicGmailSyncEnabled = enabled) }
        setStatusBanner(if (enabled) "Periodic Gmail sync scheduled every 15 minutes." else "Periodic Gmail sync paused.")
    }

    fun importStatementPdfUri(uri: Uri, fileName: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val bytes = withContext(Dispatchers.IO) {
                appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }
            if (bytes == null || bytes.isEmpty()) {
                setStatusBanner("Unable to read selected PDF file.")
                _uiState.update { it.copy(isBusy = false) }
                return@launch
            }
            processStatementPdfBytes(bytes, fileName, password = null, savePassword = false)
            _uiState.update { it.copy(isBusy = false) }
        }
    }

    fun submitPdfPassword(password: String, saveToKeystore: Boolean) {
        val pending = _uiState.value.pendingPdfPassword ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            processStatementPdfBytes(pending.pdfBytes, pending.fileName, password, saveToKeystore)
            _uiState.update { it.copy(isBusy = false) }
        }
    }

    fun dismissPdfPasswordPrompt() {
        _uiState.update { it.copy(pendingPdfPassword = null) }
    }

    private suspend fun processStatementPdfBytes(
        bytes: ByteArray,
        fileName: String,
        password: String?,
        savePassword: Boolean
    ) {
        // Try saved vault password first if caller passed null
        val vaultKey = fileName.lowercase().replace(Regex("[^a-z0-9]"), "_").take(24)
        val effectivePassword = password ?: EncryptedStatementVault.getPassword(appContext, vaultKey)

        val pagesResult = withContext(Dispatchers.IO) {
            StatementPdfParser.extractPagesFromPdf(appContext, ByteArrayInputStream(bytes), effectivePassword)
        }

        if (pagesResult.isFailure) {
            val err = pagesResult.exceptionOrNull()
            if (err is InvalidPasswordException || err?.message?.contains("password", true) == true) {
                _uiState.update {
                    it.copy(
                        pendingPdfPassword = PendingPdfPasswordRequest(
                            fileName = fileName,
                            pdfBytes = bytes,
                            errorHint = if (password != null) "Password was rejected by PDF. Please re-enter." else null
                        )
                    )
                }
            } else {
                setStatusBanner("PDF extraction failed: ${err?.localizedMessage}")
            }
            return
        }

        if (savePassword && !effectivePassword.isNullOrBlank()) {
            EncryptedStatementVault.savePassword(appContext, vaultKey, effectivePassword)
        }
        _uiState.update { it.copy(pendingPdfPassword = null) }

        val pages = pagesResult.getOrNull().orEmpty()
        val parsed = StatementPdfParser.parseExtractedPages(
            pages = pages,
            fileName = fileName,
            statementUniqueId = "stmt_${UUID.randomUUID().toString().take(8)}"
        )

        if (parsed.fixedDeposits.isNotEmpty()) {
            _uiState.update { it.copy(fixedDeposits = (it.fixedDeposits + parsed.fixedDeposits).distinctBy { fd -> fd.accountNumber }) }
        }

        val summaryText = commitIncomingEvents(parsed.events, "PDF")

        // Save StatementRecord with reward reconciliation variance if available
        val matchedAcc = _uiState.value.accounts.firstOrNull {
            it.institution.equals(parsed.issuer, true) && it.accountType == parsed.accountType
        }
        val accountId = matchedAcc?.id ?: "acc_${parsed.issuer.lowercase().replace(" ", "_")}"
        val estimatedEarned = _uiState.value.transactions
            .filter { it.accountId == accountId && it.transactionTimeMs in (parsed.periodStartMs ?: 0L)..(parsed.periodEndMs ?: Long.MAX_VALUE) }
            .mapNotNull { it.expectedRewardPointsScaled }
            .sum()

        val bankEarned = parsed.rewardSummary?.earnedScaled
        val variance = if (bankEarned != null) estimatedEarned - bankEarned else null

        val record = StatementRecord(
            id = "stmt_${UUID.randomUUID().toString().take(10)}",
            userId = userId,
            accountId = accountId,
            issuer = parsed.issuer,
            periodStartMs = parsed.periodStartMs ?: System.currentTimeMillis(),
            periodEndMs = parsed.periodEndMs ?: System.currentTimeMillis(),
            openingBalancePaise = parsed.openingBalancePaise ?: 0L,
            closingBalancePaise = parsed.closingBalancePaise ?: 0L,
            parsedRowCount = parsed.events.size,
            verifiedRowCount = parsed.events.size,
            reconciliationStatus = if (variance != null && variance != 0L) StatementReconciliationStatus.VARIANCE_DETECTED else parsed.reconciliationStatus,
            rewardOpeningScaled = parsed.rewardSummary?.openingScaled,
            rewardEarnedScaled = bankEarned,
            rewardRedeemedExpiredScaled = parsed.rewardSummary?.redeemedOrExpiredScaled,
            rewardClosingScaled = parsed.rewardSummary?.closingScaled,
            estimatedEarnedScaled = if (bankEarned != null) estimatedEarned else null,
            variancePointsScaled = variance,
            fileName = fileName
        )
        repo.saveStatementRecord(record)

        setStatusBanner("Statement ${parsed.layout.name}: $summaryText" +
            if (parsed.fixedDeposits.isNotEmpty()) " (+${parsed.fixedDeposits.size} FD isolated)" else "")
    }

    private suspend fun commitIncomingEvents(events: List<ParsedEvent>, sourceKey: String): String {
        if (events.isEmpty()) return "0 new financial events."
        val state = _uiState.value
        val batch = DeduplicationEngine.evaluateBatch(
            userId = userId,
            incomingEvents = events,
            existingTransactions = state.transactions,
            existingSources = state.sources,
            existingAccounts = state.accounts,
            categorizationEngine = CategorizationEngine(state.categoryRules)
        )

        val accountsMap = (state.accounts + batch.discoveredAccounts).associateBy { it.id }
        batch.discoveredAccounts.forEach { acc ->
            if (state.accounts.none { it.id == acc.id }) repo.saveAccount(acc)
        }

        // Save any parsed EMI plans from BOBCARD B4 emails
        events.mapNotNull { it.emiPlanParsed }.forEach { emi ->
            repo.saveEmiPlan(emi.copy(userId = userId))
        }

        var savedTx = 0
        var savedSrc = 0
        val capUsage = mutableMapOf<String, Long>()

        for (item in batch.stagingItems) {
            item.sources.forEach { src ->
                repo.saveSource(src)
                savedSrc++
            }
            if (item.action != StagingAction.EXCLUDE) {
                var tx = item.proposedTransaction
                val acc = accountsMap[tx.accountId]
                if (acc?.accountType == AccountType.CREDIT_CARD) {
                    val rule = RewardRuleEngine.resolveEffectiveRule(state.rewardRules, acc.id, tx.transactionTimeMs)
                    if (rule != null) {
                        val prior = capUsage[acc.id] ?: 0L
                        val calc = RewardRuleEngine.calculateForTransaction(tx, rule, prior)
                        capUsage[acc.id] = prior + calc.capConsumedScaled
                        tx = tx.copy(
                            expectedRewardPointsScaled = calc.expectedPointsScaled,
                            expectedRewardValuePaise = calc.expectedValuePaise,
                            rewardRuleVersionId = calc.ruleVersionId,
                            rewardReconciliationStatus = calc.status,
                            rewardTraceJson = calc.traceJson
                        )
                    }
                }
                repo.saveTransaction(tx)
                savedTx++
            }
        }

        localDao.upsertSyncDiagnostic(
            SyncDiagnosticEntity(
                sourceKey = sourceKey,
                lastSyncAtMs = System.currentTimeMillis(),
                acceptedSourceCount = savedSrc,
                uniqueTxCount = savedTx,
                pendingFailureCount = 0,
                lastStatus = "OK",
                safeDiagnosticMessage = "Accepted $savedSrc sources -> updated $savedTx unique ledger entries."
            )
        )
        return "Accepted $savedSrc raw sources -> $savedTx unique ledger records."
    }

    // --- Manual Transaction & Axio-Style 3-Way Category Popup ---

    fun saveManualTransaction(
        accountId: String,
        direction: Direction,
        kind: TransactionKind,
        amountPaise: Long,
        merchant: String,
        categoryId: String,
        channel: String,
        note: String?,
        tags: List<String>,
        txTimeMs: Long = System.currentTimeMillis(),
        existingTxId: String? = null
    ) {
        viewModelScope.launch {
            val state = _uiState.value
            val existing = existingTxId?.let { id -> state.transactions.firstOrNull { it.id == id } }
            var tx = (existing ?: LedgerTransaction(
                id = "tx_${UUID.randomUUID().toString().take(12)}",
                userId = userId,
                accountId = accountId,
                direction = direction,
                kind = kind,
                amountPaise = amountPaise,
                transactionTimeMs = txTimeMs,
                displayMerchant = merchant.trim().ifBlank { "Manual Entry" },
                rawDescription = merchant.trim().ifBlank { "Manual Entry" },
                channel = channel,
                categoryId = categoryId,
                tags = tags,
                note = note?.trim()?.ifBlank { null },
                status = TransactionStatus.MANUAL,
                sourceCount = 1
            )).copy(
                accountId = accountId,
                direction = direction,
                kind = kind,
                amountPaise = amountPaise,
                transactionTimeMs = txTimeMs,
                displayMerchant = merchant.trim().ifBlank { "Manual Entry" },
                channel = channel,
                categoryId = categoryId,
                tags = tags,
                note = note?.trim()?.ifBlank { null }
            )

            // Recompute credit card expected rewards if applicable
            val acc = state.accounts.firstOrNull { it.id == accountId }
            if (acc?.accountType == AccountType.CREDIT_CARD) {
                val rule = RewardRuleEngine.resolveEffectiveRule(state.rewardRules, acc.id, tx.transactionTimeMs)
                if (rule != null) {
                    val calc = RewardRuleEngine.calculateForTransaction(tx, rule)
                    tx = tx.copy(
                        expectedRewardPointsScaled = calc.expectedPointsScaled,
                        expectedRewardValuePaise = calc.expectedValuePaise,
                        rewardRuleVersionId = calc.ruleVersionId,
                        rewardReconciliationStatus = calc.status,
                        rewardTraceJson = calc.traceJson
                    )
                }
            }

            repo.saveTransaction(tx)
            if (existing == null) {
                repo.saveSource(
                    TransactionSource(
                        id = "src_${UUID.randomUUID().toString().take(10)}",
                        userId = userId,
                        sourceType = SourceType.MANUAL,
                        externalUniqueId = "manual_${tx.id}",
                        sender = "Owner Manual Entry",
                        receivedAtMs = txTimeMs,
                        rawPayload = "Manual ${direction.name} ${MoneyFormatter.formatInr(amountPaise)} at ${tx.displayMerchant}",
                        parserVersion = "manual-1.0.0",
                        confidence = 1.0,
                        transactionIds = listOf(tx.id)
                    )
                )
            }
            setStatusBanner(if (existing == null) "Transaction added to ledger." else "Transaction updated.")
        }
    }

    fun requestCategoryChange(tx: LedgerTransaction, newCategoryId: String) {
        if (tx.categoryId == newCategoryId) return
        val engine = CategorizationEngine(_uiState.value.categoryRules)
        val matches = engine.findMatchingHistoricalTransactions(tx, _uiState.value.activeTransactions)
        _uiState.update {
            it.copy(pendingCategoryPrompt = CategoryPromptState(tx, newCategoryId, matches))
        }
    }

    fun dismissCategoryPrompt() {
        _uiState.update { it.copy(pendingCategoryPrompt = null) }
    }

    fun confirmCategoryChange(scope: CategoryUpdateScope, selectedHistoricalIds: Set<String>) {
        val prompt = _uiState.value.pendingCategoryPrompt ?: return
        _uiState.update { it.copy(pendingCategoryPrompt = null) }

        viewModelScope.launch {
            val updatedTarget = recalcRewardIfCard(prompt.transaction.copy(categoryId = prompt.newCategoryId))
            repo.saveTransaction(updatedTarget)

            if (scope == CategoryUpdateScope.THIS_AND_FUTURE || scope == CategoryUpdateScope.ALSO_PAST_SELECTED) {
                val pattern = prompt.transaction.displayMerchant.trim()
                val rule = CategoryRule(
                    id = "crule_${pattern.lowercase().replace(Regex("[^a-z0-9]"), "_").take(32)}",
                    userId = userId,
                    merchantPattern = pattern,
                    categoryId = prompt.newCategoryId,
                    priority = 200
                )
                repo.saveCategoryRule(rule)
            }

            if (scope == CategoryUpdateScope.ALSO_PAST_SELECTED && selectedHistoricalIds.isNotEmpty()) {
                val toUpdate = prompt.matchingHistorical.filter { it.id in selectedHistoricalIds }
                toUpdate.forEach { oldTx ->
                    repo.saveTransaction(recalcRewardIfCard(oldTx.copy(categoryId = prompt.newCategoryId)))
                }
                setStatusBanner("Updated category on ${toUpdate.size + 1} transactions + saved future merchant rule.")
            } else if (scope == CategoryUpdateScope.THIS_AND_FUTURE) {
                setStatusBanner("Updated transaction + learned rule for future '${prompt.transaction.displayMerchant}' purchases.")
            } else {
                setStatusBanner("Updated category for this transaction only.")
            }
        }
    }

    fun updateTransactionLocation(tx: LedgerTransaction, location: LocationEvidence?) {
        viewModelScope.launch {
            repo.saveTransaction(tx.copy(location = location))
            setStatusBanner(if (location == null) "Location evidence removed." else "Location pin updated.")
        }
    }

    fun archiveTransaction(tx: LedgerTransaction) {
        viewModelScope.launch {
            repo.saveTransaction(tx.copy(archived = true))
            setStatusBanner("Transaction archived (raw source evidence preserved).")
        }
    }

    // --- Review Queue Resolution ---

    fun resolveReviewConfirmKeep(tx: LedgerTransaction) {
        viewModelScope.launch {
            repo.saveTransaction(tx.copy(status = TransactionStatus.CORROBORATED))
            setStatusBanner("Confirmed '${tx.displayMerchant}' as a distinct valid transaction.")
        }
    }

    fun resolveReviewMergeInto(duplicateTx: LedgerTransaction, primaryTx: LedgerTransaction) {
        viewModelScope.launch {
            // Preserve duplicate's raw sources by linking them to primaryTx, then archive duplicate
            val dupSources = _uiState.value.sources.filter { duplicateTx.id in it.transactionIds }
            dupSources.forEach { src ->
                repo.saveSource(src.copy(transactionIds = (src.transactionIds + primaryTx.id).distinct()))
            }
            repo.saveTransaction(
                primaryTx.copy(
                    status = TransactionStatus.CORROBORATED,
                    sourceCount = primaryTx.sourceCount + dupSources.size.coerceAtLeast(1)
                )
            )
            repo.saveTransaction(duplicateTx.copy(archived = true, linkedTransactionId = primaryTx.id))
            setStatusBanner("Merged into '${primaryTx.displayMerchant}' with full source provenance preserved.")
        }
    }

    fun reassignTransactionAccount(tx: LedgerTransaction, newAccountId: String) {
        viewModelScope.launch {
            val updated = recalcRewardIfCard(tx.copy(accountId = newAccountId, status = TransactionStatus.CORROBORATED))
            repo.saveTransaction(updated)
            setStatusBanner("Assigned transaction to selected account.")
        }
    }

    // --- Accounts, Rewards Rules, Budgets, Goals, EMIs ---

    fun saveAccount(account: FinancialAccount) {
        viewModelScope.launch {
            repo.saveAccount(account.copy(userId = userId))
            setStatusBanner("Saved account '${account.accountName}'.")
        }
    }

    fun publishNewRewardRuleVersion(
        cardAccountId: String,
        cardName: String,
        versionTag: String,
        ruleJson: String,
        sourceReference: String
    ): RewardRuleEngine.RuleValidationResult {
        val validation = RewardRuleEngine.validateAndParsePolicy(ruleJson)
        if (!validation.valid) return validation

        viewModelScope.launch {
            val now = System.currentTimeMillis()
            // Close prior active rule version at now - 1ms so historical transactions NEVER change!
            _uiState.value.rewardRules
                .filter { it.cardAccountId == cardAccountId && it.active }
                .forEach { oldRule ->
                    repo.deactivateRewardRule(oldRule.id, effectiveToMs = now - 1L)
                }

            val newRule = RewardRuleVersion(
                id = "rule_${cardAccountId}_${UUID.randomUUID().toString().take(6)}",
                userId = userId,
                cardAccountId = cardAccountId,
                cardName = cardName,
                versionTag = versionTag.trim().ifBlank { "v${now / 1000}" },
                effectiveFromMs = now,
                effectiveToMs = null,
                active = true,
                ruleJson = ruleJson,
                sourceReference = sourceReference.trim().ifBlank { "Owner updated policy" }
            )
            repo.createRewardRuleVersion(newRule)
            setStatusBanner("Activated immutable rule '$versionTag' for $cardName (historical estimates preserved).")
        }
        return validation
    }

    fun saveBudget(budget: Budget) {
        viewModelScope.launch {
            repo.saveBudget(budget.copy(userId = userId))
            setStatusBanner("Budget '${budget.name}' saved.")
        }
    }

    fun saveGoal(goal: SavingsGoal) {
        viewModelScope.launch {
            repo.saveGoal(goal.copy(userId = userId))
            setStatusBanner("Savings goal '${goal.name}' saved.")
        }
    }

    fun saveEmiPlan(plan: EmiPlan) {
        viewModelScope.launch {
            repo.saveEmiPlan(plan.copy(userId = userId))
            setStatusBanner("EMI plan for '${plan.merchant}' saved.")
        }
    }

    fun dismissPendingFailure(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            localDao.deleteFailure(id)
        }
    }

    // --- Ask FinOS (Gemini AI Logic) ---

    fun askFinOs(question: String) {
        val clean = question.trim()
        if (clean.isEmpty() || _uiState.value.aiGenerating) return
        val state = _uiState.value
        val incomeUnlocked = !state.isIncomeMasked

        val userMsg = AiChatMessage(
            id = "u_${UUID.randomUUID().toString().take(8)}",
            isUser = true,
            text = clean,
            privacyRedacted = !incomeUnlocked
        )
        val assistantId = "a_${UUID.randomUUID().toString().take(8)}"
        val placeholder = AiChatMessage(
            id = assistantId,
            isUser = false,
            text = "",
            isStreaming = true,
            privacyRedacted = !incomeUnlocked
        )
        _uiState.update {
            it.copy(aiMessages = it.aiMessages + userMsg + placeholder, aiGenerating = true)
        }

        aiJob?.cancel()
        aiJob = viewModelScope.launch {
            aiService.askLedgerStream(
                question = clean,
                transactions = state.activeTransactions,
                accounts = state.accounts,
                emiPlans = state.emiPlans,
                rewardRules = state.rewardRules,
                incomeUnlocked = incomeUnlocked
            ).collect { chunk ->
                when (chunk) {
                    is FinOsAiService.StreamChunk.Delta -> {
                        updateAssistantMessage(assistantId) {
                            it.copy(text = chunk.accumulatedText, isStreaming = true)
                        }
                    }
                    is FinOsAiService.StreamChunk.Complete -> {
                        updateAssistantMessage(assistantId) {
                            it.copy(text = chunk.finalText, isStreaming = false, usedFallback = chunk.usedFallback)
                        }
                        _uiState.update { it.copy(aiGenerating = false) }
                    }
                    is FinOsAiService.StreamChunk.Failure -> {
                        updateAssistantMessage(assistantId) {
                            it.copy(isStreaming = false, error = chunk.errorMessage)
                        }
                        _uiState.update { it.copy(aiGenerating = false) }
                    }
                }
            }
        }
    }

    private fun updateAssistantMessage(id: String, transform: (AiChatMessage) -> AiChatMessage) {
        _uiState.update { state ->
            state.copy(aiMessages = state.aiMessages.map { if (it.id == id) transform(it) else it })
        }
    }

    private fun recalcRewardIfCard(tx: LedgerTransaction): LedgerTransaction {
        val state = _uiState.value
        val acc = state.accounts.firstOrNull { it.id == tx.accountId } ?: return tx
        if (acc.accountType != AccountType.CREDIT_CARD) return tx
        val rule = RewardRuleEngine.resolveEffectiveRule(state.rewardRules, acc.id, tx.transactionTimeMs) ?: return tx
        val calc = RewardRuleEngine.calculateForTransaction(tx, rule)
        return tx.copy(
            expectedRewardPointsScaled = calc.expectedPointsScaled,
            expectedRewardValuePaise = calc.expectedValuePaise,
            rewardRuleVersionId = calc.ruleVersionId,
            rewardReconciliationStatus = calc.status,
            rewardTraceJson = calc.traceJson
        )
    }

    /** Clean, zero-balance account shells matching owner's real institution lineup (no fake transactions or identifiers). */
    private fun defaultInstitutionShells(): List<FinancialAccount> = listOf(
        FinancialAccount("acc_kotak_savings", userId, "Kotak Mahindra Bank", "Kotak Savings", AccountType.SAVINGS, ""),
        FinancialAccount("acc_bob_savings", userId, "Bank of Baroda", "Bank of Baroda Savings", AccountType.SAVINGS, ""),
        FinancialAccount("acc_icici_savings", userId, "ICICI Bank", "ICICI Savings", AccountType.SAVINGS, ""),
        FinancialAccount(
            id = "acc_kotak_cashback_cc",
            userId = userId,
            institution = "Kotak Mahindra Bank",
            accountName = "Kotak Cashback+ Card",
            accountType = AccountType.CREDIT_CARD,
            maskedSuffix = "",
            cardVariant = "Cashback+",
            cardNetwork = "Mastercard/Visa"
        ),
        FinancialAccount(
            id = "acc_bobcard_eterna_cc",
            userId = userId,
            institution = "BOBCARD",
            accountName = "BOBCARD RuPay Eterna",
            accountType = AccountType.CREDIT_CARD,
            maskedSuffix = "",
            cardVariant = "RuPay Eterna",
            cardNetwork = "RuPay"
        ),
        FinancialAccount("acc_cash_wallet", userId, "Cash Wallet", "Cash", AccountType.CASH, "")
    )

    private data class CoreSnapshot(
        val profile: OwnerProfile?,
        val accounts: List<FinancialAccount>,
        val transactions: List<LedgerTransaction>,
        val sources: List<TransactionSource>,
        val rewardRules: List<RewardRuleVersion>
    )

    private data class PlanningSnapshot(
        val emiPlans: List<EmiPlan>,
        val budgets: List<Budget>,
        val goals: List<SavingsGoal>,
        val categoryRules: List<CategoryRule>,
        val statements: List<StatementRecord>
    )
}
