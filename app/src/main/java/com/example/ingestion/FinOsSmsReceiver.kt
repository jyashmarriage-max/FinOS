package com.example.ingestion

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.provider.Telephony
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.data.local.FinOsDatabase
import com.example.data.local.PendingIngestionFailureEntity
import com.example.data.local.SyncDiagnosticEntity
import com.example.data.remote.FinOsFirestoreRepository
import com.example.domain.engine.CategorizationEngine
import com.example.domain.engine.DeduplicationEngine
import com.example.domain.model.LocationEvidence
import com.example.domain.model.ParsedEvent
import com.example.domain.model.StagingAction
import com.example.domain.parser.SmsParser
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "FinOsSmsIngestion"
private const val MAX_FRESH_LOCATION_AGE_MS = 2L * 60L * 1000L // Strictly <= 2 minutes per PRD §12.4

/**
 * Real-time SMS BroadcastReceiver for Indian banking & credit-card alerts (Kotak, BOB, ICICI, BOBCARD).
 * Respects strict OTP exclusion, loss-averse deduplication, and opt-in fresh GPS tagging.
 */
class FinOsSmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        scope.launch {
            try {
                // Reassemble multi-part SMS from the same originating sender
                val grouped = messages.groupBy { it.displayOriginatingAddress ?: "UNKNOWN" }
                val parsedEvents = mutableListOf<ParsedEvent>()
                for ((sender, parts) in grouped) {
                    val fullBody = parts.joinToString("") { it.messageBody.orEmpty() }
                    val ts = parts.firstOrNull()?.timestampMillis ?: System.currentTimeMillis()
                    SmsParser.parse(sender = sender, body = fullBody, receivedAtMs = ts)?.let {
                        parsedEvents.add(it)
                    }
                }
                if (parsedEvents.isEmpty()) return@launch

                val uid = Firebase.auth.currentUser?.uid ?: return@launch
                val repo = FinOsFirestoreRepository(appContext)
                val localDao = FinOsDatabase.getInstance(appContext).finOsDao()

                val profile = repo.observeProfile(uid).first()
                val existingTx = repo.observeTransactions(uid).first()
                val existingSources = repo.observeSources(uid).first()
                val existingAccounts = repo.observeAccounts(uid).first()
                val rules = repo.observeCategoryRules(uid).first()

                val freshLocation = if (profile?.locationCaptureEnabled == true) {
                    LocationCaptureHelper.captureFreshLocationIfPermitted(appContext)
                } else null

                val batch = DeduplicationEngine.evaluateBatch(
                    userId = uid,
                    incomingEvents = parsedEvents,
                    existingTransactions = existingTx,
                    existingSources = existingSources,
                    existingAccounts = existingAccounts,
                    categorizationEngine = CategorizationEngine(rules)
                )

                var savedTxCount = 0
                var savedSourceCount = 0
                batch.discoveredAccounts.forEach { acc ->
                    if (existingAccounts.none { it.id == acc.id }) {
                        repo.saveAccount(acc)
                    }
                }

                for (item in batch.stagingItems) {
                    item.sources.forEach { src ->
                        repo.saveSource(src)
                        savedSourceCount++
                    }
                    if (item.action != StagingAction.EXCLUDE) {
                        val txToSave = if (freshLocation != null && item.proposedTransaction.location == null) {
                            item.proposedTransaction.copy(location = freshLocation)
                        } else item.proposedTransaction
                        repo.saveTransaction(txToSave)
                        savedTxCount++
                    }
                }

                localDao.upsertSyncDiagnostic(
                    SyncDiagnosticEntity(
                        sourceKey = "SMS",
                        lastSyncAtMs = System.currentTimeMillis(),
                        acceptedSourceCount = savedSourceCount,
                        uniqueTxCount = savedTxCount,
                        pendingFailureCount = 0,
                        lastStatus = "OK",
                        safeDiagnosticMessage = "Live SMS processed: $savedSourceCount sources -> $savedTxCount ledger records."
                    )
                )

                // Immediately refresh Gmail so corroborating email alerts (e.g., exact Kotak CC timestamps or BOBCARD details)
                // merge 1:1 right away with the same fresh location context!
                GmailSyncService.enqueueImmediateSync(
                    context = appContext,
                    triggerReason = "LIVE_SMS",
                    capturedLocation = freshLocation
                )
            } catch (e: Exception) {
                Log.e(TAG, "Error ingesting live SMS", e)
                try {
                    FinOsDatabase.getInstance(appContext).finOsDao().upsertFailure(
                        PendingIngestionFailureEntity(
                            externalUniqueId = "live_sms_${System.currentTimeMillis()}",
                            sourceType = "SMS",
                            sender = "Live SMS Receiver",
                            safeErrorCode = e.javaClass.simpleName,
                            retryCount = 1,
                            lastAttemptMs = System.currentTimeMillis()
                        )
                    )
                } catch (_: Exception) {
                    // ignore secondary logging failure
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}

/**
 * Permission-gated historical SMS inbox scanner for onboarding and manual Sync Center refreshes.
 */
object SmsInboxScanner {
    fun hasReadSmsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    fun scanInbox(context: Context, maxMessages: Int = 1500): List<ParsedEvent> {
        if (!hasReadSmsPermission(context)) return emptyList()
        val events = mutableListOf<ParsedEvent>()
        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE
        )
        try {
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                projection,
                null,
                null,
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(Telephony.Sms._ID)
                val addrCol = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val bodyCol = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val dateCol = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)
                var count = 0
                while (cursor.moveToNext() && count < maxMessages) {
                    count++
                    val smsId = "sms_inbox_${cursor.getLong(idCol)}"
                    val sender = cursor.getString(addrCol).orEmpty()
                    val body = cursor.getString(bodyCol).orEmpty()
                    val dateMs = cursor.getLong(dateCol)
                    SmsParser.parse(sender = sender, body = body, receivedAtMs = dateMs, smsId = smsId)?.let {
                        events.add(it)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed scanning SMS inbox", e)
        }
        return events.sortedBy { it.transactionTimeMs }
    }
}

/**
 * Conservative opt-in location capture helper (PRD §12.4).
 * Never attaches stale coordinates (> 2 minutes old) and never runs unless owner explicitly opts in.
 */
object LocationCaptureHelper {
    fun hasLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun hasBackgroundLocationPermission(context: Context): Boolean {
        if (!hasLocationPermission(context)) return false
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun captureFreshLocationIfPermitted(context: Context): LocationEvidence? {
        if (!hasLocationPermission(context)) return null
        return try {
            val client = LocationServices.getFusedLocationProviderClient(context)
            val now = System.currentTimeMillis()
            // 1. Check cached lastLocation first ONLY if strictly fresh (<= 2 min)
            var loc: Location? = withTimeoutOrNull(1500L) {
                client.lastLocation.await()
            }?.takeIf {
                val age = now - it.time
                age in 0L..MAX_FRESH_LOCATION_AGE_MS
            }

            // 2. If lastLocation was missing or stale (> 2 min), actively acquire a fresh current fix!
            if (loc == null) {
                val cts = CancellationTokenSource()
                try {
                    loc = withTimeoutOrNull(4500L) {
                        client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, cts.token).await()
                    }
                } finally {
                    cts.cancel()
                }
            }

            if (loc == null) return null
            val ageMs = System.currentTimeMillis() - loc.time
            if (ageMs < 0L || ageMs > MAX_FRESH_LOCATION_AGE_MS) {
                return null // Strictly reject stale locations even after active fix attempt
            }
            LocationEvidence(
                latitude = loc.latitude,
                longitude = loc.longitude,
                label = "Captured near alert (${String.format(Locale.ENGLISH, "%.4f", loc.latitude)}, ${String.format(Locale.ENGLISH, "%.4f", loc.longitude)})",
                accuracyMeters = loc.accuracy,
                capturedAtMs = loc.time,
                source = "LIVE_ALERT_GPS",
                confirmed = false
            )
        } catch (e: Exception) {
            Log.w(TAG, "Location capture skipped: ${e.message}")
            null
        }
    }
}
