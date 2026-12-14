package com.example.domain.engine

import com.example.domain.model.Direction
import com.example.domain.model.LedgerTransaction
import com.example.domain.model.MoneyFormatter
import com.example.domain.model.RewardReconciliationStatus
import com.example.domain.model.RewardRuleVersion
import com.example.domain.model.TransactionKind
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Validated, effective-dated declarative Credit-Card Reward Engine (PRD §9 & §21).
 *
 * - Strictly declarative JSON (rejects executable scripts/JS/code keywords).
 * - Immutable historical rule versions: changing a card's rules NEVER rewrites old estimates.
 * - Supports percentage rates, points-per-block floor rounding (e.g., BOBCARD Jan 2027 ₹100 floor),
 *   cycle accelerated caps (with ZERO vs BASE_FALLBACK post-cap mode), fuel surcharge waiver windows,
 *   category/channel/MCC exclusions, milestones, best-card pre-purchase comparison, and statement
 *   reconciliation (Kotak consolidated total vs BOBCARD explicit row points).
 */
object RewardRuleEngine {

    private val forbiddenCodeTokens = listOf(
        "eval(", "function(", "=>", "import ", "require(", "Runtime.getRuntime", "ProcessBuilder", "<script"
    )

    data class RewardTierRule(
        val id: String,
        val label: String,
        val categories: List<String>,
        val channels: List<String>, // empty = any channel
        val merchantKeywords: List<String>,
        val rateType: String, // PERCENT or POINTS_PER_BLOCK
        val rateValue: Double, // e.g., 5.0 (%) or 15.0 (RP per 100 INR)
        val spendBlockInr: Int, // e.g., 100
        val roundingMode: String, // FLOOR, ROUND, EXACT
        val countsTowardAcceleratedCap: Boolean
    )

    data class ParsedRewardPolicy(
        val cardCode: String,
        val cardDisplayName: String,
        val policyVersion: String,
        val effectiveFromIso: String,
        val pointValuePaise: Long, // 100 = ₹1.00, 25 = ₹0.25
        val acceleratedCapPointsScaled: Long, // 100 = 1.00 RP
        val postCapMode: String, // ZERO or BASE_FALLBACK
        val baseRateType: String,
        val baseRateValue: Double,
        val baseSpendBlockInr: Int,
        val baseRoundingMode: String,
        val excludedCategories: List<String>,
        val excludedChannelsForAcceleration: List<String>,
        val fuelWaiverEnabled: Boolean,
        val fuelWaiverMinPaise: Long,
        val fuelWaiverMaxPaise: Long,
        val fuelWaiverRatePercent: Double,
        val fuelWaiverEarnsPoints: Boolean,
        val minRedemptionPoints: Int,
        val milestoneTargetPaise: Long,
        val milestoneBonusPoints: Int,
        val tiers: List<RewardTierRule>,
        val sourceReference: String
    )

    data class RuleValidationResult(
        val valid: Boolean,
        val errors: List<String>,
        val warnings: List<String>,
        val parsed: ParsedRewardPolicy?
    )

    data class RewardCalculationOutput(
        val expectedPointsScaled: Long,
        val expectedValuePaise: Long,
        val fuelWaiverEstimatePaise: Long,
        val capConsumedScaled: Long,
        val matchedTierLabel: String,
        val ruleVersionId: String,
        val status: RewardReconciliationStatus,
        val traceSteps: List<String>,
        val traceJson: String
    )

    data class StatementRewardReconciliation(
        val bankEarnedScaled: Long,
        val estimatedEarnedScaled: Long,
        val signedVarianceScaled: Long,
        val varianceRupeesPaise: Long,
        val percentDeviation: Double?,
        val reconciled: Boolean,
        val summaryNote: String
    )

    data class CardRecommendation(
        val cardName: String,
        val expectedPointsScaled: Long,
        val expectedValuePaise: Long,
        val effectiveReturnPercent: Double,
        val rationale: String
    )

