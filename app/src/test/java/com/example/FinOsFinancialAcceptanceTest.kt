package com.example

import com.example.ai.FinOsAiService
import com.example.domain.engine.CategorizationEngine
import com.example.domain.engine.DeduplicationEngine
import com.example.domain.engine.EmiAccountingEngine
import com.example.domain.engine.RewardRuleEngine
import com.example.domain.model.AccountType
import com.example.domain.model.Direction
import com.example.domain.model.FinancialAccount
import com.example.domain.model.LedgerTransaction
import com.example.domain.model.MoneyFormatter
import com.example.domain.model.RewardRuleVersion
import com.example.domain.model.StagingAction
import com.example.domain.model.TransactionKind
import com.example.domain.model.TransactionStatus
import com.example.domain.parser.AxioCsvParser
import com.example.domain.parser.EmailMimeParser
import com.example.domain.parser.SmsParser
import com.example.domain.parser.StatementPdfParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * Comprehensive FinOS Financial Accuracy & PRD §19 Acceptance Test Suite.
 * Uses strictly anonymized synthetic test fixtures (no personal account numbers, passwords, or real ledger data).
 */
class FinOsFinancialAcceptanceTest {

    private val catEngine = CategorizationEngine()

    @Test
    fun test01_twinIdenticalAmazonPurchases_twoSmsAndTwoGmail_produceTwoTransactionsOf800Total() {
        val baseTime = 1775000000000L
        val sms1 = SmsParser.parse(
            sender = "VM-KOTAKB",
            body = "INR 400.00 spent on Kotak Credit Card x9001 on 01-04-26 at AMAZON PAY INDIA. Avl limit INR 49,600.00.",
            receivedAtMs = baseTime,
            smsId = "sms_twin_1"
        )!!
        val sms2 = SmsParser.parse(
            sender = "VM-KOTAKB",
            body = "INR 400.00 spent on Kotak Credit Card x9001 on 01-04-26 at AMAZON PAY INDIA. Avl limit INR 49,200.00.",
            receivedAtMs = baseTime + 60_000L,
            smsId = "sms_twin_2"
        )!!

        // First ingest both SMSs -> MUST create 2 distinct transactions (₹800 total)
        val batch1 = DeduplicationEngine.evaluateBatch(
            userId = "u1",
            incomingEvents = listOf(sms1, sms2),
            existingTransactions = emptyList(),
            existingSources = emptyList(),
            existingAccounts = emptyList(),
            categorizationEngine = catEngine
        )
        val createdTxs = batch1.stagingItems.filter { it.action == StagingAction.CREATE }.map { it.proposedTransaction }
        val createdSources = batch1.stagingItems.flatMap { it.sources }
        assertEquals("Twin same-source SMSs must produce 2 separate transactions", 2, createdTxs.size)
        assertEquals("Total spend must be ₹800 (80000 paise)", 80_000L, createdTxs.sumOf { it.amountPaise })

        // Now ingest 2 matching Gmail alerts -> 1:1 pairing produces 2 corroborated transactions with 2 sources each!
        val email1 = EmailMimeParser.parseEmail(
            messageId = "msg_twin_1",
            threadId = "thr_1",
            sender = "alerts@kotak.bank.in",
            subject = "Transaction Alert",
            rawBody = "INR 400.00 spent at AMAZON PAY INDIA on 01/04/26 at 10:15:10 AM using your Kotak Credit Card x9001. Your available credit limit is INR 49,600.00.",
            receivedAtMs = baseTime + 5_000L
        )!!
        val email2 = EmailMimeParser.parseEmail(
            messageId = "msg_twin_2",
            threadId = "thr_2",
            sender = "alerts@kotak.bank.in",
            subject = "Transaction Alert",
            rawBody = "INR 400.00 spent at AMAZON PAY INDIA on 01/04/26 at 10:16:12 AM using your Kotak Credit Card x9001. Your available credit limit is INR 49,200.00.",
            receivedAtMs = baseTime + 65_000L
        )!!

        val batch2 = DeduplicationEngine.evaluateBatch(
            userId = "u1",
            incomingEvents = listOf(email1, email2),
            existingTransactions = createdTxs,
            existingSources = createdSources,
            existingAccounts = batch1.discoveredAccounts,
            categorizationEngine = catEngine
        )
        assertEquals("Both emails should corroborate 1:1 via MERGE", 2, batch2.stagingItems.count { it.action == StagingAction.MERGE })
        assertTrue(batch2.stagingItems.all { it.proposedTransaction.sourceCount == 2 })
        assertEquals("Distinct transaction IDs must be preserved", 2, batch2.stagingItems.map { it.proposedTransaction.id }.distinct().size)
    }

