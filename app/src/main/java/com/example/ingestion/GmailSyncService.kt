package com.example.ingestion

import android.app.PendingIntent
import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.local.FinOsDatabase
import com.example.data.local.PendingIngestionFailureEntity
import com.example.data.local.SyncDiagnosticEntity
import com.example.data.remote.FinOsFirestoreRepository
import com.example.domain.engine.CategorizationEngine
import com.example.domain.engine.DeduplicationEngine
import com.example.domain.engine.RewardRuleEngine
import com.example.domain.model.AccountType
import com.example.domain.model.LocationEvidence
import com.example.domain.model.ParsedEvent
import com.example.domain.model.StagingAction
import com.example.domain.parser.EmailMimeParser
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.math.abs

private const val TAG = "FinOsGmailSync"
private const val GMAIL_READONLY_SCOPE = "https://www.googleapis.com/auth/gmail.readonly"
private const val GMAIL_BASE_URL = "https://gmail.googleapis.com/gmail/v1/users/me"
private const val WORK_NAME_GMAIL_POLL = "finos_gmail_periodic_sync"
private const val WORK_NAME_GMAIL_IMMEDIATE = "finos_gmail_immediate_sync"

private const val KEY_TRIGGER_REASON = "trigger_reason"
private const val KEY_TRIGGER_AT_MS = "trigger_at_ms"
private const val KEY_LOC_PRESENT = "loc_present"
private const val KEY_LOC_LAT = "loc_lat"
private const val KEY_LOC_LNG = "loc_lng"
private const val KEY_LOC_ACCURACY = "loc_accuracy"
private const val KEY_LOC_TIME_MS = "loc_time_ms"
private const val KEY_LOC_LABEL = "loc_label"
private const val KEY_LOC_SOURCE = "loc_source"

private const val MAX_TRIGGER_GPS_AGE_MS = 2L * 60L * 1000L
private const val LIVE_TX_LOCATION_MATCH_WINDOW_MS = 10L * 60L * 1000L
private const val LIVE_EMAIL_RECEIPT_MATCH_WINDOW_MS = 5L * 60L * 1000L

sealed interface GmailAuthStatus {
    data class Authorized(val accessToken: String) : GmailAuthStatus
    data class NeedsConsent(val pendingIntent: PendingIntent) : GmailAuthStatus
    data class Error(val message: String) : GmailAuthStatus
}

data class GmailSyncSummary(
    val fetchedMessages: Int,
    val parsedEvents: List<ParsedEvent>,
    val pdfAttachments: List<Pair<String, ByteArray>>,
    val warnings: List<String>,
    val errorMessage: String? = null
)

/**
 * On-device read-only Gmail REST API v1 ingestion service (PRD §4.2).
 * - Uses strict `gmail.readonly` scope via Play Services Identity AuthorizationClient.
 * - Paginates financial issuer queries cleanly with OkHttp.
 * - Recursively parses multipart MIME trees and decodes Base64URL with non-blocking size diagnostics.
 * - Never fabricates emails or accesses non-financial personal mail.
 */
object GmailSyncService {

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private const val FINANCIAL_GMAIL_QUERY =
        "(from:bobcard.in OR from:kotak.bank.in OR from:kotak.com OR from:icicibank.com OR from:bankofbaroda.co.in OR from:bankofbaroda.com) newer_than:90d"