    fun validateAndParsePolicy(ruleJson: String): RuleValidationResult {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        for (token in forbiddenCodeTokens) {
            if (ruleJson.contains(token, ignoreCase = true)) {
                errors.add("Security rejection: executable code token '$token' is prohibited in declarative reward rules.")
            }
        }
        if (errors.isNotEmpty()) return RuleValidationResult(false, errors, warnings, null)

        return try {
            val obj = JSONObject(ruleJson)
            val cardCode = obj.optString("cardCode", "").trim()
            val cardDisplayName = obj.optString("cardDisplayName", "").trim()
            val policyVersion = obj.optString("policyVersion", "").trim()
            val pointValuePaise = obj.optLong("pointValuePaise", -1L)
            if (cardCode.isEmpty()) errors.add("Missing required 'cardCode'.")
            if (cardDisplayName.isEmpty()) errors.add("Missing required 'cardDisplayName'.")
            if (policyVersion.isEmpty()) errors.add("Missing required 'policyVersion'.")
            if (pointValuePaise <= 0L) errors.add("'pointValuePaise' must be > 0 (e.g. 100 for ₹1 or 25 for ₹0.25).")

            val postCapMode = obj.optString("postCapMode", "ZERO").uppercase(Locale.ENGLISH)
            if (postCapMode !in listOf("ZERO", "BASE_FALLBACK")) {
                errors.add("'postCapMode' must be ZERO or BASE_FALLBACK.")
            }

            val tiersArr = obj.optJSONArray("tiers") ?: JSONArray()
            val tiers = mutableListOf<RewardTierRule>()
            for (i in 0 until tiersArr.length()) {
                val t = tiersArr.getJSONObject(i)
                val rateType = t.optString("rateType", "PERCENT").uppercase(Locale.ENGLISH)
                if (rateType !in listOf("PERCENT", "POINTS_PER_BLOCK")) {
                    errors.add("Tier ${i + 1}: unsupported rateType '$rateType'.")
                }
                tiers.add(
                    RewardTierRule(
                        id = t.optString("id", "tier_$i"),
                        label = t.optString("label", "Tier ${i + 1}"),
                        categories = jsonStringList(t.optJSONArray("categories")),
                        channels = jsonStringList(t.optJSONArray("channels")),
                        merchantKeywords = jsonStringList(t.optJSONArray("merchantKeywords")),
                        rateType = rateType,
                        rateValue = t.optDouble("rateValue", 0.0),
                        spendBlockInr = t.optInt("spendBlockInr", 100).coerceAtLeast(1),
                        roundingMode = t.optString("roundingMode", "ROUND").uppercase(Locale.ENGLISH),
                        countsTowardAcceleratedCap = t.optBoolean("countsTowardAcceleratedCap", true)
                    )
                )
            }

            if (tiers.isEmpty()) warnings.add("No accelerated tiers defined; only base rate will apply.")

            val policy = ParsedRewardPolicy(
                cardCode = cardCode,
                cardDisplayName = cardDisplayName,
                policyVersion = policyVersion,
                effectiveFromIso = obj.optString("effectiveFromIso", "2026-01-01"),
                pointValuePaise = pointValuePaise.coerceAtLeast(1L),
                acceleratedCapPointsScaled = obj.optLong("acceleratedCapPoints", 0L) * 100L,
                postCapMode = postCapMode,
                baseRateType = obj.optString("baseRateType", "PERCENT").uppercase(Locale.ENGLISH),
                baseRateValue = obj.optDouble("baseRateValue", 0.5),
                baseSpendBlockInr = obj.optInt("baseSpendBlockInr", 100).coerceAtLeast(1),
                baseRoundingMode = obj.optString("baseRoundingMode", "ROUND").uppercase(Locale.ENGLISH),
                excludedCategories = jsonStringList(obj.optJSONArray("excludedCategories")),
                excludedChannelsForAcceleration = jsonStringList(obj.optJSONArray("excludedChannelsForAcceleration")),
                fuelWaiverEnabled = obj.optBoolean("fuelWaiverEnabled", true),
                fuelWaiverMinPaise = obj.optLong("fuelWaiverMinInr", 500L) * 100L,
                fuelWaiverMaxPaise = obj.optLong("fuelWaiverMaxInr", 4000L) * 100L,
                fuelWaiverRatePercent = obj.optDouble("fuelWaiverRatePercent", 1.0),
                fuelWaiverEarnsPoints = obj.optBoolean("fuelWaiverEarnsPoints", false),
                minRedemptionPoints = obj.optInt("minRedemptionPoints", 500),
                milestoneTargetPaise = obj.optLong("milestoneTargetInr", 0L) * 100L,
                milestoneBonusPoints = obj.optInt("milestoneBonusPoints", 0),
                tiers = tiers,
                sourceReference = obj.optString("sourceReference", "Owner configured")
            )

            RuleValidationResult(errors.isEmpty(), errors, warnings, if (errors.isEmpty()) policy else null)
        } catch (e: Exception) {
            RuleValidationResult(false, listOf("Invalid JSON syntax: ${e.message}"), warnings, null)
        }
    }