    @Test
    fun test02_sourceReplay100x_isStrictlyIdempotent() {
        val sms = SmsParser.parse(
            sender = "VM-ICICIB",
            body = "ICICI Bank Acct XX1111 debited for Rs 250.00 on 05-Apr-26; SWIGGY credited. UPI:998877665544.",
            receivedAtMs = 1775000000000L,
            smsId = "sms_replay_1"
        )!!

        val first = DeduplicationEngine.evaluateBatch("u1", listOf(sms), emptyList(), emptyList(), emptyList(), catEngine)
        assertEquals(1, first.stagingItems.size)
        val existingTx = first.stagingItems.map { it.proposedTransaction }
        val existingSrc = first.stagingItems.flatMap { it.sources }

        val replays = List(100) { sms }
        val afterReplay = DeduplicationEngine.evaluateBatch("u1", replays, existingTx, existingSrc, first.discoveredAccounts, catEngine)
        assertEquals("Replaying identical source 100x must produce 0 new items", 0, afterReplay.stagingItems.size)
    }

    @Test
    fun test03_internalTransferAndCardPaymentLinking_zeroDoubleCountedExpense() {
        val t = 1775100000000L
        val kotakDebit = SmsParser.parse(
            sender = "VM-KOTAKB",
            body = "Sent Rs.5000.00 from Kotak Bank A/c X2222 to SELF ICICI on 06-04-26. UPI Ref 445566778899.",
            receivedAtMs = t,
            smsId = "sms_tr_1"
        )!!
        val iciciCredit = SmsParser.parse(
            sender = "VM-ICICIB",
            body = "Acct XX1111 is credited with Rs 5,000.00 on 06-Apr-26 from SELF KOTAK. UPI:445566778899.",
            receivedAtMs = t + 2_000L,
            smsId = "sms_tr_2"
        )!!

        val transferBatch = DeduplicationEngine.evaluateBatch("u1", listOf(kotakDebit, iciciCredit), emptyList(), emptyList(), emptyList(), catEngine)
        assertEquals(2, transferBatch.stagingItems.size)
        assertTrue(transferBatch.stagingItems.all { it.proposedTransaction.kind == TransactionKind.TRANSFER })
        assertTrue(transferBatch.stagingItems.all { it.proposedTransaction.linkedTransactionId != null })

        // Bank savings debit + Kotak Credit Card payment credit -> linked CARD_PAYMENT
        val bankPayDebit = SmsParser.parse(
            sender = "VM-KOTAKB",
            body = "Sent Rs.12500.00 from Kotak Bank A/c X2222 to KOTAK CARD BILL on 10-04-26. UPI Ref 112233445566.",
            receivedAtMs = t + 100_000L,
            smsId = "sms_ccpay_1"
        )!!
        val cardPayCredit = SmsParser.parse(
            sender = "VM-KOTAKB",
            body = "Payment of INR 12,500.00 is credited to your Kotak Bank Credit Card x9001 on 10-Apr-2026 . Available Credit limit is INR 50,000.00.",
            receivedAtMs = t + 110_000L,
            smsId = "sms_ccpay_2"
        )!!

        val payBatch = DeduplicationEngine.evaluateBatch("u1", listOf(bankPayDebit, cardPayCredit), emptyList(), emptyList(), emptyList(), catEngine)
        assertTrue(payBatch.stagingItems.all { it.proposedTransaction.kind == TransactionKind.CARD_PAYMENT })
        assertTrue(payBatch.stagingItems.all { it.proposedTransaction.linkedTransactionId != null })
    }