    suspend fun requestGmailAuthorization(context: Context): GmailAuthStatus {
        return try {
            val request = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope(GMAIL_READONLY_SCOPE)))
                .build()
            val result = Identity.getAuthorizationClient(context).authorize(request).await()
            val pending = result.pendingIntent
            val token = result.accessToken
            when {
                result.hasResolution() && pending != null -> GmailAuthStatus.NeedsConsent(pending)
                !token.isNullOrBlank() -> GmailAuthStatus.Authorized(token)
                else -> GmailAuthStatus.Error("Gmail read-only authorization did not return an access token.")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Gmail OAuth authorization failed", e)
            GmailAuthStatus.Error(e.localizedMessage ?: "Gmail authorization unavailable on this device.")
        }
    }

    suspend fun fetchFinancialMessages(
        accessToken: String,
        userId: String,
        maxMessages: Int = 50
    ): GmailSyncSummary = withContext(Dispatchers.IO) {
        val parsed = mutableListOf<ParsedEvent>()
        val pdfAttachments = mutableListOf<Pair<String, ByteArray>>()
        val warnings = mutableListOf<String>()
        var fetchedCount = 0

        try {
            val encodedQuery = URLEncoder.encode(FINANCIAL_GMAIL_QUERY, "UTF-8")
            var nextPageToken: String? = null
            val messageIds = mutableListOf<String>()

            do {
                val pageParam = if (!nextPageToken.isNullOrBlank()) "&pageToken=$nextPageToken" else ""
                val listUrl = "$GMAIL_BASE_URL/messages?q=$encodedQuery&maxResults=25$pageParam"
                val listJson = executeGetJson(listUrl, accessToken)
                val msgs = listJson.optJSONArray("messages") ?: JSONArray()
                for (i in 0 until msgs.length()) {
                    if (messageIds.size >= maxMessages) break
                    val id = msgs.optJSONObject(i)?.optString("id").orEmpty()
                    if (id.isNotBlank()) messageIds.add(id)
                }
                nextPageToken = listJson.optString("nextPageToken").takeIf { it.isNotBlank() }
            } while (nextPageToken != null && messageIds.size < maxMessages)

            for (msgId in messageIds) {
                try {
                    val detailUrl = "$GMAIL_BASE_URL/messages/$msgId?format=full"
                    val msgObj = executeGetJson(detailUrl, accessToken)
                    fetchedCount++

                    val threadId = msgObj.optString("threadId").takeIf { it.isNotBlank() }
                    val internalDateMs = msgObj.optString("internalDate").toLongOrNull() ?: System.currentTimeMillis()
                    val payload = msgObj.optJSONObject("payload") ?: continue

                    val headers = extractHeaders(payload.optJSONArray("headers"))
                    val sender = headers["from"].orEmpty()
                    val subject = headers["subject"].orEmpty()

                    val bodyExtraction = extractBestBody(payload)
                    bodyExtraction.warning?.let { warnings.add("Msg $msgId: $it") }

                    if (bodyExtraction.text.isNotBlank()) {
                        EmailMimeParser.parseEmail(
                            messageId = msgId,
                            threadId = threadId,
                            sender = sender,
                            subject = subject,
                            rawBody = bodyExtraction.text,
                            receivedAtMs = internalDateMs,
                            userId = userId,
                            diagnosticWarning = bodyExtraction.warning
                        )?.let { parsed.add(it) }
                    }

                    // Locate PDF statement attachments (binary integrity checked!)
                    val pdfRefs = findPdfAttachments(payload)
                    for ((fileName, attachmentId) in pdfRefs) {
                        val attUrl = "$GMAIL_BASE_URL/messages/$msgId/attachments/$attachmentId"
                        val attJson = executeGetJson(attUrl, accessToken)
                        val rawData = attJson.optString("data")
                        val reportedSize = attJson.optInt("size", -1)
                        if (rawData.isNotBlank()) {
                            val decoded = EmailMimeParser.decodeBase64Url(rawData, reportedSize)
                            if (reportedSize > 0 && decoded.bytes.size != reportedSize) {
                                warnings.add("PDF attachment '$fileName' failed byte size integrity check ($reportedSize vs ${decoded.bytes.size}).")
                            } else {
                                pdfAttachments.add(fileName to decoded.bytes)
                            }
                        }
                    }
                } catch (e: Exception) {
                    warnings.add("Failed message $msgId: ${e.javaClass.simpleName}")
                }
            }

            GmailSyncSummary(
                fetchedMessages = fetchedCount,
                parsedEvents = parsed.sortedBy { it.transactionTimeMs },
                pdfAttachments = pdfAttachments,
                warnings = warnings
            )
        } catch (e: Exception) {
            Log.e(TAG, "Gmail sync network error", e)
            GmailSyncSummary(
                fetchedMessages = fetchedCount,
                parsedEvents = parsed,
                pdfAttachments = pdfAttachments,
                warnings = warnings,
                errorMessage = e.localizedMessage ?: "Unable to fetch financial messages from Gmail."
            )
        }
    }

    fun schedulePeriodicSync(context: Context, enabled: Boolean) {
        val wm = WorkManager.getInstance(context.applicationContext)
        if (!enabled) {
            wm.cancelUniqueWork(WORK_NAME_GMAIL_POLL)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val work = PeriodicWorkRequestBuilder<GmailSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        wm.enqueueUniquePeriodicWork(WORK_NAME_GMAIL_POLL, ExistingPeriodicWorkPolicy.KEEP, work)
    }

    /**
     * Triggers an immediate, expedited on-device Gmail refresh whenever a payment email,
     * SMS, or bank/UPI app notification arrives. Carries the freshly captured live GPS pin
     * (if user opted in) so corroborating Gmail alerts receive accurate location tags without
     * ever retro-tagging old historical emails.
     */
    fun enqueueImmediateSync(
        context: Context,
        triggerReason: String,
        capturedLocation: LocationEvidence? = null
    ) {
        val dataBuilder = Data.Builder()
            .putString(KEY_TRIGGER_REASON, triggerReason)
            .putLong(KEY_TRIGGER_AT_MS, System.currentTimeMillis())

        if (capturedLocation != null) {
            dataBuilder
                .putBoolean(KEY_LOC_PRESENT, true)
                .putDouble(KEY_LOC_LAT, capturedLocation.latitude)
                .putDouble(KEY_LOC_LNG, capturedLocation.longitude)
                .putFloat(KEY_LOC_ACCURACY, capturedLocation.accuracyMeters)
                .putLong(KEY_LOC_TIME_MS, capturedLocation.capturedAtMs)
                .putString(KEY_LOC_LABEL, capturedLocation.label)
                .putString(KEY_LOC_SOURCE, capturedLocation.source)
        }

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val req = OneTimeWorkRequestBuilder<GmailSyncWorker>()
            .setConstraints(constraints)
            .setInputData(dataBuilder.build())
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()

        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            WORK_NAME_GMAIL_IMMEDIATE,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            req
        )
    }

    /**
     * Anti-stale location attachment rule for event-triggered Gmail syncs (PRD §12.4):
     * Attaches the trigger's fresh GPS fix ONLY when:
     * 1. The transaction does not already have a location pin.
     * 2. The captured GPS fix itself is strictly <= 2 minutes from the payment notification trigger.
     * 3. Either the transaction timestamp is within ±10 min of the GPS fix, OR the newly fetched
     *    Gmail alert email was received within ±5 min of the trigger (handling date-only alerts like BOBCARD).
     * Never retro-tags older historical emails!
     */
    fun shouldAttachTriggerLocation(
        transactionTimeMs: Long,
        latestSourceReceivedAtMs: Long?,
        existingLocation: LocationEvidence?,
        triggerAtMs: Long,
        capturedLocation: LocationEvidence?
    ): Boolean {
        if (capturedLocation == null || existingLocation != null) return false
        val gpsAgeAtTrigger = abs(triggerAtMs - capturedLocation.capturedAtMs)
        if (gpsAgeAtTrigger > MAX_TRIGGER_GPS_AGE_MS) return false

        val txTimeClose = abs(transactionTimeMs - capturedLocation.capturedAtMs) <= LIVE_TX_LOCATION_MATCH_WINDOW_MS
        val emailReceiptClose = latestSourceReceivedAtMs != null &&
            abs(latestSourceReceivedAtMs - triggerAtMs) <= LIVE_EMAIL_RECEIPT_MATCH_WINDOW_MS
        return txTimeClose || emailReceiptClose
    }

    private fun executeGetJson(url: String, accessToken: String): JSONObject {
        val req = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $accessToken")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Gmail API HTTP ${resp.code}")
            }
            return JSONObject(bodyStr)
        }
    }

    private fun extractHeaders(arr: JSONArray?): Map<String, String> {
        if (arr == null) return emptyMap()
        val map = mutableMapOf<String, String>()
        for (i in 0 until arr.length()) {
            val h = arr.optJSONObject(i) ?: continue
            val name = h.optString("name").lowercase()
            val value = h.optString("value")
            if (name.isNotBlank()) map[name] = value
        }
        return map
    }

    private data class BodyResult(val text: String, val warning: String?)

    private fun extractBestBody(part: JSONObject): BodyResult {
        var plainText: String? = null
        var htmlText: String? = null
        var warning: String? = null

        fun walk(node: JSONObject) {
            val mimeType = node.optString("mimeType").lowercase()
            val body = node.optJSONObject("body")
            val data = body?.optString("data").orEmpty()
            val size = body?.optInt("size", -1)?.takeIf { it > 0 }
            if (data.isNotBlank() && (mimeType == "text/plain" || mimeType == "text/html")) {
                val decoded = EmailMimeParser.decodeBase64Url(data, size)
                if (decoded.sizeMismatchWarning != null) warning = decoded.sizeMismatchWarning
                if (mimeType == "text/plain" && plainText == null) plainText = decoded.text
                if (mimeType == "text/html" && htmlText == null) htmlText = decoded.text
            }
            val parts = node.optJSONArray("parts") ?: return
            for (i in 0 until parts.length()) {
                parts.optJSONObject(i)?.let { walk(it) }
            }
        }

        walk(part)
        val chosen = when {
            !plainText.isNullOrBlank() -> plainText!!
            !htmlText.isNullOrBlank() -> EmailMimeParser.stripHtmlToPlainText(htmlText!!)
            else -> ""
        }
        return BodyResult(chosen, warning)
    }

    private fun findPdfAttachments(part: JSONObject): List<Pair<String, String>> {
        val list = mutableListOf<Pair<String, String>>()
        fun walk(node: JSONObject) {
            val filename = node.optString("filename")
            val mimeType = node.optString("mimeType").lowercase()
            val attId = node.optJSONObject("body")?.optString("attachmentId").orEmpty()
            if (attId.isNotBlank() && (filename.endsWith(".pdf", true) || mimeType == "application/pdf")) {
                list.add(filename.ifBlank { "statement.pdf" } to attId)
            }
            val parts = node.optJSONArray("parts") ?: return
            for (i in 0 until parts.length()) {
                parts.optJSONObject(i)?.let { walk(it) }
            }
        }
        walk(part)
        return list
    }
}