    /** Resolves the immutable rule version effective at the transaction's exact timestamp. */
    fun resolveEffectiveRule(
        rules: List<RewardRuleVersion>,
        cardAccountId: String,
        transactionTimeMs: Long
    ): RewardRuleVersion? {
        return rules
            .filter {
                it.cardAccountId == cardAccountId &&
                    it.effectiveFromMs <= transactionTimeMs &&
                    (it.effectiveToMs == null || transactionTimeMs <= it.effectiveToMs)
            }
            .maxByOrNull { it.effectiveFromMs }
    }

    fun calculateForTransaction(
        tx: LedgerTransaction,
        ruleVersion: RewardRuleVersion,
        priorAcceleratedPointsUsedInCycleScaled: Long = 0L
    ): RewardCalculationOutput {
        val validation = validateAndParsePolicy(ruleVersion.ruleJson)
        val policy = validation.parsed ?: return RewardCalculationOutput(
            expectedPointsScaled = 0L,
            expectedValuePaise = 0L,
            fuelWaiverEstimatePaise = 0L,
            capConsumedScaled = 0L,
            matchedTierLabel = "Invalid Rule",
            ruleVersionId = ruleVersion.id,
            status = RewardReconciliationStatus.NOT_ELIGIBLE,
            traceSteps = validation.errors,
            traceJson = JSONObject().put("errors", JSONArray(validation.errors)).toString()
        )

        val trace = mutableListOf<String>()
        trace.add("Rule: ${policy.cardDisplayName} ${policy.policyVersion} (effective ${policy.effectiveFromIso})")
        trace.add("Spend: ${MoneyFormatter.formatInr(tx.amountPaise)} | Category: ${tx.categoryId} | Channel: ${tx.channel}")

        // Non-purchase kinds do not earn points (payments, EMI principal, refunds, fees)
        if (tx.direction != Direction.DR || tx.kind !in listOf(TransactionKind.EXPENSE)) {
            trace.add("Not eligible: ${tx.kind.name} (${tx.direction.name}) does not accrue card rewards.")
            return buildOutput(0L, 0L, 0L, 0L, "Non-Purchase", ruleVersion.id, RewardReconciliationStatus.NOT_ELIGIBLE, trace)
        }

        // Exclusions check (rent, utilities, insurance, education, government, wallet, EMI)
        if (policy.excludedCategories.any { it.equals(tx.categoryId, true) } || tx.emiPlanId != null) {
            val reason = if (tx.emiPlanId != null) "EMI-converted transaction" else "Excluded category '${tx.categoryId}'"
            trace.add("Excluded: $reason earns 0 RP under ${policy.policyVersion}.")
            return buildOutput(0L, 0L, 0L, 0L, "Excluded", ruleVersion.id, RewardReconciliationStatus.NOT_ELIGIBLE, trace)
        }

        // Fuel surcharge waiver calculation (kept separate from reward points!)
        val isFuel = tx.categoryId.equals("fuel", true) || tx.bankCategory.equals("Fuel", true)
        var fuelWaiverPaise = 0L
        if (isFuel && policy.fuelWaiverEnabled &&
            tx.amountPaise in policy.fuelWaiverMinPaise..policy.fuelWaiverMaxPaise
        ) {
            fuelWaiverPaise = ((tx.amountPaise * policy.fuelWaiverRatePercent) / 100.0).roundToLong()
            trace.add("Fuel surcharge waiver eligible (${MoneyFormatter.formatInr(policy.fuelWaiverMinPaise)}–${MoneyFormatter.formatInr(policy.fuelWaiverMaxPaise)}): est. ${MoneyFormatter.formatInr(fuelWaiverPaise)} (GST excluded).")
            if (!policy.fuelWaiverEarnsPoints) {
                trace.add("Policy rule: fuel transactions earn 0 reward points on ${policy.cardDisplayName}.")
                return buildOutput(0L, 0L, fuelWaiverPaise, 0L, "Fuel Waiver Only", ruleVersion.id, RewardReconciliationStatus.ESTIMATED, trace)
            }
        }

        // Match accelerated tier (respecting channel exclusions such as UPI excluded from BOBCARD acceleration)
        val accelChannelBlocked = policy.excludedChannelsForAcceleration.any { it.equals(tx.channel, true) }
        val matchedTier = if (!accelChannelBlocked) {
            policy.tiers.firstOrNull { tier ->
                val catMatch = tier.categories.any { it.equals(tx.categoryId, true) } ||
                    (!tx.bankCategory.isNullOrBlank() && tier.categories.any { it.equals(tx.bankCategory, true) })
                val kwMatch = tier.merchantKeywords.any { kw ->
                    tx.displayMerchant.contains(kw, true) || tx.rawDescription.contains(kw, true)
                }
                val channelMatch = tier.channels.isEmpty() || tier.channels.any { it.equals(tx.channel, true) }
                (catMatch || kwMatch) && channelMatch
            }
        } else {
            trace.add("Channel '${tx.channel}' excluded from accelerated tiers — evaluating base rate.")
            null
        }

        var totalPointsScaled = 0L
        var capConsumedScaled = 0L
        val tierLabel: String

        if (matchedTier != null) {
            tierLabel = matchedTier.label
            val uncappedPointsScaled = computePointsScaled(
                amountPaise = tx.amountPaise,
                rateType = matchedTier.rateType,
                rateValue = matchedTier.rateValue,
                spendBlockInr = matchedTier.spendBlockInr,
                roundingMode = matchedTier.roundingMode
            )
            trace.add("Matched tier '${matchedTier.label}': uncapped = ${MoneyFormatter.formatPoints(uncappedPointsScaled)}")

            if (matchedTier.countsTowardAcceleratedCap && policy.acceleratedCapPointsScaled > 0L) {
                val remainingCap = (policy.acceleratedCapPointsScaled - priorAcceleratedPointsUsedInCycleScaled).coerceAtLeast(0L)
                if (uncappedPointsScaled <= remainingCap) {
                    totalPointsScaled = uncappedPointsScaled
                    capConsumedScaled = uncappedPointsScaled
                    trace.add("Cycle cap OK: ${MoneyFormatter.formatPoints(priorAcceleratedPointsUsedInCycleScaled + capConsumedScaled)} / ${MoneyFormatter.formatPoints(policy.acceleratedCapPointsScaled)}")
                } else {
                    capConsumedScaled = remainingCap
                    val overflowRatio = if (uncappedPointsScaled > 0L) {
                        (uncappedPointsScaled - remainingCap).toDouble() / uncappedPointsScaled.toDouble()
                    } else 0.0
                    val overflowAmountPaise = (tx.amountPaise * overflowRatio).roundToLong()

                    if (policy.postCapMode == "BASE_FALLBACK") {
                        val fallbackPts = computePointsScaled(
                            amountPaise = overflowAmountPaise,
                            rateType = policy.baseRateType,
                            rateValue = policy.baseRateValue,
                            spendBlockInr = policy.baseSpendBlockInr,
                            roundingMode = policy.baseRoundingMode
                        )
                        totalPointsScaled = remainingCap + fallbackPts
                        trace.add("Cap reached (${MoneyFormatter.formatPoints(policy.acceleratedCapPointsScaled)}): awarded ${MoneyFormatter.formatPoints(remainingCap)} accelerated + ${MoneyFormatter.formatPoints(fallbackPts)} base fallback.")
                    } else {
                        totalPointsScaled = remainingCap
                        trace.add("Cap reached (${MoneyFormatter.formatPoints(policy.acceleratedCapPointsScaled)}): post-cap mode ZERO -> awarded ${MoneyFormatter.formatPoints(remainingCap)} only.")
                    }
                }
            } else {
                totalPointsScaled = uncappedPointsScaled
            }
        } else {
            tierLabel = "Base Retail"
            totalPointsScaled = computePointsScaled(
                amountPaise = tx.amountPaise,
                rateType = policy.baseRateType,
                rateValue = policy.baseRateValue,
                spendBlockInr = policy.baseSpendBlockInr,
                roundingMode = policy.baseRoundingMode
            )
            trace.add("Base rate applied (${policy.baseRateValue} ${policy.baseRateType}): ${MoneyFormatter.formatPoints(totalPointsScaled)}")
        }

        // Convert points to INR paise: (pointsScaled / 100) * pointValuePaise
        val expectedValuePaise = (totalPointsScaled * policy.pointValuePaise) / 100L
        trace.add("Monetary value: ${MoneyFormatter.formatPoints(totalPointsScaled)} × ${MoneyFormatter.formatInr(policy.pointValuePaise)}/RP ≈ ${MoneyFormatter.formatInr(expectedValuePaise)} (Estimated)")

        val status = if (tx.bankConfirmedPointsScaled != null) {
            RewardReconciliationStatus.BANK_CONFIRMED_ROW
        } else {
            RewardReconciliationStatus.ESTIMATED
        }

        return buildOutput(
            pointsScaled = totalPointsScaled,
            valuePaise = expectedValuePaise,
            fuelWaiverPaise = fuelWaiverPaise,
            capConsumedScaled = capConsumedScaled,
            tierLabel = tierLabel,
            ruleVersionId = ruleVersion.id,
            status = status,
            trace = trace
        )
    }