    @Test
    fun test04_declinedBillReminderOtpExclusionAndBobSuffixlessSms() {
        // Pure OTP -> strictly ignored
        val otp = SmsParser.parse("VM-KOTAKB", "123456 is your OTP for Kotak login. Do not share with anyone.", 1000L)
        assertNull("Actual OTP SMS must be excluded", otp)

        // Real transaction alert containing security warning "Never share OTP" -> MUST BE PARSED
        val realAlertWithWarning = SmsParser.parse(
            "VM-KOTAKB",
            "Sent Rs.320.00 from Kotak Bank A/c X2222 to ZOMATO on 07-04-26. UPI Ref 778899001122. Never share OTP or PIN.",
            2000L
        )
        assertNotNull("Real alert carrying security footer must NOT be dropped", realAlertWithWarning)

        // Declined BOBCARD purchase (A12) -> EXCLUDE staging action
        val declined = SmsParser.parse(
            "VM-BOBCRD",
            "Your transaction of INR 1,299.00 at SAMPLE STORE with BOBCARD**8888 is declined due to wrong PIN.",
            3000L
        )!!
        assertTrue(declined.isDeclined)
        val decBatch = DeduplicationEngine.evaluateBatch("u1", listOf(declined), emptyList(), emptyList(), emptyList(), catEngine)
        assertEquals(StagingAction.EXCLUDE, decBatch.stagingItems.single().action)

        // Kotak Bill Reminder (A9) -> EXCLUDE from expense ledger
        val billDue = SmsParser.parse(
            "VM-KOTAKB",
            "Total amount of INR 8,450.00 on your Kotak Credit Card x9001 is due by 25-04-2026.",
            4000L
        )!!
        assertTrue(billDue.isBillReminder)
        val billBatch = DeduplicationEngine.evaluateBatch("u1", listOf(billDue), emptyList(), emptyList(), emptyList(), catEngine)
        assertEquals(StagingAction.EXCLUDE, billBatch.stagingItems.single().action)

        // BOB suffix-less credit SMS (A6) -> null suffix, flagged NEEDS_REVIEW, NEVER fabricates suffix
        val bobCredit = SmsParser.parse(
            "VM-BOBTXN",
            "BOB UPI User: Your account is credited with INR 1500.00 on 2026-04-08 09:30:00 AM by UPI Ref No 609912345678; AvlBal: Rs 21500.00",
            5000L
        )!!
        assertNull("BOB credit SMS must keep suffix null", bobCredit.accountSuffix)
        val bobBatch = DeduplicationEngine.evaluateBatch("u1", listOf(bobCredit), emptyList(), emptyList(), emptyList(), catEngine)
        assertEquals(StagingAction.NEEDS_REVIEW, bobBatch.stagingItems.single().action)
        assertTrue(bobBatch.stagingItems.single().proposedTransaction.accountId.endsWith("unresolved"))
    }

