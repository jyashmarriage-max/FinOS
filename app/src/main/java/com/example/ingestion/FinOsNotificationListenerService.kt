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
 * Real-time Financial Notification Listener (PRD §4.1, §4.2 & §12.4):
 * 1. Captures instant payment/banking notifications from allowlisted bank & UPI apps.
 * 2. Detects incoming payment email notifications from Gmail (`com.google.android.gm`) or SMS apps
 *    referencing Kotak, BOB, BOBCARD, ICICI, or payment keywords, immediately captures fresh GPS
 *    (if opted-in & permitted), and triggers an expedited on-device Gmail sync right away!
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

    private val mailAndMessagingTriggerPackages = setOf(
        "com.google.android.gm", // Gmail
        "com.microsoft.office.outlook", // Outlook
        "com.google.android.apps.messaging", // Google Messages
        "com.samsung.android.messaging" // Samsung Messages
    )

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        val isFinancialApp = pkg in allowedFinancialPackages
        val isMailOrMsgTrigger = pkg in mailAndMessagingTriggerPackages
        if (!isFinancialApp && !isMailOrMsgTrigger) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence("android.title")?.toString().orEmpty()
        val text = extras.getCharSequence("android.bigText")?.toString()
            ?: extras.getCharSequence("android.text")?.toString().orEmpty()
        val subText = extras.getCharSequence("android.subText")?.toString().orEmpty()
        val combined = "$title $text $subText".trim()
        if (combined.isBlank()) return

        // Exclude OTP notifications completely
        if (SmsParser.isActualOtpMessage(combined)) return

        val uid = Firebase.auth.currentUser?.uid ?: return
        val appContext = applicationContext

        // Case 1: Gmail / Mail / Messaging payment notification -> immediately capture fresh GPS & trigger Gmail sync!
        if (isMailOrMsgTrigger) {
            if (!isPaymentNotificationText(combined)) return
            scope.launch {
                try {
                    val repo = FinOsFirestoreRepository(appContext)
                    val profile = repo.observeProfile(uid).first()
                    val freshLoc = if (profile?.locationCaptureEnabled == true) {
                        LocationCaptureHelper.captureFreshLocationIfPermitted(appContext)
                    } else null

                    GmailSyncService.enqueueImmediateSync(
                        context = appContext,
                        triggerReason = "NOTIF_${pkg.substringAfterLast('.').uppercase()}",
                        capturedLocation = freshLoc
                    )

                    FinOsDatabase.getInstance(appContext).finOsDao().upsertSyncDiagnostic(
                        SyncDiagnosticEntity(
                            sourceKey = "NOTIFICATIONS",
                            lastSyncAtMs = System.currentTimeMillis(),
                            acceptedSourceCount = 1,
                            uniqueTxCount = 0,
                            pendingFailureCount = 0,
                            lastStatus = "TRIGGERED_GMAIL_SYNC",
                            safeDiagnosticMessage = "Payment alert from $pkg triggered instant Gmail sync" +
                                if (freshLoc != null) " + fresh GPS pin." else "."
                        )
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "Instant Gmail trigger from $pkg failed safely: ${e.message}")
                }
            }
            return
        }

        // Case 2: Direct bank/UPI app notification -> parse alert + capture fresh GPS + also trigger Gmail sync!
        val parsed = SmsParser.parse(
            sender = pkg,
            body = combined,
            receivedAtMs = sbn.postTime,
            smsId = "notif_${pkg}_${sbn.postTime}_${SmsParser.sha256(combined).take(12)}"
        )?.copy(sourceType = SourceType.NOTIFICATION) ?: return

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

                // Trigger immediate Gmail sync so corroborating card/bank email links with same fresh GPS!
                GmailSyncService.enqueueImmediateSync(
                    context = appContext,
                    triggerReason = "BANK_APP_NOTIF",
                    capturedLocation = freshLoc
                )

                FinOsDatabase.getInstance(appContext).finOsDao().upsertSyncDiagnostic(
                    SyncDiagnosticEntity(
                        sourceKey = "NOTIFICATIONS",
                        lastSyncAtMs = System.currentTimeMillis(),
                        acceptedSourceCount = batch.stagingItems.size,
                        uniqueTxCount = txSaved,
                        pendingFailureCount = 0,
                        lastStatus = "OK",
                        safeDiagnosticMessage = "Captured alert from $pkg & triggered instant Gmail sync."
                    )
                )
            } catch (e: Exception) {
                Log.w(TAG, "Notification ingestion failed safely: ${e.message}")
            }
        }
    }

    companion object {
        private val paymentNotificationRegex = Regex(
            """(?i)\b(kotak|bobcard|bank\s+of\s+baroda|icici|debited|credited|spent|payment\s+received|transaction\s+alert|credit\s+card|emi|statement|upi)\b"""
        )

        fun isPaymentNotificationText(text: String): Boolean {
            if (text.isBlank()) return false
            if (SmsParser.isActualOtpMessage(text)) return false
            return paymentNotificationRegex.containsMatchIn(text)
        }

        fun isEnabled(context: Context): Boolean {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
            val expected = ComponentName(context, FinOsNotificationListenerService::class.java).flattenToString()
            return flat.contains(expected)
        }
    }
}