    fun reconcileStatementRewards(
        bankEarnedScaled: Long,
        estimatedEarnedScaled: Long,
        pointValuePaise: Long
    ): StatementRewardReconciliation {
        val diff = estimatedEarnedScaled - bankEarnedScaled
        val variancePaise = (diff * pointValuePaise) / 100L
        val pctDeviation = if (bankEarnedScaled != 0L) {
            (diff.toDouble() / bankEarnedScaled.toDouble()) * 100.0
        } else null
        val reconciled = diff == 0L
        val note = if (reconciled) {
            "Cycle total matched bank statement earned points (${MoneyFormatter.formatPoints(bankEarnedScaled)})."
        } else {
            val sign = if (diff > 0) "+" else ""
            "Variance of $sign${MoneyFormatter.formatPoints(diff)} (${MoneyFormatter.formatInr(variancePaise, showSign = true)}). Likely causes: MCC/online channel classification, rounding, or milestone/promo bonus."
        }
        return StatementRewardReconciliation(
            bankEarnedScaled = bankEarnedScaled,
            estimatedEarnedScaled = estimatedEarnedScaled,
            signedVarianceScaled = diff,
            varianceRupeesPaise = variancePaise,
            percentDeviation = pctDeviation,
            reconciled = reconciled,
            summaryNote = note
        )
    }