    @Test
    fun test05_allFiveStatementPdfLayouts_includingFdIsolationAndRowPoints() {
        // C1: Kotak Savings
        val c1Text = """
            Account No. XXXXXX4321
            SAVINGS ACCOUNT TRANSACTIONS
            Opening Balance 10,000.00
            WITHDRAWAL (DR.) DEPOSIT (CR.) BALANCE
            1 02 Apr 2026 UPI/ZOMATO/ORDER/123456789012 UPI-1111 450.00 9,550.00
            2 03 Apr 2026 UPI/CLIENT/PAY/123456789013 UPI-2222 2,000.00 11,550.00
            End of Statement
        """.trimIndent()
        val c1 = StatementPdfParser.parseExtractedPages(listOf(c1Text), "kotak.pdf", "c1")
        assertEquals(StatementPdfParser.StatementLayout.KOTAK_SAVINGS, c1.layout)
        assertEquals(2, c1.events.size)
        assertTrue(c1.balanceContinuous)
        assertEquals(Direction.DR, c1.events[0].direction)
        assertEquals(Direction.CR, c1.events[1].direction)

        // C2: BOB Savings with isolated Term Deposit (FD) section
        val c2Text = """
            BANK OF BARODA
            Savings Account 00001234
            Opening Balance 50,000.00
            DATE NARRATION WITHDRAWAL (DR) DEPOSIT (CR) BALANCE
            01-04-2026 Int.Pd:01-01-2026 to 31-03-2026 350.00 50,350.00 Cr
            04-04-2026 UPI/555444333222/SWIGGY 500.00 49,850.00 Cr
            Closing Balance 49,850.00
            Summary of Term Deposits
            987654321012 01-01-2026 01-01-2027 12M 7.15 ACTIVE 1,00,000.00 1,07,340.00
        """.trimIndent()
        val c2 = StatementPdfParser.parseExtractedPages(listOf(c2Text), "bob.pdf", "c2")
        assertEquals(StatementPdfParser.StatementLayout.BOB_SAVINGS, c2.layout)
        assertEquals(2, c2.events.size)
        assertEquals("FD must be strictly isolated into fixedDeposits, not expenses", 1, c2.fixedDeposits.size)
        assertEquals(10_000_000L, c2.fixedDeposits.single().depositAmountPaise)

        // C3: ICICI Savings (multi-line particulars + B/F & Total: ignored)
        val c3Text = """
            STATEMENT OF TRANSACTIONS IN SAVINGS ACCOUNT XXXXXXXX7890
            DATE PARTICULARS WITHDRAWALS DEPOSITS BALANCE
            01-04-2026 B/F 15,000.00
            02-04-2026 UPI/BLINKIT/GROCERY/409911223344/
            INSTANT DELIVERY 600.00 14,400.00
            Total: 600.00 0.00 14,400.00
        """.trimIndent()
        val c3 = StatementPdfParser.parseExtractedPages(listOf(c3Text), "icici.pdf", "c3")
        assertEquals(StatementPdfParser.StatementLayout.ICICI_SAVINGS, c3.layout)
        assertEquals("B/F and Total: must NOT become transactions", 1, c3.events.size)
        assertEquals(60_000L, c3.events.single().amountPaise)
        assertTrue(c3.balanceContinuous)

        // C4: Kotak Cashback+ CC (consolidated reward summary + bank category)
        val c4Text = """
            Kotak Cashback+ Credit Card X9001
            Total Amount Due 2,500.00
            Rewards Summary
            Opening Earned Redeemed Expired Points available 100 125 0 0 225
            05-Apr-2026 UPI-K-REF123-SWIGGY Restaurants 1,000.00
            06-Apr-2026 FUEL SURCHARGE WAIVER 15.00 Cr
        """.trimIndent()
        val c4 = StatementPdfParser.parseExtractedPages(listOf(c4Text), "kotak_cc.pdf", "c4")
        assertEquals(StatementPdfParser.StatementLayout.KOTAK_CASHBACK_CC, c4.layout)
        assertEquals(2, c4.events.size)
        assertEquals("Restaurants", c4.events[0].bankCategory)
        assertEquals(TransactionKind.CASHBACK_REDEMPTION, c4.events[1].kind)
        assertEquals(12_500L, c4.rewardSummary?.earnedScaled)

        // C5: BOBCARD RuPay Eterna CC (row-level reward points vs blank null)
        val c5Text = """
            BOBCARD RUPAY ETERNA
            PRIMARY CARD - 8888
            Bonus/Reward Points Summary
            Opening Earned Redeemed Closing Balance 500 300 0 800
            02/04/2026 R123456 AMAZON SHOPPING 300 INR 2,000.00 2,000.00 DR
            04/04/2026 T98765 INDIAN OIL FUEL 0 INR 1,000.00 1,000.00 DR
            08/04/2026 BBPS-PAYMENT RECEIVED INR 3,000.00 3,000.00 CR
        """.trimIndent()
        val c5 = StatementPdfParser.parseExtractedPages(listOf(c5Text), "bobcard_cc.pdf", "c5")
        assertEquals(StatementPdfParser.StatementLayout.BOBCARD_ETERNA_CC, c5.layout)
        assertEquals(3, c5.events.size)
        assertEquals(30_000L, c5.events[0].bankRowRewardPointsScaled)
        assertEquals("Explicit 0 points must stay 0L (not null)", 0L, c5.events[1].bankRowRewardPointsScaled)
        assertNull("Payment row blank points must stay null", c5.events[2].bankRowRewardPointsScaled)
    }

