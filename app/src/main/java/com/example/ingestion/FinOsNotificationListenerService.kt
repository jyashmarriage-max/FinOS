package com.example.ingestion

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.data.local.FinOsDatabase
import com.example.data.local.SyncDiagnosticEntity
import com.example.data.remote.FinOsFirestoreRepository
import com.example.domain.engine.CategorizationEngine
import com.example.domain.engine.DeduplicationEngine
import com.example.domain.model.SourceType
import com.example.domain.model.StagingAction
import com.example.domain.parser.SmsParser
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val TAG = "FinOsNotifListener"

/**
 * Optional supplemental NotificationListenerService capturing real-time UPI/bank/card alerts
 * from allowlisted financial packages while preventing duplicate settled records.
 */
class FinOsNotificationListenerService : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val allowedFinancialPackages = setOf(
        "com.msf.kbank.mobile", // Kotak
        "com.kotak.bank",
        "com.csam.icici.bank.imobile", // ICICI iMobile
        "com.bankofbaroda.mconnect", // BOB World
        "com.bobcard.app", // BOBCARD
        "com.google.android.apps.nbu.paisa.user", // Google Pay
        "com.phonepe.app", // PhonePe
        "net.one97.paytm", // Paytm
        "in.org.npci.upiapp", // BHIM
        "com.dreamplug.androidapp" // CRED
    )

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        if (pkg !in allowedFinancialPackages) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence("android.title")?.toString().orEmpty()
        val text = extras.getCharSequence("android.bigText")?.toString()
            ?: extras.getCharSequence("android.text")?.toString().orEmpty()
        val combined = "$title $text".trim()
        if (combined.isBlank()) return

        val parsed = SmsParser.parse(
            sender = pkg,
            body = combined,
            receivedAtMs = sbn.postTime,
            smsId = "notif_${pkg}_${sbn.postTime}_${SmsParser.sha256(combined).take(12)}"
        )?.copy(sourceType = SourceType.NOTIFICATION) ?: return

        val uid = Firebase.auth.currentUser?.uid ?: return
        val appContext = applicationContext

        scope.launch {
            try {
                val repo = FinOsFirestoreRepository(appContext)
                val existingTx = repo.observeTransactions(uid).first()
                val existingSources = repo.observeSources(uid).first()
                val existingAccounts = repo.observeAccounts(uid).first()
                val rules = repo.observeCategoryRules(uid).first()
                val profile = repo.observeProfile(uid).first()

                val freshLoc = if (profile?.locationCaptureEnabled == true) {
                    LocationCaptureHelper.captureFreshLocationIfPermitted(appContext)
                } else null

                val batch = DeduplicationEngine.evaluateBatch(
                    userId = uid,
                    incomingEvents = listOf(parsed),
                    existingTransactions = existingTx,
                    existingSources = existingSources,
                    existingAccounts = existingAccounts,
                    categorizationEngine = CategorizationEngine(rules)
                )

                var txSaved = 0
                batch.discoveredAccounts.forEach { acc ->
                    if (existingAccounts.none { it.id == acc.id }) repo.saveAccount(acc)
                }
                batch.stagingItems.forEach { item ->
                    item.sources.forEach { repo.saveSource(it) }
                    if (item.action != StagingAction.EXCLUDE) {
                        val tx = if (freshLoc != null && item.proposedTransaction.location == null) {
                            item.proposedTransaction.copy(location = freshLoc)
                        } else item.proposedTransaction
                        repo.saveTransaction(tx)
                        txSaved++
                    }
                }

                FinOsDatabase.getInstance(appContext).finOsDao().upsertSyncDiagnostic(
                    SyncDiagnosticEntity(
                        sourceKey = "NOTIFICATIONS",
                        lastSyncAtMs = System.currentTimeMillis(),
                        acceptedSourceCount = batch.stagingItems.size,
                        uniqueTxCount = txSaved,
                        pendingFailureCount = 0,
                        lastStatus = "OK",
                        safeDiagnosticMessage = "Captured supplemental notification from $pkg."
                    )
                )
            } catch (e: Exception) {
                Log.w(TAG, "Notification ingestion failed safely: ${e.message}")
            }
        }
    }

    companion object {
        fun isEnabled(context: Context): Boolean {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
            val expected = ComponentName(context, FinOsNotificationListenerService::class.java).flattenToString()
            return flat.contains(expected)
        }
    }
}