    /** Pre-purchase best-card comparator across all configured credit cards. */
    fun compareCardsForPurchase(
        amountPaise: Long,
        categoryId: String,
        channel: String,
        activeRules: List<RewardRuleVersion>,
        cycleCapUsedByCardId: Map<String, Long> = emptyMap()
    ): List<CardRecommendation> {
        val syntheticTx = LedgerTransaction(
            id = "sim",
            userId = "",
            accountId = "",
            direction = Direction.DR,
            kind = TransactionKind.EXPENSE,
            amountPaise = amountPaise,
            transactionTimeMs = System.currentTimeMillis(),
            displayMerchant = categoryId,
            rawDescription = categoryId,
            channel = channel,
            categoryId = categoryId
        )
        return activeRules.map { rule ->
            val used = cycleCapUsedByCardId[rule.cardAccountId] ?: 0L
            val out = calculateForTransaction(syntheticTx, rule, used)
            val totalBenefitPaise = out.expectedValuePaise + out.fuelWaiverEstimatePaise
            val effPct = if (amountPaise > 0L) (totalBenefitPaise.toDouble() / amountPaise.toDouble()) * 100.0 else 0.0
            CardRecommendation(
                cardName = rule.cardName,
                expectedPointsScaled = out.expectedPointsScaled,
                expectedValuePaise = totalBenefitPaise,
                effectiveReturnPercent = effPct,
                rationale = "${out.matchedTierLabel}: ${MoneyFormatter.formatPoints(out.expectedPointsScaled)} ≈ ${MoneyFormatter.formatInr(totalBenefitPaise)}"
            )
        }.sortedByDescending { it.expectedValuePaise }
    }