    @Test
    fun test06_rewardRuleEngine_kotakBobcardCapsRoundingVersioningAndSecurity() {
        // Security: reject executable script tokens
        val malicious = """{"cardCode":"x","cardDisplayName":"x","policyVersion":"1","pointValuePaise":100,"note":"eval(1+1)"}"""
        assertFalse(RewardRuleEngine.validateAndParsePolicy(malicious).valid)

        val kotakRule = RewardRuleVersion("r_kotak_v1", "u1", "c_kotak", "Kotak Cashback+", "v1", 1000L, null, true, RewardRuleEngine.defaultKotakCashbackPlusJson, "MITC")
        val bobRule = RewardRuleVersion("r_bob_v1", "u1", "c_bob", "BOBCARD Eterna", "v1", 1000L, null, true, RewardRuleEngine.defaultBobCardEternaJson, "MITC")

        // Kotak 5% on ₹2,000 Swiggy online -> 100 RP = ₹100
        val swiggyTx = LedgerTransaction("t1", "u1", "c_kotak", Direction.DR, TransactionKind.EXPENSE, 200_000L, "INR", 5000L, null, "Swiggy", "SWIGGY", "CARD_ONLINE", "food_dining")
        val kotakOut = RewardRuleEngine.calculateForTransaction(swiggyTx, kotakRule, priorAcceleratedPointsUsedInCycleScaled = 0L)
        assertEquals(10_000L, kotakOut.expectedPointsScaled)
        assertEquals(10_000L, kotakOut.expectedValuePaise)

        // Kotak 750 RP cycle cap with ZERO post-cap mode: 740 used -> only 10 RP awarded!
        val kotakCapped = RewardRuleEngine.calculateForTransaction(swiggyTx, kotakRule, priorAcceleratedPointsUsedInCycleScaled = 74_000L)
        assertEquals(1_000L, kotakCapped.expectedPointsScaled)

        // BOBCARD Eterna ₹100 floor-block rounding: ₹299 online shopping -> floor(2.99) = 2 blocks × 15 RP = 30 RP (₹7.50)
        val amazon299 = LedgerTransaction("t2", "u1", "c_bob", Direction.DR, TransactionKind.EXPENSE, 29_900L, "INR", 5000L, null, "Amazon", "AMAZON", "CARD_ONLINE", "shopping")
        val bobOut = RewardRuleEngine.calculateForTransaction(amazon299, bobRule)
        assertEquals(3_000L, bobOut.expectedPointsScaled)
        assertEquals(750L, bobOut.expectedValuePaise)

        // BOBCARD UPI channel excluded from acceleration -> drops to base 3 RP/₹100 (2 blocks = 6 RP)
        val upi299 = amazon299.copy(channel = "UPI")
        val bobUpiOut = RewardRuleEngine.calculateForTransaction(upi299, bobRule)
        assertEquals(600L, bobUpiOut.expectedPointsScaled)

        // Immutable historical versioning: v1 closed at t=9999, v2 starts at t=10000 -> old tx at t=5000 still resolves v1!
        val v1Closed = kotakRule.copy(effectiveToMs = 9_999L, active = false)
        val v2Active = kotakRule.copy(id = "r_kotak_v2", versionTag = "v2", effectiveFromMs = 10_000L, effectiveToMs = null, active = true)
        assertEquals("r_kotak_v1", RewardRuleEngine.resolveEffectiveRule(listOf(v1Closed, v2Active), "c_kotak", 5_000L)?.id)
        assertEquals("r_kotak_v2", RewardRuleEngine.resolveEffectiveRule(listOf(v1Closed, v2Active), "c_kotak", 12_000L)?.id)

        // Statement reconciliation variance
        val recon = RewardRuleEngine.reconcileStatementRewards(bankEarnedScaled = 12_000L, estimatedEarnedScaled = 12_500L, pointValuePaise = 100L)
        assertFalse(recon.reconciled)
        assertEquals(500L, recon.signedVarianceScaled)
    }

