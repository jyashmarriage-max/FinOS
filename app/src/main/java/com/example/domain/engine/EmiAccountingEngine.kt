package com.example.domain.engine

import com.example.domain.model.EmiInstallment
import com.example.domain.model.EmiPlan
import com.example.domain.model.MoneyFormatter
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * EMI Accounting & Amortization Validator / Simulator (PRD §10).
 *
 * Ensures:
 * - Original purchase is expensed ONCE.
 * - Principal installments are liability movements (never double-counted as new expense).
 * - Interest, processing fee, and GST are tracked transparently as financing cost.
 * - Actual bank amortization schedules are validated with paise rounding tolerance.
 */
object EmiAccountingEngine {

    data class ScheduleValidationReport(
        val valid: Boolean,
        val sumPrincipalPaise: Long,
        val sumInterestPaise: Long,
        val principalDeltaPaise: Long,
        val interestDeltaPaise: Long,
        val effectiveTotalCostPaise: Long,
        val notes: List<String>
    )

    data class EmiSimulationResult(
        val monthlyEmiPaise: Long,
        val totalInterestPaise: Long,
        val processingFeePaise: Long,
        val estimatedGstPaise: Long,
        val totalEffectiveCostPaise: Long,
        val extraCostOverCashPaise: Long,
        val schedule: List<EmiInstallment>
    )

    fun validatePlan(plan: EmiPlan): ScheduleValidationReport {
        val notes = mutableListOf<String>()
        if (plan.schedule.isEmpty()) {
            val totalCost = plan.convertedPrincipalPaise + plan.totalInterestPaise + plan.processingFeePaise + plan.gstEstimatePaise
            notes.add("No explicit row schedule provided; displaying summary figures only.")
            return ScheduleValidationReport(
                valid = true,
                sumPrincipalPaise = plan.convertedPrincipalPaise,
                sumInterestPaise = plan.totalInterestPaise,
                principalDeltaPaise = 0L,
                interestDeltaPaise = 0L,
                effectiveTotalCostPaise = totalCost,
                notes = notes
            )
        }

        val sumPrincipal = plan.schedule.sumOf { it.principalPaise }
        val sumInterest = plan.schedule.sumOf { it.interestPaise }
        val principalDelta = sumPrincipal - plan.convertedPrincipalPaise
        val interestDelta = sumInterest - plan.totalInterestPaise

        // Allow up to ₹1 (100 paise) cumulative rounding tolerance on final installment
        val principalOk = abs(principalDelta) <= 100L
        val interestOk = abs(interestDelta) <= 100L

        if (!principalOk) {
            notes.add("Schedule principal sum (${MoneyFormatter.formatInr(sumPrincipal)}) differs from converted amount (${MoneyFormatter.formatInr(plan.convertedPrincipalPaise)}) by ${MoneyFormatter.formatInr(principalDelta, showSign = true)}.")
        }
        if (!interestOk) {
            notes.add("Schedule interest sum (${MoneyFormatter.formatInr(sumInterest)}) differs from stated interest (${MoneyFormatter.formatInr(plan.totalInterestPaise)}) by ${MoneyFormatter.formatInr(interestDelta, showSign = true)}.")
        }

        plan.schedule.forEach { row ->
            val rowDiff = abs(row.emiPaise - (row.principalPaise + row.interestPaise))
            if (rowDiff > 5L) {
                notes.add("Installment #${row.serialNo}: EMI (${MoneyFormatter.formatInr(row.emiPaise)}) != Principal + Interest (${MoneyFormatter.formatInr(row.principalPaise + row.interestPaise)}).")
            }
        }

        val effectiveTotal = plan.convertedPrincipalPaise + sumInterest + plan.processingFeePaise + plan.gstEstimatePaise
        if (notes.isEmpty()) {
            notes.add("Amortization schedule verified: principal and interest reconcile within rounding tolerance.")
        }

        return ScheduleValidationReport(
            valid = principalOk && interestOk,
            sumPrincipalPaise = sumPrincipal,
            sumInterestPaise = sumInterest,
            principalDeltaPaise = principalDelta,
            interestDeltaPaise = interestDelta,
            effectiveTotalCostPaise = effectiveTotal,
            notes = notes
        )
    }

    /** Computes reducing-balance EMI vs Cash total cost comparison. */
    fun simulateEmi(
        principalPaise: Long,
        annualRatePercent: Double,
        tenureMonths: Int,
        processingFeePaise: Long,
        noCostDiscountPaise: Long = 0L,
        startEpochMs: Long = System.currentTimeMillis()
    ): EmiSimulationResult {
        val months = tenureMonths.coerceAtLeast(1)
        val monthlyRate = (annualRatePercent / 100.0) / 12.0
        val effectivePrincipal = (principalPaise - noCostDiscountPaise).coerceAtLeast(100L)

        val emiDouble = if (monthlyRate == 0.0) {
            effectivePrincipal.toDouble() / months
        } else {
            val factor = (1.0 + monthlyRate).pow(months.toDouble())
            effectivePrincipal * monthlyRate * factor / (factor - 1.0)
        }
        val regularEmiPaise = emiDouble.roundToLong()

        var remaining = effectivePrincipal
        var totalInterest = 0L
        val schedule = mutableListOf<EmiInstallment>()
        val monthMs = 30L * 24L * 60L * 60L * 1000L

        for (i in 1..months) {
            val interest = (remaining * monthlyRate).roundToLong()
            val principalPart = if (i == months) remaining else (regularEmiPaise - interest).coerceAtMost(remaining)
            val emiPart = principalPart + interest
            remaining = (remaining - principalPart).coerceAtLeast(0L)
            totalInterest += interest
            schedule.add(
                EmiInstallment(
                    serialNo = i,
                    dueDateMs = startEpochMs + i * monthMs,
                    emiPaise = emiPart,
                    principalPaise = principalPart,
                    interestPaise = interest,
                    posted = false
                )
            )
        }

        val gstPaise = ((totalInterest + processingFeePaise) * 18L) / 100L
        val totalEffective = effectivePrincipal + totalInterest + processingFeePaise + gstPaise
        val extraOverCash = totalEffective - principalPaise

        return EmiSimulationResult(
            monthlyEmiPaise = regularEmiPaise,
            totalInterestPaise = totalInterest,
            processingFeePaise = processingFeePaise,
            estimatedGstPaise = gstPaise,
            totalEffectiveCostPaise = totalEffective,
            extraCostOverCashPaise = extraOverCash,
            schedule = schedule
        )
    }
}
