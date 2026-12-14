package com.example.data.remote

import android.content.Context
import com.example.R
import com.example.domain.model.AccountType
import com.example.domain.model.Budget
import com.example.domain.model.BudgetPeriod
import com.example.domain.model.CategoryRule
import com.example.domain.model.Direction
import com.example.domain.model.EmiInstallment
import com.example.domain.model.EmiPlan
import com.example.domain.model.EmiStatus
import com.example.domain.model.FinancialAccount
import com.example.domain.model.LedgerTransaction
import com.example.domain.model.LocationEvidence
import com.example.domain.model.OwnerProfile
import com.example.domain.model.RewardReconciliationStatus
import com.example.domain.model.RewardRuleVersion
import com.example.domain.model.SavingsGoal
import com.example.domain.model.SourceType
import com.example.domain.model.StatementReconciliationStatus
import com.example.domain.model.StatementRecord
import com.example.domain.model.TransactionKind
import com.example.domain.model.TransactionSource
import com.example.domain.model.TransactionStatus
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject

/**
 * Zero-Trust Cloud Firestore Repository strictly scoped under /users/{uid}/...
 * Always initializes using R.string.firestore_database_id (never default DB).
 * Uses FieldValue.serverTimestamp(), strips null optional values before writes,
 * preserves createdAt on partial updates, and logs structured errors via handleFirestoreError.
 */
class FinOsFirestoreRepository(private val db: FirebaseFirestore) {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val auth = Firebase.auth

    private fun requireUserId(): String =
        auth.currentUser?.uid ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    private fun userDoc(uid: String) = db.collection("users").document(uid)

    // --- Owner Profile ---

    fun observeProfile(uid: String): Flow<OwnerProfile?> = flow {
        if (uid.isBlank()) {
            emit(null)
            return@flow
        }
        val path = "users/$uid"
        emitAll(
            userDoc(uid).snapshots()
                .map { snap -> if (snap.exists()) snap.toOwnerProfile(uid) else null }
                .catch { e -> handleStreamError(e, OperationType.GET, path, uid) }
        )
    }