    @Test
    fun test07_bobcardEmiConversionAndAmortizationValidation() {
        val emiEmail = """
            Your purchase of ₹12,000.00 made on your BOBCARD **8888 on 02-04-2026 at SAMPLE ELECTRONICS has been successfully converted into Equated Monthly Instalments with reference number EMI998877 on your BOBCARD **7777 account.
            Annual Interest Rate (%) 15.99
            Term (Months) 3
            Total Interest (Rs.) 321.00
            EMI Amount (Rs.) 4,107.00
            Processing Fees (Rs.) 250.00
            1 02-05-2026 4,107.00 3,947.00 160.00
            2 02-06-2026 4,107.00 4,000.00 107.00
            3 02-07-2026 4,107.00 4,053.00 54.00
        """.trimIndent()

        val parsed = EmailMimeParser.parseEmail("m_emi", "t_emi", "alerts@bobcard.in", "Pre-EMI Confirmed", emiEmail, 10_000L)!!
        val plan = parsed.emiPlanParsed!!
        assertEquals(1_200_000L, plan.convertedPrincipalPaise)
        assertEquals("7777", plan.repaymentAlias)
        assertEquals(3, plan.schedule.size)

        val validation = EmiAccountingEngine.validatePlan(plan)
        assertTrue("Amortization schedule must validate cleanly", validation.valid)

        val sim = EmiAccountingEngine.simulateEmi(1_200_000L, 15.99, 6, 25_000L)
        assertTrue(sim.extraCostOverCashPaise > 0L)
        assertEquals(6, sim.schedule.size)
    }

    @Test
    fun test08_axioCsvDynamicHeaderQuotedCommasTriStateAndFooterExclusion() {
        val csv = """
            Owner Name,Synthetic Test
            Report Period,2026
            "DATE","TIME","PLACE","AMOUNT","DR/CR","ACCOUNT","EXPENSE","INCOME","CATEGORY","TAGS","NOTE"
            "2026-04-01","09:15 AM","Fresh Mart, Indiranagar","1,250.50","DR","Kotak Cashback+ 9001","Yes","'-","GROCERIES","#weekly","Milk & fruit"
            "2026-04-02","10:00 AM","Self Transfer","5,000.00","DR","ICICI Savings 1111","No","'-","TRANSFER","","Moved to Kotak"
            "2026-04-03","06:00 PM","Monthly Salary","85,000.00","CR","Kotak Savings 2222","'-","Yes","INCOME","","Payroll"
            "POWERED BY axio","","","","","","","","","",""
        """.trimIndent()

        val result = AxioCsvParser.parse(csv, "sess1")
        assertEquals(2, result.headerRowIndex)
        assertEquals("Footer must be skipped, yielding 3 valid rows", 3, result.events.size)
        assertEquals("Fresh Mart, Indiranagar", result.events[0].merchantRaw)
        assertEquals(125_050L, result.events[0].amountPaise)
        assertEquals(TransactionKind.EXPENSE, result.events[0].kind)
        assertEquals(TransactionKind.TRANSFER, result.events[1].kind)
        assertEquals(TransactionKind.INCOME, result.events[2].kind)
    }

    @Test
    fun test09_base64UrlTextSizeMismatchIsDiagnosticWarningOnly() {
        val raw = "INR 500.00 spent at SWIGGY"
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(raw.toByteArray())
        val decoded = EmailMimeParser.decodeBase64Url(encoded, reportedSizeBytes = raw.length + 12)
        assertEquals(raw, decoded.text)
        assertNotNull("Mismatch should be surfaced as a non-blocking warning", decoded.sizeMismatchWarning)
    }

    @Test
    fun test10_aiLedgerContextStrictlyRedactsIncomeAndBalancesWhenLocked() {
        val ai = FinOsAiService()
        val accounts = listOf(
            FinancialAccount("a1", "u1", "Kotak Mahindra Bank", "Kotak Savings", AccountType.SAVINGS, "2222", balancePaise = 25_000_000L)
        )
        val txs = listOf(
            LedgerTransaction("tx_exp", "u1", "a1", Direction.DR, TransactionKind.EXPENSE, 45_000L, "INR", 1000L, null, "Swiggy", "SWIGGY", "UPI", "food_dining"),
            LedgerTransaction("tx_sal", "u1", "a1", Direction.CR, TransactionKind.INCOME, 15_000_000L, "INR", 2000L, null, "ACME PAYROLL", "SALARY", "NETBANKING", "income_salary")
        )
        val lockedCtx = ai.buildPrivacySafeLedgerContext(txs, accounts, emptyList(), emptyList(), incomeUnlocked = false)
        assertTrue("Expense must still be visible", lockedCtx.contains("Swiggy"))
        assertFalse("Salary credit MUST be redacted when Income Lock is locked", lockedCtx.contains("ACME PAYROLL"))
        assertFalse("Savings balance ₹2,50,000 MUST be redacted when locked", lockedCtx.contains("2,50,000"))
        assertTrue(lockedCtx.contains("INCOME_LOCKED"))
    }

