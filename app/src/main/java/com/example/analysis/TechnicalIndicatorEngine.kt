
package com.example.analysis

import com.example.model.Candle
import com.example.model.IndicatorSnapshot
import kotlin.math.abs

object TechnicalIndicatorEngine {

    private fun isValid(value: Double): Boolean = value.isFinite()

    fun computeEmaSeries(
        values: List<Double>,
        period: Int,
    ): List<Double> {
        if (values.isEmpty()) return emptyList()
        if (period <= 1) return values.map { if (isValid(it)) it else 0.0 }

        val safeValues = values.map { if (isValid(it)) it else 0.0 }
        val k = 2.0 / (period + 1.0)
        val result = MutableList(safeValues.size) { 0.0 }
        var ema = safeValues.first()

        for (i in safeValues.indices) {
            ema = if (i == 0) safeValues[i]
            else safeValues[i] * k + ema * (1.0 - k)
            result[i] = ema
        }
        return result
    }

    fun computeRsiSeries(
        closes: List<Double>,
        period: Int = 14,
    ): List<Double> {
        if (closes.isEmpty()) return emptyList()

        val safePeriod = period.coerceAtLeast(1)
        val result = MutableList(closes.size) { 50.0 }
        if (closes.size <= safePeriod) return result

        var averageGain = 0.0
        var averageLoss = 0.0

        for (i in 1..safePeriod) {
            val change = closes[i] - closes[i - 1]
            if (change > 0.0) averageGain += change
            else averageLoss += -change
        }

        averageGain /= safePeriod
        averageLoss /= safePeriod

        fun rsi(gain: Double, loss: Double): Double {
            if (loss <= 1e-12) return if (gain <= 1e-12) 50.0 else 100.0
            if (gain <= 1e-12) return 0.0
            val rs = gain / loss
            return (100.0 - 100.0 / (1.0 + rs)).coerceIn(0.0, 100.0)
        }

        result[safePeriod] = rsi(averageGain, averageLoss)

        for (i in (safePeriod + 1) until closes.size) {
            val change = closes[i] - closes[i - 1]
            val gain = change.coerceAtLeast(0.0)
            val loss = (-change).coerceAtLeast(0.0)

            averageGain = ((averageGain * (safePeriod - 1)) + gain) / safePeriod
            averageLoss = ((averageLoss * (safePeriod - 1)) + loss) / safePeriod

            result[i] = rsi(averageGain, averageLoss)
        }

        return result
    }

    fun computeStochastic(
        candles: List<Candle>,
        period: Int = 14,
        smoothKPeriod: Int = 3,
        dPeriod: Int = 3,
    ): Pair<List<Double>, List<Double>> {
        if (candles.isEmpty()) return Pair(emptyList(), emptyList())

        val safePeriod = period.coerceAtLeast(1)
        val safeSmoothK = smoothKPeriod.coerceAtLeast(1)
        val safeDPeriod = dPeriod.coerceAtLeast(1)
        val rawK = MutableList(candles.size) { 50.0 }

        for (i in candles.indices) {
            if (i < safePeriod - 1) continue

            val window = candles.subList(i - safePeriod + 1, i + 1)
            val highestHigh = window.maxOf { it.high }
            val lowestLow = window.minOf { it.low }
            val range = highestHigh - lowestLow

            rawK[i] = if (
                isValid(highestHigh) &&
                isValid(lowestLow) &&
                isValid(candles[i].close) &&
                range > 1e-12
            ) {
                ((candles[i].close - lowestLow) / range * 100.0)
                    .coerceIn(0.0, 100.0)
            } else 50.0
        }

        val smoothK = MutableList(candles.size) { 50.0 }
        for (i in candles.indices) {
            if (i < safeSmoothK - 1) continue
            smoothK[i] = rawK.subList(i - safeSmoothK + 1, i + 1).average()
        }

        val dLine = MutableList(candles.size) { 50.0 }
        for (i in candles.indices) {
            if (i < safeDPeriod - 1) continue
            dLine[i] = smoothK.subList(i - safeDPeriod + 1, i + 1).average()
        }

        return Pair(smoothK, dLine)
    }

    fun computeMacd(
        closes: List<Double>,
        fastPeriod: Int = 12,
        slowPeriod: Int = 26,
        signalPeriod: Int = 9,
    ): Triple<List<Double>, List<Double>, List<Double>> {
        if (closes.isEmpty()) return Triple(emptyList(), emptyList(), emptyList())

        val fast = computeEmaSeries(closes, fastPeriod)
        val slow = computeEmaSeries(closes, slowPeriod)
        val macdLine = closes.indices.map { fast[it] - slow[it] }
        val signalLine = computeEmaSeries(macdLine, signalPeriod)
        val histogram = macdLine.indices.map { macdLine[it] - signalLine[it] }

        return Triple(macdLine, signalLine, histogram)
    }

    fun computeAtr(
        candles: List<Candle>,
        period: Int = 14,
    ): Double {
        if (candles.isEmpty()) return 0.0

        val trueRanges = mutableListOf<Double>()

        for (i in candles.indices) {
            val current = candles[i]
            if (!isValid(current.high) || !isValid(current.low) || !isValid(current.close)) continue

            val range = (current.high - current.low).coerceAtLeast(0.0)
            val tr = if (i == 0 || !isValid(candles[i - 1].close)) {
                range
            } else {
                val previousClose = candles[i - 1].close
                maxOf(
                    range,
                    abs(current.high - previousClose),
                    abs(current.low - previousClose),
                )
            }

            if (isValid(tr)) trueRanges.add(tr)
        }

        return trueRanges.takeLast(period.coerceAtLeast(1))
            .average()
            .takeIf { isValid(it) }
            ?.coerceAtLeast(0.0) ?: 0.0
    }

    fun analyze(candles: List<Candle>): IndicatorSnapshot {
        require(candles.isNotEmpty()) { "Candles list must not be empty" }

        val closes = candles.map {
            require(isValid(it.close)) { "Candle close contains invalid price" }
            it.close
        }

        val ema9 = computeEmaSeries(closes, 9)
        val ema21 = computeEmaSeries(closes, 21)
        val rsi = computeRsiSeries(closes, 14)
        val (stochasticK, stochasticD) = computeStochastic(candles, 14, 3, 3)
        val (macdLine, macdSignal, macdHistogram) = computeMacd(closes, 12, 26, 9)

        val last = candles.lastIndex
        val previous = (last - 1).coerceAtLeast(0)

        return IndicatorSnapshot(
            ema9Series = ema9,
            ema21Series = ema21,
            currentEma9 = ema9[last],
            previousEma9 = ema9[previous],
            currentEma21 = ema21[last],
            previousEma21 = ema21[previous],
            atr = computeAtr(candles, 14),
            rsi14 = rsi[last],
            stochasticKSeries = stochasticK,
            stochasticDSeries = stochasticD,
            currentStochasticK = stochasticK[last],
            previousStochasticK = stochasticK[previous],
            currentStochasticD = stochasticD[last],
            previousStochasticD = stochasticD[previous],
            macdLine = macdLine[last],
            macdSignal = macdSignal[last],
            macdHistogram = macdHistogram[last],
        )
    }
}