    suspend fun upsertProfile(profile: OwnerProfile): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val docRef = userDoc(uid)
        val path = docRef.path
        return try {
            val snap = docRef.get().await()
            if (!snap.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to profile.displayName.trim().take(80).ifEmpty { "Owner" },
                    "currency" to profile.currency.take(3).ifEmpty { "INR" },
                    "salaryCycleDay" to profile.salaryCycleDay.coerceIn(1, 28),
                    "themeMode" to profile.themeMode,
                    "onboardingCompleted" to profile.onboardingCompleted,
                    "axioImportCompleted" to profile.axioImportCompleted,
                    "incomeLockEnabled" to profile.incomeLockEnabled,
                    "appLockEnabled" to profile.appLockEnabled,
                    "locationCaptureEnabled" to profile.locationCaptureEnabled,
                    "appLockPinHash" to profile.appLockPinHash,
                    "incomeRelockSeconds" to profile.incomeRelockSeconds.coerceIn(0, 3600),
                    "gmailConnected" to profile.gmailConnected,
                    "gmailEmail" to profile.gmailEmail,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.set(payload).await()
            } else {
                val updates = mapOf(
                    "displayName" to profile.displayName.trim().take(80).ifEmpty { "Owner" },
                    "currency" to profile.currency.take(3).ifEmpty { "INR" },
                    "salaryCycleDay" to profile.salaryCycleDay.coerceIn(1, 28),
                    "themeMode" to profile.themeMode,
                    "onboardingCompleted" to profile.onboardingCompleted,
                    "axioImportCompleted" to profile.axioImportCompleted,
                    "incomeLockEnabled" to profile.incomeLockEnabled,
                    "appLockEnabled" to profile.appLockEnabled,
                    "locationCaptureEnabled" to profile.locationCaptureEnabled,
                    "appLockPinHash" to profile.appLockPinHash,
                    "incomeRelockSeconds" to profile.incomeRelockSeconds.coerceIn(0, 3600),
                    "gmailConnected" to profile.gmailConnected,
                    "gmailEmail" to profile.gmailEmail,
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // --- Accounts ---

    fun observeAccounts(uid: String): Flow<List<FinancialAccount>> = observeSubcollection(
        uid = uid,
        collection = "accounts",
        mapper = { it.toFinancialAccount() }
    )

    suspend fun saveAccount(account: FinancialAccount): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val cleanId = sanitizeId(account.id)
        val docRef = userDoc(uid).collection("accounts").document(cleanId)
        val path = docRef.path
        return try {
            val snap = docRef.get().await()
            val common = mapOf(
                "institution" to account.institution.take(80).ifBlank { "Bank" },
                "accountName" to account.accountName.take(100).ifBlank { "Account" },
                "accountType" to account.accountType.name,
                "maskedSuffix" to account.maskedSuffix.take(32),
                "aliases" to account.aliases.distinct().take(20),
                "balancePaise" to account.balancePaise,
                "creditLimitPaise" to account.creditLimitPaise.coerceAtLeast(0L),
                "availableLimitPaise" to account.availableLimitPaise.coerceAtLeast(0L),
                "cardVariant" to account.cardVariant?.take(80),
                "cardNetwork" to account.cardNetwork?.take(40),
                "billingDay" to account.billingDay?.coerceIn(1, 31),
                "dueDay" to account.dueDay?.coerceIn(1, 31),
                "anniversaryDate" to account.anniversaryDate?.take(32),
                "lastVerifiedBalanceAtMs" to account.lastVerifiedBalanceAtMs,
                "archived" to account.archived,
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            if (!snap.exists()) {
                docRef.set(common + mapOf("userId" to uid, "createdAt" to FieldValue.serverTimestamp())).await()
            } else {
                docRef.update(common).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // --- Ledger Transactions ---

    fun observeTransactions(uid: String): Flow<List<LedgerTransaction>> = observeSubcollection(
        uid = uid,
        collection = "transactions",
        mapper = { it.toLedgerTransaction() }
    )

    suspend fun saveTransaction(tx: LedgerTransaction): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val cleanId = sanitizeId(tx.id)
        val docRef = userDoc(uid).collection("transactions").document(cleanId)
        val path = docRef.path
        return try {
            val snap = docRef.get().await()
            val common = mapOf(
                "accountId" to sanitizeId(tx.accountId),
                "direction" to tx.direction.name,
                "kind" to tx.kind.name,
                "amountPaise" to tx.amountPaise.coerceAtLeast(0L),
                "transactionTimeMs" to tx.transactionTimeMs.coerceAtLeast(1L),
                "postedDateMs" to tx.postedDateMs,
                "displayMerchant" to tx.displayMerchant.take(160).ifBlank { "Unknown" },
                "channel" to tx.channel.take(40).ifBlank { "UNKNOWN" },
                "categoryId" to tx.categoryId.take(64).ifBlank { "uncategorized" },
                "subcategoryId" to tx.subcategoryId?.take(64),
                "bankCategory" to tx.bankCategory?.take(80),
                "mccActual" to tx.mccActual?.take(16),
                "mccInferred" to tx.mccInferred?.take(64),
                "mccConfidence" to tx.mccConfidence,
                "tags" to tx.tags.take(15),
                "note" to tx.note?.take(500),
                "referenceId" to tx.referenceId?.take(128),
                "linkedTransactionId" to tx.linkedTransactionId?.take(128),
                "emiPlanId" to tx.emiPlanId?.take(128),
                "status" to tx.status.name,
                "sourceCount" to tx.sourceCount.coerceAtLeast(0),
                "expectedRewardPointsScaled" to tx.expectedRewardPointsScaled,
                "expectedRewardValuePaise" to tx.expectedRewardValuePaise,
                "bankConfirmedPointsScaled" to tx.bankConfirmedPointsScaled,
                "rewardRuleVersionId" to tx.rewardRuleVersionId?.take(128),
                "rewardReconciliationStatus" to tx.rewardReconciliationStatus.name,
                "rewardTraceJson" to tx.rewardTraceJson?.take(4000),
                "locationLat" to tx.location?.latitude,
                "locationLng" to tx.location?.longitude,
                "locationLabel" to tx.location?.label?.take(200),
                "locationAccuracyMeters" to tx.location?.accuracyMeters?.toDouble(),
                "locationConfirmed" to tx.location?.confirmed,
                "locationSource" to tx.location?.source?.take(40),
                "archived" to tx.archived,
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            if (!snap.exists()) {
                val createFields = common + mapOf(
                    "userId" to uid,
                    "currency" to tx.currency.take(3).ifBlank { "INR" },
                    "rawDescription" to tx.rawDescription.take(1000),
                    "createdAt" to FieldValue.serverTimestamp()
                )
                docRef.set(createFields).await()
            } else {
                docRef.update(common).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // --- Immutable Raw Sources ---

    fun observeSources(uid: String): Flow<List<TransactionSource>> = observeSubcollection(
        uid = uid,
        collection = "sources",
        mapper = { it.toTransactionSource() }
    )

    suspend fun saveSource(source: TransactionSource): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val cleanId = sanitizeId(source.id)
        val docRef = userDoc(uid).collection("sources").document(cleanId)
        val path = docRef.path
        return try {
            val snap = docRef.get().await()
            if (!snap.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "sourceType" to source.sourceType.name,
                    "externalUniqueId" to source.externalUniqueId.take(256).ifBlank { cleanId },
                    "sender" to source.sender.take(200),
                    "receivedAtMs" to source.receivedAtMs.coerceAtLeast(1L),
                    "rawPayload" to source.rawPayload.take(25000),
                    "parserVersion" to source.parserVersion.take(40),
                    "confidence" to source.confidence.coerceIn(0.0, 1.0),
                    "transactionIds" to source.transactionIds.distinct().take(50),
                    "gmailDeepLink" to source.gmailDeepLink?.take(500),
                    "statementPage" to source.statementPage,
                    "statementRowIndex" to source.statementRowIndex,
                    "attachmentName" to source.attachmentName?.take(200),
                    "diagnosticNote" to source.diagnosticNote?.take(500),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.set(payload).await()
            } else {
                // Only link additional transactionIds / diagnosticNote (rawPayload is immutable!)
                val updates = mapOf(
                    "transactionIds" to source.transactionIds.distinct().take(50),
                    "diagnosticNote" to source.diagnosticNote?.take(500),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // --- Versioned Reward Rules ---

    fun observeRewardRules(uid: String): Flow<List<RewardRuleVersion>> = observeSubcollection(
        uid = uid,
        collection = "rewardRules",
        mapper = { it.toRewardRuleVersion() }
    )

    suspend fun createRewardRuleVersion(rule: RewardRuleVersion): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val cleanId = sanitizeId(rule.id)
        val docRef = userDoc(uid).collection("rewardRules").document(cleanId)
        val path = docRef.path
        return try {
            val payload = mapOf(
                "userId" to uid,
                "cardAccountId" to sanitizeId(rule.cardAccountId),
                "cardName" to rule.cardName.take(100).ifBlank { "Card" },
                "versionTag" to rule.versionTag.take(40).ifBlank { "v1" },
                "effectiveFromMs" to rule.effectiveFromMs.coerceAtLeast(1L),
                "effectiveToMs" to rule.effectiveToMs,
                "active" to rule.active,
                "ruleJson" to rule.ruleJson.take(40000),
                "sourceReference" to rule.sourceReference.take(500),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun deactivateRewardRule(ruleId: String, effectiveToMs: Long): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val docRef = userDoc(uid).collection("rewardRules").document(sanitizeId(ruleId))
        return try {
            docRef.update(
                mapOf(
                    "active" to false,
                    "effectiveToMs" to effectiveToMs,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    // --- EMI Plans ---

    fun observeEmiPlans(uid: String): Flow<List<EmiPlan>> = observeSubcollection(
        uid = uid,
        collection = "emiPlans",
        mapper = { it.toEmiPlan() }
    )

    suspend fun saveEmiPlan(plan: EmiPlan): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val cleanId = sanitizeId(plan.id)
        val docRef = userDoc(uid).collection("emiPlans").document(cleanId)
        val path = docRef.path
        return try {
            val snap = docRef.get().await()
            val scheduleJson = serializeEmiSchedule(plan.schedule)
            if (!snap.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "accountId" to sanitizeId(plan.accountId),
                    "merchant" to plan.merchant.take(160).ifBlank { "EMI Purchase" },
                    "convertedPrincipalPaise" to plan.convertedPrincipalPaise.coerceAtLeast(1L),
                    "annualInterestRateBps" to plan.annualInterestRateBps.coerceAtLeast(0),
                    "tenureMonths" to plan.tenureMonths.coerceIn(1, 120),
                    "totalInterestPaise" to plan.totalInterestPaise.coerceAtLeast(0L),
                    "processingFeePaise" to plan.processingFeePaise.coerceAtLeast(0L),
                    "gstEstimatePaise" to plan.gstEstimatePaise.coerceAtLeast(0L),
                    "regularEmiPaise" to plan.regularEmiPaise.coerceAtLeast(1L),
                    "conversionDateMs" to plan.conversionDateMs.coerceAtLeast(1L),
                    "originalTransactionId" to plan.originalTransactionId?.take(128),
                    "referenceNumber" to plan.referenceNumber?.take(128),
                    "repaymentAlias" to plan.repaymentAlias?.take(64),
                    "paidInstallments" to plan.paidInstallments.coerceAtLeast(0),
                    "status" to plan.status.name,
                    "scheduleJson" to scheduleJson.take(30000),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.set(payload).await()
            } else {
                val updates = mapOf(
                    "originalTransactionId" to plan.originalTransactionId?.take(128),
                    "gstEstimatePaise" to plan.gstEstimatePaise.coerceAtLeast(0L),
                    "paidInstallments" to plan.paidInstallments.coerceAtLeast(0),
                    "status" to plan.status.name,
                    "scheduleJson" to scheduleJson.take(30000),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // --- Budgets, Goals, Category Rules, Statements ---

    fun observeBudgets(uid: String): Flow<List<Budget>> = observeSubcollection(uid, "budgets") { it.toBudget() }

    suspend fun saveBudget(budget: Budget): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val docRef = userDoc(uid).collection("budgets").document(sanitizeId(budget.id))
        return try {
            val snap = docRef.get().await()
            val common = mapOf(
                "name" to budget.name.take(80).ifBlank { "Budget" },
                "categoryId" to budget.categoryId.take(64),
                "limitPaise" to budget.limitPaise.coerceAtLeast(100L),
                "periodType" to budget.periodType.name,
                "carryoverEnabled" to budget.carryoverEnabled,
                "cycleStartDay" to budget.cycleStartDay.coerceIn(1, 28),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (!snap.exists()) {
                docRef.set(common + mapOf("userId" to uid, "createdAt" to FieldValue.serverTimestamp())).await()
            } else {
                docRef.update(common).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    fun observeGoals(uid: String): Flow<List<SavingsGoal>> = observeSubcollection(uid, "goals") { it.toSavingsGoal() }

    suspend fun saveGoal(goal: SavingsGoal): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val docRef = userDoc(uid).collection("goals").document(sanitizeId(goal.id))
        return try {
            val snap = docRef.get().await()
            val common = mapOf(
                "name" to goal.name.take(100).ifBlank { "Goal" },
                "targetPaise" to goal.targetPaise.coerceAtLeast(100L),
                "savedPaise" to goal.savedPaise.coerceAtLeast(0L),
                "deadlineMs" to goal.deadlineMs.coerceAtLeast(1L),
                "note" to goal.note?.take(300),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            if (!snap.exists()) {
                docRef.set(common + mapOf("userId" to uid, "createdAt" to FieldValue.serverTimestamp())).await()
            } else {
                docRef.update(common).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    fun observeCategoryRules(uid: String): Flow<List<CategoryRule>> = observeSubcollection(uid, "categoryRules") { it.toCategoryRule() }

    suspend fun saveCategoryRule(rule: CategoryRule): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val docRef = userDoc(uid).collection("categoryRules").document(sanitizeId(rule.id))
        return try {
            val snap = docRef.get().await()
            val common = mapOf(
                "merchantPattern" to rule.merchantPattern.take(120).ifBlank { "merchant" },
                "categoryId" to rule.categoryId.take(64),
                "subcategoryId" to rule.subcategoryId?.take(64),
                "channelFilter" to rule.channelFilter?.take(40),
                "priority" to rule.priority.coerceIn(0, 1000),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            if (!snap.exists()) {
                docRef.set(common + mapOf("userId" to uid, "createdAt" to FieldValue.serverTimestamp())).await()
            } else {
                docRef.update(common).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    fun observeStatements(uid: String): Flow<List<StatementRecord>> = observeSubcollection(uid, "statements") { it.toStatementRecord() }

    suspend fun saveStatementRecord(record: StatementRecord): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val docRef = userDoc(uid).collection("statements").document(sanitizeId(record.id))
        return try {
            val payload = mapOf(
                "userId" to uid,
                "accountId" to sanitizeId(record.accountId),
                "issuer" to record.issuer.take(80),
                "periodStartMs" to record.periodStartMs.coerceAtLeast(1L),
                "periodEndMs" to record.periodEndMs.coerceAtLeast(record.periodStartMs.coerceAtLeast(1L)),
                "openingBalancePaise" to record.openingBalancePaise,
                "closingBalancePaise" to record.closingBalancePaise,
                "parsedRowCount" to record.parsedRowCount.coerceAtLeast(0),
                "verifiedRowCount" to record.verifiedRowCount.coerceAtLeast(0),
                "reconciliationStatus" to record.reconciliationStatus.name,
                "rewardOpeningScaled" to record.rewardOpeningScaled,
                "rewardEarnedScaled" to record.rewardEarnedScaled,
                "rewardRedeemedExpiredScaled" to record.rewardRedeemedExpiredScaled,
                "rewardClosingScaled" to record.rewardClosingScaled,
                "estimatedEarnedScaled" to record.estimatedEarnedScaled,
                "variancePointsScaled" to record.variancePointsScaled,
                "fileName" to record.fileName?.take(200),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    // --- Shared Safe Subcollection Observer ---

    private fun <T> observeSubcollection(
        uid: String,
        collection: String,
        mapper: (DocumentSnapshot) -> T?
    ): Flow<List<T>> = flow {
        if (uid.isBlank()) {
            emit(emptyList())
            return@flow
        }
        val path = "users/$uid/$collection"
        emitAll(
            userDoc(uid).collection(collection)
                .snapshots()
                .map { snapshot -> snapshot.documents.mapNotNull { mapper(it) } }
                .catch { e -> handleStreamError(e, OperationType.LIST, path, uid) }
        )
    }

    private fun handleStreamError(error: Throwable, op: OperationType, path: String, uid: String): Nothing {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(exceptionToLog, op, path)
        }
        throw error
    }

    private fun sanitizeId(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(128).ifBlank { "doc_${System.currentTimeMillis()}" }

    // --- Safe Document Deserializers (Number coercion + safe enum fallback) ---

    private fun DocumentSnapshot.toOwnerProfile(uid: String): OwnerProfile {
        val d = getData(DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: emptyMap()
        return OwnerProfile(
            userId = (d["userId"] as? String) ?: uid,
            displayName = (d["displayName"] as? String) ?: "Owner",
            currency = (d["currency"] as? String) ?: "INR",
            salaryCycleDay = (d["salaryCycleDay"] as? Number)?.toInt() ?: 1,
            themeMode = (d["themeMode"] as? String) ?: "AMOLED",
            onboardingCompleted = (d["onboardingCompleted"] as? Boolean) ?: false,
            axioImportCompleted = (d["axioImportCompleted"] as? Boolean) ?: false,
            incomeLockEnabled = (d["incomeLockEnabled"] as? Boolean) ?: true,
            appLockEnabled = (d["appLockEnabled"] as? Boolean) ?: false,
            locationCaptureEnabled = (d["locationCaptureEnabled"] as? Boolean) ?: false,
            appLockPinHash = d["appLockPinHash"] as? String,
            incomeRelockSeconds = (d["incomeRelockSeconds"] as? Number)?.toInt() ?: 120,
            gmailConnected = (d["gmailConnected"] as? Boolean) ?: false,
            gmailEmail = d["gmailEmail"] as? String
        )
    }

    private fun DocumentSnapshot.toFinancialAccount(): FinancialAccount? {
        val d = getData(DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: return null
        val typeRaw = d["accountType"] as? String
        return FinancialAccount(
            id = id,
            userId = (d["userId"] as? String).orEmpty(),
            institution = (d["institution"] as? String) ?: "Bank",
            accountName = (d["accountName"] as? String) ?: "Account",
            accountType = AccountType.entries.firstOrNull { it.name == typeRaw } ?: AccountType.SAVINGS,
            maskedSuffix = (d["maskedSuffix"] as? String).orEmpty(),
            aliases = (d["aliases"] as? List<*>)?.mapNotNull { it as? String } ?: emptyList(),
            balancePaise = (d["balancePaise"] as? Number)?.toLong() ?: 0L,
            creditLimitPaise = (d["creditLimitPaise"] as? Number)?.toLong() ?: 0L,
            availableLimitPaise = (d["availableLimitPaise"] as? Number)?.toLong() ?: 0L,
            cardVariant = d["cardVariant"] as? String,
            cardNetwork = d["cardNetwork"] as? String,
            billingDay = (d["billingDay"] as? Number)?.toInt(),
            dueDay = (d["dueDay"] as? Number)?.toInt(),
            anniversaryDate = d["anniversaryDate"] as? String,
            lastVerifiedBalanceAtMs = (d["lastVerifiedBalanceAtMs"] as? Number)?.toLong(),
            archived = (d["archived"] as? Boolean) ?: false
        )
    }

    private fun DocumentSnapshot.toLedgerTransaction(): LedgerTransaction? {
        val d = getData(DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: return null
        val lat = (d["locationLat"] as? Number)?.toDouble()
        val lng = (d["locationLng"] as? Number)?.toDouble()
        val loc = if (lat != null && lng != null) {
            LocationEvidence(
                latitude = lat,
                longitude = lng,
                label = (d["locationLabel"] as? String).orEmpty(),
                accuracyMeters = (d["locationAccuracyMeters"] as? Number)?.toFloat() ?: 50f,
                capturedAtMs = (d["transactionTimeMs"] as? Number)?.toLong() ?: 0L,
                source = (d["locationSource"] as? String) ?: "MANUAL_PIN",
                confirmed = (d["locationConfirmed"] as? Boolean) ?: false
            )
        } else null
        return LedgerTransaction(
            id = id,
            userId = (d["userId"] as? String).orEmpty(),
            accountId = (d["accountId"] as? String).orEmpty(),
            direction = Direction.entries.firstOrNull { it.name == d["direction"] } ?: Direction.DR,
            kind = TransactionKind.entries.firstOrNull { it.name == d["kind"] } ?: TransactionKind.EXPENSE,
            amountPaise = (d["amountPaise"] as? Number)?.toLong() ?: 0L,
            currency = (d["currency"] as? String) ?: "INR",
            transactionTimeMs = (d["transactionTimeMs"] as? Number)?.toLong() ?: 0L,
            postedDateMs = (d["postedDateMs"] as? Number)?.toLong(),
            displayMerchant = (d["displayMerchant"] as? String) ?: "Unknown",
            rawDescription = (d["rawDescription"] as? String).orEmpty(),
            channel = (d["channel"] as? String) ?: "UNKNOWN",
            categoryId = (d["categoryId"] as? String) ?: "uncategorized",
            subcategoryId = d["subcategoryId"] as? String,
            bankCategory = d["bankCategory"] as? String,
            mccActual = d["mccActual"] as? String,
            mccInferred = d["mccInferred"] as? String,
            mccConfidence = (d["mccConfidence"] as? Number)?.toDouble(),
            tags = (d["tags"] as? List<*>)?.mapNotNull { it as? String } ?: emptyList(),
            note = d["note"] as? String,
            referenceId = d["referenceId"] as? String,
            linkedTransactionId = d["linkedTransactionId"] as? String,
            emiPlanId = d["emiPlanId"] as? String,
            status = TransactionStatus.entries.firstOrNull { it.name == d["status"] } ?: TransactionStatus.PENDING,
            sourceCount = (d["sourceCount"] as? Number)?.toInt() ?: 1,
            expectedRewardPointsScaled = (d["expectedRewardPointsScaled"] as? Number)?.toLong(),
            expectedRewardValuePaise = (d["expectedRewardValuePaise"] as? Number)?.toLong(),
            bankConfirmedPointsScaled = (d["bankConfirmedPointsScaled"] as? Number)?.toLong(),
            rewardRuleVersionId = d["rewardRuleVersionId"] as? String,
            rewardReconciliationStatus = RewardReconciliationStatus.entries.firstOrNull { it.name == d["rewardReconciliationStatus"] }
                ?: RewardReconciliationStatus.NOT_ELIGIBLE,
            rewardTraceJson = d["rewardTraceJson"] as? String,
            location = loc,
            archived = (d["archived"] as? Boolean) ?: false
        )
    }

    private fun DocumentSnapshot.toTransactionSource(): TransactionSource? {
        val d = getData(DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: return null
        return TransactionSource(
            id = id,
            userId = (d["userId"] as? String).orEmpty(),
            sourceType = SourceType.entries.firstOrNull { it.name == d["sourceType"] } ?: SourceType.MANUAL,
            externalUniqueId = (d["externalUniqueId"] as? String).orEmpty(),
            sender = (d["sender"] as? String).orEmpty(),
            receivedAtMs = (d["receivedAtMs"] as? Number)?.toLong() ?: 0L,
            rawPayload = (d["rawPayload"] as? String).orEmpty(),
            parserVersion = (d["parserVersion"] as? String) ?: "1.0.0",
            confidence = (d["confidence"] as? Number)?.toDouble() ?: 0.9,
            transactionIds = (d["transactionIds"] as? List<*>)?.mapNotNull { it as? String } ?: emptyList(),
            gmailDeepLink = d["gmailDeepLink"] as? String,
            statementPage = (d["statementPage"] as? Number)?.toInt(),
            statementRowIndex = (d["statementRowIndex"] as? Number)?.toInt(),
            attachmentName = d["attachmentName"] as? String,
            diagnosticNote = d["diagnosticNote"] as? String
        )
    }

    private fun DocumentSnapshot.toRewardRuleVersion(): RewardRuleVersion? {
        val d = getData(DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: return null
        return RewardRuleVersion(
            id = id,
            userId = (d["userId"] as? String).orEmpty(),
            cardAccountId = (d["cardAccountId"] as? String).orEmpty(),
            cardName = (d["cardName"] as? String) ?: "Card",
            versionTag = (d["versionTag"] as? String) ?: "v1",
            effectiveFromMs = (d["effectiveFromMs"] as? Number)?.toLong() ?: 1L,
            effectiveToMs = (d["effectiveToMs"] as? Number)?.toLong(),
            active = (d["active"] as? Boolean) ?: true,
            ruleJson = (d["ruleJson"] as? String) ?: "{}",
            sourceReference = (d["sourceReference"] as? String).orEmpty()
        )
    }

    private fun DocumentSnapshot.toEmiPlan(): EmiPlan? {
        val d = getData(DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: return null
        return EmiPlan(
            id = id,
            userId = (d["userId"] as? String).orEmpty(),
            accountId = (d["accountId"] as? String).orEmpty(),
            merchant = (d["merchant"] as? String) ?: "EMI",
            convertedPrincipalPaise = (d["convertedPrincipalPaise"] as? Number)?.toLong() ?: 0L,
            annualInterestRateBps = (d["annualInterestRateBps"] as? Number)?.toInt() ?: 0,
            tenureMonths = (d["tenureMonths"] as? Number)?.toInt() ?: 1,
            totalInterestPaise = (d["totalInterestPaise"] as? Number)?.toLong() ?: 0L,
            processingFeePaise = (d["processingFeePaise"] as? Number)?.toLong() ?: 0L,
            gstEstimatePaise = (d["gstEstimatePaise"] as? Number)?.toLong() ?: 0L,
            regularEmiPaise = (d["regularEmiPaise"] as? Number)?.toLong() ?: 0L,
            conversionDateMs = (d["conversionDateMs"] as? Number)?.toLong() ?: 0L,
            originalTransactionId = d["originalTransactionId"] as? String,
            referenceNumber = d["referenceNumber"] as? String,
            repaymentAlias = d["repaymentAlias"] as? String,
            paidInstallments = (d["paidInstallments"] as? Number)?.toInt() ?: 0,
            status = EmiStatus.entries.firstOrNull { it.name == d["status"] } ?: EmiStatus.ACTIVE,
            schedule = deserializeEmiSchedule(d["scheduleJson"] as? String)
        )
    }

    private fun DocumentSnapshot.toBudget(): Budget? {
        val d = getData(DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: return null
        return Budget(
            id = id,
            userId = (d["userId"] as? String).orEmpty(),
            name = (d["name"] as? String) ?: "Budget",
            categoryId = (d["categoryId"] as? String) ?: "uncategorized",
            limitPaise = (d["limitPaise"] as? Number)?.toLong() ?: 0L,
            periodType = BudgetPeriod.entries.firstOrNull { it.name == d["periodType"] } ?: BudgetPeriod.MONTHLY,
            carryoverEnabled = (d["carryoverEnabled"] as? Boolean) ?: false,
            cycleStartDay = (d["cycleStartDay"] as? Number)?.toInt() ?: 1
        )
    }

    private fun DocumentSnapshot.toSavingsGoal(): SavingsGoal? {
        val d = getData(DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: return null
        return SavingsGoal(
            id = id,
            userId = (d["userId"] as? String).orEmpty(),
            name = (d["name"] as? String) ?: "Goal",
            targetPaise = (d["targetPaise"] as? Number)?.toLong() ?: 0L,
            savedPaise = (d["savedPaise"] as? Number)?.toLong() ?: 0L,
            deadlineMs = (d["deadlineMs"] as? Number)?.toLong() ?: 0L,
            note = d["note"] as? String
        )
    }

    private fun DocumentSnapshot.toCategoryRule(): CategoryRule? {
        val d = getData(DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: return null
        return CategoryRule(
            id = id,
            userId = (d["userId"] as? String).orEmpty(),
            merchantPattern = (d["merchantPattern"] as? String).orEmpty(),
            categoryId = (d["categoryId"] as? String) ?: "uncategorized",
            subcategoryId = d["subcategoryId"] as? String,
            channelFilter = d["channelFilter"] as? String,
            priority = (d["priority"] as? Number)?.toInt() ?: 100
        )
    }

    private fun DocumentSnapshot.toStatementRecord(): StatementRecord? {
        val d = getData(DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: return null
        return StatementRecord(
            id = id,
            userId = (d["userId"] as? String).orEmpty(),
            accountId = (d["accountId"] as? String).orEmpty(),
            issuer = (d["issuer"] as? String) ?: "Bank",
            periodStartMs = (d["periodStartMs"] as? Number)?.toLong() ?: 0L,
            periodEndMs = (d["periodEndMs"] as? Number)?.toLong() ?: 0L,
            openingBalancePaise = (d["openingBalancePaise"] as? Number)?.toLong() ?: 0L,
            closingBalancePaise = (d["closingBalancePaise"] as? Number)?.toLong() ?: 0L,
            parsedRowCount = (d["parsedRowCount"] as? Number)?.toInt() ?: 0,
            verifiedRowCount = (d["verifiedRowCount"] as? Number)?.toInt() ?: 0,
            reconciliationStatus = StatementReconciliationStatus.entries.firstOrNull { it.name == d["reconciliationStatus"] }
                ?: StatementReconciliationStatus.PARTIAL,
            rewardOpeningScaled = (d["rewardOpeningScaled"] as? Number)?.toLong(),
            rewardEarnedScaled = (d["rewardEarnedScaled"] as? Number)?.toLong(),
            rewardRedeemedExpiredScaled = (d["rewardRedeemedExpiredScaled"] as? Number)?.toLong(),
            rewardClosingScaled = (d["rewardClosingScaled"] as? Number)?.toLong(),
            estimatedEarnedScaled = (d["estimatedEarnedScaled"] as? Number)?.toLong(),
            variancePointsScaled = (d["variancePointsScaled"] as? Number)?.toLong(),
            fileName = d["fileName"] as? String
        )
    }

    private fun serializeEmiSchedule(schedule: List<EmiInstallment>): String {
        val arr = JSONArray()
        schedule.forEach { row ->
            arr.put(
                JSONObject().apply {
                    put("serialNo", row.serialNo)
                    put("dueDateMs", row.dueDateMs)
                    put("emiPaise", row.emiPaise)
                    put("principalPaise", row.principalPaise)
                    put("interestPaise", row.interestPaise)
                    put("posted", row.posted)
                }
            )
        }
        return arr.toString()
    }

    private fun deserializeEmiSchedule(json: String?): List<EmiInstallment> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                EmiInstallment(
                    serialNo = o.optInt("serialNo", i + 1),
                    dueDateMs = o.optLong("dueDateMs", 0L),
                    emiPaise = o.optLong("emiPaise", 0L),
                    principalPaise = o.optLong("principalPaise", 0L),
                    interestPaise = o.optLong("interestPaise", 0L),
                    posted = o.optBoolean("posted", false)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