    @Test
    fun test11_paymentTriggeredGmailSyncAndAntiStaleLocationMatching() {
        // Notification matcher detects Kotak / BOBCARD / ICICI / UPI / EMI alerts
        assertTrue(
            com.example.ingestion.FinOsNotificationListenerService.isPaymentNotificationText(
                "Transaction Alert: INR 450.00 spent on Kotak Credit Card x9001 at SWIGGY"
            )
        )
        assertTrue(
            com.example.ingestion.FinOsNotificationListenerService.isPaymentNotificationText(
                "BOBCARD: Your card **8888 was used for INR 1,299.00 at AMAZON"
            )
        )
        // Strictly rejects OTPs and unrelated personal messages
        assertFalse(
            com.example.ingestion.FinOsNotificationListenerService.isPaymentNotificationText(
                "849201 is your OTP for Kotak Bank transaction. Do not share."
            )
        )
        assertFalse(
            com.example.ingestion.FinOsNotificationListenerService.isPaymentNotificationText(
                "Hey, are we meeting for coffee at 6pm?"
            )
        )

        val triggerNow = 1_775_500_000_000L
        val freshGps = com.example.domain.model.LocationEvidence(
            latitude = 12.9716,
            longitude = 77.5946,
            label = "Live GPS",
            accuracyMeters = 15f,
            capturedAtMs = triggerNow - 15_000L, // 15s old -> strictly fresh (<= 2 min)
            source = "LIVE_ALERT_GPS"
        )
        val staleGps = freshGps.copy(capturedAtMs = triggerNow - 5L * 60L * 1000L) // 5 min old -> stale!

        // Live transaction right now -> MUST attach fresh GPS
        assertTrue(
            com.example.ingestion.GmailSyncService.shouldAttachTriggerLocation(
                transactionTimeMs = triggerNow - 30_000L,
                latestSourceReceivedAtMs = triggerNow - 10_000L,
                existingLocation = null,
                triggerAtMs = triggerNow,
                capturedLocation = freshGps
            )
        )

        // Date-only BOBCARD email whose parsed transactionTimeMs is midnight (hours earlier),
        // but email itself arrived right at triggerNow -> MUST attach fresh GPS!
        assertTrue(
            com.example.ingestion.GmailSyncService.shouldAttachTriggerLocation(
                transactionTimeMs = triggerNow - 10L * 60L * 60L * 1000L,
                latestSourceReceivedAtMs = triggerNow - 8_000L,
                existingLocation = null,
                triggerAtMs = triggerNow,
                capturedLocation = freshGps
            )
        )

        // Historical email from yesterday -> MUST NEVER receive live trigger GPS!
        assertFalse(
            com.example.ingestion.GmailSyncService.shouldAttachTriggerLocation(
                transactionTimeMs = triggerNow - 26L * 60L * 60L * 1000L,
                latestSourceReceivedAtMs = triggerNow - 26L * 60L * 60L * 1000L,
                existingLocation = null,
                triggerAtMs = triggerNow,
                capturedLocation = freshGps
            )
        )

        // Stale GPS fix (> 2 min old) -> MUST NEVER attach!
        assertFalse(
            com.example.ingestion.GmailSyncService.shouldAttachTriggerLocation(
                transactionTimeMs = triggerNow,
                latestSourceReceivedAtMs = triggerNow,
                existingLocation = null,
                triggerAtMs = triggerNow,
                capturedLocation = staleGps
            )
        )

        // Transaction already has a location -> MUST NOT overwrite!
        assertFalse(
            com.example.ingestion.GmailSyncService.shouldAttachTriggerLocation(
                transactionTimeMs = triggerNow,
                latestSourceReceivedAtMs = triggerNow,
                existingLocation = freshGps,
                triggerAtMs = triggerNow,
                capturedLocation = freshGps
            )
        )
    }
}