/**
 * Background WorkManager worker handling both:
 * - Immediate expedited payment-triggered Gmail syncs (SMS / Gmail / bank notification alerts + fresh GPS)
 * - Periodic 15-minute background Gmail reconciliation polls
 */
class GmailSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val uid = Firebase.auth.currentUser?.uid ?: return Result.success()
        val authStatus = GmailSyncService.requestGmailAuthorization(applicationContext)
        if (authStatus !is GmailAuthStatus.Authorized) {
            return Result.success()
        }

        val triggerReason = inputData.getString(KEY_TRIGGER_REASON)
        val triggerAtMs = inputData.getLong(KEY_TRIGGER_AT_MS, System.currentTimeMillis())
        val triggerLocation = extractTriggerLocation()

        val maxMessages = if (triggerReason != null) 15 else 50
        val summary = GmailSyncService.fetchFinancialMessages(
            accessToken = authStatus.accessToken,
            userId = uid,
            maxMessages = maxMessages
        )
        val localDao = FinOsDatabase.getInstance(applicationContext).finOsDao()
        if (summary.errorMessage != null) {
            localDao.upsertFailure(
                PendingIngestionFailureEntity(
                    externalUniqueId = "gmail_poll_${System.currentTimeMillis()}",
                    sourceType = "GMAIL",
                    sender = if (triggerReason != null) "Gmail Instant Sync ($triggerReason)" else "Gmail Periodic Sync",
                    safeErrorCode = summary.errorMessage.take(80),
                    retryCount = runAttemptCount + 1,
                    lastAttemptMs = System.currentTimeMillis()
                )
            )
            return Result.retry()
        }

        val repo = FinOsFirestoreRepository(applicationContext)
        val existingTx = repo.observeTransactions(uid).first()
        val existingSources = repo.observeSources(uid).first()
        val existingAccounts = repo.observeAccounts(uid).first()
        val rules = repo.observeCategoryRules(uid).first()
        val rewardRules = repo.observeRewardRules(uid).first()

        val batch = DeduplicationEngine.evaluateBatch(
            userId = uid,
            incomingEvents = summary.parsedEvents,
            existingTransactions = existingTx,
            existingSources = existingSources,
            existingAccounts = existingAccounts,
            categorizationEngine = CategorizationEngine(rules)
        )

        val accountsMap = (existingAccounts + batch.discoveredAccounts).associateBy { it.id }
        batch.discoveredAccounts.forEach { acc ->
            if (existingAccounts.none { it.id == acc.id }) repo.saveAccount(acc)
        }

        // Persist any parsed BOBCARD Pre-EMI conversion schedules (B4)
        summary.parsedEvents.mapNotNull { it.emiPlanParsed }.forEach { emi ->
            repo.saveEmiPlan(emi.copy(userId = uid))
        }

        var txSaved = 0
        var srcSaved = 0
        var gpsPinnedCount = 0
        val capUsage = mutableMapOf<String, Long>()

        batch.stagingItems.forEach { item ->
            item.sources.forEach { src ->
                repo.saveSource(src)
                srcSaved++
            }
            if (item.action != StagingAction.EXCLUDE) {
                var tx = item.proposedTransaction
                val latestSourceReceivedAtMs = item.sources.maxOfOrNull { it.receivedAtMs }

                if (GmailSyncService.shouldAttachTriggerLocation(
                        transactionTimeMs = tx.transactionTimeMs,
                        latestSourceReceivedAtMs = latestSourceReceivedAtMs,
                        existingLocation = tx.location,
                        triggerAtMs = triggerAtMs,
                        capturedLocation = triggerLocation
                    )
                ) {
                    tx = tx.copy(location = triggerLocation)
                    gpsPinnedCount++
                }

                val acc = accountsMap[tx.accountId]
                if (acc?.accountType == AccountType.CREDIT_CARD) {
                    val rule = RewardRuleEngine.resolveEffectiveRule(rewardRules, acc.id, tx.transactionTimeMs)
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
                txSaved++
            }
        }

        val triggerPrefix = if (triggerReason != null) "Instant sync ($triggerReason)" else "Periodic sync"
        val gpsSuffix = if (gpsPinnedCount > 0) " • GPS tagged $gpsPinnedCount live tx." else "."
        localDao.upsertSyncDiagnostic(
            SyncDiagnosticEntity(
                sourceKey = "GMAIL",
                lastSyncAtMs = System.currentTimeMillis(),
                acceptedSourceCount = srcSaved,
                uniqueTxCount = txSaved,
                pendingFailureCount = summary.warnings.size,
                lastStatus = "OK",
                safeDiagnosticMessage = "$triggerPrefix scanned ${summary.fetchedMessages} emails -> $srcSaved sources, $txSaved ledger records$gpsSuffix"
            )
        )
        return Result.success()
    }

    private fun extractTriggerLocation(): LocationEvidence? {
        if (!inputData.getBoolean(KEY_LOC_PRESENT, false)) return null
        val lat = inputData.getDouble(KEY_LOC_LAT, Double.NaN)
        val lng = inputData.getDouble(KEY_LOC_LNG, Double.NaN)
        val capturedAtMs = inputData.getLong(KEY_LOC_TIME_MS, 0L)
        if (lat.isNaN() || lng.isNaN() || capturedAtMs <= 0L) return null
        return LocationEvidence(
            latitude = lat,
            longitude = lng,
            label = inputData.getString(KEY_LOC_LABEL).orEmpty().ifBlank { "Captured near payment alert" },
            accuracyMeters = inputData.getFloat(KEY_LOC_ACCURACY, 0f),
            capturedAtMs = capturedAtMs,
            source = inputData.getString(KEY_LOC_SOURCE).orEmpty().ifBlank { "LIVE_ALERT_GPS" },
            confirmed = false
        )
    }
}