    private fun computePointsScaled(
        amountPaise: Long,
        rateType: String,
        rateValue: Double,
        spendBlockInr: Int,
        roundingMode: String
    ): Long {
        val amountInr = amountPaise / 100.0
        val rawPoints = when (rateType) {
            "POINTS_PER_BLOCK" -> {
                val blocks = if (roundingMode == "FLOOR") {
                    floor(amountInr / spendBlockInr.toDouble())
                } else {
                    amountInr / spendBlockInr.toDouble()
                }
                blocks * rateValue
            }
            else -> (amountInr * rateValue) / 100.0
        }
        return when (roundingMode) {
            "FLOOR" -> floor(rawPoints).toLong() * 100L
            "ROUND" -> rawPoints.roundToLong() * 100L
            else -> (rawPoints * 100.0).roundToLong()
        }
    }

    private fun buildOutput(
        pointsScaled: Long,
        valuePaise: Long,
        fuelWaiverPaise: Long,
        capConsumedScaled: Long,
        tierLabel: String,
        ruleVersionId: String,
        status: RewardReconciliationStatus,
        trace: List<String>
    ): RewardCalculationOutput {
        val json = JSONObject().apply {
            put("matchedTier", tierLabel)
            put("expectedPointsScaled", pointsScaled)
            put("expectedValuePaise", valuePaise)
            put("fuelWaiverEstimatePaise", fuelWaiverPaise)
            put("capConsumedScaled", capConsumedScaled)
            put("ruleVersionId", ruleVersionId)
            put("steps", JSONArray(trace))
        }
        return RewardCalculationOutput(
            expectedPointsScaled = pointsScaled,
            expectedValuePaise = valuePaise,
            fuelWaiverEstimatePaise = fuelWaiverPaise,
            capConsumedScaled = capConsumedScaled,
            matchedTierLabel = tierLabel,
            ruleVersionId = ruleVersionId,
            status = status,
            traceSteps = trace,
            traceJson = json.toString()
        )
    }

    private fun jsonStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
    }

    /** Provisional baseline declarative JSON for Kotak Cashback+ Credit Card. */
    val defaultKotakCashbackPlusJson: String = """
{
  "cardCode": "kotak_cashback_plus",
  "cardDisplayName": "Kotak Cashback+",
  "policyVersion": "v2026.1-provisional",
  "effectiveFromIso": "2026-01-01",
  "pointValuePaise": 100,
  "acceleratedCapPoints": 750,
  "postCapMode": "ZERO",
  "baseRateType": "PERCENT",
  "baseRateValue": 0.5,
  "baseSpendBlockInr": 100,
  "baseRoundingMode": "EXACT",
  "excludedCategories": ["rent_housing", "bills_utilities", "education", "emi", "investment_fd", "fees_charges"],
  "excludedChannelsForAcceleration": [],
  "fuelWaiverEnabled": true,
  "fuelWaiverMinInr": 500,
  "fuelWaiverMaxInr": 4000,
  "fuelWaiverRatePercent": 1.0,
  "fuelWaiverEarnsPoints": true,
  "minRedemptionPoints": 500,
  "milestoneTargetInr": 0,
  "milestoneBonusPoints": 0,
  "sourceReference": "Kotak Cashback+ MITC (Provisional baseline — edit in Settings if terms change)",
  "tiers": [
    {
      "id": "online_essentials",
      "label": "5% Online Groceries / Food / Entertainment",
      "categories": ["groceries", "food_dining", "entertainment", "Grocery", "Restaurants", "Entertainment"],
      "channels": ["CARD_ONLINE", "UPI"],
      "merchantKeywords": ["swiggy", "zomato", "blinkit", "zepto", "bigbasket", "bookmyshow", "netflix", "hotstar"],
      "rateType": "PERCENT",
      "rateValue": 5.0,
      "spendBlockInr": 100,
      "roundingMode": "EXACT",
      "countsTowardAcceleratedCap": true
    },
    {
      "id": "fuel_cashback",
      "label": "3% Eligible Fuel Rewards",
      "categories": ["fuel", "Fuel"],
      "channels": [],
      "merchantKeywords": ["hpcl", "bpcl", "iocl", "indian oil", "bharat petroleum", "shell", "petroleum"],
      "rateType": "PERCENT",
      "rateValue": 3.0,
      "spendBlockInr": 100,
      "roundingMode": "EXACT",
      "countsTowardAcceleratedCap": true
    }
  ]
}
    """.trimIndent()

    /** Provisional baseline declarative JSON for BOBCARD RuPay Eterna (including ₹100 floor-block option). */
    val defaultBobCardEternaJson: String = """
{
  "cardCode": "bobcard_rupay_eterna",
  "cardDisplayName": "BOBCARD RuPay Eterna",
  "policyVersion": "v2026.1-provisional",
  "effectiveFromIso": "2026-01-01",
  "pointValuePaise": 25,
  "acceleratedCapPoints": 5000,
  "postCapMode": "BASE_FALLBACK",
  "baseRateType": "POINTS_PER_BLOCK",
  "baseRateValue": 3.0,
  "baseSpendBlockInr": 100,
  "baseRoundingMode": "FLOOR",
  "excludedCategories": ["fuel", "rent_housing", "bills_utilities", "education", "emi", "investment_fd", "fees_charges"],
  "excludedChannelsForAcceleration": ["UPI"],
  "fuelWaiverEnabled": true,
  "fuelWaiverMinInr": 400,
  "fuelWaiverMaxInr": 5000,
  "fuelWaiverRatePercent": 1.0,
  "fuelWaiverEarnsPoints": false,
  "minRedemptionPoints": 1000,
  "milestoneTargetInr": 500000,
  "milestoneBonusPoints": 20000,
  "sourceReference": "BOBCARD Eterna Product Terms & Jan 2027 ₹100 block floor notice (Provisional baseline)",
  "tiers": [
    {
      "id": "eterna_accelerated",
      "label": "15 RP / ₹100 Online Shopping, Dining, Travel & International",
      "categories": ["shopping", "food_dining", "travel"],
      "channels": ["CARD_ONLINE", "INTERNATIONAL", "CARD_POS"],
      "merchantKeywords": ["amazon", "flipkart", "myntra", "makemytrip", "indigo", "hotel", "zomato", "swiggy", "croma"],
      "rateType": "POINTS_PER_BLOCK",
      "rateValue": 15.0,
      "spendBlockInr": 100,
      "roundingMode": "FLOOR",
      "countsTowardAcceleratedCap": true
    }
  ]
}
    """.trimIndent()

    /** Reusable prompt from PRD §21 available directly in FinOS Settings to generate/update card rules. */
    val reusableRuleGeneratorPrompt: String = """
I use FinOS, a private personal finance tracker with a validated, effective-dated declarative credit-card reward engine. I want to add a new card or update an existing card's rewards without rewriting historical transactions.

Card/issuer/network: <provide>
Policy effective date and applicable historical period: <provide>
Official product terms, MITC, reward program terms, offer links and issuer notices: <provide or research official sources>
FinOS current reward-rule schema keys: cardCode, cardDisplayName, policyVersion, effectiveFromIso, pointValuePaise, acceleratedCapPoints, postCapMode (ZERO | BASE_FALLBACK), baseRateType (PERCENT | POINTS_PER_BLOCK), baseRateValue, baseSpendBlockInr, baseRoundingMode (FLOOR | ROUND | EXACT), excludedCategories, excludedChannelsForAcceleration, fuelWaiverEnabled, fuelWaiverMinInr, fuelWaiverMaxInr, fuelWaiverRatePercent, fuelWaiverEarnsPoints, minRedemptionPoints, milestoneTargetInr, milestoneBonusPoints, sourceReference, tiers[].

Research the authoritative terms and distinguish current from historical policies, merchant offers from base rules, and confirmed conditions from assumptions. Produce configuration in the exact FinOS JSON schema above with a new immutable version tag. Never produce executable code or overwrite historical versions. Include validation test cases covering base, accelerated, excluded, cap-crossing, fuel waiver, refund/EMI, and rounding cases.
    """.trimIndent()
}
